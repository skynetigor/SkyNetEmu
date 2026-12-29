#pragma GCC diagnostic push
#pragma GCC diagnostic ignored "-Wmissing-field-initializers"
#include "VulkanRendererContext.h"
#include "lsfg/vkr_lsfg.h"
#include "lsfg/vkr_zerofg.h"
#include <stdexcept>
#include <cstdlib>
#include <cstring>
#include <cmath>
#include <algorithm>
#include <utility>
#include <chrono>
#include <ctime>
#include <inttypes.h>
#include <android/native_window.h>
#include <dlfcn.h>
#include <unistd.h>
#include <sys/stat.h>
#include "../../buffer_geometry.h"
#include "fence_wait.h"
#include "window_vert.h"
#include "window_frag.h"
#include "window_sgsr_frag.h"
#include "window_fsr1_frag.h"
#include "window_stretch_frag.h"
#include "window_postfx_frag.h"

namespace {
VKAPI_ATTR VkBool32 VKAPI_CALL logValidationMessage(
    VkDebugUtilsMessageSeverityFlagBitsEXT severity,
    VkDebugUtilsMessageTypeFlagsEXT,
    const VkDebugUtilsMessengerCallbackDataEXT* data,
    void*) {
    const int priority = (severity & VK_DEBUG_UTILS_MESSAGE_SEVERITY_ERROR_BIT_EXT)
        ? ANDROID_LOG_ERROR : ANDROID_LOG_WARN;
    __android_log_print(priority, "Winlator_VulkanValidation", "%s",
                        data && data->pMessage ? data->pMessage : "(no message)");
    return VK_FALSE;
}
}

VulkanRendererContext::VulkanRendererContext(ANativeWindow* win, int cW, int cH,
                                             void* aHandle, bool enableValidation, bool enablePipeline)
    : window(win), surfaceWidth(cW), surfaceHeight(cH),
      containerWidth(cW), containerHeight(cH),
      adrenotoolsHandle(aHandle), validationRequested(enableValidation), pipelineEnabled(enablePipeline)
{
    createInstance(); createSurface(); pickPhysicalDevice(); createLogicalDevice();
    createSwapchain(); createRenderPass(); createDSLayout();
    createPipeline(true, pipeline);
    createFramebuffers(); createCmdPool(); createSampler();
    createWinTexPool(); createCursorDS(); createCmdBufs(); createSyncObjects();
    isRunning = true;
    renderThread = std::thread(&VulkanRendererContext::renderLoop, this);
}

VulkanRendererContext::~VulkanRendererContext() {
    isRunning = false; dirtyCV.notify_all();
    if (renderThread.joinable()) renderThread.join();
    std::lock_guard<std::mutex> lk(renderMutex);
    vk_.DeviceWaitIdle(device);
    for (auto& [id, wt] : texMap) destroyWinTex(wt);
    texMap.clear();
    if (hostLsfg) {
        vkr_lsfg_destroy(hostLsfg);
        hostLsfg = nullptr;
    }
    if (hostZeroFg) {
        vkr_zerofg_destroy(hostZeroFg);
        hostZeroFg = nullptr;
    }

    for (auto& retired : deleteQueue) destroyTexNow(retired);
    deleteQueue.clear();
    cleanupSwapchain(); cleanupCursorTex();

    vk_.DestroySampler(device, sampler, nullptr);
    vk_.DestroyDescriptorPool(device, winTexPool, nullptr);
    if (sgsrPipeline != VK_NULL_HANDLE) vk_.DestroyPipeline(device, sgsrPipeline, nullptr);
    if (fsr1Pipeline != VK_NULL_HANDLE) vk_.DestroyPipeline(device, fsr1Pipeline, nullptr);
    if (stretchPipeline != VK_NULL_HANDLE) vk_.DestroyPipeline(device, stretchPipeline, nullptr);
    if (postfxPipeline != VK_NULL_HANDLE) vk_.DestroyPipeline(device, postfxPipeline, nullptr);
    vk_.DestroyPipeline(device, pipeline, nullptr);
    vk_.DestroyPipelineLayout(device, pipeLayout, nullptr);
    vk_.DestroyDescriptorSetLayout(device, dsLayout, nullptr);
    for (uint32_t i = 0; i < MAX_FRAMES_IN_FLIGHT; i++) {
        vk_.DestroySemaphore(device, imgAvailSems[i], nullptr);
        vk_.DestroyFence(device, inFlightFences[i], nullptr);
    }
    vk_.DestroyCommandPool(device, cmdPool, nullptr);
    vk_.DestroyRenderPass(device, renderPass, nullptr);
    vk_.DestroyDevice(device, nullptr);
    vk_.DestroySurfaceKHR(instance, surface, nullptr);
    if (validationMessenger != VK_NULL_HANDLE) {
        auto destroyMessenger = reinterpret_cast<PFN_vkDestroyDebugUtilsMessengerEXT>(
            gipa(instance, "vkDestroyDebugUtilsMessengerEXT"));
        if (destroyMessenger) destroyMessenger(instance, validationMessenger, nullptr);
    }
    vk_.DestroyInstance(instance, nullptr);
    if (adrenotoolsHandle) { dlclose(adrenotoolsHandle); adrenotoolsHandle = nullptr; }
}

void VulkanRendererContext::loadInstanceDispatch() {
    auto i = [&](const char* name) { return gipa ? gipa(instance, name) : nullptr; };
#define LOAD_I2(fn) vk_.fn = (PFN_vk##fn)i("vk"#fn)
    LOAD_I2(DestroyInstance);
    LOAD_I2(EnumeratePhysicalDevices);
    LOAD_I2(GetPhysicalDeviceProperties);
    LOAD_I2(GetPhysicalDeviceMemoryProperties);
    LOAD_I2(GetPhysicalDeviceSurfaceCapabilitiesKHR);
    LOAD_I2(GetPhysicalDeviceSurfaceFormatsKHR);
    LOAD_I2(GetPhysicalDeviceSurfacePresentModesKHR);
    LOAD_I2(GetPhysicalDeviceQueueFamilyProperties);
    LOAD_I2(GetPhysicalDeviceSurfaceSupportKHR);
    LOAD_I2(CreateDevice);
    LOAD_I2(DestroySurfaceKHR);
    LOAD_I2(CreateAndroidSurfaceKHR);
    LOAD_I2(GetDeviceProcAddr);
}

void VulkanRendererContext::loadDeviceDispatch() {
    auto d = [&](const char* name) -> PFN_vkVoidFunction {
        return vk_.GetDeviceProcAddr ? vk_.GetDeviceProcAddr(device, name) : nullptr;
    };
#define LOAD_D2(fn) vk_.fn = (PFN_vk##fn)d("vk"#fn)
    LOAD_D2(DestroyDevice);
    LOAD_D2(GetDeviceQueue);
    LOAD_D2(DeviceWaitIdle);
    LOAD_D2(CreateSwapchainKHR);
    LOAD_D2(DestroySwapchainKHR);
    LOAD_D2(GetSwapchainImagesKHR);
    LOAD_D2(AcquireNextImageKHR);
    LOAD_D2(QueuePresentKHR);
    LOAD_D2(QueueSubmit);
    LOAD_D2(CreateRenderPass);
    LOAD_D2(DestroyRenderPass);
    LOAD_D2(CreateFramebuffer);
    LOAD_D2(DestroyFramebuffer);
    LOAD_D2(CreateImageView);
    LOAD_D2(DestroyImageView);
    LOAD_D2(CreateImage);
    LOAD_D2(DestroyImage);
    LOAD_D2(CreateBuffer);
    LOAD_D2(DestroyBuffer);
    LOAD_D2(AllocateMemory);
    LOAD_D2(FreeMemory);
    LOAD_D2(MapMemory);
    LOAD_D2(FlushMappedMemoryRanges);
    LOAD_D2(BindBufferMemory);
    LOAD_D2(BindImageMemory);
    LOAD_D2(GetBufferMemoryRequirements);
    LOAD_D2(GetImageMemoryRequirements);
    LOAD_D2(CreateDescriptorSetLayout);
    LOAD_D2(DestroyDescriptorSetLayout);
    LOAD_D2(CreateDescriptorPool);
    LOAD_D2(DestroyDescriptorPool);
    LOAD_D2(AllocateDescriptorSets);
    LOAD_D2(FreeDescriptorSets);
    LOAD_D2(UpdateDescriptorSets);
    LOAD_D2(CreatePipelineLayout);
    LOAD_D2(DestroyPipelineLayout);
    LOAD_D2(CreateShaderModule);
    LOAD_D2(DestroyShaderModule);
    LOAD_D2(CreateGraphicsPipelines);
    LOAD_D2(DestroyPipeline);
    LOAD_D2(CreateCommandPool);
    LOAD_D2(DestroyCommandPool);
    LOAD_D2(AllocateCommandBuffers);
    LOAD_D2(FreeCommandBuffers);
    LOAD_D2(BeginCommandBuffer);
    LOAD_D2(EndCommandBuffer);
    LOAD_D2(ResetCommandBuffer);
    LOAD_D2(CmdBeginRenderPass);
    LOAD_D2(CmdEndRenderPass);
    LOAD_D2(CmdBindPipeline);
    LOAD_D2(CmdBindDescriptorSets);
    LOAD_D2(CmdDraw);
    LOAD_D2(CmdPushConstants);
    LOAD_D2(CmdSetViewport);
    LOAD_D2(CmdSetScissor);
    LOAD_D2(CmdPipelineBarrier);
    LOAD_D2(CmdCopyImage);
    LOAD_D2(CmdBlitImage);
    LOAD_D2(CmdCopyBufferToImage);
    LOAD_D2(CreateSampler);
    LOAD_D2(DestroySampler);
    LOAD_D2(CreateSemaphore);
    LOAD_D2(DestroySemaphore);
    LOAD_D2(CreateFence);
    LOAD_D2(DestroyFence);
    LOAD_D2(WaitForFences);
    LOAD_D2(ResetFences);
    LOAD_D2(GetFenceStatus);

    vk_.GetAndroidHardwareBufferPropertiesANDROID =
        (PFN_vkGetAndroidHardwareBufferPropertiesANDROID)d("vkGetAndroidHardwareBufferPropertiesANDROID");
    vk_.GetMemoryFdPropertiesKHR = (PFN_vkGetMemoryFdPropertiesKHR)d("vkGetMemoryFdPropertiesKHR");
    vk_.GetImageSubresourceLayout = (PFN_vkGetImageSubresourceLayout)d("vkGetImageSubresourceLayout");
}

void VulkanRendererContext::createInstance() {
    RLOG("createInstance: adrenotoolsHandle=%p (custom driver %s)",
        adrenotoolsHandle, adrenotoolsHandle?"ACTIVE":"NOT SET - using stock driver");

    if (adrenotoolsHandle) {
        gipa = (PFN_vkGetInstanceProcAddr)dlsym(adrenotoolsHandle, "vkGetInstanceProcAddr");
    }
    if (!gipa) {
        void* loaderLib = dlopen("libvulkan.so", RTLD_NOW | RTLD_GLOBAL);
        if (loaderLib)
            gipa = (PFN_vkGetInstanceProcAddr)dlsym(loaderLib, "vkGetInstanceProcAddr");
    }

    if (!gipa) throw std::runtime_error("Vulkan loader unavailable");
    vk_.CreateInstance = (PFN_vkCreateInstance)gipa(nullptr, "vkCreateInstance");
    if (!vk_.CreateInstance) throw std::runtime_error("vkCreateInstance unavailable");
    VkApplicationInfo ai{}; ai.sType=VK_STRUCTURE_TYPE_APPLICATION_INFO;
    ai.pApplicationName="Winlator"; ai.apiVersion=VK_API_VERSION_1_3;
    const char* ext[]={"VK_KHR_surface","VK_KHR_android_surface",
                       VK_EXT_DEBUG_UTILS_EXTENSION_NAME};
    VkInstanceCreateInfo ci{}; ci.sType=VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO;
    ci.pApplicationInfo=&ai; ci.enabledExtensionCount=2; ci.ppEnabledExtensionNames=ext;

    const char* validationLayer = "VK_LAYER_KHRONOS_validation";
    bool enableValidation = false;
    VkDebugUtilsMessengerCreateInfoEXT debugInfo{};
    if (validationRequested) {
        auto enumerateLayers = reinterpret_cast<PFN_vkEnumerateInstanceLayerProperties>(
            gipa(nullptr, "vkEnumerateInstanceLayerProperties"));
        uint32_t count = 0;
        if (enumerateLayers && enumerateLayers(&count, nullptr) == VK_SUCCESS) {
            std::vector<VkLayerProperties> layers(count);
            if (enumerateLayers(&count, layers.data()) == VK_SUCCESS) {
                enableValidation = std::any_of(layers.begin(), layers.end(),
                    [&](const VkLayerProperties& layer) {
                        return strcmp(layer.layerName, validationLayer) == 0;
                    });
            }
        }
        if (enableValidation) {
            ci.enabledLayerCount = 1;
            ci.ppEnabledLayerNames = &validationLayer;

            auto enumerateExtensions = reinterpret_cast<PFN_vkEnumerateInstanceExtensionProperties>(
                gipa(nullptr, "vkEnumerateInstanceExtensionProperties"));
            auto hasDebugUtils = [&](const char* layerName) {
                uint32_t extensionCount = 0;
                if (!enumerateExtensions ||
                    enumerateExtensions(layerName, &extensionCount, nullptr) != VK_SUCCESS)
                    return false;
                std::vector<VkExtensionProperties> extensions(extensionCount);
                return enumerateExtensions(layerName, &extensionCount, extensions.data()) == VK_SUCCESS &&
                    std::any_of(extensions.begin(), extensions.end(), [](const VkExtensionProperties& e) {
                        return strcmp(e.extensionName, VK_EXT_DEBUG_UTILS_EXTENSION_NAME) == 0;
                    });
            };
            if (hasDebugUtils(nullptr) || hasDebugUtils(validationLayer)) {
                ci.enabledExtensionCount = 3;
                debugInfo.sType = VK_STRUCTURE_TYPE_DEBUG_UTILS_MESSENGER_CREATE_INFO_EXT;
                debugInfo.messageSeverity = VK_DEBUG_UTILS_MESSAGE_SEVERITY_WARNING_BIT_EXT |
                    VK_DEBUG_UTILS_MESSAGE_SEVERITY_ERROR_BIT_EXT;
                debugInfo.messageType = VK_DEBUG_UTILS_MESSAGE_TYPE_GENERAL_BIT_EXT |
                    VK_DEBUG_UTILS_MESSAGE_TYPE_VALIDATION_BIT_EXT |
                    VK_DEBUG_UTILS_MESSAGE_TYPE_PERFORMANCE_BIT_EXT;
                debugInfo.pfnUserCallback = logValidationMessage;
                ci.pNext = &debugInfo;
            }
        } else {
            RLOG_E("WINLATOR_VULKAN_VALIDATION requested, but VK_LAYER_KHRONOS_validation is unavailable");
        }
    }

    VkResult result = vk_.CreateInstance(&ci, nullptr, &instance);
    if (result != VK_SUCCESS && enableValidation) {
        RLOG_E("validation instance creation failed (%d), retrying without the layer", result);
        enableValidation = false;
        ci.enabledLayerCount = 0;
        ci.ppEnabledLayerNames = nullptr;
        ci.enabledExtensionCount = 2;
        ci.pNext = nullptr;
        result = vk_.CreateInstance(&ci, nullptr, &instance);
    }
    if (result != VK_SUCCESS) throw std::runtime_error("instance");

    loadInstanceDispatch();
    if (enableValidation) {
        RLOG_E("VK_LAYER_KHRONOS_validation enabled for Vulkan renderer (debug_utils=%d)",
               ci.pNext ? 1 : 0);
        if (ci.pNext) {
            auto createMessenger = reinterpret_cast<PFN_vkCreateDebugUtilsMessengerEXT>(
                gipa(instance, "vkCreateDebugUtilsMessengerEXT"));
            if (!createMessenger ||
                createMessenger(instance, &debugInfo, nullptr, &validationMessenger) != VK_SUCCESS) {
                RLOG_E("VK_EXT_debug_utils messenger unavailable; check Android VALIDATION logs");
            }
        }
    }
}

void VulkanRendererContext::createSurface() {
    VkAndroidSurfaceCreateInfoKHR ci{}; ci.sType=VK_STRUCTURE_TYPE_ANDROID_SURFACE_CREATE_INFO_KHR;
    ci.window=window;
    if (vk_.CreateAndroidSurfaceKHR(instance,&ci,nullptr,&surface)!=VK_SUCCESS) throw std::runtime_error("surface");
}

void VulkanRendererContext::pickPhysicalDevice() {
    uint32_t n=0; vk_.EnumeratePhysicalDevices(instance,&n,nullptr);
    std::vector<VkPhysicalDevice> devs(n); vk_.EnumeratePhysicalDevices(instance,&n,devs.data());
    physicalDevice = VK_NULL_HANDLE;
    graphicsQueueFamilyIndex = 0;
    hostLsfgQueueCompute = false;
    for (auto d : devs) {
        uint32_t qCount = 0;
        vk_.GetPhysicalDeviceQueueFamilyProperties(d, &qCount, nullptr);
        std::vector<VkQueueFamilyProperties> qProps(qCount);
        vk_.GetPhysicalDeviceQueueFamilyProperties(d, &qCount, qProps.data());
        int fallback = -1;
        for (uint32_t i = 0; i < qCount; i++) {
            VkBool32 present = VK_FALSE;
            vk_.GetPhysicalDeviceSurfaceSupportKHR(d, i, surface, &present);
            if ((qProps[i].queueFlags & VK_QUEUE_GRAPHICS_BIT) && present) {
                bool compute = (qProps[i].queueFlags & VK_QUEUE_COMPUTE_BIT) != 0;
                if (compute) {
                    physicalDevice = d;
                    graphicsQueueFamilyIndex = i;
                    hostLsfgQueueCompute = true;
                    return;
                }
                if (fallback < 0) fallback = (int)i;
            }
        }
        if (fallback >= 0) {
            physicalDevice = d;
            graphicsQueueFamilyIndex = (uint32_t)fallback;
            return;
        }
    }
    if (n > 0) physicalDevice = devs[0];
}

void VulkanRendererContext::createLogicalDevice() {
    float p=1.f;
    VkDeviceQueueCreateInfo qi{}; qi.sType=VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO;
    qi.queueFamilyIndex=graphicsQueueFamilyIndex; qi.queueCount=1; qi.pQueuePriorities=&p;

    PFN_vkEnumerateDeviceExtensionProperties enumDevExts =
        (PFN_vkEnumerateDeviceExtensionProperties)gipa(instance, "vkEnumerateDeviceExtensionProperties");
    if (!enumDevExts)
        throw std::runtime_error("vkEnumerateDeviceExtensionProperties unavailable");

    uint32_t extCount = 0;
    if (enumDevExts(physicalDevice, nullptr, &extCount, nullptr) != VK_SUCCESS)
        throw std::runtime_error("enumerating Vulkan device extensions");
    std::vector<VkExtensionProperties> availableExts(extCount);
    if (enumDevExts(physicalDevice, nullptr, &extCount, availableExts.data()) != VK_SUCCESS)
        throw std::runtime_error("reading Vulkan device extensions");

    bool hasForeignQueue = false;
    bool hasExternalFd = false, hasDmaBufExt = false, hasDisplayTiming = false;
    for (const auto& ext : availableExts) {
        if (strcmp(ext.extensionName, "VK_KHR_external_memory_fd") == 0) hasExternalFd = true;
        if (strcmp(ext.extensionName, "VK_EXT_external_memory_dma_buf") == 0) hasDmaBufExt = true;
        if (strcmp(ext.extensionName, VK_GOOGLE_DISPLAY_TIMING_EXTENSION_NAME) == 0) hasDisplayTiming = true;
        RLOG("Available Vulkan device extension: %s (specVersion=%u)",
             ext.extensionName, ext.specVersion);
        if (strcmp(ext.extensionName, VK_EXT_QUEUE_FAMILY_FOREIGN_EXTENSION_NAME) == 0)
            hasForeignQueue = true;
    }
    if (!hasForeignQueue) {
        RLOG_E("AHB requires VK_EXT_queue_family_foreign, but the selected Vulkan device does not advertise it");
        throw std::runtime_error("AHB Vulkan extension dependency unavailable");
    }

    std::vector<const char*> extList = {
        VK_KHR_SWAPCHAIN_EXTENSION_NAME,
        VK_ANDROID_EXTERNAL_MEMORY_ANDROID_HARDWARE_BUFFER_EXTENSION_NAME,
        VK_EXT_QUEUE_FAMILY_FOREIGN_EXTENSION_NAME
    };
    // Linux clients hand over frames as dma-bufs: importing them takes these two.
    hasExternalMemoryFd = hasExternalFd;
    hasDmaBufExtension = hasDmaBufExt;
    hasDmaBufImport = hasExternalFd && hasDmaBufExt;
    if (hasDmaBufImport) {
        extList.push_back("VK_KHR_external_memory_fd");
        extList.push_back("VK_EXT_external_memory_dma_buf");
    }
    RLOG("dma-buf import %s", hasDmaBufImport ? "available" : "NOT available on this device");
    for (const char* ext : extList)
        RLOG("Enabled Vulkan device extension: %s", ext);
    if (hasDisplayTiming) extList.push_back(VK_GOOGLE_DISPLAY_TIMING_EXTENSION_NAME);

    VkPhysicalDeviceProperties deviceProps{};
    vk_.GetPhysicalDeviceProperties(physicalDevice, &deviceProps);
    VkPhysicalDeviceShaderFloat16Int8Features float16Probe{};
    float16Probe.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_SHADER_FLOAT16_INT8_FEATURES;
    VkPhysicalDeviceVulkanMemoryModelFeatures memoryModelProbe{};
    memoryModelProbe.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_MEMORY_MODEL_FEATURES;
    memoryModelProbe.pNext = &float16Probe;
    VkPhysicalDeviceSynchronization2Features sync2Probe{};
    sync2Probe.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_SYNCHRONIZATION_2_FEATURES;
    float16Probe.pNext = &sync2Probe;
    VkPhysicalDeviceFeatures2 featureProbe{};
    featureProbe.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2;
    featureProbe.pNext = deviceProps.apiVersion >= VK_API_VERSION_1_3 ? &memoryModelProbe : nullptr;
    auto getFeatures2 = reinterpret_cast<PFN_vkGetPhysicalDeviceFeatures2>(gipa(instance, "vkGetPhysicalDeviceFeatures2"));
    if (!getFeatures2)
        getFeatures2 = reinterpret_cast<PFN_vkGetPhysicalDeviceFeatures2>(gipa(instance, "vkGetPhysicalDeviceFeatures2KHR"));
    if (getFeatures2) getFeatures2(physicalDevice, &featureProbe);
    auto getFormatProps = reinterpret_cast<PFN_vkGetPhysicalDeviceFormatProperties>(
        gipa(instance, "vkGetPhysicalDeviceFormatProperties"));
    const VkFormat requiredFormats[] = {
        VK_FORMAT_R8G8B8A8_UNORM, VK_FORMAT_R8_UNORM, VK_FORMAT_R16G16B16A16_SFLOAT
    };
    bool formatsSupported = getFormatProps != nullptr;
    for (VkFormat format : requiredFormats) {
        VkFormatProperties formatProps{};
        if (getFormatProps) getFormatProps(physicalDevice, format, &formatProps);
        const VkFormatFeatureFlags required =
            VK_FORMAT_FEATURE_STORAGE_IMAGE_BIT | VK_FORMAT_FEATURE_SAMPLED_IMAGE_BIT;
        if ((formatProps.optimalTilingFeatures & required) != required) formatsSupported = false;
        if (format == VK_FORMAT_R8G8B8A8_UNORM) {
            constexpr VkFormatFeatureFlags blitFeatures = VK_FORMAT_FEATURE_BLIT_SRC_BIT |
                VK_FORMAT_FEATURE_BLIT_DST_BIT | VK_FORMAT_FEATURE_SAMPLED_IMAGE_FILTER_LINEAR_BIT;
            hostLsfgCanScale = (formatProps.optimalTilingFeatures & blitFeatures) == blitFeatures;
        }
    }
    hostLsfgFloat16 = float16Probe.shaderFloat16 == VK_TRUE;
    hostSync2 = sync2Probe.synchronization2 == VK_TRUE;
    __android_log_print(ANDROID_LOG_INFO, "ZeroFG", "device probe: api %u.%u.%u, synchronization2 %d, extendedFormats %d, float16 %d, compute queue %d",
        VK_VERSION_MAJOR(deviceProps.apiVersion), VK_VERSION_MINOR(deviceProps.apiVersion), VK_VERSION_PATCH(deviceProps.apiVersion),
        (int)hostSync2, (int)featureProbe.features.shaderStorageImageExtendedFormats, (int)hostLsfgFloat16, (int)hostLsfgQueueCompute);
    hostLsfgDeviceReady = deviceProps.apiVersion >= VK_API_VERSION_1_3 && hostLsfgQueueCompute &&
        formatsSupported && memoryModelProbe.vulkanMemoryModel == VK_TRUE &&
        featureProbe.features.shaderStorageImageWriteWithoutFormat == VK_TRUE &&
        featureProbe.features.shaderStorageImageExtendedFormats == VK_TRUE;

    VkPhysicalDeviceFeatures enabledFeatures{};
    VkPhysicalDeviceVulkanMemoryModelFeatures memoryModelEnable{};
    memoryModelEnable.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_MEMORY_MODEL_FEATURES;
    VkPhysicalDeviceShaderFloat16Int8Features float16Enable{};
    float16Enable.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_SHADER_FLOAT16_INT8_FEATURES;
    VkPhysicalDeviceSynchronization2Features sync2Enable{};
    sync2Enable.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_SYNCHRONIZATION_2_FEATURES;
    void* featureChain = nullptr;
    if (hostLsfgDeviceReady) {
        enabledFeatures.shaderStorageImageWriteWithoutFormat = VK_TRUE;
        enabledFeatures.shaderStorageImageExtendedFormats = VK_TRUE;
        memoryModelEnable.vulkanMemoryModel = VK_TRUE;
        featureChain = &memoryModelEnable;
        if (hostSync2) {
            sync2Enable.synchronization2 = VK_TRUE;
            sync2Enable.pNext = featureChain;
            featureChain = &sync2Enable;
        }
        if (hostLsfgFloat16) {
            float16Enable.shaderFloat16 = VK_TRUE;
            float16Enable.pNext = featureChain;
            featureChain = &float16Enable;
        }
    }

    VkDeviceCreateInfo ci{}; ci.sType=VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO;
    ci.pQueueCreateInfos=&qi; ci.queueCreateInfoCount=1;
    ci.enabledExtensionCount=(uint32_t)extList.size(); ci.ppEnabledExtensionNames=extList.data();
    if (hostLsfgDeviceReady) {
        ci.pEnabledFeatures = &enabledFeatures;
        ci.pNext = featureChain;
    }
    if (vk_.CreateDevice(physicalDevice,&ci,nullptr,&device)!=VK_SUCCESS) throw std::runtime_error("device");
    vk_.GetDeviceProcAddr = (PFN_vkGetDeviceProcAddr)gipa(instance, "vkGetDeviceProcAddr");
    loadDeviceDispatch();
    vk_.GetDeviceQueue(device,graphicsQueueFamilyIndex,0,&graphicsQueue);
    if (hasDisplayTiming) {
        getPastTiming=reinterpret_cast<PFN_vkGetPastPresentationTimingGOOGLE>(vk_.GetDeviceProcAddr(device,"vkGetPastPresentationTimingGOOGLE"));
        displayTimingEnabled=getPastTiming!=nullptr;
    }

    vk_.GetPhysicalDeviceMemoryProperties(physicalDevice, &memProperties);

    VkPhysicalDeviceProperties props{};
    vk_.GetPhysicalDeviceProperties(physicalDevice, &props);
    maxAnisotropy = props.limits.maxSamplerAnisotropy;
    maxImageDimension2D = props.limits.maxImageDimension2D;
}

void VulkanRendererContext::createSwapchain() {
    VkSurfaceCapabilitiesKHR caps;
    vk_.GetPhysicalDeviceSurfaceCapabilitiesKHR(physicalDevice,surface,&caps);

    VkExtent2D logicalExt;
    if (caps.currentExtent.width != 0xFFFFFFFF) {
        logicalExt = caps.currentExtent;
    } else if (window) {
        int winW = ANativeWindow_getWidth(window);
        int winH = ANativeWindow_getHeight(window);
        logicalExt = {
            (uint32_t)std::clamp(winW, (int)caps.minImageExtent.width, (int)caps.maxImageExtent.width),
            (uint32_t)std::clamp(winH, (int)caps.minImageExtent.height, (int)caps.maxImageExtent.height)
        };
    } else {
        logicalExt = {(uint32_t)surfaceWidth, (uint32_t)surfaceHeight};
    }

    VkSurfaceTransformFlagBitsKHR pre;
    switch (caps.currentTransform) {
        case VK_SURFACE_TRANSFORM_IDENTITY_BIT_KHR:
        case VK_SURFACE_TRANSFORM_ROTATE_90_BIT_KHR:
        case VK_SURFACE_TRANSFORM_ROTATE_180_BIT_KHR:
        case VK_SURFACE_TRANSFORM_ROTATE_270_BIT_KHR:
            pre = caps.currentTransform;
            break;
        default:

            RLOG_E("createSwapchain: currentTransform inesperado (0x%x), usando IDENTITY",
                (unsigned)caps.currentTransform);
            pre = VK_SURFACE_TRANSFORM_IDENTITY_BIT_KHR;
            break;
    }
    surfaceTransform = pre;

    if (pre == VK_SURFACE_TRANSFORM_ROTATE_90_BIT_KHR || pre == VK_SURFACE_TRANSFORM_ROTATE_270_BIT_KHR) {
        swapchainExt = { logicalExt.height, logicalExt.width };
    } else {
        swapchainExt = logicalExt;
    }

    uint32_t fmtN=0; vk_.GetPhysicalDeviceSurfaceFormatsKHR(physicalDevice,surface,&fmtN,nullptr);
    std::vector<VkSurfaceFormatKHR> fmts(fmtN); vk_.GetPhysicalDeviceSurfaceFormatsKHR(physicalDevice,surface,&fmtN,fmts.data());
    swapchainFmt = VK_FORMAT_R8G8B8A8_UNORM;
    uint32_t hostMultiplier = 1;
    {
        std::lock_guard<std::mutex> lk(renderMutex);
        if (hostLsfgRequested && hostLsfgDeviceReady) hostMultiplier = hostLsfgMultiplier;
    }
    swapchainTransferDst = (caps.supportedUsageFlags & VK_IMAGE_USAGE_TRANSFER_DST_BIT) != 0;
    uint32_t imgCount=caps.minImageCount+(swapchainTransferDst ? hostMultiplier : 1);
    if (caps.maxImageCount>0&&imgCount>caps.maxImageCount) imgCount=caps.maxImageCount;

    uint32_t pmCount=0;
    vk_.GetPhysicalDeviceSurfacePresentModesKHR(physicalDevice,surface,&pmCount,nullptr);
    availablePresentModes.resize(pmCount);
    vk_.GetPhysicalDeviceSurfacePresentModesKHR(physicalDevice,surface,&pmCount,availablePresentModes.data());
    VkPresentModeKHR presentMode=VK_PRESENT_MODE_FIFO_KHR;
    if (hostMultiplier == 1 || !swapchainTransferDst)
        for (auto pm:availablePresentModes) if(pm==requestedPresentMode){presentMode=pm;break;}
    actualPresentMode.store((int)presentMode);
    outputWidth.store(swapchainExt.width);
    outputHeight.store(swapchainExt.height);
    if(verboseLog){
        std::string pmList;
        for(auto pm:availablePresentModes) pmList+=std::to_string((int)pm)+" ";
        RLOG("createSwapchain: logical=%dx%d identity=%dx%d fmt=%d preTransform=0x%x supportedPresentModes=[%s] chosen=%d req=%d",
            logicalExt.width,logicalExt.height,swapchainExt.width,swapchainExt.height,
            (int)swapchainFmt,(unsigned)pre,pmList.c_str(),(int)presentMode,(int)requestedPresentMode);
    }

    VkCompositeAlphaFlagBitsKHR compositeAlpha=
        (caps.supportedCompositeAlpha&VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR)?
        VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR:VK_COMPOSITE_ALPHA_INHERIT_BIT_KHR;

    VkSwapchainKHR oldSwapchain=swapchain;

    VkSwapchainCreateInfoKHR ci{}; ci.sType=VK_STRUCTURE_TYPE_SWAPCHAIN_CREATE_INFO_KHR;
    ci.surface=surface; ci.minImageCount=imgCount; ci.imageFormat=swapchainFmt;
    ci.imageColorSpace=VK_COLOR_SPACE_SRGB_NONLINEAR_KHR; ci.imageExtent=swapchainExt;
    ci.imageArrayLayers=1; ci.imageUsage=VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT;
    if (hostMultiplier > 1 && swapchainTransferDst) ci.imageUsage |= VK_IMAGE_USAGE_TRANSFER_DST_BIT;
    else swapchainTransferDst = false;
    ci.imageSharingMode=VK_SHARING_MODE_EXCLUSIVE; ci.preTransform=pre;
    ci.compositeAlpha=compositeAlpha; ci.presentMode=presentMode; ci.clipped=VK_TRUE;
    ci.oldSwapchain=oldSwapchain;
    VkSwapchainKHR newSwapchain=VK_NULL_HANDLE;
    if (vk_.CreateSwapchainKHR(device,&ci,nullptr,&newSwapchain)!=VK_SUCCESS) throw std::runtime_error("swapchain");
    swapchain=newSwapchain;
    if (pipelineEnabled) {
        std::lock_guard<std::mutex> lk(renderMutex);
        displayFeedback.beginSwapchain(nextDisplayId);
    }
    if (oldSwapchain!=VK_NULL_HANDLE) vk_.DestroySwapchainKHR(device,oldSwapchain,nullptr);
    vk_.GetSwapchainImagesKHR(device,swapchain,&imgCount,nullptr);
    swapchainImages.resize(imgCount); vk_.GetSwapchainImagesKHR(device,swapchain,&imgCount,swapchainImages.data());
    swapchainImages.resize(imgCount);
    RLOG("swapchain created: %dx%d format=%d presentMode=%d compositeAlpha=%d imgCount=%u",
        swapchainExt.width,swapchainExt.height,(int)swapchainFmt,(int)presentMode,(int)compositeAlpha,imgCount);
    swapchainViews.resize(imgCount);
    for (size_t i=0;i<imgCount;i++) {
        VkImageViewCreateInfo vi{}; vi.sType=VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO;
        vi.image=swapchainImages[i]; vi.viewType=VK_IMAGE_VIEW_TYPE_2D; vi.format=swapchainFmt;
        vi.subresourceRange={VK_IMAGE_ASPECT_COLOR_BIT,0,1,0,1};
        VkComponentMapping mapping{};
        mapping.r = VK_COMPONENT_SWIZZLE_IDENTITY;
        mapping.g = VK_COMPONENT_SWIZZLE_IDENTITY;
        mapping.b = VK_COMPONENT_SWIZZLE_IDENTITY;
        mapping.a = VK_COMPONENT_SWIZZLE_IDENTITY;
        vi.components = mapping;
        if (vk_.CreateImageView(device,&vi,nullptr,&swapchainViews[i])!=VK_SUCCESS) throw std::runtime_error("imgview");
    }
    renderDoneSems.resize(imgCount, VK_NULL_HANDLE);
    VkSemaphoreCreateInfo si{}; si.sType=VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO;
    for (auto& sem : renderDoneSems)
        if (vk_.CreateSemaphore(device,&si,nullptr,&sem)!=VK_SUCCESS) throw std::runtime_error("present semaphore");
}

void VulkanRendererContext::createRenderPass() {
    VkAttachmentDescription att{}; att.format=swapchainFmt; att.samples=VK_SAMPLE_COUNT_1_BIT;
    att.loadOp=VK_ATTACHMENT_LOAD_OP_CLEAR; att.storeOp=VK_ATTACHMENT_STORE_OP_STORE;
    att.stencilLoadOp=VK_ATTACHMENT_LOAD_OP_DONT_CARE; att.stencilStoreOp=VK_ATTACHMENT_STORE_OP_DONT_CARE;
    att.initialLayout=VK_IMAGE_LAYOUT_UNDEFINED; att.finalLayout=VK_IMAGE_LAYOUT_PRESENT_SRC_KHR;
    VkAttachmentReference ref{0,VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL};
    VkSubpassDescription sub{}; sub.pipelineBindPoint=VK_PIPELINE_BIND_POINT_GRAPHICS;
    sub.colorAttachmentCount=1; sub.pColorAttachments=&ref;
    VkSubpassDependency dep{}; dep.srcSubpass=VK_SUBPASS_EXTERNAL; dep.dstSubpass=0;
    dep.srcStageMask=VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT; dep.srcAccessMask=0;
    dep.dstStageMask=VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT;
    dep.dstAccessMask=VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT;
    VkRenderPassCreateInfo ci{}; ci.sType=VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO;
    ci.attachmentCount=1; ci.pAttachments=&att; ci.subpassCount=1; ci.pSubpasses=&sub;
    ci.dependencyCount=1; ci.pDependencies=&dep;
    if (vk_.CreateRenderPass(device,&ci,nullptr,&renderPass)!=VK_SUCCESS) throw std::runtime_error("renderpass");
}

void VulkanRendererContext::createDSLayout() {
    VkDescriptorSetLayoutBinding b{}; b.binding=0; b.descriptorCount=1;
    b.descriptorType=VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER; b.stageFlags=VK_SHADER_STAGE_FRAGMENT_BIT;
    VkDescriptorSetLayoutCreateInfo ci{}; ci.sType=VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO;
    ci.bindingCount=1; ci.pBindings=&b;
    if (vk_.CreateDescriptorSetLayout(device,&ci,nullptr,&dsLayout)!=VK_SUCCESS) throw std::runtime_error("dslayout");
}

VkShaderModule VulkanRendererContext::makeShader(const uint32_t* code, size_t sz) {
    VkShaderModuleCreateInfo ci{}; ci.sType=VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO;
    ci.codeSize=sz; ci.pCode=code; VkShaderModule m;
    if (vk_.CreateShaderModule(device,&ci,nullptr,&m)!=VK_SUCCESS) throw std::runtime_error("shader");
    return m;
}

void VulkanRendererContext::createPipeline(bool blend, VkPipeline& out) {
    if (pipeLayout==VK_NULL_HANDLE) {
        VkPushConstantRange pc{}; pc.stageFlags=VK_SHADER_STAGE_VERTEX_BIT|VK_SHADER_STAGE_FRAGMENT_BIT;
        pc.size=sizeof(WindowPushConstantsSGSR);
        VkPipelineLayoutCreateInfo li{}; li.sType=VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO;
        li.setLayoutCount=1; li.pSetLayouts=&dsLayout; li.pushConstantRangeCount=1; li.pPushConstantRanges=&pc;
        if (vk_.CreatePipelineLayout(device,&li,nullptr,&pipeLayout)!=VK_SUCCESS) throw std::runtime_error("pipelayout");
    }
    auto vert=makeShader(window_vert_code,sizeof(window_vert_code));
    auto frag=makeShader(window_frag_code,sizeof(window_frag_code));
    VkPipelineShaderStageCreateInfo stages[2]{};
    stages[0].sType=VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO; stages[0].stage=VK_SHADER_STAGE_VERTEX_BIT; stages[0].module=vert; stages[0].pName="main";
    stages[1].sType=VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO; stages[1].stage=VK_SHADER_STAGE_FRAGMENT_BIT; stages[1].module=frag; stages[1].pName="main";
    VkPipelineVertexInputStateCreateInfo vi{}; vi.sType=VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO;
    VkPipelineInputAssemblyStateCreateInfo ia{}; ia.sType=VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO; ia.topology=VK_PRIMITIVE_TOPOLOGY_TRIANGLE_STRIP;
    VkDynamicState dyn[]={VK_DYNAMIC_STATE_VIEWPORT,VK_DYNAMIC_STATE_SCISSOR};
    VkPipelineDynamicStateCreateInfo ds{}; ds.sType=VK_STRUCTURE_TYPE_PIPELINE_DYNAMIC_STATE_CREATE_INFO; ds.dynamicStateCount=2; ds.pDynamicStates=dyn;
    VkPipelineViewportStateCreateInfo vp{}; vp.sType=VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO; vp.viewportCount=1; vp.scissorCount=1;
    VkPipelineRasterizationStateCreateInfo rast{}; rast.sType=VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO; rast.polygonMode=VK_POLYGON_MODE_FILL; rast.lineWidth=1.f; rast.cullMode=VK_CULL_MODE_NONE; rast.frontFace=VK_FRONT_FACE_COUNTER_CLOCKWISE;
    VkPipelineMultisampleStateCreateInfo ms{}; ms.sType=VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO; ms.rasterizationSamples=VK_SAMPLE_COUNT_1_BIT;
    VkPipelineColorBlendAttachmentState ba{}; ba.colorWriteMask=0xF; ba.blendEnable=blend?VK_TRUE:VK_FALSE;
    if (blend){ba.srcColorBlendFactor=VK_BLEND_FACTOR_SRC_ALPHA;ba.dstColorBlendFactor=VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA;ba.colorBlendOp=VK_BLEND_OP_ADD;ba.srcAlphaBlendFactor=VK_BLEND_FACTOR_ONE;ba.dstAlphaBlendFactor=VK_BLEND_FACTOR_ZERO;ba.alphaBlendOp=VK_BLEND_OP_ADD;}
    VkPipelineColorBlendStateCreateInfo cb{}; cb.sType=VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO; cb.attachmentCount=1; cb.pAttachments=&ba;
    VkGraphicsPipelineCreateInfo pi{}; pi.sType=VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO;
    pi.stageCount=2; pi.pStages=stages; pi.pVertexInputState=&vi; pi.pInputAssemblyState=&ia;
    pi.pViewportState=&vp; pi.pRasterizationState=&rast; pi.pMultisampleState=&ms;
    pi.pColorBlendState=&cb; pi.pDynamicState=&ds; pi.layout=pipeLayout; pi.renderPass=renderPass; pi.subpass=0;
    if (vk_.CreateGraphicsPipelines(device,VK_NULL_HANDLE,1,&pi,nullptr,&out)!=VK_SUCCESS) throw std::runtime_error("pipeline");
    vk_.DestroyShaderModule(device,frag,nullptr); vk_.DestroyShaderModule(device,vert,nullptr);
}

void VulkanRendererContext::createCursorPipeline() {  }

void VulkanRendererContext::createSgsrPipeline() {
    if (sgsrPipeline != VK_NULL_HANDLE) return;
    auto vert=makeShader(window_vert_code,sizeof(window_vert_code));
    auto frag=makeShader(window_sgsr_frag_code,sizeof(window_sgsr_frag_code));
    VkPipelineShaderStageCreateInfo stages[2]{};
    stages[0].sType=VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO; stages[0].stage=VK_SHADER_STAGE_VERTEX_BIT; stages[0].module=vert; stages[0].pName="main";
    stages[1].sType=VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO; stages[1].stage=VK_SHADER_STAGE_FRAGMENT_BIT; stages[1].module=frag; stages[1].pName="main";
    VkPipelineVertexInputStateCreateInfo vi{}; vi.sType=VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO;
    VkPipelineInputAssemblyStateCreateInfo ia{}; ia.sType=VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO; ia.topology=VK_PRIMITIVE_TOPOLOGY_TRIANGLE_STRIP;
    VkDynamicState dyn[]={VK_DYNAMIC_STATE_VIEWPORT,VK_DYNAMIC_STATE_SCISSOR};
    VkPipelineDynamicStateCreateInfo ds{}; ds.sType=VK_STRUCTURE_TYPE_PIPELINE_DYNAMIC_STATE_CREATE_INFO; ds.dynamicStateCount=2; ds.pDynamicStates=dyn;
    VkPipelineViewportStateCreateInfo vp{}; vp.sType=VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO; vp.viewportCount=1; vp.scissorCount=1;
    VkPipelineRasterizationStateCreateInfo rast{}; rast.sType=VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO; rast.polygonMode=VK_POLYGON_MODE_FILL; rast.lineWidth=1.f; rast.cullMode=VK_CULL_MODE_NONE; rast.frontFace=VK_FRONT_FACE_COUNTER_CLOCKWISE;
    VkPipelineMultisampleStateCreateInfo ms{}; ms.sType=VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO; ms.rasterizationSamples=VK_SAMPLE_COUNT_1_BIT;
    VkPipelineColorBlendAttachmentState ba{}; ba.colorWriteMask=0xF; ba.blendEnable=VK_FALSE;
    VkPipelineColorBlendStateCreateInfo cb{}; cb.sType=VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO; cb.attachmentCount=1; cb.pAttachments=&ba;
    VkGraphicsPipelineCreateInfo pi{}; pi.sType=VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO;
    pi.stageCount=2; pi.pStages=stages; pi.pVertexInputState=&vi; pi.pInputAssemblyState=&ia;
    pi.pViewportState=&vp; pi.pRasterizationState=&rast; pi.pMultisampleState=&ms;
    pi.pColorBlendState=&cb; pi.pDynamicState=&ds; pi.layout=pipeLayout; pi.renderPass=renderPass; pi.subpass=0;
    if (vk_.CreateGraphicsPipelines(device,VK_NULL_HANDLE,1,&pi,nullptr,&sgsrPipeline)!=VK_SUCCESS) throw std::runtime_error("sgsr_pipeline");
    vk_.DestroyShaderModule(device,frag,nullptr); vk_.DestroyShaderModule(device,vert,nullptr);
    RLOG("createSgsrPipeline: done");
}

void VulkanRendererContext::createFsr1Pipeline() {
    if (fsr1Pipeline != VK_NULL_HANDLE) return;
    auto vert=makeShader(window_vert_code,sizeof(window_vert_code));
    auto frag=makeShader(window_fsr1_frag_code,sizeof(window_fsr1_frag_code));
    VkPipelineShaderStageCreateInfo stages[2]{};
    stages[0].sType=VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO; stages[0].stage=VK_SHADER_STAGE_VERTEX_BIT; stages[0].module=vert; stages[0].pName="main";
    stages[1].sType=VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO; stages[1].stage=VK_SHADER_STAGE_FRAGMENT_BIT; stages[1].module=frag; stages[1].pName="main";
    VkPipelineVertexInputStateCreateInfo vi{}; vi.sType=VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO;
    VkPipelineInputAssemblyStateCreateInfo ia{}; ia.sType=VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO; ia.topology=VK_PRIMITIVE_TOPOLOGY_TRIANGLE_STRIP;
    VkDynamicState dyn[]={VK_DYNAMIC_STATE_VIEWPORT,VK_DYNAMIC_STATE_SCISSOR};
    VkPipelineDynamicStateCreateInfo ds{}; ds.sType=VK_STRUCTURE_TYPE_PIPELINE_DYNAMIC_STATE_CREATE_INFO; ds.dynamicStateCount=2; ds.pDynamicStates=dyn;
    VkPipelineViewportStateCreateInfo vp{}; vp.sType=VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO; vp.viewportCount=1; vp.scissorCount=1;
    VkPipelineRasterizationStateCreateInfo rast{}; rast.sType=VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO; rast.polygonMode=VK_POLYGON_MODE_FILL; rast.lineWidth=1.f; rast.cullMode=VK_CULL_MODE_NONE; rast.frontFace=VK_FRONT_FACE_COUNTER_CLOCKWISE;
    VkPipelineMultisampleStateCreateInfo ms{}; ms.sType=VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO; ms.rasterizationSamples=VK_SAMPLE_COUNT_1_BIT;
    VkPipelineColorBlendAttachmentState ba{}; ba.colorWriteMask=0xF; ba.blendEnable=VK_FALSE;
    VkPipelineColorBlendStateCreateInfo cb{}; cb.sType=VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO; cb.attachmentCount=1; cb.pAttachments=&ba;
    VkGraphicsPipelineCreateInfo pi{}; pi.sType=VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO;
    pi.stageCount=2; pi.pStages=stages; pi.pVertexInputState=&vi; pi.pInputAssemblyState=&ia;
    pi.pViewportState=&vp; pi.pRasterizationState=&rast; pi.pMultisampleState=&ms;
    pi.pColorBlendState=&cb; pi.pDynamicState=&ds; pi.layout=pipeLayout; pi.renderPass=renderPass; pi.subpass=0;
    if (vk_.CreateGraphicsPipelines(device,VK_NULL_HANDLE,1,&pi,nullptr,&fsr1Pipeline)!=VK_SUCCESS) throw std::runtime_error("fsr1_pipeline");
    vk_.DestroyShaderModule(device,frag,nullptr); vk_.DestroyShaderModule(device,vert,nullptr);
    RLOG("createFsr1Pipeline: done");
}

void VulkanRendererContext::createStretchPipeline() {
    if (stretchPipeline != VK_NULL_HANDLE) return;
    auto vert=makeShader(window_vert_code,sizeof(window_vert_code));
    auto frag=makeShader(window_stretch_frag_code,sizeof(window_stretch_frag_code));
    VkPipelineShaderStageCreateInfo stages[2]{};
    stages[0].sType=VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO; stages[0].stage=VK_SHADER_STAGE_VERTEX_BIT; stages[0].module=vert; stages[0].pName="main";
    stages[1].sType=VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO; stages[1].stage=VK_SHADER_STAGE_FRAGMENT_BIT; stages[1].module=frag; stages[1].pName="main";
    VkPipelineVertexInputStateCreateInfo vi{}; vi.sType=VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO;
    VkPipelineInputAssemblyStateCreateInfo ia{}; ia.sType=VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO; ia.topology=VK_PRIMITIVE_TOPOLOGY_TRIANGLE_STRIP;
    VkDynamicState dyn[]={VK_DYNAMIC_STATE_VIEWPORT,VK_DYNAMIC_STATE_SCISSOR};
    VkPipelineDynamicStateCreateInfo ds{}; ds.sType=VK_STRUCTURE_TYPE_PIPELINE_DYNAMIC_STATE_CREATE_INFO; ds.dynamicStateCount=2; ds.pDynamicStates=dyn;
    VkPipelineViewportStateCreateInfo vp{}; vp.sType=VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO; vp.viewportCount=1; vp.scissorCount=1;
    VkPipelineRasterizationStateCreateInfo rast{}; rast.sType=VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO; rast.polygonMode=VK_POLYGON_MODE_FILL; rast.lineWidth=1.f; rast.cullMode=VK_CULL_MODE_NONE; rast.frontFace=VK_FRONT_FACE_COUNTER_CLOCKWISE;
    VkPipelineMultisampleStateCreateInfo ms{}; ms.sType=VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO; ms.rasterizationSamples=VK_SAMPLE_COUNT_1_BIT;
    VkPipelineColorBlendAttachmentState ba{}; ba.colorWriteMask=0xF; ba.blendEnable=VK_FALSE;
    VkPipelineColorBlendStateCreateInfo cb{}; cb.sType=VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO; cb.attachmentCount=1; cb.pAttachments=&ba;
    VkGraphicsPipelineCreateInfo pi{}; pi.sType=VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO;
    pi.stageCount=2; pi.pStages=stages; pi.pVertexInputState=&vi; pi.pInputAssemblyState=&ia;
    pi.pViewportState=&vp; pi.pRasterizationState=&rast; pi.pMultisampleState=&ms;
    pi.pColorBlendState=&cb; pi.pDynamicState=&ds; pi.layout=pipeLayout; pi.renderPass=renderPass; pi.subpass=0;
    if (vk_.CreateGraphicsPipelines(device,VK_NULL_HANDLE,1,&pi,nullptr,&stretchPipeline)!=VK_SUCCESS) throw std::runtime_error("stretch_pipeline");
    vk_.DestroyShaderModule(device,frag,nullptr); vk_.DestroyShaderModule(device,vert,nullptr);
    RLOG("createStretchPipeline: done");
}

void VulkanRendererContext::createPostFXPipeline() {
    if (postfxPipeline != VK_NULL_HANDLE) return;
    auto vert = makeShader(window_vert_code,        sizeof(window_vert_code));
    auto frag = makeShader(window_postfx_frag_code, sizeof(window_postfx_frag_code));
    VkPipelineShaderStageCreateInfo stages[2]{};
    stages[0].sType=VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO; stages[0].stage=VK_SHADER_STAGE_VERTEX_BIT;   stages[0].module=vert; stages[0].pName="main";
    stages[1].sType=VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO; stages[1].stage=VK_SHADER_STAGE_FRAGMENT_BIT; stages[1].module=frag; stages[1].pName="main";
    VkPipelineVertexInputStateCreateInfo   vi{}; vi.sType=VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO;
    VkPipelineInputAssemblyStateCreateInfo ia{}; ia.sType=VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO; ia.topology=VK_PRIMITIVE_TOPOLOGY_TRIANGLE_STRIP;
    VkDynamicState dyn[]={VK_DYNAMIC_STATE_VIEWPORT,VK_DYNAMIC_STATE_SCISSOR};
    VkPipelineDynamicStateCreateInfo ds{}; ds.sType=VK_STRUCTURE_TYPE_PIPELINE_DYNAMIC_STATE_CREATE_INFO; ds.dynamicStateCount=2; ds.pDynamicStates=dyn;
    VkPipelineViewportStateCreateInfo vp{}; vp.sType=VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO; vp.viewportCount=1; vp.scissorCount=1;
    VkPipelineRasterizationStateCreateInfo rast{}; rast.sType=VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO;
    rast.polygonMode=VK_POLYGON_MODE_FILL; rast.lineWidth=1.f; rast.cullMode=VK_CULL_MODE_NONE; rast.frontFace=VK_FRONT_FACE_COUNTER_CLOCKWISE;
    VkPipelineMultisampleStateCreateInfo ms{}; ms.sType=VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO; ms.rasterizationSamples=VK_SAMPLE_COUNT_1_BIT;
    VkPipelineColorBlendAttachmentState ba{}; ba.colorWriteMask=0xF; ba.blendEnable=VK_FALSE;
    VkPipelineColorBlendStateCreateInfo cb{}; cb.sType=VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO; cb.attachmentCount=1; cb.pAttachments=&ba;
    VkGraphicsPipelineCreateInfo pi{}; pi.sType=VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO;
    pi.stageCount=2; pi.pStages=stages; pi.pVertexInputState=&vi; pi.pInputAssemblyState=&ia;
    pi.pViewportState=&vp; pi.pRasterizationState=&rast; pi.pMultisampleState=&ms;
    pi.pColorBlendState=&cb; pi.pDynamicState=&ds; pi.layout=pipeLayout; pi.renderPass=renderPass; pi.subpass=0;
    if (vk_.CreateGraphicsPipelines(device,VK_NULL_HANDLE,1,&pi,nullptr,&postfxPipeline)!=VK_SUCCESS) throw std::runtime_error("postfx_pipeline");
    vk_.DestroyShaderModule(device,frag,nullptr); vk_.DestroyShaderModule(device,vert,nullptr);
    RLOG("createPostFXPipeline: done");
}

void VulkanRendererContext::setPostFXMode(int mode) {
    RLOG("setPostFXMode: %d -> %d", postFXMode, mode);
    if (postFXMode == mode) return;
    postFXMode = mode;
    if (mode > 0) {
        if (filterMode != 2 && filterMode != 3 && postfxPipeline == VK_NULL_HANDLE)
            createPostFXPipeline();
    } else {
        if (filterMode != 5 && postfxPipeline != VK_NULL_HANDLE) {
            vk_.DeviceWaitIdle(device);
            vk_.DestroyPipeline(device, postfxPipeline, nullptr);
            postfxPipeline = VK_NULL_HANDLE;
            RLOG("setPostFXMode: postfxPipeline destruído");
        }
    }
    needsRender.store(true); dirtyCV.notify_one();
}

void VulkanRendererContext::setSharpness(float s) {
    sharpness = std::clamp(s, 0.0f, 1.0f);
    needsRender.store(true); dirtyCV.notify_one();
}

void VulkanRendererContext::createFramebuffers() {
    swapchainFBs.resize(swapchainViews.size());
    for (size_t i=0;i<swapchainViews.size();i++) {
        VkImageView att[]={swapchainViews[i]};
        VkFramebufferCreateInfo fi{}; fi.sType=VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO;
        fi.renderPass=renderPass; fi.attachmentCount=1; fi.pAttachments=att;
        fi.width=swapchainExt.width; fi.height=swapchainExt.height; fi.layers=1;
        if (vk_.CreateFramebuffer(device,&fi,nullptr,&swapchainFBs[i])!=VK_SUCCESS) throw std::runtime_error("fb");
    }
}

void VulkanRendererContext::createCmdPool() {
    VkCommandPoolCreateInfo ci{}; ci.sType=VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO;
    ci.flags=VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT; ci.queueFamilyIndex=graphicsQueueFamilyIndex;
    if (vk_.CreateCommandPool(device,&ci,nullptr,&cmdPool)!=VK_SUCCESS) throw std::runtime_error("cmdpool");
}

void VulkanRendererContext::createSampler() {
    VkFilter filter = (filterMode == 1) ? VK_FILTER_NEAREST : VK_FILTER_LINEAR;
    RLOG("createSampler: filter=%s (filterMode=%d)",
        filterMode==1?"NEAREST":"LINEAR", filterMode);
    VkSamplerCreateInfo ci{}; ci.sType=VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO;
    ci.magFilter=filter; ci.minFilter=filter;
    ci.addressModeU=ci.addressModeV=ci.addressModeW=VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE;
    ci.mipmapMode=VK_SAMPLER_MIPMAP_MODE_NEAREST;
    ci.minLod=0.f; ci.maxLod=0.f;
    if (vk_.CreateSampler(device,&ci,nullptr,&sampler)!=VK_SUCCESS) throw std::runtime_error("sampler");
}

void VulkanRendererContext::createWinTexPool() {
    VkDescriptorPoolSize ps{VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, 129};
    VkDescriptorPoolCreateInfo ci{}; ci.sType=VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO;
    ci.flags=VK_DESCRIPTOR_POOL_CREATE_FREE_DESCRIPTOR_SET_BIT;
    ci.poolSizeCount=1; ci.pPoolSizes=&ps; ci.maxSets=129;
    if (vk_.CreateDescriptorPool(device,&ci,nullptr,&winTexPool)!=VK_SUCCESS) throw std::runtime_error("wintexpool");
}

void VulkanRendererContext::createCursorDS() {
    VkDescriptorSetAllocateInfo ai{}; ai.sType=VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO;
    ai.descriptorPool=winTexPool; ai.descriptorSetCount=1; ai.pSetLayouts=&dsLayout;
    vk_.AllocateDescriptorSets(device,&ai,&cursorDS);
}

void VulkanRendererContext::createCmdBufs() {
    cmdBufs.resize(MAX_FRAMES_IN_FLIGHT);
    VkCommandBufferAllocateInfo ai{}; ai.sType=VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO;
    ai.commandPool=cmdPool; ai.level=VK_COMMAND_BUFFER_LEVEL_PRIMARY; ai.commandBufferCount=MAX_FRAMES_IN_FLIGHT;
    if (vk_.AllocateCommandBuffers(device,&ai,cmdBufs.data())!=VK_SUCCESS) throw std::runtime_error("cmdbuf");
}

void VulkanRendererContext::createSyncObjects() {
    imgAvailSems.resize(MAX_FRAMES_IN_FLIGHT); inFlightFences.resize(MAX_FRAMES_IN_FLIGHT);
    VkSemaphoreCreateInfo si{}; si.sType=VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO;
    VkFenceCreateInfo fi{}; fi.sType=VK_STRUCTURE_TYPE_FENCE_CREATE_INFO; fi.flags=VK_FENCE_CREATE_SIGNALED_BIT;
    for (uint32_t i=0;i<MAX_FRAMES_IN_FLIGHT;i++) {
        if (vk_.CreateSemaphore(device,&si,nullptr,&imgAvailSems[i])!=VK_SUCCESS||
            vk_.CreateFence(device,&fi,nullptr,&inFlightFences[i])!=VK_SUCCESS) throw std::runtime_error("sync");
    }
}

void VulkanRendererContext::cleanupSwapchain() {
    destroyHostFrameGenerationResources();
    for (auto fb:swapchainFBs) vk_.DestroyFramebuffer(device,fb,nullptr); swapchainFBs.clear();
    for (auto iv:swapchainViews) vk_.DestroyImageView(device,iv,nullptr); swapchainViews.clear();
    for (auto sem:renderDoneSems) if (sem!=VK_NULL_HANDLE) vk_.DestroySemaphore(device,sem,nullptr);
    renderDoneSems.clear();
    if (!cmdBufs.empty()){vk_.FreeCommandBuffers(device,cmdPool,(uint32_t)cmdBufs.size(),cmdBufs.data());cmdBufs.clear();}
    if (swapchain!=VK_NULL_HANDLE) {
        vk_.DestroySwapchainKHR(device,swapchain,nullptr);
        swapchain=VK_NULL_HANDLE;
    }
    swapchainImages.clear();
    imgInFlight.clear();
}

uint32_t VulkanRendererContext::findMemType(uint32_t filter, VkMemoryPropertyFlags props) {
    for (uint32_t i=0;i<memProperties.memoryTypeCount;i++)
        if ((filter&(1u<<i))&&(memProperties.memoryTypes[i].propertyFlags&props)==props) return i;
    throw std::runtime_error("memtype");
}

void VulkanRendererContext::createBuffer(VkDeviceSize sz, VkBufferUsageFlags usage,
    VkMemoryPropertyFlags props, VkBuffer& buf, VkDeviceMemory& mem)
{
    VkBufferCreateInfo bi{}; bi.sType=VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO; bi.size=sz; bi.usage=usage; bi.sharingMode=VK_SHARING_MODE_EXCLUSIVE;
    if (vk_.CreateBuffer(device,&bi,nullptr,&buf)!=VK_SUCCESS) throw std::runtime_error("buffer");
    VkMemoryRequirements req; vk_.GetBufferMemoryRequirements(device,buf,&req);
    VkMemoryAllocateInfo ai{}; ai.sType=VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO; ai.allocationSize=req.size; ai.memoryTypeIndex=findMemType(req.memoryTypeBits,props);
    if (vk_.AllocateMemory(device,&ai,nullptr,&mem)!=VK_SUCCESS) throw std::runtime_error("bufmem");
    vk_.BindBufferMemory(device,buf,mem,0);
}

void VulkanRendererContext::transition(VkCommandBuffer cb, VkImage img,
    VkImageLayout ol, VkImageLayout nl, VkAccessFlags sa, VkAccessFlags da,
    VkPipelineStageFlags ss, VkPipelineStageFlags dss)
{
    VkImageMemoryBarrier b{}; b.sType=VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER;
    b.oldLayout=ol; b.newLayout=nl; b.srcQueueFamilyIndex=VK_QUEUE_FAMILY_IGNORED; b.dstQueueFamilyIndex=VK_QUEUE_FAMILY_IGNORED;
    b.image=img; b.subresourceRange={VK_IMAGE_ASPECT_COLOR_BIT,0,1,0,1}; b.srcAccessMask=sa; b.dstAccessMask=da;
    vk_.CmdPipelineBarrier(cb,ss,dss,0,0,nullptr,0,nullptr,1,&b);
}

bool VulkanRendererContext::createWinTexResources(WinTex& wt, int w, int h) {
    VkImageCreateInfo ii{}; ii.sType=VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO; ii.imageType=VK_IMAGE_TYPE_2D;
    ii.extent={(uint32_t)w,(uint32_t)h,1}; ii.mipLevels=1; ii.arrayLayers=1; ii.format=VK_FORMAT_B8G8R8A8_UNORM;
    ii.tiling=VK_IMAGE_TILING_OPTIMAL; ii.initialLayout=VK_IMAGE_LAYOUT_UNDEFINED;
    ii.usage=VK_IMAGE_USAGE_TRANSFER_DST_BIT|VK_IMAGE_USAGE_SAMPLED_BIT; ii.samples=VK_SAMPLE_COUNT_1_BIT; ii.sharingMode=VK_SHARING_MODE_EXCLUSIVE;
    if (vk_.CreateImage(device,&ii,nullptr,&wt.img)!=VK_SUCCESS) return false;
    VkMemoryRequirements req; vk_.GetImageMemoryRequirements(device,wt.img,&req);
    VkMemoryAllocateInfo ai{}; ai.sType=VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO; ai.allocationSize=req.size; ai.memoryTypeIndex=findMemType(req.memoryTypeBits,VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
    if (vk_.AllocateMemory(device,&ai,nullptr,&wt.mem)!=VK_SUCCESS){vk_.DestroyImage(device,wt.img,nullptr);wt.img=VK_NULL_HANDLE;return false;}
    vk_.BindImageMemory(device,wt.img,wt.mem,0);
    VkImageViewCreateInfo vi{}; vi.sType=VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO; vi.image=wt.img; vi.viewType=VK_IMAGE_VIEW_TYPE_2D; vi.format=VK_FORMAT_B8G8R8A8_UNORM; vi.subresourceRange={VK_IMAGE_ASPECT_COLOR_BIT,0,1,0,1};
    vi.components={swapRB?VK_COMPONENT_SWIZZLE_B:VK_COMPONENT_SWIZZLE_IDENTITY,VK_COMPONENT_SWIZZLE_IDENTITY,swapRB?VK_COMPONENT_SWIZZLE_R:VK_COMPONENT_SWIZZLE_IDENTITY,VK_COMPONENT_SWIZZLE_IDENTITY};
    if (vk_.CreateImageView(device,&vi,nullptr,&wt.view)!=VK_SUCCESS){destroyWinTex(wt);return false;}
    VkDescriptorSetAllocateInfo dsai{}; dsai.sType=VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO; dsai.descriptorPool=winTexPool; dsai.descriptorSetCount=1; dsai.pSetLayouts=&dsLayout;
    if (vk_.AllocateDescriptorSets(device,&dsai,&wt.ds)!=VK_SUCCESS){destroyWinTex(wt);return false;}
    VkDescriptorImageInfo dii{}; dii.imageLayout=VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL; dii.imageView=wt.view; dii.sampler=sampler;
    VkWriteDescriptorSet wr{}; wr.sType=VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET; wr.dstSet=wt.ds; wr.dstBinding=0; wr.descriptorType=VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER; wr.descriptorCount=1; wr.pImageInfo=&dii;
    vk_.UpdateDescriptorSets(device,1,&wr,0,nullptr);
    VkDeviceSize stgSz=(VkDeviceSize)w*h*4;
    createBuffer(stgSz,VK_BUFFER_USAGE_TRANSFER_SRC_BIT,
        VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT|VK_MEMORY_PROPERTY_HOST_COHERENT_BIT,wt.stg,wt.stgMem);
    vk_.MapMemory(device,wt.stgMem,0,stgSz,0,&wt.mapped);
    wt.cap=stgSz; wt.w=w; wt.h=h; wt.needsTransition=true;
    return true;
}

bool VulkanRendererContext::importAHBToWinTex(WinTex& wt, AHardwareBuffer* ahb) {
    AHardwareBuffer_Desc desc{};
    if (!ahb) return false;
    AHardwareBuffer_describe(ahb,&desc);
    if (!valid_ahb_geometry(desc.width,desc.height,desc.stride,desc.layers,desc.format)
        || desc.width > maxImageDimension2D || desc.height > maxImageDimension2D) {
        RLOG_E("importAHBToWinTex: invalid geometry %ux%u stride=%u layers=%u format=%u",
            desc.width,desc.height,desc.stride,desc.layers,desc.format);
        return false;
    }
    if (!vk_.GetAndroidHardwareBufferPropertiesANDROID)
        return false;

    VkAndroidHardwareBufferFormatPropertiesANDROID fmtP{};
    fmtP.sType=VK_STRUCTURE_TYPE_ANDROID_HARDWARE_BUFFER_FORMAT_PROPERTIES_ANDROID;
    VkAndroidHardwareBufferPropertiesANDROID props{};
    props.sType=VK_STRUCTURE_TYPE_ANDROID_HARDWARE_BUFFER_PROPERTIES_ANDROID;
    props.pNext=&fmtP;
    if (vk_.GetAndroidHardwareBufferPropertiesANDROID(device,ahb,&props)!=VK_SUCCESS)
        return false;

    VkFormat imageFormat = fmtP.format;
    if (imageFormat == VK_FORMAT_UNDEFINED) {
        if (desc.format == AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM)
            imageFormat = VK_FORMAT_R8G8B8A8_UNORM;
        else if (desc.format == 5u)
            imageFormat = VK_FORMAT_B8G8R8A8_UNORM;
        else {
            RLOG_E("importAHBToWinTex: unsupported external-only AHB format=%u externalFormat=%" PRIu64,
                desc.format, fmtP.externalFormat);
            return false;
        }
        RLOG("importAHBToWinTex: using compatible VkFormat fallback=%d for AHB format=%u",
            (int)imageFormat, desc.format);
    }

    VkExternalMemoryImageCreateInfo emi{};
    emi.sType=VK_STRUCTURE_TYPE_EXTERNAL_MEMORY_IMAGE_CREATE_INFO;
    emi.handleTypes=VK_EXTERNAL_MEMORY_HANDLE_TYPE_ANDROID_HARDWARE_BUFFER_BIT_ANDROID;

    VkImageCreateInfo ii{};
    ii.sType=VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO;
    ii.pNext=&emi; ii.imageType=VK_IMAGE_TYPE_2D;
    ii.format=imageFormat;
    ii.extent={desc.width,desc.height,1};
    ii.mipLevels=1; ii.arrayLayers=1; ii.samples=VK_SAMPLE_COUNT_1_BIT;
    ii.tiling=VK_IMAGE_TILING_OPTIMAL; ii.usage=VK_IMAGE_USAGE_SAMPLED_BIT;
    ii.sharingMode=VK_SHARING_MODE_EXCLUSIVE; ii.initialLayout=VK_IMAGE_LAYOUT_UNDEFINED;
    if (vk_.CreateImage(device,&ii,nullptr,&wt.img)!=VK_SUCCESS)
        return false;

    VkImportAndroidHardwareBufferInfoANDROID imp{};
    imp.sType=VK_STRUCTURE_TYPE_IMPORT_ANDROID_HARDWARE_BUFFER_INFO_ANDROID;
    imp.buffer=ahb;

    VkMemoryDedicatedAllocateInfo ded{};
    ded.sType=VK_STRUCTURE_TYPE_MEMORY_DEDICATED_ALLOCATE_INFO;
    ded.pNext=&imp; ded.image=wt.img;

    VkMemoryAllocateInfo mai{};
    mai.sType=VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO;
    mai.pNext=&ded; mai.allocationSize=props.allocationSize;
    mai.memoryTypeIndex=findMemType(props.memoryTypeBits,0);
    if (vk_.AllocateMemory(device,&mai,nullptr,&wt.mem)!=VK_SUCCESS){
        vk_.DestroyImage(device,wt.img,nullptr);
        wt.img=VK_NULL_HANDLE;
        return false;
    }
    if (vk_.BindImageMemory(device,wt.img,wt.mem,0)!=VK_SUCCESS) {
        destroyWinTex(wt);
        return false;
    }

    VkImageViewCreateInfo vi{};
    vi.sType=VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO;
    vi.image=wt.img; vi.viewType=VK_IMAGE_VIEW_TYPE_2D;
    vi.format=imageFormat;
    vi.components={VK_COMPONENT_SWIZZLE_IDENTITY,VK_COMPONENT_SWIZZLE_IDENTITY,
                   VK_COMPONENT_SWIZZLE_IDENTITY,VK_COMPONENT_SWIZZLE_IDENTITY};
    vi.subresourceRange={VK_IMAGE_ASPECT_COLOR_BIT,0,1,0,1};
    if (vk_.CreateImageView(device,&vi,nullptr,&wt.view)!=VK_SUCCESS){
        destroyWinTex(wt);
        return false;
    }

    VkDescriptorSetAllocateInfo dsai{};
    dsai.sType=VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO;
    dsai.descriptorPool=winTexPool; dsai.descriptorSetCount=1; dsai.pSetLayouts=&dsLayout;
    VkResult dsRes=vk_.AllocateDescriptorSets(device,&dsai,&wt.ds);
    if (dsRes==VK_ERROR_OUT_OF_POOL_MEMORY){
        RLOG_E("importAHBToWinTex: descriptor pool exhausted for AHB texture");
        destroyWinTex(wt);
        return false;
    }
    if (dsRes!=VK_SUCCESS){ destroyWinTex(wt); return false; }

    VkDescriptorImageInfo dii{};
    dii.imageLayout=VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL;
    dii.imageView=wt.view; dii.sampler=sampler;

    VkWriteDescriptorSet wr{};
    wr.sType=VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET;
    wr.dstSet=wt.ds; wr.dstBinding=0;
    wr.descriptorType=VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER;
    wr.descriptorCount=1; wr.pImageInfo=&dii;
    vk_.UpdateDescriptorSets(device,1,&wr,0,nullptr);

    wt.needsTransition=true;
    wt.isAHB=true;
    wt.w=(int)desc.width;
    wt.h=(int)desc.height;
    return true;
}

VulkanRendererContext::DmaImport VulkanRendererContext::importDmaBufToWinTex(WinTex& wt, int fd, int w, int h, int stride, int offset) {
    dmaDiagnostics.stage = "capabilities";
    dmaDiagnostics.result = VK_ERROR_EXTENSION_NOT_PRESENT;
    if (!hasDmaBufImport || !vk_.GetMemoryFdPropertiesKHR) return DmaImport::Failed;

    VkExternalMemoryImageCreateInfo emi{};
    emi.sType=VK_STRUCTURE_TYPE_EXTERNAL_MEMORY_IMAGE_CREATE_INFO;
    emi.handleTypes=VK_EXTERNAL_MEMORY_HANDLE_TYPE_DMA_BUF_BIT_EXT;

    VkImageCreateInfo ii{};
    ii.sType=VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO;
    ii.pNext=&emi; ii.imageType=VK_IMAGE_TYPE_2D;
    ii.format=VK_FORMAT_B8G8R8A8_UNORM;
    ii.extent={(uint32_t)w,(uint32_t)h,1};
    ii.mipLevels=1; ii.arrayLayers=1; ii.samples=VK_SAMPLE_COUNT_1_BIT;
    ii.tiling=VK_IMAGE_TILING_LINEAR; ii.usage=VK_IMAGE_USAGE_SAMPLED_BIT;
    ii.sharingMode=VK_SHARING_MODE_EXCLUSIVE; ii.initialLayout=VK_IMAGE_LAYOUT_UNDEFINED;
    dmaDiagnostics.stage = "create_image";
    VkResult cr = dmaDiagnostics.result = vk_.CreateImage(device,&ii,nullptr,&wt.img);
    if (cr!=VK_SUCCESS) { RLOG_E("importDmaBufToWinTex: vkCreateImage -> %d (%dx%d)", cr, w, h); wt.img=VK_NULL_HANDLE; return DmaImport::Failed; }

    VkImageSubresource sub{VK_IMAGE_ASPECT_COLOR_BIT,0,0};
    VkSubresourceLayout layout{};
    vk_.GetImageSubresourceLayout(device,wt.img,&sub,&layout);
    dmaDiagnostics.rowPitch = layout.rowPitch;
    if ((int)layout.rowPitch != stride || offset != 0) {
        RLOG_E("importDmaBufToWinTex: the driver lays the image out with row pitch %llu, the client with %d (offset %d): copying instead",
            (unsigned long long)layout.rowPitch, stride, offset);
        vk_.DestroyImage(device,wt.img,nullptr); wt.img=VK_NULL_HANDLE;
        return DmaImport::PitchMismatch;
    }

    VkMemoryRequirements req{};
    vk_.GetImageMemoryRequirements(device,wt.img,&req);
    dmaDiagnostics.imageBytes = req.size;
    dmaDiagnostics.imageTypes = req.memoryTypeBits;
    VkMemoryFdPropertiesKHR fdp{}; fdp.sType=VK_STRUCTURE_TYPE_MEMORY_FD_PROPERTIES_KHR;
    dmaDiagnostics.stage = "image_fd_properties";
    VkResult pr = dmaDiagnostics.result = vk_.GetMemoryFdPropertiesKHR(device,VK_EXTERNAL_MEMORY_HANDLE_TYPE_DMA_BUF_BIT_EXT,fd,&fdp);
    dmaDiagnostics.fdTypes = fdp.memoryTypeBits;
    if (pr!=VK_SUCCESS) {
        RLOG_E("importDmaBufToWinTex: vkGetMemoryFdPropertiesKHR -> %d", pr);
        vk_.DestroyImage(device,wt.img,nullptr); wt.img=VK_NULL_HANDLE;
        return DmaImport::Failed;
    }
    uint32_t typeBits = req.memoryTypeBits & fdp.memoryTypeBits;
    if (!typeBits) {
        dmaDiagnostics.stage = "image_memory_types";
        dmaDiagnostics.result = VK_ERROR_FEATURE_NOT_PRESENT;
        RLOG_E("importDmaBufToWinTex: no memory type fits (image 0x%x, dma-buf 0x%x)", req.memoryTypeBits, fdp.memoryTypeBits);
        vk_.DestroyImage(device,wt.img,nullptr); wt.img=VK_NULL_HANDLE;
        return DmaImport::Failed;
    }

    off_t fdSize = lseek(fd, 0, SEEK_END);
    dmaDiagnostics.bufferBytes = fdSize;
    RLOG("importDmaBufToWinTex: image needs %llu bytes, the dma-buf has %lld; memory types: image 0x%x, dma-buf 0x%x",
        (unsigned long long)req.size, (long long)fdSize, req.memoryTypeBits, fdp.memoryTypeBits);

    // Which way does this driver take the buffer? The Adreno one wants a plain import (a dedicated one fails with
    // VK_ERROR_INVALID_EXTERNAL_HANDLE); then the other kind, and each with the buffer's own size.
    VkResult ar = VK_ERROR_UNKNOWN;
    for (int attempt = 0; attempt < 4 && ar != VK_SUCCESS; attempt++) {
        VkImportMemoryFdInfoKHR imp{};
        imp.sType=VK_STRUCTURE_TYPE_IMPORT_MEMORY_FD_INFO_KHR;
        imp.handleType=VK_EXTERNAL_MEMORY_HANDLE_TYPE_DMA_BUF_BIT_EXT;
        imp.fd=dup(fd); // a successful import takes the descriptor

        VkMemoryDedicatedAllocateInfo ded{};
        ded.sType=VK_STRUCTURE_TYPE_MEMORY_DEDICATED_ALLOCATE_INFO;
        ded.image=wt.img;

        VkMemoryAllocateInfo mai{};
        mai.sType=VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO;
        bool dedicated = (attempt == 1 || attempt == 3);
        if (dedicated) { ded.pNext=&imp; mai.pNext=&ded; } else mai.pNext=&imp;
        mai.allocationSize = (attempt >= 2 && fdSize > 0) ? (VkDeviceSize)fdSize : req.size;
        mai.memoryTypeIndex=findMemType(typeBits,0);
        dmaDiagnostics.stage = "allocate_image_memory";
        ar = dmaDiagnostics.result = vk_.AllocateMemory(device,&mai,nullptr,&wt.mem);
        RLOG("importDmaBufToWinTex: attempt %d (%s allocation, size %llu) -> %d", attempt, dedicated ? "dedicated" : "plain",
            (unsigned long long)mai.allocationSize, ar);
        if (ar != VK_SUCCESS) close(imp.fd);
    }
    if (ar!=VK_SUCCESS) {
        vk_.DestroyImage(device,wt.img,nullptr); wt.img=VK_NULL_HANDLE; wt.mem=VK_NULL_HANDLE;
        return DmaImport::Failed;
    }
    dmaDiagnostics.stage = "bind_image_memory";
    dmaDiagnostics.result = vk_.BindImageMemory(device,wt.img,wt.mem,0);
    if (dmaDiagnostics.result != VK_SUCCESS) { destroyWinTex(wt); return DmaImport::Failed; }

    VkImageViewCreateInfo vi{};
    vi.sType=VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO;
    vi.image=wt.img; vi.viewType=VK_IMAGE_VIEW_TYPE_2D;
    vi.format=VK_FORMAT_B8G8R8A8_UNORM;
    vi.components={VK_COMPONENT_SWIZZLE_IDENTITY,VK_COMPONENT_SWIZZLE_IDENTITY,
                   VK_COMPONENT_SWIZZLE_IDENTITY,VK_COMPONENT_SWIZZLE_IDENTITY};
    vi.subresourceRange={VK_IMAGE_ASPECT_COLOR_BIT,0,1,0,1};
    dmaDiagnostics.stage = "create_image_view";
    if ((dmaDiagnostics.result = vk_.CreateImageView(device,&vi,nullptr,&wt.view))!=VK_SUCCESS){ destroyWinTex(wt); return DmaImport::Failed; }

    VkDescriptorSetAllocateInfo dsai{};
    dsai.sType=VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO;
    dsai.descriptorPool=winTexPool; dsai.descriptorSetCount=1; dsai.pSetLayouts=&dsLayout;
    dmaDiagnostics.stage = "allocate_descriptors";
    if ((dmaDiagnostics.result = vk_.AllocateDescriptorSets(device,&dsai,&wt.ds))!=VK_SUCCESS){ destroyWinTex(wt); return DmaImport::Failed; }

    VkDescriptorImageInfo dii{};
    dii.imageLayout=VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL;
    dii.imageView=wt.view; dii.sampler=sampler;
    VkWriteDescriptorSet wr{};
    wr.sType=VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET;
    wr.dstSet=wt.ds; wr.dstBinding=0;
    wr.descriptorType=VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER;
    wr.descriptorCount=1; wr.pImageInfo=&dii;
    vk_.UpdateDescriptorSets(device,1,&wr,0,nullptr);

    wt.needsTransition=true;
    wt.isAHB=true; // from here on it is handled like an imported hardware buffer
    wt.w=w; wt.h=h;
    return DmaImport::Ok;
}

bool VulkanRendererContext::importDmaBufAsBuffer(DmaBufSrc& src, int fd, int h, int stride, int offset) {
    dmaDiagnostics.stage = "buffer_capabilities";
    dmaDiagnostics.result = VK_ERROR_EXTENSION_NOT_PRESENT;
    if (!hasDmaBufImport || !vk_.GetMemoryFdPropertiesKHR) return false;
    VkExternalMemoryBufferCreateInfo ebi{};
    ebi.sType=VK_STRUCTURE_TYPE_EXTERNAL_MEMORY_BUFFER_CREATE_INFO;
    ebi.handleTypes=VK_EXTERNAL_MEMORY_HANDLE_TYPE_DMA_BUF_BIT_EXT;
    VkBufferCreateInfo bi{};
    bi.sType=VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO; bi.pNext=&ebi;
    bi.size=(VkDeviceSize)stride*h + offset; bi.usage=VK_BUFFER_USAGE_TRANSFER_SRC_BIT;
    bi.sharingMode=VK_SHARING_MODE_EXCLUSIVE;
    dmaDiagnostics.stage = "create_buffer";
    if ((dmaDiagnostics.result = vk_.CreateBuffer(device,&bi,nullptr,&src.buf))!=VK_SUCCESS) { src.buf=VK_NULL_HANDLE; return false; }
    VkMemoryRequirements req{};
    vk_.GetBufferMemoryRequirements(device,src.buf,&req);
    VkMemoryFdPropertiesKHR fdp{}; fdp.sType=VK_STRUCTURE_TYPE_MEMORY_FD_PROPERTIES_KHR;
    dmaDiagnostics.stage = "buffer_fd_properties";
    dmaDiagnostics.imageBytes = req.size;
    dmaDiagnostics.imageTypes = req.memoryTypeBits;
    dmaDiagnostics.result = vk_.GetMemoryFdPropertiesKHR(device,VK_EXTERNAL_MEMORY_HANDLE_TYPE_DMA_BUF_BIT_EXT,fd,&fdp);
    dmaDiagnostics.fdTypes = fdp.memoryTypeBits;
    if (dmaDiagnostics.result == VK_SUCCESS && !(req.memoryTypeBits & fdp.memoryTypeBits)) {
        dmaDiagnostics.stage = "buffer_memory_types";
        dmaDiagnostics.result = VK_ERROR_FEATURE_NOT_PRESENT;
    }
    if (dmaDiagnostics.result != VK_SUCCESS) {
        RLOG_E("importDmaBufAsBuffer: no usable memory type (buffer 0x%x, dma-buf 0x%x)", req.memoryTypeBits, fdp.memoryTypeBits);
        vk_.DestroyBuffer(device,src.buf,nullptr); src.buf=VK_NULL_HANDLE;
        return false;
    }
    off_t fdSize = lseek(fd, 0, SEEK_END);
    dmaDiagnostics.bufferBytes = fdSize;
    VkImportMemoryFdInfoKHR imp{};
    imp.sType=VK_STRUCTURE_TYPE_IMPORT_MEMORY_FD_INFO_KHR;
    imp.handleType=VK_EXTERNAL_MEMORY_HANDLE_TYPE_DMA_BUF_BIT_EXT;
    imp.fd=dup(fd);
    VkMemoryAllocateInfo mai{};
    mai.sType=VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO; mai.pNext=&imp;
    mai.allocationSize = (fdSize > 0 && (VkDeviceSize)fdSize < req.size) ? (VkDeviceSize)fdSize : req.size;
    mai.memoryTypeIndex=findMemType(req.memoryTypeBits & fdp.memoryTypeBits,0);
    dmaDiagnostics.stage = "allocate_buffer_memory";
    VkResult ar = dmaDiagnostics.result = vk_.AllocateMemory(device,&mai,nullptr,&src.mem);
    if (ar!=VK_SUCCESS) {
        RLOG_E("importDmaBufAsBuffer: vkAllocateMemory (import) -> %d", ar);
        close(imp.fd);
        vk_.DestroyBuffer(device,src.buf,nullptr); src.buf=VK_NULL_HANDLE; src.mem=VK_NULL_HANDLE;
        return false;
    }
    dmaDiagnostics.stage = "bind_buffer_memory";
    dmaDiagnostics.result = vk_.BindBufferMemory(device,src.buf,src.mem,offset);
    if (dmaDiagnostics.result != VK_SUCCESS) {
        vk_.DestroyBuffer(device,src.buf,nullptr); src.buf=VK_NULL_HANDLE;
        vk_.FreeMemory(device,src.mem,nullptr); src.mem=VK_NULL_HANDLE;
        return false;
    }
    src.rowPx = stride / 4;
    return true;
}

void VulkanRendererContext::destroyWinTex(WinTex& wt) {
    if (wt.isAHB) { wt = {}; return; }
    if (wt.img!=VK_NULL_HANDLE || wt.stg!=VK_NULL_HANDLE) {
        WinTex deferred = wt;
        deferred.isAHB = false;
        deleteQueue.push_back({deferred, pendingFrameSerial ? pendingFrameSerial : submittedSerial, nullptr});
        retirePending.store(true, std::memory_order_release);
    }
    wt={};
}

void VulkanRendererContext::ensureCursorTex(short w, short h) {
    if (cursorImg!=VK_NULL_HANDLE && cursorTexW==w && cursorTexH==h) return;
    cleanupCursorTex();
    VkImageCreateInfo ii{}; ii.sType=VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO; ii.imageType=VK_IMAGE_TYPE_2D;
    ii.extent={(uint32_t)w,(uint32_t)h,1}; ii.mipLevels=1; ii.arrayLayers=1; ii.format=VK_FORMAT_B8G8R8A8_UNORM;
    ii.tiling=VK_IMAGE_TILING_OPTIMAL; ii.initialLayout=VK_IMAGE_LAYOUT_UNDEFINED;
    ii.usage=VK_IMAGE_USAGE_TRANSFER_DST_BIT|VK_IMAGE_USAGE_SAMPLED_BIT; ii.samples=VK_SAMPLE_COUNT_1_BIT; ii.sharingMode=VK_SHARING_MODE_EXCLUSIVE;
    vk_.CreateImage(device,&ii,nullptr,&cursorImg);
    VkMemoryRequirements req; vk_.GetImageMemoryRequirements(device,cursorImg,&req);
    VkMemoryAllocateInfo ai{}; ai.sType=VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO; ai.allocationSize=req.size; ai.memoryTypeIndex=findMemType(req.memoryTypeBits,VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
    vk_.AllocateMemory(device,&ai,nullptr,&cursorMem); vk_.BindImageMemory(device,cursorImg,cursorMem,0);
    VkImageViewCreateInfo vi{}; vi.sType=VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO; vi.image=cursorImg; vi.viewType=VK_IMAGE_VIEW_TYPE_2D; vi.format=VK_FORMAT_B8G8R8A8_UNORM; vi.subresourceRange={VK_IMAGE_ASPECT_COLOR_BIT,0,1,0,1};
    vk_.CreateImageView(device,&vi,nullptr,&cursorView);
    VkDescriptorImageInfo dii{}; dii.imageLayout=VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL; dii.imageView=cursorView; dii.sampler=sampler;
    VkWriteDescriptorSet wr{}; wr.sType=VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET; wr.dstSet=cursorDS; wr.dstBinding=0; wr.descriptorType=VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER; wr.descriptorCount=1; wr.pImageInfo=&dii;
    vk_.UpdateDescriptorSets(device,1,&wr,0,nullptr);
    cursorTexW=w; cursorTexH=h;
    if (validationRequested) RLOG("cursor image: img=%p (%dx%d)", (void*)cursorImg, w, h);
}

void VulkanRendererContext::cleanupCursorTex() {
    if (cursorView!=VK_NULL_HANDLE){vk_.DestroyImageView(device,cursorView,nullptr);cursorView=VK_NULL_HANDLE;}
    if (cursorImg!=VK_NULL_HANDLE){vk_.DestroyImage(device,cursorImg,nullptr);cursorImg=VK_NULL_HANDLE;}
    if (cursorMem!=VK_NULL_HANDLE){vk_.FreeMemory(device,cursorMem,nullptr);cursorMem=VK_NULL_HANDLE;}
    for (uint32_t slot=0; slot<MAX_FRAMES_IN_FLIGHT; ++slot) {
        if (cursorStg[slot]!=VK_NULL_HANDLE) {
            vk_.DestroyBuffer(device,cursorStg[slot],nullptr);
            vk_.FreeMemory(device,cursorStgM[slot],nullptr);
            cursorStg[slot]=VK_NULL_HANDLE; cursorStgM[slot]=VK_NULL_HANDLE;
            cursorStgP[slot]=nullptr; cursorStgC[slot]=0;
        }
    }
    cursorTexW=0; cursorTexH=0;
}

void VulkanRendererContext::ensureCursorStaging(VkDeviceSize sz, uint32_t slot) {
    if (cursorStgC[slot]>=sz) return;
    if (cursorStg[slot]!=VK_NULL_HANDLE) {
        vk_.DestroyBuffer(device,cursorStg[slot],nullptr);
        vk_.FreeMemory(device,cursorStgM[slot],nullptr);
    }
    createBuffer(sz,VK_BUFFER_USAGE_TRANSFER_SRC_BIT,VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT|VK_MEMORY_PROPERTY_HOST_COHERENT_BIT,cursorStg[slot],cursorStgM[slot]);
    vk_.MapMemory(device,cursorStgM[slot],0,sz,0,&cursorStgP[slot]); cursorStgC[slot]=sz;
}

void VulkanRendererContext::recordCmdBuf(VkCommandBuffer cb, uint32_t imgIdx,
    const std::vector<DrawEntry>& draws,
    std::vector<VkImageMemoryBarrier>& ahbTransitions,
    std::vector<VkImageMemoryBarrier>& preUpload,
    std::vector<VkImageMemoryBarrier>& postUpload,
    VkBuffer cursorUpload, bool hasCursorUpload,
    float ox, float oy, float sx, float sy, float cw, float ch,
    short ptrX, short ptrY, short curHotX, short curHotY,
    short curW, short curH, bool curVis,
    VkRect2D scissorRect)
{
    VkCommandBufferBeginInfo bi{}; bi.sType=VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO;
    if (vk_.BeginCommandBuffer(cb,&bi)!=VK_SUCCESS) throw std::runtime_error("begin cb");

    ahbTransitions.clear(); preUpload.clear(); postUpload.clear();

    for (auto& d : draws) {
        if (d.img==VK_NULL_HANDLE) continue;
        if (d.isAHB && d.needsTransition) {
            VkImageMemoryBarrier b{}; b.sType=VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER;
            b.oldLayout=VK_IMAGE_LAYOUT_UNDEFINED; b.newLayout=VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL;
            b.srcQueueFamilyIndex=b.dstQueueFamilyIndex=VK_QUEUE_FAMILY_IGNORED;
            b.image=d.img; b.subresourceRange={VK_IMAGE_ASPECT_COLOR_BIT,0,1,0,1};
            b.srcAccessMask=0; b.dstAccessMask=VK_ACCESS_SHADER_READ_BIT;
            ahbTransitions.push_back(b);
        } else if (!d.isAHB && (d.needsTransition || d.upload!=VK_NULL_HANDLE)) {
            VkImageMemoryBarrier b{}; b.sType=VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER;
            b.oldLayout=VK_IMAGE_LAYOUT_UNDEFINED; b.newLayout=VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL;
            b.srcQueueFamilyIndex=b.dstQueueFamilyIndex=VK_QUEUE_FAMILY_IGNORED;
            b.image=d.img; b.subresourceRange={VK_IMAGE_ASPECT_COLOR_BIT,0,1,0,1};
            b.srcAccessMask=0; b.dstAccessMask=VK_ACCESS_TRANSFER_WRITE_BIT;
            preUpload.push_back(b);
            b.oldLayout=VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL; b.newLayout=VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL;
            b.srcAccessMask=VK_ACCESS_TRANSFER_WRITE_BIT; b.dstAccessMask=VK_ACCESS_SHADER_READ_BIT;
            postUpload.push_back(b);
        }
    }

    if (!ahbTransitions.empty())
        vk_.CmdPipelineBarrier(cb, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT,
            0, 0, nullptr, 0, nullptr, (uint32_t)ahbTransitions.size(), ahbTransitions.data());
    if (!preUpload.empty())
        vk_.CmdPipelineBarrier(cb, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT,
            0, 0, nullptr, 0, nullptr, (uint32_t)preUpload.size(), preUpload.data());

    for (auto& d : draws) {
        if (d.isAHB || d.upload==VK_NULL_HANDLE || d.img==VK_NULL_HANDLE) continue;
        VkBufferImageCopy r{}; r.bufferOffset=0; r.bufferRowLength=(d.rowPx==d.w?0:d.rowPx); r.bufferImageHeight=0;
        r.imageSubresource={VK_IMAGE_ASPECT_COLOR_BIT,0,0,1};
        r.imageExtent={(uint32_t)d.w,(uint32_t)d.h,1};
        vk_.CmdCopyBufferToImage(cb, d.upload, d.img, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, &r);
    }

    bool cursorDrawn = curVis && cursorImg!=VK_NULL_HANDLE && cursorDS!=VK_NULL_HANDLE;
    bool hasCursorCopy = hasCursorUpload && cursorImg!=VK_NULL_HANDLE && cursorUpload!=VK_NULL_HANDLE;
    if (hasCursorCopy) {
        VkImageMemoryBarrier b{}; b.sType=VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER;
        // Every cursor upload overwrites the complete image, including its first use.
        b.oldLayout=VK_IMAGE_LAYOUT_UNDEFINED; b.newLayout=VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL;
        b.srcQueueFamilyIndex=b.dstQueueFamilyIndex=VK_QUEUE_FAMILY_IGNORED;
        b.image=cursorImg; b.subresourceRange={VK_IMAGE_ASPECT_COLOR_BIT,0,1,0,1};
        b.srcAccessMask=VK_ACCESS_SHADER_READ_BIT; b.dstAccessMask=VK_ACCESS_TRANSFER_WRITE_BIT;
        vk_.CmdPipelineBarrier(cb, VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT,
            0, 0, nullptr, 0, nullptr, 1, &b);
        VkBufferImageCopy r{}; r.imageSubresource={VK_IMAGE_ASPECT_COLOR_BIT,0,0,1};
        r.imageExtent={(uint32_t)curW,(uint32_t)curH,1};
        vk_.CmdCopyBufferToImage(cb, cursorUpload, cursorImg, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, &r);
        b.oldLayout=VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL; b.newLayout=VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL;
        b.srcAccessMask=VK_ACCESS_TRANSFER_WRITE_BIT; b.dstAccessMask=VK_ACCESS_SHADER_READ_BIT;
        postUpload.push_back(b);
    }

    if (!postUpload.empty())
        vk_.CmdPipelineBarrier(cb, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT,
            0, 0, nullptr, 0, nullptr, (uint32_t)postUpload.size(), postUpload.data());

    VkRenderPassBeginInfo rpi{}; rpi.sType=VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO;
    rpi.renderPass=renderPass; rpi.framebuffer=swapchainFBs[imgIdx]; rpi.renderArea={{0,0},swapchainExt};
    VkClearValue clr={{{0.f,0.f,0.f,1.f}}}; rpi.clearValueCount=1; rpi.pClearValues=&clr;

    vk_.CmdBeginRenderPass(cb, &rpi, VK_SUBPASS_CONTENTS_INLINE);
    VkViewport vp{0,0,(float)swapchainExt.width,(float)swapchainExt.height,0,1};
    vk_.CmdSetViewport(cb, 0, 1, &vp);

    {
        int32_t  ox2 = std::max(0, scissorRect.offset.x);
        int32_t  oy2 = std::max(0, scissorRect.offset.y);
        uint32_t maxW = (swapchainExt.width  > (uint32_t)ox2) ? swapchainExt.width  - (uint32_t)ox2 : 0u;
        uint32_t maxH = (swapchainExt.height > (uint32_t)oy2) ? swapchainExt.height - (uint32_t)oy2 : 0u;
        VkRect2D sc{{ox2, oy2},
                    {std::min(scissorRect.extent.width,  maxW),
                     std::min(scissorRect.extent.height, maxH)}};
        vk_.CmdSetScissor(cb, 0, 1, &sc);
    }

    float rotCosR, rotSinR;
    getPreRotationCosSin(rotCosR, rotSinR);

    bool useSgsr    = (filterMode == 2) && (sgsrPipeline    != VK_NULL_HANDLE);
    bool useFsr1    = (filterMode == 3) && (fsr1Pipeline    != VK_NULL_HANDLE);
    bool usePostFX  = (postFXMode  > 0) && (postfxPipeline  != VK_NULL_HANDLE);
    bool useStretch = (stretchMode == 1) && (stretchPipeline != VK_NULL_HANDLE);

    VkPipeline activePipeline = useSgsr   ? sgsrPipeline
                              : useFsr1   ? fsr1Pipeline
                              : usePostFX ? postfxPipeline
                              : useStretch? stretchPipeline
                              : pipeline;
    vk_.CmdBindPipeline(cb, VK_PIPELINE_BIND_POINT_GRAPHICS, activePipeline);
    for (auto& d : draws) {
        if (d.ds==VK_NULL_HANDLE) continue;
        vk_.CmdBindDescriptorSets(cb, VK_PIPELINE_BIND_POINT_GRAPHICS, pipeLayout, 0, 1, &d.ds, 0, nullptr);
        if (useSgsr) {
            WindowPushConstantsSGSR pc{};
            if (useStretch) { pc.ndcX0 = -1.f; pc.ndcX1 = 1.f; }
            else { pc.ndcX0=(ox+(float)d.x*sx)/cw*2.f-1.f; pc.ndcX1=(ox+(float)(d.x+d.w)*sx)/cw*2.f-1.f; }
            pc.ndcY0=(oy+(float)d.y*sy)/ch*2.f-1.f;
            pc.ndcY1=(oy+(float)(d.y+d.h)*sy)/ch*2.f-1.f;
            pc.useTexAlpha = 0;
            float sw = (float)std::max(d.w, 1); float sh = (float)std::max(d.h, 1);
            pc.invSrcW = 1.0f / sw; pc.invSrcH = 1.0f / sh;
            pc.srcW = sw; pc.srcH = sh;
            pc.effectId = postFXMode; pc.resW = 0.0f; pc.sharpness = sharpness;
            pc.cosR = rotCosR; pc.sinR = rotSinR;
            vk_.CmdPushConstants(cb, pipeLayout, VK_SHADER_STAGE_VERTEX_BIT|VK_SHADER_STAGE_FRAGMENT_BIT, 0, sizeof(pc), &pc);
        } else if (useFsr1) {
            WindowPushConstantsFSR1 pc{};
            if (useStretch) { pc.ndcX0 = -1.f; pc.ndcX1 = 1.f; }
            else { pc.ndcX0=(ox+(float)d.x*sx)/cw*2.f-1.f; pc.ndcX1=(ox+(float)(d.x+d.w)*sx)/cw*2.f-1.f; }
            pc.ndcY0=(oy+(float)d.y*sy)/ch*2.f-1.f;
            pc.ndcY1=(oy+(float)(d.y+d.h)*sy)/ch*2.f-1.f;
            pc.useTexAlpha = 0;
            pc.srcW = (float)std::max(d.w, 1); pc.srcH = (float)std::max(d.h, 1);
            pc.outW = std::max(1.0f, fabsf(pc.ndcX1-pc.ndcX0)*0.5f*(float)swapchainExt.width);
            pc.outH = std::max(1.0f, fabsf(pc.ndcY1-pc.ndcY0)*0.5f*(float)swapchainExt.height);
            pc.effectId = postFXMode; pc.sharpness = sharpness;
            pc.cosR = rotCosR; pc.sinR = rotSinR;
            vk_.CmdPushConstants(cb, pipeLayout, VK_SHADER_STAGE_VERTEX_BIT|VK_SHADER_STAGE_FRAGMENT_BIT, 0, sizeof(pc), &pc);
        } else if (usePostFX) {
            WindowPushConstantsPostFX pc{};
            pc.ndcX0=(ox+(float)d.x*sx)/cw*2.f-1.f; pc.ndcY0=(oy+(float)d.y*sy)/ch*2.f-1.f;
            pc.ndcX1=(ox+(float)(d.x+d.w)*sx)/cw*2.f-1.f; pc.ndcY1=(oy+(float)(d.y+d.h)*sy)/ch*2.f-1.f;
            pc.effectId=postFXMode; pc.sharpness=sharpness;
            pc.resW=(float)std::max(d.w,1); pc.resH=(float)std::max(d.h,1);
            pc.cosR = rotCosR; pc.sinR = rotSinR;
            vk_.CmdPushConstants(cb, pipeLayout, VK_SHADER_STAGE_VERTEX_BIT|VK_SHADER_STAGE_FRAGMENT_BIT, 0, sizeof(pc), &pc);
        } else if (useStretch) {
            WindowPushConstantsStretch pc{};
            pc.ndcX0=-1.f; pc.ndcX1=1.f;
            pc.ndcY0=(oy+(float)d.y*sy)/ch*2.f-1.f; pc.ndcY1=(oy+(float)(d.y+d.h)*sy)/ch*2.f-1.f;
            pc.useTexAlpha=0; pc.strength=stretchStrength; pc.profile=stretchProfile;
            pc.cosR = rotCosR; pc.sinR = rotSinR;
            vk_.CmdPushConstants(cb, pipeLayout, VK_SHADER_STAGE_VERTEX_BIT|VK_SHADER_STAGE_FRAGMENT_BIT, 0, sizeof(pc), &pc);
        } else {
            WindowPushConstants pc{};
            pc.ndcX0=(ox+(float)d.x*sx)/cw*2.f-1.f; pc.ndcY0=(oy+(float)d.y*sy)/ch*2.f-1.f;
            pc.ndcX1=(ox+(float)(d.x+d.w)*sx)/cw*2.f-1.f; pc.ndcY1=(oy+(float)(d.y+d.h)*sy)/ch*2.f-1.f;
            pc.useTexAlpha=0;
            pc.cosR = rotCosR; pc.sinR = rotSinR;
            vk_.CmdPushConstants(cb, pipeLayout, VK_SHADER_STAGE_VERTEX_BIT|VK_SHADER_STAGE_FRAGMENT_BIT, 0, sizeof(pc), &pc);
        }
        vk_.CmdDraw(cb, 4, 1, 0, 0);
    }

    if (cursorDrawn) {
        if (useSgsr || useFsr1 || useStretch || usePostFX) vk_.CmdBindPipeline(cb, VK_PIPELINE_BIND_POINT_GRAPHICS, pipeline);
        vk_.CmdBindDescriptorSets(cb, VK_PIPELINE_BIND_POINT_GRAPHICS, pipeLayout, 0, 1, &cursorDS, 0, nullptr);
        float cx=(float)((int)ptrX-curHotX), cy=(float)((int)ptrY-curHotY);
        WindowPushConstants cpc{};
        cpc.ndcX0=(ox+cx*sx)/cw*2.f-1.f; cpc.ndcY0=(oy+cy*sy)/ch*2.f-1.f;
        cpc.ndcX1=(ox+(cx+curW)*sx)/cw*2.f-1.f; cpc.ndcY1=(oy+(cy+curH)*sy)/ch*2.f-1.f;
        cpc.useTexAlpha=1;
        cpc.cosR = rotCosR; cpc.sinR = rotSinR;
        vk_.CmdPushConstants(cb, pipeLayout, VK_SHADER_STAGE_VERTEX_BIT|VK_SHADER_STAGE_FRAGMENT_BIT, 0, sizeof(cpc), &cpc);
        vk_.CmdDraw(cb, 4, 1, 0, 0);
    }
    vk_.CmdEndRenderPass(cb);

    VkResult endStatus = vk_.EndCommandBuffer(cb);
    if (endStatus!=VK_SUCCESS) {
        RLOG_E("recordCmdBuf: EndCommandBuffer failed with status=%d (swapRB=%d draws=%zu imgIdx=%u)",
            (int)endStatus, (int)swapRB, draws.size(), imgIdx);
        throw std::runtime_error("end cb");
    }
}

void VulkanRendererContext::renderLoop() {
    auto nextFrame = std::chrono::steady_clock::time_point::min();
    unsigned version = 0;
    while (isRunning) {
        { std::unique_lock<std::mutex> lk(dirtyMutex);
           auto ready=[this]{ return !isRunning||(!rendererFailed.load()&&!surfaceDetached.load()&&
                   (needsRender.load()||fbResized.load()||cursorMoved.load()||swapchainRetryPending.load())); };
           if (displayTimingEnabled) dirtyCV.wait_for(lk,std::chrono::seconds(1),ready);
           else dirtyCV.wait(lk,ready); }
        if (displayTimingEnabled && !rendererFailed.load() && !surfaceDetached.load()) pollDisplayTiming();
        if (!isRunning) break;
        {
            std::unique_lock<std::mutex> lock(dirtyMutex);
            if (version != pacingVersion) {
                version = pacingVersion;
                nextFrame = std::chrono::steady_clock::time_point::min();
            }
            int cap = coordinatedCap.load();
            if (cap > 0) {
                dirtyCV.wait_until(lock, nextFrame, [this, version] {
                    return !isRunning || surfaceDetached.load() || pacingVersion != version;
                });
                if (!isRunning) break;
                if (surfaceDetached.load() || version != pacingVersion) continue;
                nextFrame = std::chrono::steady_clock::now() + std::chrono::nanoseconds(1000000000LL / cap);
            } else {
                auto stopped = [this, version] {
                    return !isRunning || surfaceDetached.load() || pacingVersion != version
                        || fbResized.load() || swapchainRetryPending.load();
                };
                bool resize = fbResized.load() || swapchainRetryPending.load();
                if (!resize && !needsRender.load() && cursorMoved.load() && lastPresentSteadyNs != 0) {
                    // Cursor motion must not take its own refresh. Wait for the next content frame.
                    auto deadline = std::chrono::steady_clock::time_point(std::chrono::nanoseconds(
                        lastPresentSteadyNs + 40000000));
                    dirtyCV.wait_until(lock, deadline, [this, version] {
                        return !isRunning || surfaceDetached.load() || pacingVersion != version
                            || fbResized.load() || swapchainRetryPending.load() || needsRender.load();
                    });
                    if (!isRunning) break;
                    if (surfaceDetached.load() || version != pacingVersion) continue;
                }
                resize = fbResized.load() || swapchainRetryPending.load();
                if (!resize && needsRender.load() && !hostLsfgFrameReady
                        && presentCadenceEnabled.load(std::memory_order_relaxed)) {
                    // Hold the first damage of a burst for two 120 Hz refreshes so the 8 ms duplicate
                    // (cursor or a second damage) is included in the same present. A learned
                    // full-frame slot chased GPU hitch noise and that chase was the stutter.
                    // A game whose frames arrive faster than the hold has no such pair, and holding
                    // it capped the screen at 1 / (hold + render): 28 FPS on a 60 Hz panel.
                    const int64_t vsync = vsyncPeriodNs();
                    const int64_t hold = std::min<int64_t>(vsync * 2, 16666667LL);
                    const int64_t longestGap = longestProducerGapNs.load(std::memory_order_relaxed);
                    const bool fast = longestGap > 0 && longestGap < hold + vsync;
                    auto deadline = fast
                        ? std::chrono::steady_clock::time_point(std::chrono::nanoseconds(lastPresentSteadyNs + vsync - 2000000))
                        : std::chrono::steady_clock::now() + std::chrono::nanoseconds(hold);
                    dirtyCV.wait_until(lock, deadline, stopped);
                    if (!isRunning) break;
                    if (surfaceDetached.load() || version != pacingVersion) continue;
                }
            }
        }
        uint64_t presentsBefore = rendererPresents.load(std::memory_order_relaxed);
        auto renderStart = std::chrono::steady_clock::now();
        try { renderFrame(); }
        catch (const std::exception& e) {
            if (!swapchainRetryPending.exchange(true)) RLOG_E("renderFrame failed: %s",e.what());
            { std::lock_guard<std::mutex> lk(renderMutex); pendingFrameSerial=0; }
            fbResized.store(true);
        }
        catch (...) {
            if (!swapchainRetryPending.exchange(true)) RLOG_E("renderFrame failed: unknown exception");
            { std::lock_guard<std::mutex> lk(renderMutex); pendingFrameSerial=0; }
            fbResized.store(true);
        }
        if (rendererPresents.load(std::memory_order_relaxed) != presentsBefore) {
            auto presentedAt = std::chrono::steady_clock::now();
            lastPresentSteadyNs = std::chrono::duration_cast<std::chrono::nanoseconds>(
                presentedAt.time_since_epoch()).count();
            lastRenderNs = std::chrono::duration_cast<std::chrono::nanoseconds>(presentedAt - renderStart).count();
            static int64_t previousPresentNs = 0;
            static int64_t minGapNs = 0, maxGapNs = 0;
            static int gapCount = 0;
            if (previousPresentNs != 0) {
                int64_t gap = lastPresentSteadyNs - previousPresentNs;
                if (gapCount == 0 || gap < minGapNs) minGapNs = gap;
                if (gap > maxGapNs) maxGapNs = gap;
                if (++gapCount >= 30) {
                    __android_log_print(ANDROID_LOG_INFO, "Winlator_Renderer",
                        "FG interval min %lld us max %lld us render %lld us",
                        (long long)(minGapNs / 1000), (long long)(maxGapNs / 1000),
                        (long long)(lastRenderNs / 1000));
                    gapCount = 0;
                    minGapNs = maxGapNs = 0;
                }
            }
            previousPresentNs = lastPresentSteadyNs;
            // A frame that arrived during the hold was shown but not sampled. Measure the next
            // interval from this present, or a short duplicate looks like a 60 ms frame.
            if (lastContentArrivalNs < lastPresentSteadyNs) lastContentArrivalNs = lastPresentSteadyNs;
        }
        if (swapchainRetryPending.load()) {
            std::unique_lock<std::mutex> lk(dirtyMutex);
            dirtyCV.wait_for(lk,std::chrono::milliseconds(50),[this]{
                return !isRunning||surfaceDetached.load(); });
        }
    }
}

void VulkanRendererContext::setFrameCoordination(int cap) {
    {
        std::lock_guard<std::mutex> lock(dirtyMutex);
        cap = std::max(0, std::min(1000, cap));
        if (coordinatedCap.load() == cap) return;
        coordinatedCap.store(cap);
        ++pacingVersion;
    }
    dirtyCV.notify_all();
}

void VulkanRendererContext::setDisplayRefreshHz(int hz) {
    if (hz < 30 || hz > 240) return;
    displayRefreshHz.store(hz, std::memory_order_relaxed);
}

void VulkanRendererContext::setGeneratedPresentPeriodNs(int64_t periodNs) {
    if (periodNs < 0) periodNs = 0;
    if (periodNs > 50000000LL) periodNs = 50000000LL;
    generatedPresentPeriodNs.store(periodNs, std::memory_order_relaxed);
    nextPresentSlotSteadyNs = 0;
}

int64_t VulkanRendererContext::generatedPresentTimeNs() {
    int64_t period = generatedPresentPeriodNs.load(std::memory_order_relaxed);
    if (period < 8000000LL) return 0;
    // Snap to a whole number of refreshes. A free-running 16.67 ms clock walks across the
    // 8.33 ms panel grid, and SurfaceFlinger then latches the pair on adjacent refreshes.
    int64_t vsync = vsyncPeriodNs();
    int64_t steps = (period + vsync / 2) / vsync;
    if (steps < 2) steps = 2;
    int64_t grid = steps * vsync;
    timespec mono{};
    clock_gettime(CLOCK_MONOTONIC, &mono);
    int64_t now = mono.tv_sec * 1000000000LL + mono.tv_nsec;
    int64_t phase = cadencePhaseNs > 0 ? cadencePhaseNs % grid : 0;
    auto nextSlot = [&](int64_t earliest) {
        int64_t slot = earliest - ((earliest - phase) % grid);
        if (slot < earliest) slot += grid;
        return slot;
    };
    // Stay one output interval ahead. The generated blit finishes with the real frame, so a
    // stamp of "now" lets both become visible on consecutive 120 Hz refreshes.
    int64_t earliest = now + grid;
    if (nextGeneratedPresentNs < earliest) nextGeneratedPresentNs = nextSlot(earliest);
    int64_t due = nextGeneratedPresentNs;
    nextGeneratedPresentNs += grid;
    using Stamp = int32_t (*)(ANativeWindow *, int64_t);
    static Stamp stamp = nullptr;
    static int looked = 0;
    if (!looked) {
        looked = 1;
        stamp = reinterpret_cast<Stamp>(dlsym(RTLD_DEFAULT, "ANativeWindow_setBuffersTimestamp"));
    }
    if (window && stamp) stamp(window, due);
    return due;
}

void VulkanRendererContext::setPresentCadence(bool enabled) {
    {
        std::lock_guard<std::mutex> lock(dirtyMutex);
        if (presentCadenceEnabled.load() == enabled) return;
        presentCadenceEnabled.store(enabled);
        fgLastArrivalNs = 0;
        fgLastApplyNs = 0;
        fgLastShortNs = 0;
        fgIntervalNs = 0;
        fgLoggedSlotNs = 0;
        fgDisplayDelayNs.store(0, std::memory_order_relaxed);
        ++pacingVersion;
    }
    dirtyCV.notify_all();
}

int64_t VulkanRendererContext::fgPresentDueNs(int64_t nowNs, int64_t lastPresentNs) {
    // Hold only the generated frame. It arrives within 12 ms; the real frame is the
    // 16-40 ms gap after it. Holding every frame, or treating a hitch as that pair,
    // stalled the game down to the teens. A pause clears the previous gap but keeps
    // a period that already proved to be a real pair.
    int64_t interval = 0;
    if (fgLastArrivalNs != 0) interval = nowNs - fgLastArrivalNs;
    if (interval > 100000000LL) {
        fgLastShortNs = 0;
    } else if (fgLastShortNs > 0 && fgLastShortNs < 12000000LL
               && interval > 16000000LL && interval < 40000000LL) {
        int64_t period = fgLastShortNs + interval;
        if (period >= 20000000LL && period <= 50000000LL
            && (fgIntervalNs == 0 || (period > fgIntervalNs / 2 && period < fgIntervalNs * 3 / 2)))
            fgIntervalNs = fgIntervalNs == 0 ? period : (fgIntervalNs * 7 + period) / 8;
    }
    if (interval > 0 && interval <= 100000000LL) fgLastShortNs = interval;
    fgLastArrivalNs = nowNs;

    int64_t slot = 0;
    if (fgIntervalNs > 0) {
        slot = fgIntervalNs / 2;
        if (slot < 8000000LL) slot = 8000000LL;
        if (slot > 20000000LL) slot = 20000000LL;
    }
    if (llabs(slot - fgLoggedSlotNs) >= 2000000LL) {
        fgLoggedSlotNs = slot;
        __android_log_print(ANDROID_LOG_INFO, "Winlator_Renderer",
            "FG present slot %" PRId64 " us (game period %" PRId64 " us, refresh %d)",
            slot / 1000, fgIntervalNs / 1000, displayRefreshHz.load(std::memory_order_relaxed));
    }
    // Queue immediately. The delay is applied as a present timestamp so the game
    // is not blocked waiting for this thread to wake up.
    int64_t delay = 0;
    bool early = interval > 0 && interval < 12000000LL;
    if (early && slot > 0 && lastPresentNs != 0) {
        int64_t target = lastPresentNs + slot;
        if (target > nowNs) delay = std::min(target - nowNs, slot);
    }
    fgDisplayDelayNs.store(delay, std::memory_order_relaxed);
    fgLastApplyNs = nowNs + delay;
    return nowNs;
}

int64_t VulkanRendererContext::vsyncPeriodNs() const {
    int hz = displayRefreshHz.load(std::memory_order_relaxed);
    if (hz < 30 || hz > 240) hz = 120;
    return 1000000000LL / hz;
}

int64_t VulkanRendererContext::presentSlotNs() {
    int64_t vsync = vsyncPeriodNs();
    // Producer arrivals are the game rate. Render-loop arrivals include the hold, so a
    // slow slot would otherwise measure itself and never step back down. A single hitch
    // must not replace a learned slot either.
    int64_t interval = producerIntervalNs.load(std::memory_order_relaxed);
    if (interval <= 0) {
        if (committedSlotNs == 0) committedSlotNs = vsync * 4;
        return committedSlotNs;
    }
    int64_t multiples = (interval + vsync / 2) / vsync;
    if (multiples < 1) multiples = 1;
    if (multiples > 8) multiples = 8;
    int64_t target = multiples * vsync;
    if (committedSlotNs == 0) {
        committedSlotNs = target;
        lastSlotChangeNs = lastProducerArrivalNs;
        return committedSlotNs;
    }
    int dir = 0;
    if (interval > committedSlotNs + vsync && committedSlotNs < vsync * 8) dir = 1;
    else if (interval + vsync < committedSlotNs && committedSlotNs > vsync) dir = -1;
    if (dir == 0 || dir != slotStepDir) {
        slotStepDir = dir;
        slotStepHold = dir == 0 ? 0 : 1;
        return committedSlotNs;
    }
    // About half a second of the new rate, and no more than one change per second.
    // Flipping 25 ms and 33 ms on a noisy average is the stutter.
    if (++slotStepHold >= 12) {
        int64_t now = std::chrono::duration_cast<std::chrono::nanoseconds>(
            std::chrono::steady_clock::now().time_since_epoch()).count();
        if (lastSlotChangeNs == 0 || now - lastSlotChangeNs >= 1000000000LL) {
            committedSlotNs = dir > 0 ? committedSlotNs + vsync
                                      : std::max(target, committedSlotNs - vsync);
            lastSlotChangeNs = now;
            slotStepHold = 0;
        }
    }
    return committedSlotNs;
}

void VulkanRendererContext::noteContentArrival(int64_t nowNs) {
    if (lastContentArrivalNs != 0) {
        int64_t interval = nowNs - lastContentArrivalNs;
        if (interval > 100000000LL) {
            contentIntervalNs = 0;
            committedSlotNs = 0;
        } else if (interval >= vsyncPeriodNs() + vsyncPeriodNs() / 2) {
            contentIntervalNs = contentIntervalNs == 0 ? interval : (contentIntervalNs * 15 + interval) / 16;
            int64_t slot = presentSlotNs();
            if (slot != loggedSlotNs) {
                loggedSlotNs = slot;
                __android_log_print(ANDROID_LOG_INFO, WLOG_TAG,
                    "present cadence slot %.2f ms (content %.2f ms, producer %.2f ms, refresh %d Hz)",
                    slot / 1e6, contentIntervalNs / 1e6,
                    producerIntervalNs.load(std::memory_order_relaxed) / 1e6,
                    displayRefreshHz.load(std::memory_order_relaxed));
            }
        } else {
            // A present that follows the previous content by one refresh is the stutter pair, not a new rate.
            return;
        }
    }
    lastContentArrivalNs = nowNs;
}

void VulkanRendererContext::noteProducerFrame() {
    noteHostSourceFrame();
    int64_t now = std::chrono::duration_cast<std::chrono::nanoseconds>(
        std::chrono::steady_clock::now().time_since_epoch()).count();
    std::lock_guard<std::mutex> lk(producerMutex);
    if (lastProducerFrameNs != 0) {
        producerGapsNs[producerGapIndex++ % producerGapsNs.size()] = now - lastProducerFrameNs;
        longestProducerGapNs.store(*std::max_element(producerGapsNs.begin(), producerGapsNs.end()),
                                   std::memory_order_relaxed);
    }
    lastProducerFrameNs = now;
    int64_t prev = lastProducerArrivalNs;
    if (prev == 0) {
        lastProducerArrivalNs = now;
        return;
    }
    int64_t interval = now - prev;
    if (interval > 100000000LL) {
        // Level loads and camera hitches are not a new frame rate.
        lastProducerArrivalNs = now;
        return;
    }
    // Sub-refresh updates are the duplicate damage/cursor pair, not a faster game.
    if (interval < vsyncPeriodNs() + vsyncPeriodNs() / 2) return;
    lastProducerArrivalNs = now;
    int64_t smoothed = producerIntervalNs.load(std::memory_order_relaxed);
    smoothed = smoothed == 0 ? interval : (smoothed * 15 + interval) / 16;
    producerIntervalNs.store(smoothed, std::memory_order_relaxed);
}

void VulkanRendererContext::flushDeleteQueue() {
    std::lock_guard<std::mutex> lk(renderMutex);
    if (deleteQueue.empty()) return;
    vk_.DeviceWaitIdle(device);
    for (auto& retired:deleteQueue) destroyTexNow(retired);
    deleteQueue.clear();
    retirePending.store(false, std::memory_order_release);
}

void VulkanRendererContext::destroyTexNow(RetiredTex& retired) {
    WinTex& wt=retired.wt;
    if (wt.ds  !=VK_NULL_HANDLE) vk_.FreeDescriptorSets(device,winTexPool,1,&wt.ds);
    if (wt.view!=VK_NULL_HANDLE) vk_.DestroyImageView(device,wt.view,nullptr);
    if (wt.img !=VK_NULL_HANDLE) vk_.DestroyImage(device,wt.img,nullptr);
    if (wt.mem !=VK_NULL_HANDLE) vk_.FreeMemory(device,wt.mem,nullptr);
    if (wt.stg !=VK_NULL_HANDLE && !wt.stgBorrowed){vk_.DestroyBuffer(device,wt.stg,nullptr);vk_.FreeMemory(device,wt.stgMem,nullptr);}
    releaseAhbKey(retired.ahb);
}

void VulkanRendererContext::rendererError(VkResult result, const char* stage) {
    rendererWaitStage.store(stage);
    rendererWaitResult.store(result);
    if (result == VK_TIMEOUT) {
        unsigned stalls = ++rendererStalls;
        if (stalls == 1 || stalls == 3)
            RLOG_E("renderer stall: stage=%s result=%d attempts=%u", stage, result, stalls);
        if (stalls >= 3) rendererFailed.store(true);
    } else if (result != VK_SUCCESS && result != VK_NOT_READY) {
        if (!rendererFailed.exchange(true))
            RLOG_E("renderer failure: stage=%s result=%d", stage, result);
    }
}

VkResult VulkanRendererContext::waitFrameFence(VkFence fence, const char* stage) {
    VkResult result = wait_renderer_fence(
        [&](uint64_t timeout) { return vk_.WaitForFences(device,1,&fence,VK_TRUE,timeout); },
        [&] { return !isRunning.load() || surfaceDetached.load(); });
    if (result != VK_SUCCESS) rendererError(result,stage);
    return result;
}

void VulkanRendererContext::renderFrame() {
    std::shared_lock<std::shared_mutex> frameLock(frameMutex);

    needsRender.store(false,std::memory_order_relaxed);
    cursorMoved.store(false,std::memory_order_relaxed);

    if (rendererFailed.load() || surfaceDetached.load(std::memory_order_acquire)) return;
    if (surfaceWidth==0||surfaceHeight==0) { swapchainRetryPending.store(true); return; }

    if (fbResized.load()) {
        for (auto& f:inFlightFences) {
            if (waitFrameFence(f,"resize") != VK_SUCCESS) {
                swapchainRetryPending.store(true);
                return;
            }
        }
        // Render fences do not prove presentation completion. Vulkan has no timed queue-idle call.
        VkResult idle = vk_.DeviceWaitIdle(device);
        if (idle != VK_SUCCESS) { rendererError(idle,"resize_idle"); return; }
        cleanupSwapchain();
        // A successful acquire followed by a failed submit leaves its semaphore
        // signaled. Retire acquire semaphores only while recreating the swapchain.
        VkSemaphoreCreateInfo semInfo{}; semInfo.sType=VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO;
        for (auto& sem:imgAvailSems) {
            if (sem!=VK_NULL_HANDLE) vk_.DestroySemaphore(device,sem,nullptr);
            sem=VK_NULL_HANDLE;
            if (vk_.CreateSemaphore(device,&semInfo,nullptr,&sem)!=VK_SUCCESS)
                throw std::runtime_error("recreate acquire semaphore");
        }
        bool ok=false;
        try{createSwapchain();createFramebuffers();createCmdBufs();imgInFlight.assign(swapchainImages.size(),VK_NULL_HANDLE);ok=true;}
        catch(const std::exception& e){
            if (!swapchainRetryPending.exchange(true)) RLOG_E("swapchain recreate failed: %s",e.what());
        }
        if (ok) {
            fbResized.store(false);
            swapchainRetryPending.store(false);
            needsRender.store(true);
            dirtyCV.notify_one();
        }
        return;
    }

    if (swapchain==VK_NULL_HANDLE || cmdBufs.empty()) {
        fbResized.store(true);
        swapchainRetryPending.store(true);
        return;
    }
    if (currentFrame >= cmdBufs.size() || cmdBufs[currentFrame] == VK_NULL_HANDLE) {
        fbResized.store(true);
        swapchainRetryPending.store(true);
        return;
    }
    uint64_t frameSource=0, frameEpoch=0;
    if (coordinatedCap.load() > 0) {
        // Keep allocated slots, but do not submit while any previous composition is executing.
        for (auto fence : inFlightFences) {
            if (waitFrameFence(fence, "coordinated_frame") != VK_SUCCESS) {
                swapchainRetryPending.store(true);
                return;
            }
        }
    }
    bool currentFenceWaited = false;
    VkResult fenceState=vk_.GetFenceStatus ? vk_.GetFenceStatus(device,inFlightFences[currentFrame]) : VK_NOT_READY;
    if (fenceState==VK_NOT_READY) {
        ScopedRendererTiming timing(fenceTiming, performanceDiagnostics.load(std::memory_order_relaxed));
        if (waitFrameFence(inFlightFences[currentFrame],"frame")!=VK_SUCCESS) {
            swapchainRetryPending.store(true);
            return;
        }
        currentFenceWaited = true;
    } else if (fenceState!=VK_SUCCESS) { rendererError(fenceState,"frame_status"); return; }
    completedSerial=std::max(completedSerial,slotSerial[currentFrame]);
    if (retirePending.load(std::memory_order_acquire)) {
        std::lock_guard<std::mutex> lk(renderMutex);
        if (!deleteQueue.empty()) {
            size_t keep=0;
            for (auto& retired:deleteQueue) {
                if (retired.serial<=completedSerial) destroyTexNow(retired);
                else deleteQueue[keep++]=std::move(retired);
            }
            deleteQueue.resize(keep);
        }
        retirePending.store(!deleteQueue.empty(),std::memory_order_release);
    }

    // LSFG shares history, generated images, and descriptor sets between batches.
    // Wait only before their next use. The previous frame can leave the renderer
    // immediately after submitting its presents.
    if (hostLsfgBatchFence != VK_NULL_HANDLE) {
        ScopedRendererTiming timing(fenceTiming, performanceDiagnostics.load(std::memory_order_relaxed));
        if (waitFrameFence(hostLsfgBatchFence, "host_frame_generation") != VK_SUCCESS) {
            swapchainRetryPending.store(true);
            return;
        }
        hostLsfgBatchFence = VK_NULL_HANDLE;
    }
    uint32_t imgIdx;
    VkResult res;
    {
        ScopedRendererTiming timing(acquireTiming, performanceDiagnostics.load(std::memory_order_relaxed));
        res=vk_.AcquireNextImageKHR(device,swapchain,100000000ULL,imgAvailSems[currentFrame],VK_NULL_HANDLE,&imgIdx);
    }
    if (res==VK_ERROR_OUT_OF_DATE_KHR||res==VK_ERROR_SURFACE_LOST_KHR){fbResized.store(true);return;}
    if (res==VK_TIMEOUT || res==VK_NOT_READY) {
        if (++acquireTimeouts >= 20) {
            acquireTimeouts=0;
            rendererError(VK_TIMEOUT,"acquire");
        }
        needsRender.store(true);
        swapchainRetryPending.store(true);
        return;
    }
    if (res!=VK_SUCCESS&&res!=VK_SUBOPTIMAL_KHR) { rendererError(res,"acquire"); return; }
    acquireTimeouts=0;
    if (imgIdx >= swapchainFBs.size() || imgIdx >= swapchainImages.size()) {
        RLOG_E("renderFrame: invalid acquired image index=%u (fb=%zu images=%zu)",
            imgIdx, swapchainFBs.size(), swapchainImages.size());
        fbResized.store(true);
        swapchainRetryPending.store(true);
        return;
    }

    if (imgInFlight.size()!=swapchainImages.size()) imgInFlight.assign(swapchainImages.size(),VK_NULL_HANDLE);
    if (imgInFlight[imgIdx]!=VK_NULL_HANDLE &&
        (!currentFenceWaited || imgInFlight[imgIdx] != inFlightFences[currentFrame])) {
        if (!vk_.GetFenceStatus || vk_.GetFenceStatus(device, imgInFlight[imgIdx]) == VK_NOT_READY) {
            ScopedRendererTiming timing(fenceTiming, performanceDiagnostics.load(std::memory_order_relaxed));
            if (waitFrameFence(imgInFlight[imgIdx],"image")!=VK_SUCCESS) {
                fbResized.store(true);
                swapchainRetryPending.store(true);
                return;
            }
        }
    }
    imgInFlight[imgIdx]=inFlightFences[currentFrame];

    vk_.ResetCommandBuffer(cmdBufs[currentFrame],0);

    float ox,oy,sx,sy,cw,ch;
    short ptrX,ptrY,curHotX,curHotY,curW,curH; bool curVis;
    VkBuffer curUpload=VK_NULL_HANDLE; bool hasCurUpload=false;
    VkRect2D effectiveScissor{{0,0},swapchainExt};
    struct PendingAHBTransition { AHardwareBuffer* ahb; VkImage image; };
    struct PendingTexTransition { int64_t id; VkImage image; };
    std::vector<PendingAHBTransition> pendingAHB;
    std::vector<PendingTexTransition> pendingTex;

    {
        std::lock_guard<std::mutex> lk(renderMutex);

        if (isCursorImageDirty.load() && !cursorPixels.empty() && cursorImg!=VK_NULL_HANDLE &&
            (cursorTexW!=cursorPendingW || cursorTexH!=cursorPendingH)) {
            // Wait before consuming dirty uploads or pinning a frame that may not be submitted.
            for (auto& fence:inFlightFences)
                if (waitFrameFence(fence,"cursor_resize")!=VK_SUCCESS)
                    throw std::runtime_error("cursor resize fence wait");
        }

        // Pin the draw list before releasing renderMutex: removeWindow may run
        // while commands are recorded but before their submit reaches the GPU.
        pendingFrameSerial=++submittedSerial;

        ox=sceneOffsetX; oy=sceneOffsetY; sx=sceneScaleX; sy=sceneScaleY;
        cw=(float)containerWidth; ch=(float)containerHeight;
        ptrX=(short)pointerX.load(); ptrY=(short)pointerY.load();
        curHotX=cursorHotX; curHotY=cursorHotY;
        curVis=cursorVisible.load();

        if (hasCustomScissor) effectiveScissor = rotateRectLogicalToIdentity(customScissor);

        if (treeDirty) { rebuildRenderListFromTree(); treeDirty = false; }

        frameDraws.clear();
        for (auto& re:renderList) {
            auto it=texMap.find(re.id);
            if (it==texMap.end()) continue;
            WinTex& wt=it->second;
            if (wt.ds==VK_NULL_HANDLE) continue;
            DrawEntry de{wt.img,wt.ds,VK_NULL_HANDLE,re.x,re.y,wt.w,wt.h};
            de.isAHB=wt.isAHB;
            if (wt.isAHB) {
                auto cit=ahbImportCache.find(wt.ahb);
                if (cit!=ahbImportCache.end() && cit->second.img==wt.img &&
                    cit->second.needsTransition &&
                    std::none_of(pendingAHB.begin(),pendingAHB.end(),
                        [&](const PendingAHBTransition& p){return p.image==wt.img;})) {
                    de.needsTransition=true;
                    pendingAHB.push_back({wt.ahb,wt.img});
                }
            } else if (wt.needsTransition &&
                std::none_of(pendingTex.begin(),pendingTex.end(),
                    [&](const PendingTexTransition& p){return p.image==wt.img;})) {
                de.needsTransition=true;
                pendingTex.push_back({re.id,wt.img});
            }
            if (wt.dirty && !wt.isAHB && wt.stg!=VK_NULL_HANDLE) { de.upload=wt.stg; de.rowPx=wt.rowPx; wt.dirty=false; }
            else if (wt.isAHB) { wt.dirty=false; }
            if (pipelineEnabled && re.id==pipelineTarget) {frameSource=pipe.accepted;frameEpoch=pipelineEpoch;}
            frameDraws.push_back(de);
        }

        if (isCursorImageDirty.load() && !cursorPixels.empty()) {
            if (cursorImg==VK_NULL_HANDLE || cursorTexW!=cursorPendingW || cursorTexH!=cursorPendingH) {
                ensureCursorTex(cursorPendingW,cursorPendingH);
            }
            VkDeviceSize csz=(VkDeviceSize)cursorTexW*cursorTexH*4;
            ensureCursorStaging(csz,currentFrame);
            memcpy(cursorStgP[currentFrame],cursorPixels.data(),(size_t)csz);
            isCursorImageDirty.store(false); hasCurUpload=true; curUpload=cursorStg[currentFrame];
        }
        curW=cursorTexW; curH=cursorTexH;
    }

    if (ensureHostFrameGeneration()) {
        acquireHostGeneratedFrames();
        for (uint32_t i = 0; i < hostLsfgExtraCount; ++i)
            imgInFlight[hostLsfgExtraIndex[i]] = inFlightFences[currentFrame];
    }
    recordCmdBuf(cmdBufs[currentFrame],imgIdx,frameDraws,
        frameAhbTransitions,framePreUpload,framePostUpload,
        curUpload,hasCurUpload,
        ox,oy,sx,sy,cw,ch,ptrX,ptrY,curHotX,curHotY,curW,curH,curVis,
        effectiveScissor);

    VkSemaphore waitSems[1 + HOST_LSFG_MAX_GENERATIONS] = {imgAvailSems[currentFrame]};
    VkSemaphore signalSems[1 + HOST_LSFG_MAX_GENERATIONS] = {renderDoneSems[imgIdx]};
    VkPipelineStageFlags waitStages[1 + HOST_LSFG_MAX_GENERATIONS] = {
        hostLsfgFrameReady ? VK_PIPELINE_STAGE_TRANSFER_BIT : VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT
    };
    for (uint32_t i = 0; i < hostLsfgExtraCount; ++i) {
        waitSems[i + 1] = hostLsfgGenAvail[currentFrame][i];
        signalSems[i + 1] = renderDoneSems[hostLsfgExtraIndex[i]];
        waitStages[i + 1] = VK_PIPELINE_STAGE_TRANSFER_BIT;
    }
    VkSubmitInfo si{};
    si.sType = VK_STRUCTURE_TYPE_SUBMIT_INFO;
    si.waitSemaphoreCount = 1 + hostLsfgExtraCount;
    si.pWaitSemaphores = waitSems;
    si.pWaitDstStageMask = waitStages;
    si.commandBufferCount = 1;
    si.pCommandBuffers = &cmdBufs[currentFrame];
    si.signalSemaphoreCount = 1 + hostLsfgExtraCount;
    si.pSignalSemaphores = signalSems;

    VkResult resetResult=vk_.ResetFences(device,1,&inFlightFences[currentFrame]);
    if (resetResult!=VK_SUCCESS) { rendererError(resetResult,"reset_fence"); return; }
    rendererDraws.store((uint32_t)frameDraws.size());
    VkResult submitResult;
    {
        ScopedRendererTiming timing(submitTiming, performanceDiagnostics.load(std::memory_order_relaxed));
        submitResult = vk_.QueueSubmit(graphicsQueue,1,&si,inFlightFences[currentFrame]);
    }
    rendererSubmitResult.store(submitResult);
    if (submitResult!=VK_SUCCESS) {
        rendererError(submitResult,"submit");
        { std::lock_guard<std::mutex> lk(renderMutex);
          pendingFrameSerial=0;
          if (hasCurUpload) isCursorImageDirty.store(true);
        }
        vk_.DestroyFence(device,inFlightFences[currentFrame],nullptr);
        VkFenceCreateInfo fi{}; fi.sType=VK_STRUCTURE_TYPE_FENCE_CREATE_INFO; fi.flags=VK_FENCE_CREATE_SIGNALED_BIT;
        inFlightFences[currentFrame]=VK_NULL_HANDLE;
        VkResult created=vk_.CreateFence(device,&fi,nullptr,&inFlightFences[currentFrame]);
        if (created!=VK_SUCCESS) rendererError(created,"submit_fence_recreate");
        fbResized.store(true);
        swapchainRetryPending.store(true);
        return;
    }
    {
        std::lock_guard<std::mutex> lk(renderMutex);
        ++rendererSubmits;
        slotSerial[currentFrame]=pendingFrameSerial;
        pendingFrameSerial=0;
        for (const auto& p:pendingAHB) {
            auto it=ahbImportCache.find(p.ahb);
            if (it!=ahbImportCache.end() && it->second.img==p.image)
                it->second.needsTransition=false;
        }
        for (const auto& p:pendingTex) {
            auto it=texMap.find(p.id);
            if (it!=texMap.end() && it->second.img==p.image)
                it->second.needsTransition=false;
        }
    }
    if (hostLsfgFrameReady) hostLsfgBatchFence = inFlightFences[currentFrame];
    VkSwapchainKHR scs[]={swapchain};
    VkPresentInfoKHR pi{}; pi.sType=VK_STRUCTURE_TYPE_PRESENT_INFO_KHR;
    pi.waitSemaphoreCount=1; pi.pWaitSemaphores=signalSems; pi.swapchainCount=1; pi.pSwapchains=scs; pi.pImageIndices=&imgIdx;

    // The Android WSI writes VkPresentTimesInfoGOOGLE into the buffer timestamp and otherwise
    // replaces ANativeWindow_setBuffersTimestamp with zero. Zero means "as soon as ready", which
    // is the 8.3/24.9 latch when the cheap generated frame finishes beside the real one.
    bool generatedGrid = !hostLsfgFrameReady &&
        generatedPresentPeriodNs.load(std::memory_order_relaxed) >= 8000000LL;
    int64_t desiredPresent = hostLsfgFrameReady ? hostFrameDesiredPresentTime()
        : (generatedGrid ? generatedPresentTimeNs() : 0);
    int64_t stampLead = 0;
    fgDisplayDelayNs.store(0, std::memory_order_relaxed);
    if (!hostLsfgFrameReady && !generatedGrid && displayTimingEnabled && presentCadenceEnabled.load(std::memory_order_relaxed) && cadencePhaseNs != 0) {
        timespec mono{};
        clock_gettime(CLOCK_MONOTONIC, &mono);
        int64_t nowMono = mono.tv_sec * 1000000000LL + mono.tv_nsec;
        int64_t vsync = vsyncPeriodNs();
        int64_t phase = cadencePhaseNs % vsync;
        int64_t next = nowMono - (nowMono % vsync) + phase;
        if (next <= nowMono + 1000000LL) next += vsync;
        // The render loop already waited out the slot. Snap to the next refresh, not a second slot ahead.
        if (next <= nowMono + vsync + 1000000LL) desiredPresent = next;
    }
    if (generatedGrid && desiredPresent > 0) {
        timespec mono{};
        clock_gettime(CLOCK_MONOTONIC, &mono);
        stampLead = desiredPresent - (mono.tv_sec * 1000000000LL + mono.tv_nsec);
    }
    VkPresentTimeGOOGLE displayTime{nextDisplayId++, static_cast<uint64_t>(
        hostLsfgFrameReady ? hostFrameScanoutTime(desiredPresent) : desiredPresent)};
    VkPresentTimesInfoGOOGLE displayTimes{VK_STRUCTURE_TYPE_PRESENT_TIMES_INFO_GOOGLE};
    displayTimes.swapchainCount=1; displayTimes.pTimes=&displayTime;
    if (displayTimingEnabled && (desiredPresent > 0 ||
            (!hostLsfgFrameReady && !generatedGrid && presentCadenceEnabled.load(std::memory_order_relaxed))))
        pi.pNext=&displayTimes;
    auto presentStart = std::chrono::steady_clock::now();
    {
        ScopedRendererTiming timing(presentTiming, performanceDiagnostics.load(std::memory_order_relaxed));
        res = vk_.QueuePresentKHR(graphicsQueue, &pi);
    }
    if (generatedGrid && (rendererPresents % 30) == 0) {
        int64_t presentUs = std::chrono::duration_cast<std::chrono::microseconds>(
            std::chrono::steady_clock::now() - presentStart).count();
        __android_log_print(ANDROID_LOG_INFO, "Winlator_Renderer",
            "FG display grid lead %lld us present %lld us",
            (long long)(stampLead / 1000), (long long)presentUs);
    }
    rendererPresentResult.store(res);
    if (res==VK_SUCCESS || res==VK_SUBOPTIMAL_KHR) {
        rendererStalls.store(0);
        rendererWaitStage.store("none");
        rendererWaitResult.store(VK_SUCCESS);
        swapchainRetryPending.store(false);
        ++rendererPresents;
        if (pipelineEnabled) {
            std::lock_guard<std::mutex> lk(renderMutex);
            if (frameSource && frameEpoch==pipelineEpoch) pipe.presented(frameSource);
        }
    }

    if (res==VK_SUCCESS || res==VK_SUBOPTIMAL_KHR) {
        if (hostLsfgFrameReady) hostLsfgLastPresentNs = desiredPresent;
        presentHostGeneratedFrames(desiredPresent);
    }
    if (res==VK_ERROR_OUT_OF_DATE_KHR||res==VK_ERROR_SURFACE_LOST_KHR||res==VK_SUBOPTIMAL_KHR) fbResized.store(true);
    else if (res!=VK_SUCCESS) rendererError(res,"present");
    currentFrame=(currentFrame+1)%MAX_FRAMES_IN_FLIGHT;
}

void VulkanRendererContext::onSurfaceResized(int w, int h) {
    std::lock_guard<std::mutex> lk(renderMutex);
    if (w==0||h==0) return;
    surfaceWidth=w; surfaceHeight=h; fbResized.store(true); dirtyCV.notify_one();
}

void VulkanRendererContext::detachSurface() {
    surfaceDetached.store(true, std::memory_order_release);
    dirtyCV.notify_all();
    { std::unique_lock<std::shared_mutex> frameLock(frameMutex); }
    vk_.DeviceWaitIdle(device);
    cleanupSwapchain();
    if (surface != VK_NULL_HANDLE) {
        vk_.DestroySurfaceKHR(instance, surface, nullptr);
        surface = VK_NULL_HANDLE;
    }
    if (window) { ANativeWindow_release(window); window = nullptr; }
}

bool VulkanRendererContext::reattachSurface(ANativeWindow* newWindow) {
    if (window) { ANativeWindow_release(window); window = nullptr; }
    window = newWindow;
    VkAndroidSurfaceCreateInfoKHR ci{};
    ci.sType  = VK_STRUCTURE_TYPE_ANDROID_SURFACE_CREATE_INFO_KHR;
    ci.window = window;
    if (vk_.CreateAndroidSurfaceKHR(instance, &ci, nullptr, &surface) != VK_SUCCESS) {
        __android_log_print(ANDROID_LOG_ERROR, "Winlator_Renderer", "reattachSurface: CreateAndroidSurface failed");
        ANativeWindow_release(window); window = nullptr;
        return false;
    }
    {
        std::unique_lock<std::shared_mutex> frameLock(frameMutex);
        try {
            createSwapchain();
            createFramebuffers();
            createCmdBufs();
            imgInFlight.assign(swapchainImages.size(), VK_NULL_HANDLE);
        } catch (...) {
            __android_log_print(ANDROID_LOG_ERROR, "Winlator_Renderer", "reattachSurface: swapchain recreate failed");
            return false;
        }

        surfaceWidth  = ANativeWindow_getWidth(window);
        surfaceHeight = ANativeWindow_getHeight(window);
        swapchainRetryPending.store(false);
        surfaceDetached.store(false, std::memory_order_release);
    }
    needsRender.store(true, std::memory_order_release);
    dirtyCV.notify_all();
    __android_log_print(ANDROID_LOG_DEBUG, "Winlator_Renderer", "reattachSurface: OK");
    return true;
}

void VulkanRendererContext::setTransform(float ox, float oy, float sx, float sy) {
    { std::lock_guard<std::mutex> lk(renderMutex); sceneOffsetX=ox;sceneOffsetY=oy;sceneScaleX=sx;sceneScaleY=sy; }
    needsRender.store(true); dirtyCV.notify_one();
}

void VulkanRendererContext::setScreenSize(int w, int h) {
    {
        std::lock_guard<std::mutex> lk(renderMutex);
        containerWidth = w; containerHeight = h;
        treeScreenW = w; treeScreenH = h;
        treeDirty = true;
    }
    needsRender.store(true); dirtyCV.notify_one();
}

void VulkanRendererContext::updatePointerPosition(short x, short y) {
    pointerX.store(x); pointerY.store(y);
    if (cursorVisible.load()) { cursorMoved.store(true); dirtyCV.notify_one(); }
}

void VulkanRendererContext::setCursorVisible(bool v) {
    cursorVisible.store(v); cursorMoved.store(true); dirtyCV.notify_one();
}

void VulkanRendererContext::updateCursorImage(void* px, short w, short h, short stride, short hotX, short hotY) {
    if (!px||w<=0||h<=0) return;
    std::lock_guard<std::mutex> lk(renderMutex);
    cursorPixels.resize((size_t)w*h);
    const size_t srcStrideBytes=(size_t)std::max((int)stride,(int)w)*4;
    const size_t rowBytes=(size_t)w*4;
    const uint8_t* src=static_cast<const uint8_t*>(px);
    uint8_t* dst=reinterpret_cast<uint8_t*>(cursorPixels.data());
    for (int y=0;y<h;y++) memcpy(dst+(size_t)y*rowBytes,src+(size_t)y*srcStrideBytes,rowBytes);
    cursorPendingW=w; cursorPendingH=h;
    cursorHotX=hotX; cursorHotY=hotY;
    isCursorImageDirty.store(true); needsRender.store(true); dirtyCV.notify_one();
}

void VulkanRendererContext::updateWindowContent(int64_t id, void* px, short w, short h, short stride, int, int) {
    if (!px||w<=0||h<=0) return;
    void* mapped=nullptr;
    {
        std::lock_guard<std::mutex> lk(renderMutex);
        WinTex& wt=texMap[id];
        if (wt.isAHB) wt={}; // The cached AHB owns the borrowed image.
        if (wt.img==VK_NULL_HANDLE || wt.w!=w || wt.h!=h) {
            if (wt.img!=VK_NULL_HANDLE) destroyWinTex(wt);
            if (!createWinTexResources(wt,w,h)) { texMap.erase(id); return; }
        }
        mapped=wt.mapped;
        retireReleasedDmaBufs();
    }
    if (!mapped) return;
    const size_t dstPitch=(size_t)w*4;
    const int32_t srcStride=stride>0?stride:w;
    uint32_t* src2=static_cast<uint32_t*>(px);
    uint8_t*  dst2=static_cast<uint8_t*>(mapped);
    for (int row=0;row<h;++row)
        memcpy(dst2+(size_t)row*dstPitch, &src2[(size_t)row*srcStride], (size_t)w*4);
    {
        std::lock_guard<std::mutex> lk(renderMutex);
        auto it=texMap.find(id);
        if (it!=texMap.end()) it->second.dirty=true;
    }
    noteProducerFrame();
    needsRender.store(true); dirtyCV.notify_one();
}

void VulkanRendererContext::updateWindowContentAHB(int64_t id, AHardwareBuffer* ahb, short, short, int, int) {
    if (!ahb) return;
    std::lock_guard<std::mutex> lk(renderMutex);
    auto cit = ahbImportCache.find(ahb);
    if (cit == ahbImportCache.end()) {
        WinTex tmp{};
        if (!importAHBToWinTex(tmp, ahb)) {
            RLOG_E("updateWindowContentAHB: import failed for id=%" PRId64, id);
            return;
        }
        AHardwareBuffer_acquire(ahb);
        ahbImportCache[ahb] = tmp;
        windowAhbs[id].push_back(ahb);
        cit = ahbImportCache.find(ahb);
        RLOG("updateWindowContentAHB: imported new AHB %p img=%p for id=%" PRId64 " (%dx%d)",
            (void*)ahb, (void*)tmp.img, id, tmp.w, tmp.h);
    }
    WinTex& src = cit->second;
    WinTex& wt  = texMap[id];
    if (!wt.isAHB && wt.img!=VK_NULL_HANDLE) destroyWinTex(wt);
    wt.img  = src.img; wt.mem  = src.mem; wt.view = src.view; wt.ds   = src.ds;
    wt.isAHB = true; wt.ahb  = ahb; wt.w = src.w; wt.h = src.h;
    wt.needsTransition = false; // The first-use layout belongs to the cached VkImage.
    retireReleasedDmaBufs();
    if (pipelineEnabled && id==pipelineTarget) pipe.accept();
    noteProducerFrame();
    needsRender.store(true); dirtyCV.notify_one();
}

bool VulkanRendererContext::updateWindowContentDmaBuf(int64_t id, int64_t key, int fd, int w, int h, int stride, int offset) {
    // Includes time waiting to acquire renderMutex as well as importing/updating the buffer.
    ScopedRendererTiming timing(dmaTiming, performanceDiagnostics.load(std::memory_order_relaxed));
    AHardwareBuffer* stand = reinterpret_cast<AHardwareBuffer*>(static_cast<uintptr_t>(0x7d000000u) + static_cast<uintptr_t>(key));
    std::lock_guard<std::mutex> lk(renderMutex);
    ++dmaUpdates;
    struct stat stat{};
    bool validFd = fd >= 0 && fstat(fd, &stat) == 0;
    if (!validFd || !valid_dma_geometry(w,h,stride,offset,maxImageDimension2D,
            stat.st_size > 0 ? (uint64_t)stat.st_size : 0)) {
        dmaDiagnostics = {};
        dmaDiagnostics.w=w; dmaDiagnostics.h=h; dmaDiagnostics.stride=stride; dmaDiagnostics.offset=offset;
        dmaDiagnostics.stage="invalid_buffer"; dmaDiagnostics.result=VK_ERROR_UNKNOWN;
        RLOG_E("updateWindowContentDmaBuf: invalid geometry %dx%d stride=%d offset=%d", w,h,stride,offset);
        ++dmaFailures; return false;
    }

    auto cit = ahbImportCache.find(stand);
    auto sit = dmaBufSrcCache.find(stand);
    if (cit == ahbImportCache.end() && sit == dmaBufSrcCache.end()) {
        dmaDiagnostics = {};
        dmaDiagnostics.w=w; dmaDiagnostics.h=h; dmaDiagnostics.stride=stride; dmaDiagnostics.offset=offset;
        WinTex tmp{};
        DmaImport result = importDmaBufToWinTex(tmp, fd, w, h, stride, offset);
        if (result == DmaImport::Ok) {
            ++dmaBufKeys[stand];
            ahbImportCache[stand] = tmp;
            windowAhbs[id].push_back(stand);
            cit = ahbImportCache.find(stand);
            RLOG("updateWindowContentDmaBuf: imported dma-buf %" PRId64 " for id=%" PRId64 " (%dx%d stride %d), sampled in place", key, id, w, h, stride);
        } else if (result == DmaImport::PitchMismatch) {
            DmaBufSrc src;
            if (!importDmaBufAsBuffer(src, fd, h, stride, offset)) {
                RLOG_E("updateWindowContentDmaBuf: buffer import failed for id=%" PRId64, id);
                ++dmaFailures; return false;
            }
            ++dmaBufKeys[stand];
            dmaBufSrcCache[stand] = src;
            windowDmaSrcs[id].push_back(stand);
            sit = dmaBufSrcCache.find(stand);
            RLOG("updateWindowContentDmaBuf: imported dma-buf %" PRId64 " for id=%" PRId64 " (%dx%d stride %d), copied each frame", key, id, w, h, stride);
        } else {
            RLOG_E("updateWindowContentDmaBuf: import failed for id=%" PRId64, id);
            ++dmaFailures; return false;
        }
    }

    WinTex& wt = texMap[id];
    if (cit != ahbImportCache.end()) {
        WinTex& src = cit->second;
        if (!wt.isAHB && wt.img!=VK_NULL_HANDLE) destroyWinTex(wt);
        wt.img  = src.img; wt.mem  = src.mem; wt.view = src.view; wt.ds   = src.ds;
        wt.isAHB = true; wt.ahb  = stand; wt.w = src.w; wt.h = src.h;
        wt.needsTransition = false;
    } else {
        // Copy path: an ordinary image of the window's own, refilled from the dma-buf on every frame.
        if (wt.isAHB) wt = {};
        if (wt.img==VK_NULL_HANDLE || wt.w!=w || wt.h!=h) {
            if (wt.img!=VK_NULL_HANDLE) destroyWinTex(wt);
            if (!createWinTexResources(wt,w,h)) { dmaDiagnostics.stage="create_copy_texture"; dmaDiagnostics.result=VK_ERROR_UNKNOWN; texMap.erase(id); ++dmaFailures; return false; }
            // createWinTexResources made a host staging buffer too; the dma-buf is the source here.
            vk_.DestroyBuffer(device,wt.stg,nullptr); vk_.FreeMemory(device,wt.stgMem,nullptr);
            wt.stg=VK_NULL_HANDLE; wt.stgMem=VK_NULL_HANDLE; wt.mapped=nullptr; wt.cap=0;
        }
        wt.stg = sit->second.buf; wt.stgBorrowed = true; wt.rowPx = sit->second.rowPx;
        wt.dirty = true;
    }
    dmaDiagnostics.stage = sit != dmaBufSrcCache.end() ? "buffer_copy" : "sampled_image";
    dmaDiagnostics.result = VK_SUCCESS;
    retireReleasedDmaBufs();
    ++dmaAccepted;
    if (pipelineEnabled && id==pipelineTarget) pipe.accept();
    noteProducerFrame();
    needsRender.store(true); dirtyCV.notify_one();
    return true;
}

void VulkanRendererContext::releaseDmaBuf(int64_t key) {
    std::lock_guard<std::mutex> lk(renderMutex);
    auto stand = reinterpret_cast<AHardwareBuffer*>(static_cast<uintptr_t>(0x7d000000u) + static_cast<uintptr_t>(key));
    if (ahbImportCache.count(stand) || dmaBufSrcCache.count(stand)) {
        releasedDmaBufs.insert(stand);
        retireReleasedDmaBufs();
        needsRender.store(true);
        dirtyCV.notify_one();
    }
}

void VulkanRendererContext::retireReleasedDmaBufs() {
    for (auto it = releasedDmaBufs.begin(); it != releasedDmaBufs.end();) {
        auto key = *it;
        auto image = ahbImportCache.find(key);
        auto source = dmaBufSrcCache.find(key);
        bool displayed = std::any_of(texMap.begin(), texMap.end(), [&](const auto& entry) {
            const auto& wt = entry.second;
            return (wt.isAHB && wt.ahb == key)
                    || (source != dmaBufSrcCache.end() && wt.stgBorrowed && wt.stg == source->second.buf);
        });
        if (displayed) { ++it; continue; }
        WinTex deferred{};
        if (image != ahbImportCache.end()) {
            deferred = image->second;
            deferred.isAHB = false;
            ahbImportCache.erase(image);
        } else if (source != dmaBufSrcCache.end()) {
            deferred.stg = source->second.buf;
            deferred.stgMem = source->second.mem;
            dmaBufSrcCache.erase(source);
        }
        if (deferred.img != VK_NULL_HANDLE || deferred.stg != VK_NULL_HANDLE) {
            deleteQueue.push_back({deferred, pendingFrameSerial ? pendingFrameSerial : submittedSerial, key});
            retirePending.store(true, std::memory_order_release);
        }
        for (auto* owners : {&windowAhbs, &windowDmaSrcs}) {
            for (auto& owner : *owners) {
                auto& keys = owner.second;
                keys.erase(std::remove(keys.begin(), keys.end(), key), keys.end());
            }
        }
        it = releasedDmaBufs.erase(it);
    }
}

void VulkanRendererContext::setRenderList(const int64_t* ids, const int* xs, const int* ys, int count) {
    std::lock_guard<std::mutex> lk(renderMutex);
    renderList.resize(count);
    for (int i=0;i<count;i++) renderList[i]={ids[i],xs[i],ys[i]};
    needsRender.store(true); dirtyCV.notify_one();
}

void VulkanRendererContext::removeWindow(int64_t id) {
    std::lock_guard<std::mutex> lk(renderMutex);
    auto it = texMap.find(id);
    if (it != texMap.end()) {
        if (!it->second.isAHB) destroyWinTex(it->second);
        else it->second = {};
        texMap.erase(it);
    }
    auto wit = windowAhbs.find(id);
    if (wit != windowAhbs.end()) {
        for (AHardwareBuffer* ahb : wit->second) {
            if (dmaBufKeys.count(ahb)) continue;
            auto cit = ahbImportCache.find(ahb);
            if (cit != ahbImportCache.end()) {
                WinTex deferred = cit->second; deferred.isAHB = false;
                deleteQueue.push_back({deferred, pendingFrameSerial ? pendingFrameSerial : submittedSerial, ahb});
                retirePending.store(true, std::memory_order_release);
                ahbImportCache.erase(cit);
            }
        }
        windowAhbs.erase(wit);
    }
    auto dit = windowDmaSrcs.find(id);
    if (dit != windowDmaSrcs.end()) {
        for (AHardwareBuffer* key : dit->second) {
            if (dmaBufKeys.count(key)) continue;
            auto sc = dmaBufSrcCache.find(key);
            if (sc == dmaBufSrcCache.end()) continue;
            WinTex deferred{};
            deferred.stg = sc->second.buf; deferred.stgMem = sc->second.mem;
            deleteQueue.push_back({deferred, pendingFrameSerial ? pendingFrameSerial : submittedSerial, nullptr});
            retirePending.store(true, std::memory_order_release);
            dmaBufSrcCache.erase(sc);
            dropDmaBufKey(key);
        }
        windowDmaSrcs.erase(dit);
    }
    retireReleasedDmaBufs();
    renderList.erase(std::remove_if(renderList.begin(),renderList.end(),
        [id](const RenderEntry& e){return e.id==id;}),renderList.end());
    needsRender.store(true); dirtyCV.notify_one();
}

void VulkanRendererContext::initRootWindow(int64_t rootId, int64_t contentId, int width, int height) {
    std::lock_guard<std::mutex> lk(renderMutex);
    rootWindowId = rootId;
    treeScreenW = width; treeScreenH = height;
    WinNode node;
    node.id = rootId; node.parentId = 0; node.contentId = contentId;
    node.x = 0; node.y = 0; node.width = width; node.height = height;
    node.mapped = true; node.viewable = true;
    windowTree[rootId] = node;
    treeDirty = true;
}

void VulkanRendererContext::createWindowNode(int64_t id, int64_t parentId, int64_t contentId,
                                              int x, int y, int width, int height) {
    std::lock_guard<std::mutex> lk(renderMutex);
    WinNode node;
    node.id = id; node.parentId = parentId; node.contentId = contentId;
    node.x = x; node.y = y; node.width = width; node.height = height;
    node.mapped = false; node.viewable = true;
    windowTree[id] = node;
    auto pit = windowTree.find(parentId);
    if (pit != windowTree.end()) pit->second.children.push_back(id);
    treeDirty = true;
}

void VulkanRendererContext::destroyWindowNode(int64_t id) {
    int64_t contentIdToFree = 0;
    {
        std::lock_guard<std::mutex> lk(renderMutex);
        auto it = windowTree.find(id);
        if (it == windowTree.end()) return;
        contentIdToFree = it->second.contentId;
        int64_t parentId = it->second.parentId;
        auto pit = windowTree.find(parentId);
        if (pit != windowTree.end()) {
            auto& ch = pit->second.children;
            ch.erase(std::remove(ch.begin(), ch.end(), id), ch.end());
        }
        windowTree.erase(it);
        treeDirty = true;
    }
    if (contentIdToFree != 0) removeWindow(contentIdToFree);
}

void VulkanRendererContext::mapWindowNode(int64_t id) {
    std::lock_guard<std::mutex> lk(renderMutex);
    auto it = windowTree.find(id);
    if (it == windowTree.end()) return;
    it->second.mapped = true;
    treeDirty = true;
    needsRender.store(true); dirtyCV.notify_one();
}

void VulkanRendererContext::unmapWindowNode(int64_t id) {
    int64_t contentIdToFree = 0;
    {
        std::lock_guard<std::mutex> lk(renderMutex);
        auto it = windowTree.find(id);
        if (it == windowTree.end()) return;
        it->second.mapped = false;
        contentIdToFree = it->second.contentId;
        treeDirty = true;
    }

    if (contentIdToFree != 0) removeWindow(contentIdToFree);
}

void VulkanRendererContext::reparentWindowNode(int64_t id, int64_t newParentId) {
    std::lock_guard<std::mutex> lk(renderMutex);
    auto it = windowTree.find(id);
    if (it == windowTree.end()) return;
    int64_t oldParentId = it->second.parentId;
    auto oldPit = windowTree.find(oldParentId);
    if (oldPit != windowTree.end()) {
        auto& ch = oldPit->second.children;
        ch.erase(std::remove(ch.begin(), ch.end(), id), ch.end());
    }
    it->second.parentId = newParentId;
    auto newPit = windowTree.find(newParentId);
    if (newPit != windowTree.end()) newPit->second.children.push_back(id);
    treeDirty = true;
}

void VulkanRendererContext::updateWindowGeometryNode(int64_t id, int64_t contentId,
                                                      int x, int y, int width, int height) {
    std::lock_guard<std::mutex> lk(renderMutex);
    auto it = windowTree.find(id);
    if (it == windowTree.end()) return;
    it->second.x = x; it->second.y = y;
    it->second.width = width; it->second.height = height;
    it->second.contentId = contentId;
    treeDirty = true;
    needsRender.store(true); dirtyCV.notify_one();
}

void VulkanRendererContext::syncChildOrder(int64_t parentId, const int64_t* orderedChildIds, int count) {
    std::lock_guard<std::mutex> lk(renderMutex);
    auto it = windowTree.find(parentId);
    if (it == windowTree.end()) return;
    it->second.children.assign(orderedChildIds, orderedChildIds + count);
    treeDirty = true;
    needsRender.store(true); dirtyCV.notify_one();
}

void VulkanRendererContext::setWindowViewable(int64_t id, bool viewable) {
    std::lock_guard<std::mutex> lk(renderMutex);
    auto it = windowTree.find(id);
    if (it == windowTree.end()) return;
    it->second.viewable = viewable;
    treeDirty = true;
}

void VulkanRendererContext::collectWindowNodes(int64_t id, int absX, int absY,
                                                std::vector<RenderEntry>& out,
                                                std::vector<std::pair<int,int>>& outSizes) {
    auto it = windowTree.find(id);
    if (it == windowTree.end()) return;
    WinNode& node = it->second;
    if (!node.mapped) return;

    int myAbsX = absX, myAbsY = absY;
    if (id != rootWindowId) {
        myAbsX = absX + node.x;
        myAbsY = absY + node.y;
        bool renderable = node.width > 1 && node.height > 1;
        if (node.viewable && renderable) {
            out.push_back({node.contentId, myAbsX, myAbsY});
            outSizes.push_back({node.width, node.height});
        }
    }
    for (int64_t childId : node.children) {
        collectWindowNodes(childId, myAbsX, myAbsY, out, outSizes);
    }
}

void VulkanRendererContext::rebuildRenderListFromTree() {
    std::vector<RenderEntry> flat;
    std::vector<std::pair<int,int>> sizes;
    collectWindowNodes(rootWindowId, 0, 0, flat, sizes);

    int start = 0;
    for (int i = (int)flat.size() - 1; i >= 0; i--) {
        if (sizes[i].first >= treeScreenW && sizes[i].second >= treeScreenH) {
            start = i;
            break;
        }
    }

    renderList.assign(flat.begin() + start, flat.end());
}

void VulkanRendererContext::cleanupAllAHBCache() {
    for (auto& [ahb, wt] : ahbImportCache) {
        if (wt.ds   != VK_NULL_HANDLE) vk_.FreeDescriptorSets(device, winTexPool, 1, &wt.ds);
        if (wt.view != VK_NULL_HANDLE) vk_.DestroyImageView(device, wt.view, nullptr);
        if (wt.img  != VK_NULL_HANDLE) vk_.DestroyImage(device, wt.img, nullptr);
        if (wt.mem  != VK_NULL_HANDLE) vk_.FreeMemory(device, wt.mem, nullptr);
        releaseAhbKey(ahb);
    }
    for (auto& [key, src] : dmaBufSrcCache) {
        if (src.buf != VK_NULL_HANDLE) vk_.DestroyBuffer(device, src.buf, nullptr);
        if (src.mem != VK_NULL_HANDLE) vk_.FreeMemory(device, src.mem, nullptr);
    }
    dmaBufSrcCache.clear(); windowDmaSrcs.clear();
    ahbImportCache.clear(); windowAhbs.clear();
    releasedDmaBufs.clear();
}

std::string VulkanRendererContext::rendererDiagnostics() {
    performanceDiagnostics.store(true, std::memory_order_relaxed);
    std::lock_guard<std::mutex> lk(renderMutex);
    VkPhysicalDeviceProperties props{};
    vk_.GetPhysicalDeviceProperties(physicalDevice,&props);
    VkPhysicalDeviceDriverProperties driverProps{};
    driverProps.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_DRIVER_PROPERTIES;
    auto properties2 = reinterpret_cast<PFN_vkGetPhysicalDeviceProperties2>(gipa(instance, "vkGetPhysicalDeviceProperties2"));
    if (properties2 && props.apiVersion >= VK_API_VERSION_1_2) {
        VkPhysicalDeviceProperties2 p2{};
        p2.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2;
        p2.pNext = &driverProps;
        properties2(physicalDevice, &p2);
    }
    char text[2048];
    snprintf(text,sizeof(text),
        "stage=%s vk_result=%d device=%s vendor=0x%x driver=0x%x api=%u.%u.%u "
        "external_fd=%d dma_buf=%d fd_properties=%d format=BGRA8(%d) size=%dx%d stride=%d offset=%d "
        "row_pitch=%llu image_bytes=%llu buffer_bytes=%lld image_types=0x%x fd_types=0x%x "
        "updates=%llu accepted=%llu failed=%llu submits=%llu presents=%llu draws=%u submit_result=%d present_result=%d "
        "custom_driver=%d driver_id=%u driver_name=%.64s driver_info=%.128s output=%ux%u present_mode=%d "
        "dma_live=%zu dma_released_displayed=%zu retired_textures=%zu "
        "renderer_failed=%d wait_stage=%s wait_result=%d stalls=%u coordination_cap=%d submission_slots=%u",
        dmaDiagnostics.stage,(int)dmaDiagnostics.result,props.deviceName,props.vendorID,props.driverVersion,
        VK_VERSION_MAJOR(props.apiVersion),VK_VERSION_MINOR(props.apiVersion),VK_VERSION_PATCH(props.apiVersion),
        hasExternalMemoryFd,hasDmaBufExtension,vk_.GetMemoryFdPropertiesKHR!=nullptr,(int)VK_FORMAT_B8G8R8A8_UNORM,
        dmaDiagnostics.w,dmaDiagnostics.h,dmaDiagnostics.stride,dmaDiagnostics.offset,
        (unsigned long long)dmaDiagnostics.rowPitch,(unsigned long long)dmaDiagnostics.imageBytes,
        (long long)dmaDiagnostics.bufferBytes,dmaDiagnostics.imageTypes,dmaDiagnostics.fdTypes,
        (unsigned long long)dmaUpdates,(unsigned long long)dmaAccepted,(unsigned long long)dmaFailures,
        (unsigned long long)rendererSubmits.load(),(unsigned long long)rendererPresents.load(),rendererDraws.load(),
        rendererSubmitResult.load(),rendererPresentResult.load(),adrenotoolsHandle!=nullptr,
        (unsigned)driverProps.driverID,driverProps.driverName,driverProps.driverInfo,
        outputWidth.load(),outputHeight.load(),actualPresentMode.load(),
        dmaBufKeys.size(),releasedDmaBufs.size(),deleteQueue.size(),
        rendererFailed.load(),rendererWaitStage.load(),rendererWaitResult.load(),rendererStalls.load(),
        coordinatedCap.load(),coordinatedCap.load() > 0 ? 1u : MAX_FRAMES_IN_FLIGHT);
    std::string snapshot(text);
    auto appendTiming = [&](const char* name, const RendererTiming& timing) {
        char part[160];
        snprintf(part,sizeof(part)," %s_calls=%llu %s_us=%llu %s_max_us=%llu",name,
            (unsigned long long)timing.calls.load(),name,(unsigned long long)timing.totalUs.load(),
            name,(unsigned long long)timing.maxUs.load());
        snapshot += part;
    };
    appendTiming("fence",fenceTiming); appendTiming("acquire",acquireTiming);
    appendTiming("submit",submitTiming); appendTiming("present",presentTiming); appendTiming("dma",dmaTiming);
    return snapshot;
}

void VulkanRendererContext::dumpRendererInfo() {
    VkPhysicalDeviceProperties props{};
    vk_.GetPhysicalDeviceProperties(physicalDevice,&props);
    __android_log_print(ANDROID_LOG_DEBUG,WLOG_TAG,"=== RENDERER INFO ===");
    __android_log_print(ANDROID_LOG_DEBUG,WLOG_TAG,
        "GPU: %s vendorID=0x%x driverVersion=0x%x apiVersion=%d.%d.%d",
        props.deviceName,props.vendorID,props.driverVersion,
        VK_VERSION_MAJOR(props.apiVersion),VK_VERSION_MINOR(props.apiVersion),VK_VERSION_PATCH(props.apiVersion));
    __android_log_print(ANDROID_LOG_DEBUG,WLOG_TAG,
        "Swapchain: %dx%d fmt=%d",swapchainExt.width,swapchainExt.height,(int)swapchainFmt);
    std::string pmList;
    for(auto pm:availablePresentModes) pmList+=std::to_string((int)pm)+" ";
    __android_log_print(ANDROID_LOG_DEBUG,WLOG_TAG,
        "SupportedPresentModes: [%s] current=%d",pmList.c_str(),(int)requestedPresentMode);
    __android_log_print(ANDROID_LOG_DEBUG,WLOG_TAG,
        "Filter: mode=%d (%s)",
        filterMode, filterMode==3?"FSR1":filterMode==2?"SGSR":filterMode==1?"NEAREST":"LINEAR");
    __android_log_print(ANDROID_LOG_DEBUG,WLOG_TAG,
        "Surface: %dx%d container: %dx%d",surfaceWidth,surfaceHeight,containerWidth,containerHeight);
    __android_log_print(ANDROID_LOG_DEBUG,WLOG_TAG,"=== END RENDERER INFO ===");
}

void VulkanRendererContext::setFilterMode(int mode) {
    auto modeName=[](int m){ return m==1?"NEAREST":m==2?"SGSR":m==3?"FSR1":"LINEAR"; };
    RLOG("setFilterMode: %d -> %d (%s->%s)", filterMode, mode, modeName(filterMode), modeName(mode));
    if (filterMode==mode) { RLOG("setFilterMode: already set, skipping"); return; }
    filterMode=mode;
    if (mode == 2 && sgsrPipeline == VK_NULL_HANDLE) createSgsrPipeline();
    if (mode == 3 && fsr1Pipeline == VK_NULL_HANDLE) createFsr1Pipeline();
    if (mode == 5 && postfxPipeline == VK_NULL_HANDLE) createPostFXPipeline();
    vk_.DeviceWaitIdle(device);
    if (sampler!=VK_NULL_HANDLE){vk_.DestroySampler(device,sampler,nullptr);sampler=VK_NULL_HANDLE;}
    createSampler();
    auto updateDS=[&](VkDescriptorSet ds, VkImageView view){
        if(ds==VK_NULL_HANDLE||view==VK_NULL_HANDLE) return;
        VkDescriptorImageInfo dii{}; dii.imageLayout=VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL;
        dii.imageView=view; dii.sampler=sampler;
        VkWriteDescriptorSet wr{}; wr.sType=VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET;
        wr.dstSet=ds; wr.dstBinding=0; wr.descriptorType=VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER;
        wr.descriptorCount=1; wr.pImageInfo=&dii;
        vk_.UpdateDescriptorSets(device,1,&wr,0,nullptr);
    };
    for (auto& [id,wt]:texMap) updateDS(wt.ds, wt.view);
    for (auto& [ahb,wt]:ahbImportCache) updateDS(wt.ds, wt.view);
    if (cursorDS!=VK_NULL_HANDLE&&cursorView!=VK_NULL_HANDLE) updateDS(cursorDS, cursorView);
    needsRender.store(true); dirtyCV.notify_one();
}

void VulkanRendererContext::setStretchMode(int mode) {
    RLOG("setStretchMode: %d -> %d", stretchMode, mode);
    if (stretchMode == mode) return;
    stretchMode = mode;
    if (mode == 1 && stretchPipeline == VK_NULL_HANDLE) createStretchPipeline();
    needsRender.store(true); dirtyCV.notify_one();
}

void VulkanRendererContext::setSwapRB(bool enabled) {
    if (swapRB == enabled) return;
    swapRB = enabled;
    RLOG("setSwapRB: %d", (int)swapRB);
}

void VulkanRendererContext::setPresentMode(VkPresentModeKHR mode) {
    bool supported = false;
    for (auto pm : availablePresentModes) if (pm == mode) { supported = true; break; }
    VkPresentModeKHR target = supported ? mode : VK_PRESENT_MODE_FIFO_KHR;
    RLOG("setPresentMode: requested=%d supported=%d -> applying=%d",(int)mode,(int)supported,(int)target);
    if (requestedPresentMode==target) { RLOG("setPresentMode: already set, skipping"); return; }
    requestedPresentMode=target;
    fbResized.store(true); dirtyCV.notify_one();
}

std::vector<int> VulkanRendererContext::getSupportedPresentModes() const {
    std::vector<int> out;
    for (auto pm:availablePresentModes) out.push_back((int)pm);
    return out;
}

void VulkanRendererContext::setCustomScissor(int x, int y, int w, int h) {
    std::lock_guard<std::mutex> lk(renderMutex);
    customScissor  = {{x, y}, {(uint32_t)std::max(0, w), (uint32_t)std::max(0, h)}};
    hasCustomScissor = true;
    needsRender.store(true); dirtyCV.notify_one();
}

void VulkanRendererContext::clearCustomScissor() {
    std::lock_guard<std::mutex> lk(renderMutex);
    hasCustomScissor = false;
    needsRender.store(true); dirtyCV.notify_one();
}

#pragma GCC diagnostic pop


void VulkanRendererContext::setPipelineTarget(int64_t id) {
    if (!pipelineEnabled) return;
    std::lock_guard<std::mutex> lk(renderMutex);
    if (id!=pipelineTarget) {pipelineTarget=id;++pipelineEpoch;pipe={};}
}

std::string VulkanRendererContext::pipelineDiagnostics() {
    std::lock_guard<std::mutex> lk(renderMutex);
    bool available=displayTimingEnabled && displayFeedback.complete && displayFeedback.records>0 &&
        (displayTimingResult.load()==VK_SUCCESS || displayTimingResult.load()==VK_INCOMPLETE);
    char text[512];
    snprintf(text,sizeof(text),"pipe_accepted=%llu pipe_unique=%llu pipe_repeats=%llu pipe_skipped=%llu pipe_android_queued=%llu pipe_displayed=%lld pipe_display_available=%d pipe_display_result=%d",
        (unsigned long long)pipe.accepted,(unsigned long long)pipe.unique,(unsigned long long)pipe.repeats,
        (unsigned long long)pipe.skipped,(unsigned long long)pipe.androidQueued,
        available?(long long)displayFeedback.records:-1LL,available?1:0,displayTimingResult.load());
    return text;
}

void VulkanRendererContext::pollDisplayTiming() {
    std::shared_lock<std::shared_mutex> frameLock(frameMutex);
    if (surfaceDetached.load()) return;
    uint64_t now=(uint64_t)std::chrono::duration_cast<std::chrono::nanoseconds>(std::chrono::steady_clock::now().time_since_epoch()).count();
    if (!getPastTiming || swapchain==VK_NULL_HANDLE || now-lastDisplayPollNs<200000000ULL) return;
    lastDisplayPollNs=now;
    uint32_t count=0;
    VkResult result=getPastTiming(device,swapchain,&count,nullptr);
    if (result!=VK_SUCCESS || count==0) {displayTimingResult.store(result);return;}
    count=std::min(count,256u);
    std::vector<VkPastPresentationTimingGOOGLE> timings(count);
    result=getPastTiming(device,swapchain,&count,timings.data());
    displayTimingResult.store(result);
    if (result!=VK_SUCCESS && result!=VK_INCOMPLETE) return;
    std::lock_guard<std::mutex> lk(renderMutex);
    std::sort(timings.begin(),timings.begin()+count,[](const auto& a,const auto& b){return a.presentID<b.presentID;});
    uint64_t latestActual = 0;
    for(uint32_t i=0;i<count;i++) {
        if(timings[i].actualPresentTime>0) displayFeedback.record(timings[i].presentID);
        if(timings[i].actualPresentTime>latestActual) latestActual=timings[i].actualPresentTime;
    }
    if (latestActual != 0) cadencePhaseNs = (int64_t)latestActual;
}
