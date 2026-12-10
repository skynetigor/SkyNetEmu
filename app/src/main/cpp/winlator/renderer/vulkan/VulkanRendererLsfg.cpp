#include "VulkanRendererContext.h"
#include "lsfg/vkr_lsfg.h"
#include "lsfg/lsfg_dll.h"
#include "lsfg/vkr_zerofg.h"

#include <android/log.h>
#include <algorithm>
#include <cmath>
#include <cstring>
#include <time.h>
#include <mutex>
#include <string>
#include <vector>

namespace {
constexpr const char* kLogTag = "Winlator_Renderer";

// Engine ids carried from Java (frameGenEngine): 0 = Lossless Scaling (LSFG), 1 = ZeroFG. Unknown ids mean LSFG.
// The ONE place the engine is chosen.
constexpr int kEngineZeroFg = 1;
// ZeroFG area cap: generating above this costs more than the picture gains (spike: 3.6 to 4.9 ms at 2400x1504,
// 1.3 to 1.6 ms at 1280x800). 1920x1200 = 2,304,000 pixels.
constexpr uint64_t kZeroFgMaxPixels = 1920ull * 1200ull;

bool selectEngine(int engineId) {
    return engineId == kEngineZeroFg;
}

void destroyImage(VkTable& vk, VkDevice device, VkImage& image, VkDeviceMemory& memory, VkImageView& view) {
    if (view != VK_NULL_HANDLE) vk.DestroyImageView(device, view, nullptr);
    if (image != VK_NULL_HANDLE) vk.DestroyImage(device, image, nullptr);
    if (memory != VK_NULL_HANDLE) vk.FreeMemory(device, memory, nullptr);
    view = VK_NULL_HANDLE;
    image = VK_NULL_HANDLE;
    memory = VK_NULL_HANDLE;
}
}

void VulkanRendererContext::configureHostFrameGeneration(bool enabled, uint32_t multiplier, float flow,
    float refreshHz, const std::string& dllPath, const std::string& cachePath, int engineId) {
    std::lock_guard<std::mutex> lk(renderMutex);
    bool zero = selectEngine(engineId);
    // ZeroFG needs no Lossless.dll; LSFG does.
    bool requested = enabled && multiplier >= 2 && !cachePath.empty() && (zero || !dllPath.empty());
    uint32_t selectedMultiplier = multiplier < 2 ? 2 : std::min(multiplier, 4u);
    zero = zero && requested;
    bool rebuild = hostLsfgRequested != requested ||
        (requested && hostLsfgMultiplier != selectedMultiplier) ||
        (requested && hostFgZero != zero);
    hostFgZero = zero;
    if (requested && !hostFgEngineLogged) {
        hostFgEngineLogged = true;
        __android_log_print(ANDROID_LOG_INFO, "ZeroFG", "frame generation engine: %s", zero ? "zerofg" : "lsfg");
    }
    hostLsfgRequested = requested;
    hostLsfgMultiplier = selectedMultiplier;
    hostLsfgFlow = std::max(0.25f, std::min(flow, 1.0f));
    hostLsfgRefresh = refreshHz >= 30.f && refreshHz <= 240.f ? refreshHz : 120.f;
    hostLsfgDll = dllPath;
    hostLsfgCache = cachePath;
    if (rebuild) {
        fbResized.store(true);
        dirtyCV.notify_one();
    }
}

void VulkanRendererContext::noteHostSourceFrame() {
    hostLsfgSourceFrames.fetch_add(1, std::memory_order_relaxed);
}

void VulkanRendererContext::destroyHostFrameGenerationResources() {
    hostLsfgFrameReady = false;
    hostLsfgGenerations = 0;
    hostLsfgExtraCount = 0;
    for (auto fb : hostLsfgFramebuffer) if (fb != VK_NULL_HANDLE) vk_.DestroyFramebuffer(device, fb, nullptr);
    hostLsfgFramebuffer.clear();
    if (hostLsfg) {
        vkr_lsfg_reset(hostLsfg);
        vkr_lsfg_forget_targets(hostLsfg);
    }
    if (hostZeroFg) {
        vkr_zerofg_reset(hostZeroFg);
        vkr_zerofg_forget_targets(hostZeroFg);
    }
    for (uint32_t i = 0; i < MAX_FRAMES_IN_FLIGHT; i++)
        destroyImage(vk_, device, hostLsfgSourceImage[i], hostLsfgSourceMemory[i], hostLsfgSourceView[i]);
    for (uint32_t i = 0; i < HOST_LSFG_MAX_GENERATIONS; i++) {
        destroyImage(vk_, device, hostLsfgGenImage[i], hostLsfgGenMemory[i], hostLsfgGenView[i]);
    }
    for (auto& frame : hostLsfgGenAvail) {
        for (auto& semaphore : frame) {
            if (semaphore != VK_NULL_HANDLE) vk_.DestroySemaphore(device, semaphore, nullptr);
            semaphore = VK_NULL_HANDLE;
        }
    }
    hostLsfgBatchFence = VK_NULL_HANDLE;
    hostLsfgLastPresentNs = 0;
    hostLsfgPresentStepNs = 0;
    if (hostLsfgRenderPass != VK_NULL_HANDLE) {
        vk_.DestroyRenderPass(device, hostLsfgRenderPass, nullptr);
        hostLsfgRenderPass = VK_NULL_HANDLE;
    }
    hostLsfgExtent = {};
    hostLsfgSceneExtent = {};
}

bool VulkanRendererContext::createHostLsfgImage(VkExtent2D extent, VkImage& image,
                                                    VkDeviceMemory& memory, VkImageView& view) {
    VkImageCreateInfo ii{};
    ii.sType = VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO;
    ii.imageType = VK_IMAGE_TYPE_2D;
    ii.format = swapchainFmt;
    ii.extent = {extent.width, extent.height, 1};
    ii.mipLevels = 1;
    ii.arrayLayers = 1;
    ii.samples = VK_SAMPLE_COUNT_1_BIT;
    ii.tiling = VK_IMAGE_TILING_OPTIMAL;
    ii.usage = VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_STORAGE_BIT |
        VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT;
    ii.initialLayout = VK_IMAGE_LAYOUT_UNDEFINED;
    if (vk_.CreateImage(device, &ii, nullptr, &image) != VK_SUCCESS) return false;
    VkMemoryRequirements req{};
    vk_.GetImageMemoryRequirements(device, image, &req);
    VkMemoryAllocateInfo ai{};
    ai.sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO;
    ai.allocationSize = req.size;
    ai.memoryTypeIndex = findMemType(req.memoryTypeBits, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
    if (vk_.AllocateMemory(device, &ai, nullptr, &memory) != VK_SUCCESS) {
        vk_.DestroyImage(device, image, nullptr);
        image = VK_NULL_HANDLE;
        return false;
    }
    vk_.BindImageMemory(device, image, memory, 0);
    VkImageViewCreateInfo vi{};
    vi.sType = VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO;
    vi.image = image;
    vi.viewType = VK_IMAGE_VIEW_TYPE_2D;
    vi.format = swapchainFmt;
    vi.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
    if (vk_.CreateImageView(device, &vi, nullptr, &view) != VK_SUCCESS) {
        destroyImage(vk_, device, image, memory, view);
        return false;
    }
    return true;
}

bool VulkanRendererContext::ensureHostFrameGeneration() {
    hostLsfgFrameReady = false;
    hostLsfgGenerations = 0;
    hostLsfgExtraCount = 0;
    std::string dll;
    std::string cache;
    uint32_t multiplier = 2;
    float flow = 1.f;
    float refresh = 120.f;
    bool requested = false;
    VkExtent2D extent = swapchainExt;
    VkExtent2D sceneExtent = swapchainExt;
    {
        std::lock_guard<std::mutex> lk(renderMutex);
        requested = hostLsfgRequested;
        dll = hostLsfgDll;
        cache = hostLsfgCache;
        multiplier = hostLsfgMultiplier;
        flow = hostLsfgFlow;
        refresh = hostLsfgRefresh;
        if (hostLsfgCanScale && vk_.CmdBlitImage &&
            containerWidth > 0 && containerHeight > 0 && extent.width > 0 && extent.height > 0) {
            bool rotated = surfaceTransform == VK_SURFACE_TRANSFORM_ROTATE_90_BIT_KHR ||
                surfaceTransform == VK_SURFACE_TRANSFORM_ROTATE_270_BIT_KHR;
            auto guestW = static_cast<uint32_t>(rotated ? containerHeight : containerWidth);
            auto guestH = static_cast<uint32_t>(rotated ? containerWidth : containerHeight);
            // Keep the output aspect ratio and avoid processing pixels created by panel upscaling.
            double scale = std::min(1.0, std::max(static_cast<double>(guestW) / extent.width,
                static_cast<double>(guestH) / extent.height));
            extent.width = std::max(1u, static_cast<uint32_t>(std::ceil(extent.width * scale)));
            extent.height = std::max(1u, static_cast<uint32_t>(std::ceil(extent.height * scale)));
            if (filterMode <= 1) sceneExtent = extent;
        }
        // ZeroFG: generate at the game's canvas (above), never above the area cap. The compositor scales the
        // generated frame to the panel as it does for real frames, so a smaller extent only lowers the cost.
        if (hostFgZero && hostLsfgCanScale && vk_.CmdBlitImage && extent.width > 0 && extent.height > 0) {
            uint64_t pixels = static_cast<uint64_t>(extent.width) * extent.height;
            if (pixels > kZeroFgMaxPixels) {
                double capScale = std::sqrt(static_cast<double>(kZeroFgMaxPixels) / static_cast<double>(pixels));
                extent.width = std::max(1u, static_cast<uint32_t>(extent.width * capScale));
                extent.height = std::max(1u, static_cast<uint32_t>(extent.height * capScale));
                if (filterMode <= 1) sceneExtent = extent;
            }
        }
    }
    if (!requested || !hostLsfgDeviceReady || !hostLsfgQueueCompute || !swapchainTransferDst ||
        swapchain == VK_NULL_HANDLE)
        return false;
    if (swapchainFmt != VK_FORMAT_R8G8B8A8_UNORM || swapchainExt.width == 0 || swapchainExt.height == 0)
        return false;

    if (!hostLsfgDispatchReady) {
        if (!vkd_init_from_gipa(gipa) || !vkd_load_instance(instance)) return false;
        hostLsfgDispatchReady = true;
    }
    bool zero = false;
    {
        std::lock_guard<std::mutex> lk(renderMutex);
        zero = hostFgZero;
    }
    if (zero && !hostZeroFg) {
        if (!hostSync2) {
            __android_log_print(ANDROID_LOG_ERROR, "ZeroFG", "synchronization2 is not enabled on this device: ZeroFG cannot run, real frames only");
            hostFgUnavailable.store(true);
            std::lock_guard<std::mutex> lk(renderMutex);
            hostLsfgRequested = false;
            return false;
        }
        hostZeroFg = vkr_zerofg_create(instance, physicalDevice, device, gipa, hostSync2, hostLsfgFloat16);
        if (!hostZeroFg) {
            __android_log_print(ANDROID_LOG_ERROR, "ZeroFG", "engine create failed: real frames only");
            hostFgUnavailable.store(true);
            std::lock_guard<std::mutex> lk(renderMutex);
            hostLsfgRequested = false;
            return false;
        }
    }
    if (zero && vkr_zerofg_unavailable(hostZeroFg)) {
        hostFgUnavailable.store(true);
        return false;
    }
    if (zero) {
        vkr_zerofg_configure(hostZeroFg, multiplier, 0, refresh);
        vkr_zerofg_set_refresh_rate(hostZeroFg, refresh);
    }
    if (!zero && !hostLsfg) {
        LsfgStatus built = lsfg_build_cache(dll.c_str(), cache.c_str(), hostLsfgFloat16);
        if (built != LSFG_OK) {
            __android_log_print(ANDROID_LOG_ERROR, kLogTag, "host LSFG cache build failed: %d", (int)built);
            std::lock_guard<std::mutex> lk(renderMutex);
            hostLsfgRequested = false;
            return false;
        }
        hostLsfg = vkr_lsfg_create(device, physicalDevice, cache.c_str(), hostLsfgFloat16);
        if (!hostLsfg) {
            __android_log_print(ANDROID_LOG_ERROR, kLogTag, "host LSFG engine create failed");
            std::lock_guard<std::mutex> lk(renderMutex);
            hostLsfgRequested = false;
            return false;
        }
    }
    if (!zero) {
        vkr_lsfg_configure(hostLsfg, multiplier, 0, flow, refresh);
        vkr_lsfg_set_refresh_rate(hostLsfg, refresh);
    }

    if (hostLsfgExtent.width != extent.width || hostLsfgExtent.height != extent.height ||
        hostLsfgSceneExtent.width != sceneExtent.width || hostLsfgSceneExtent.height != sceneExtent.height ||
        hostLsfgRenderPass == VK_NULL_HANDLE || hostLsfgFramebuffer.size() != MAX_FRAMES_IN_FLIGHT) {
        destroyHostFrameGenerationResources();
        hostLsfgExtent = extent;
        hostLsfgSceneExtent = sceneExtent;
        __android_log_print(ANDROID_LOG_INFO, kLogTag, "Host LSFG interpolation %ux%u, display %ux%u, timing %s",
            extent.width, extent.height, swapchainExt.width, swapchainExt.height,
            displayTimingEnabled ? "available" : "unavailable");

        VkAttachmentDescription att{};
        att.format = swapchainFmt;
        att.samples = VK_SAMPLE_COUNT_1_BIT;
        att.loadOp = VK_ATTACHMENT_LOAD_OP_CLEAR;
        att.storeOp = VK_ATTACHMENT_STORE_OP_STORE;
        att.stencilLoadOp = VK_ATTACHMENT_LOAD_OP_DONT_CARE;
        att.stencilStoreOp = VK_ATTACHMENT_STORE_OP_DONT_CARE;
        att.initialLayout = VK_IMAGE_LAYOUT_UNDEFINED;
        att.finalLayout = VK_IMAGE_LAYOUT_GENERAL;
        VkAttachmentReference ref{0, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL};
        VkSubpassDescription sub{};
        sub.pipelineBindPoint = VK_PIPELINE_BIND_POINT_GRAPHICS;
        sub.colorAttachmentCount = 1;
        sub.pColorAttachments = &ref;
        VkSubpassDependency dep{};
        dep.srcSubpass = VK_SUBPASS_EXTERNAL;
        dep.dstSubpass = 0;
        dep.srcStageMask = VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT;
        dep.dstStageMask = VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT;
        dep.dstAccessMask = VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT;
        VkRenderPassCreateInfo rp{};
        rp.sType = VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO;
        rp.attachmentCount = 1;
        rp.pAttachments = &att;
        rp.subpassCount = 1;
        rp.pSubpasses = &sub;
        rp.dependencyCount = 1;
        rp.pDependencies = &dep;
        if (vk_.CreateRenderPass(device, &rp, nullptr, &hostLsfgRenderPass) != VK_SUCCESS) return false;

        for (uint32_t i = 0; i < HOST_LSFG_MAX_GENERATIONS; i++) {
            if (!createHostLsfgImage(extent, hostLsfgGenImage[i], hostLsfgGenMemory[i], hostLsfgGenView[i]))
                return false;
        }
        for (uint32_t i = 0; i < MAX_FRAMES_IN_FLIGHT; i++) {
            if (!createHostLsfgImage(sceneExtent, hostLsfgSourceImage[i], hostLsfgSourceMemory[i], hostLsfgSourceView[i]))
                return false;
            VkFramebufferCreateInfo fb{};
            fb.sType = VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO;
            fb.renderPass = hostLsfgRenderPass;
            fb.attachmentCount = 1;
            fb.pAttachments = &hostLsfgSourceView[i];
            fb.width = sceneExtent.width;
            fb.height = sceneExtent.height;
            fb.layers = 1;
            VkFramebuffer framebuffer = VK_NULL_HANDLE;
            if (vk_.CreateFramebuffer(device, &fb, nullptr, &framebuffer) != VK_SUCCESS) return false;
            hostLsfgFramebuffer.push_back(framebuffer);
        }
    }

    if (zero ? !vkr_zerofg_prepare(hostZeroFg, extent.width, extent.height, swapchainFmt)
             : !vkr_lsfg_prepare(hostLsfg, extent.width, extent.height, swapchainFmt)) {
        if (zero && vkr_zerofg_unavailable(hostZeroFg)) hostFgUnavailable.store(true);
        return false;
    }

    VkSemaphoreCreateInfo si{};
    si.sType = VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO;
    for (auto& frame : hostLsfgGenAvail) {
        for (auto& semaphore : frame) {
            if (semaphore == VK_NULL_HANDLE &&
                vk_.CreateSemaphore(device, &si, nullptr, &semaphore) != VK_SUCCESS) return false;
        }
    }
    uint32_t capacity = swapchainImages.size() > 1
        ? std::min(static_cast<uint32_t>(swapchainImages.size() - 1), HOST_LSFG_MAX_GENERATIONS)
        : 0;
    hostLsfgGenerations = zero
        ? vkr_zerofg_plan(hostZeroFg, capacity, hostLsfgSourceFrames.load(std::memory_order_relaxed))
        : vkr_lsfg_plan(hostLsfg, capacity, hostLsfgSourceFrames.load(std::memory_order_relaxed));
    if (hostLsfgGenerations > HOST_LSFG_MAX_GENERATIONS) hostLsfgGenerations = HOST_LSFG_MAX_GENERATIONS;
    hostLsfgFrameReady = true;
    return true;
}

void VulkanRendererContext::copyHostFrameToSwapchain(VkCommandBuffer cb, VkImage source,
                                                      VkExtent2D extent, uint32_t imgIdx) {
    VkImageMemoryBarrier toDst{};
    toDst.sType = VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER;
    toDst.srcQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
    toDst.dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
    toDst.image = swapchainImages[imgIdx];
    toDst.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
    toDst.oldLayout = VK_IMAGE_LAYOUT_UNDEFINED;
    toDst.newLayout = VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL;
    toDst.dstAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT;
    vk_.CmdPipelineBarrier(cb, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT,
        0, 0, nullptr, 0, nullptr, 1, &toDst);

    if (extent.width == swapchainExt.width && extent.height == swapchainExt.height) {
        VkImageCopy region{};
        region.srcSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
        region.dstSubresource = region.srcSubresource;
        region.extent = {swapchainExt.width, swapchainExt.height, 1};
        vk_.CmdCopyImage(cb, source, VK_IMAGE_LAYOUT_GENERAL, swapchainImages[imgIdx],
            VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, &region);
    } else {
        VkImageBlit region{};
        region.srcSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
        region.dstSubresource = region.srcSubresource;
        region.srcOffsets[1] = {static_cast<int32_t>(extent.width),
            static_cast<int32_t>(extent.height), 1};
        region.dstOffsets[1] = {static_cast<int32_t>(swapchainExt.width),
            static_cast<int32_t>(swapchainExt.height), 1};
        vk_.CmdBlitImage(cb, source, VK_IMAGE_LAYOUT_GENERAL, swapchainImages[imgIdx],
            VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, &region, VK_FILTER_LINEAR);
    }

    VkImageMemoryBarrier toPresent = toDst;
    toPresent.oldLayout = VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL;
    toPresent.newLayout = VK_IMAGE_LAYOUT_PRESENT_SRC_KHR;
    toPresent.srcAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT;
    toPresent.dstAccessMask = 0;
    vk_.CmdPipelineBarrier(cb, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT,
        0, 0, nullptr, 0, nullptr, 1, &toPresent);
}

void VulkanRendererContext::recordHostFrameGeneration(VkCommandBuffer cb, uint32_t imgIdx) {
    if (!hostLsfgFrameReady || currentFrame >= hostLsfgFramebuffer.size()) return;
    if (hostFgZero && hostZeroFg) {
        vkr_zerofg_process(hostZeroFg, cb, hostLsfgSourceImage[currentFrame], hostLsfgSceneExtent, hostLsfgExtent,
            hostLsfgGenerations);
        for (uint32_t generation = 0; generation < hostLsfgGenerations; generation++) {
            vkr_zerofg_generate_into(hostZeroFg, cb, generation, generation, hostLsfgGenImage[generation],
                hostLsfgGenView[generation], hostLsfgExtent.width, hostLsfgExtent.height);
        }
    } else {
        vkr_lsfg_process(hostLsfg, cb, hostLsfgSourceImage[currentFrame], hostLsfgSceneExtent, hostLsfgExtent,
            hostLsfgGenerations);
        for (uint32_t generation = 0; generation < hostLsfgGenerations; generation++) {
            vkr_lsfg_generate_into(hostLsfg, cb, generation, generation, hostLsfgGenImage[generation],
                hostLsfgGenView[generation], hostLsfgExtent.width, hostLsfgExtent.height);
        }
    }
    for (uint32_t slot = 0; slot <= hostLsfgExtraCount; ++slot) {
        bool generated = slot < hostLsfgGenerations;
        VkImage source = generated ? hostLsfgGenImage[slot] : hostLsfgSourceImage[currentFrame];
        uint32_t target = slot == 0 ? imgIdx : hostLsfgExtraIndex[slot - 1];
        copyHostFrameToSwapchain(cb, source, generated ? hostLsfgExtent : hostLsfgSceneExtent, target);
    }
}

void VulkanRendererContext::acquireHostGeneratedFrames() {
    if (displayTimingEnabled && hostLsfgLastPresentNs > 0) {
        timespec mono{};
        clock_gettime(CLOCK_MONOTONIC, &mono);
        int64_t now = mono.tv_sec * 1000000000LL + mono.tv_nsec;
        int64_t sourceInterval = producerIntervalNs.load(std::memory_order_relaxed);
        if (sourceInterval > 0 && hostLsfgLastPresentNs > now + sourceInterval) {
            hostLsfgGenerations = 0;
            return;
        }
    }
    for (uint32_t i = 0; i < hostLsfgGenerations; ++i) {
        VkResult result = vk_.AcquireNextImageKHR(device, swapchain, 0,
            hostLsfgGenAvail[currentFrame][i], VK_NULL_HANDLE, &hostLsfgExtraIndex[i]);
        if (result != VK_SUCCESS && result != VK_SUBOPTIMAL_KHR) {
            if (result != VK_NOT_READY && result != VK_TIMEOUT) fbResized.store(true);
            break;
        }
        ++hostLsfgExtraCount;
        if (result == VK_SUBOPTIMAL_KHR) fbResized.store(true);
    }
    hostLsfgGenerations = hostLsfgExtraCount;
}

int64_t VulkanRendererContext::hostFrameDesiredPresentTime() {
    if (!hostLsfgFrameReady || !displayTimingEnabled) return 0;
    timespec mono{};
    clock_gettime(CLOCK_MONOTONIC, &mono);
    int64_t now = mono.tv_sec * 1000000000LL + mono.tv_nsec;
    int64_t vsync = vsyncPeriodNs();
    if (hostLsfgExtraCount == 0) {
        hostLsfgPresentStepNs = 0;
        return hostLsfgLastPresentNs > now ? hostLsfgLastPresentNs + vsync : 0;
    }

    int64_t sourceInterval = producerIntervalNs.load(std::memory_order_relaxed);
    if (sourceInterval == 0) sourceInterval = 2 * vsync * (hostLsfgExtraCount + 1);
    hostLsfgPresentStepNs = std::clamp(sourceInterval / (hostLsfgExtraCount + 1), vsync, 8 * vsync);
    // Keep an unrounded timeline so non-integer refresh ratios do not build a queue.
    int64_t earliest = now + std::min(hostLsfgPresentStepNs, 3 * vsync);
    return std::max(earliest, hostLsfgLastPresentNs + hostLsfgPresentStepNs);
}

int64_t VulkanRendererContext::hostFrameScanoutTime(int64_t due) const {
    if (due <= 0) return 0;
    int64_t vsync = vsyncPeriodNs();
    int64_t phase = cadencePhaseNs % vsync;
    return ((due - phase + vsync / 2) / vsync) * vsync + phase;
}

void VulkanRendererContext::presentHostGeneratedFrames(int64_t firstTime) {
    for (uint32_t i = 0; i < hostLsfgExtraCount; ++i) {
        auto image = hostLsfgExtraIndex[i];
        VkPresentInfoKHR present{};
        present.sType = VK_STRUCTURE_TYPE_PRESENT_INFO_KHR;
        present.waitSemaphoreCount = 1;
        present.pWaitSemaphores = &renderDoneSems[image];
        present.swapchainCount = 1;
        present.pSwapchains = &swapchain;
        present.pImageIndices = &image;
        int64_t due = firstTime > 0 ? firstTime + (i + 1) * hostLsfgPresentStepNs : 0;
        VkPresentTimeGOOGLE time{nextDisplayId++, static_cast<uint64_t>(hostFrameScanoutTime(due))};
        VkPresentTimesInfoGOOGLE timing{};
        timing.sType = VK_STRUCTURE_TYPE_PRESENT_TIMES_INFO_GOOGLE;
        if (due > 0) {
            timing.swapchainCount = 1;
            timing.pTimes = &time;
            present.pNext = &timing;
        }
        VkResult result = vk_.QueuePresentKHR(graphicsQueue, &present);
        if (result != VK_SUCCESS && result != VK_SUBOPTIMAL_KHR) {
            fbResized.store(true);
            return;
        }
        if (result == VK_SUBOPTIMAL_KHR) fbResized.store(true);
        hostLsfgLastPresentNs = due;
        ++rendererPresents;
    }
}
