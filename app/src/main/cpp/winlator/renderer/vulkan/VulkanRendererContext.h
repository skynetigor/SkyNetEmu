#pragma once
#include <vulkan/vulkan.h>
#include <list>
#include <cstddef>
#include <vulkan/vulkan_android.h>

#include <string>

#include "view_transformation.hpp"
#include "xform.hpp"
#include "RendererTiming.h"
#include "FramePipelineCounters.h"

struct VkTable {

    PFN_vkCreateInstance CreateInstance;

    PFN_vkDestroyInstance DestroyInstance;
    PFN_vkEnumeratePhysicalDevices EnumeratePhysicalDevices;
    PFN_vkGetPhysicalDeviceProperties GetPhysicalDeviceProperties;
    PFN_vkGetPhysicalDeviceMemoryProperties GetPhysicalDeviceMemoryProperties;
    PFN_vkGetPhysicalDeviceSurfaceCapabilitiesKHR GetPhysicalDeviceSurfaceCapabilitiesKHR;
    PFN_vkGetPhysicalDeviceSurfaceFormatsKHR GetPhysicalDeviceSurfaceFormatsKHR;
    PFN_vkGetPhysicalDeviceSurfacePresentModesKHR GetPhysicalDeviceSurfacePresentModesKHR;
    PFN_vkGetPhysicalDeviceQueueFamilyProperties GetPhysicalDeviceQueueFamilyProperties;
    PFN_vkGetPhysicalDeviceSurfaceSupportKHR GetPhysicalDeviceSurfaceSupportKHR;
    PFN_vkCreateDevice CreateDevice;
    PFN_vkDestroySurfaceKHR DestroySurfaceKHR;
    PFN_vkCreateAndroidSurfaceKHR CreateAndroidSurfaceKHR;

    PFN_vkGetDeviceProcAddr GetDeviceProcAddr;
    PFN_vkDestroyDevice DestroyDevice;
    PFN_vkGetDeviceQueue GetDeviceQueue;
    PFN_vkDeviceWaitIdle DeviceWaitIdle;
    PFN_vkCreateSwapchainKHR CreateSwapchainKHR;
    PFN_vkDestroySwapchainKHR DestroySwapchainKHR;
    PFN_vkGetSwapchainImagesKHR GetSwapchainImagesKHR;
    PFN_vkAcquireNextImageKHR AcquireNextImageKHR;
    PFN_vkQueuePresentKHR QueuePresentKHR;
    PFN_vkQueueSubmit QueueSubmit;
    PFN_vkCreateRenderPass CreateRenderPass;
    PFN_vkDestroyRenderPass DestroyRenderPass;
    PFN_vkCreateFramebuffer CreateFramebuffer;
    PFN_vkDestroyFramebuffer DestroyFramebuffer;
    PFN_vkCreateImageView CreateImageView;
    PFN_vkDestroyImageView DestroyImageView;
    PFN_vkCreateImage CreateImage;
    PFN_vkDestroyImage DestroyImage;
    PFN_vkCreateBuffer CreateBuffer;
    PFN_vkDestroyBuffer DestroyBuffer;
    PFN_vkAllocateMemory AllocateMemory;
    PFN_vkFreeMemory FreeMemory;
    PFN_vkMapMemory MapMemory;
    PFN_vkFlushMappedMemoryRanges FlushMappedMemoryRanges;
    PFN_vkBindBufferMemory BindBufferMemory;
    PFN_vkBindImageMemory BindImageMemory;
    PFN_vkGetBufferMemoryRequirements GetBufferMemoryRequirements;
    PFN_vkGetImageMemoryRequirements GetImageMemoryRequirements;
    PFN_vkCreateDescriptorSetLayout CreateDescriptorSetLayout;
    PFN_vkDestroyDescriptorSetLayout DestroyDescriptorSetLayout;
    PFN_vkCreateDescriptorPool CreateDescriptorPool;
    PFN_vkDestroyDescriptorPool DestroyDescriptorPool;
    PFN_vkAllocateDescriptorSets AllocateDescriptorSets;
    PFN_vkFreeDescriptorSets FreeDescriptorSets;
    PFN_vkUpdateDescriptorSets UpdateDescriptorSets;
    PFN_vkCreatePipelineLayout CreatePipelineLayout;
    PFN_vkDestroyPipelineLayout DestroyPipelineLayout;
    PFN_vkCreateShaderModule CreateShaderModule;
    PFN_vkDestroyShaderModule DestroyShaderModule;
    PFN_vkCreateGraphicsPipelines CreateGraphicsPipelines;
    PFN_vkDestroyPipeline DestroyPipeline;
    PFN_vkCreateCommandPool CreateCommandPool;
    PFN_vkDestroyCommandPool DestroyCommandPool;
    PFN_vkAllocateCommandBuffers AllocateCommandBuffers;
    PFN_vkFreeCommandBuffers FreeCommandBuffers;
    PFN_vkBeginCommandBuffer BeginCommandBuffer;
    PFN_vkEndCommandBuffer EndCommandBuffer;
    PFN_vkResetCommandBuffer ResetCommandBuffer;
    PFN_vkCmdBeginRenderPass CmdBeginRenderPass;
    PFN_vkCmdEndRenderPass CmdEndRenderPass;
    PFN_vkCmdBindPipeline CmdBindPipeline;
    PFN_vkCmdBindDescriptorSets CmdBindDescriptorSets;
    PFN_vkCmdDraw CmdDraw;
    PFN_vkCmdPushConstants CmdPushConstants;
    PFN_vkCmdSetViewport CmdSetViewport;
    PFN_vkCmdSetScissor CmdSetScissor;
    PFN_vkCmdPipelineBarrier CmdPipelineBarrier;
    PFN_vkCmdCopyImage CmdCopyImage;
    PFN_vkCmdBlitImage CmdBlitImage;
    PFN_vkCmdCopyBufferToImage CmdCopyBufferToImage;
    PFN_vkCreateSampler CreateSampler;
    PFN_vkDestroySampler DestroySampler;
    PFN_vkCreateSemaphore CreateSemaphore;
    PFN_vkDestroySemaphore DestroySemaphore;
    PFN_vkCreateFence CreateFence;
    PFN_vkDestroyFence DestroyFence;
    PFN_vkWaitForFences WaitForFences;
    PFN_vkResetFences ResetFences;
    PFN_vkGetFenceStatus GetFenceStatus;

    PFN_vkGetAndroidHardwareBufferPropertiesANDROID GetAndroidHardwareBufferPropertiesANDROID;
    PFN_vkGetMemoryFdPropertiesKHR GetMemoryFdPropertiesKHR;
    PFN_vkGetImageSubresourceLayout GetImageSubresourceLayout;
};

#include <android/log.h>
#include <string>
#define WLOG_TAG "Winlator_Renderer"
#define RLOG(...) if(verboseLog) __android_log_print(ANDROID_LOG_DEBUG,WLOG_TAG,__VA_ARGS__)
#define RLOG_E(...) __android_log_print(ANDROID_LOG_ERROR,WLOG_TAG,__VA_ARGS__)

#include <vulkan/vulkan_android.h>
#include <android/hardware_buffer.h>
#include <android/native_window.h>
#include <jni.h>
#include <vector>
#include <unordered_map>
#include <unordered_set>
#include <algorithm>
#include <utility>
#include <thread>
#include <array>
#include <atomic>
#include <mutex>
#include <shared_mutex>
#include <condition_variable>

static constexpr uint32_t MAX_FRAMES_IN_FLIGHT = 2;
    static constexpr uint32_t HOST_LSFG_MAX_GENERATIONS = 3;

struct WindowPushConstants      { float ndcX0, ndcY0, ndcX1, ndcY1; int useTexAlpha;
                                  float _pad[7];
                                  float cosR = 1.f, sinR = 0.f; };
struct WindowPushConstantsSGSR  { float ndcX0, ndcY0, ndcX1, ndcY1; int useTexAlpha;
                                  float invSrcW, invSrcH, srcW, srcH;
                                  int   effectId;
                                  float resW;
                                  float sharpness;
                                  float cosR = 1.f, sinR = 0.f; };
struct WindowPushConstantsStretch { float ndcX0, ndcY0, ndcX1, ndcY1; int useTexAlpha; float strength; float profile;
                                  float _pad[5];
                                  float cosR = 1.f, sinR = 0.f; };

struct WindowPushConstantsFSR1  { float ndcX0, ndcY0, ndcX1, ndcY1; int useTexAlpha;
                                  float srcW, srcH, outW, outH;
                                  int   effectId;
                                  float sharpness;
                                  float _pad0;
                                  float cosR = 1.f, sinR = 0.f; };

struct WindowPushConstantsPostFX  { float ndcX0, ndcY0, ndcX1, ndcY1;
                                    int   effectId;
                                    float sharpness;
                                    float resW, resH;
                                    float _pad[4];
                                    float cosR = 1.f, sinR = 0.f; };

static_assert(offsetof(WindowPushConstants,       cosR) == 48, "cosR offset must match window_vert.txt layout(offset=48)");
static_assert(offsetof(WindowPushConstantsSGSR,   cosR) == 48, "cosR offset must match window_vert.txt layout(offset=48)");
static_assert(offsetof(WindowPushConstantsStretch,cosR) == 48, "cosR offset must match window_vert.txt layout(offset=48)");
static_assert(offsetof(WindowPushConstantsFSR1,   cosR) == 48, "cosR offset must match window_vert.txt layout(offset=48)");
static_assert(sizeof(WindowPushConstantsFSR1) == sizeof(WindowPushConstantsSGSR), "FSR1 push constants must fit the shared pipeline layout range");
static_assert(offsetof(WindowPushConstantsPostFX, cosR) == 48, "cosR offset must match window_vert.txt layout(offset=48)");

struct VkrLsfg;
struct VkrZeroFg;

class VulkanRendererContext {
public:
    VulkanRendererContext(ANativeWindow* window, int cWidth, int cHeight,
                          void* adrenotoolsHandle = nullptr,
                          bool validationEnabled = false, bool pipelineEnabled = false);
    ~VulkanRendererContext();

    void onSurfaceResized(int width, int height);
    void setTransform(float ox, float oy, float sx, float sy);
    void updatePointerPosition(short x, short y);
    void updateWindowContent(int64_t id, void* pixels, short w, short h, short stride, int x, int y);
    void updateWindowContentAHB(int64_t id, AHardwareBuffer* ahb, short w, short h, int x, int y);
    // A frame a Linux client rendered into a dma-buf (DRI3). [key] names the buffer (its pixmap) across frames.
    bool updateWindowContentDmaBuf(int64_t id, int64_t key, int fd, int w, int h, int stride, int offset);
    void releaseDmaBuf(int64_t key);
    std::string rendererDiagnostics();
    uint64_t presentedFrameCount() const { return rendererPresents.load(std::memory_order_relaxed); }
    std::string pipelineDiagnostics();
    void setPipelineTarget(int64_t id);
    bool supportsDmaBufImport() const { return hasDmaBufImport && vk_.GetMemoryFdPropertiesKHR; }
    void updateCursorImage(void* pixels, short w, short h, short stride, short hotX, short hotY);
    void setCursorVisible(bool visible);
    void setRenderList(const int64_t* ids, const int* xs, const int* ys, int count);
    void removeWindow(int64_t id);
    void clearBackbuffer() {}
    void beginBatch() {}
    void endBatch() {}
    std::atomic<bool> surfaceDetached{false};

    void detachSurface();
    bool reattachSurface(ANativeWindow* newWindow);

    bool verboseLog = true;
    void setVerboseLog(bool v) { verboseLog = v; }
    void dumpRendererInfo();

    std::string adrenoDriverPath;
    std::string adrenoDriverName;
    std::string adrenoNativeLibDir;
    void* vulkanHandle = nullptr;
    PFN_vkGetInstanceProcAddr gipa = nullptr;
    VkTable vk_ = {};
    void loadCustomDriver();
    void loadInstanceDispatch();
    void loadDeviceDispatch();

    void setFilterMode(int mode);
    void setStretchMode(int mode);
    void setPostFXMode(int mode);
    void setSharpness(float s);
    void setSwapRB(bool enabled);
    void setPresentMode(VkPresentModeKHR mode);
    void setFrameCoordination(int cap);
    /** Display refresh, used to quantize presents onto a vsync multiple. */
    void setDisplayRefreshHz(int hz);
    /**
     * When true (the default), content presents are held to a sustainable vsync multiple so a second
     * present in the same frame (cursor, duplicate damage) cannot land on the next refresh.
     * Frame generation turns this off; it spaces its own presents.
     */
    void setPresentCadence(bool enabled);
    /** 0 disables. While frame generation is on, each Android present is stamped this far apart. */
    void setGeneratedPresentPeriodNs(int64_t periodNs);
    void configureHostFrameGeneration(bool enabled, uint32_t multiplier, float flow, float refreshHz,
        const std::string& dllPath, const std::string& cachePath, int engineId);
    /** True once the selected ZeroFG engine could not start or gave up: the session shows real frames only. */
    bool hostFrameGenerationUnavailable() const { return hostFgUnavailable.load(); }
    std::vector<int> getSupportedPresentModes() const;
    VkExtent2D getSwapchainExtent() const { return swapchainExt; }

    /** The X screen changed size (a program picked another resolution): scene coordinates are relative to this size. */
    void setScreenSize(int w, int h);
    void setCustomScissor(int x, int y, int w, int h);
    void clearCustomScissor();
    inline void setTransformAndScissor(float ox, float oy, float sx, float sy,
                                       bool hasScissor,
                                       int scissorX, int scissorY, int scissorW, int scissorH) {
        setTransform(ox, oy, sx, sy);
        if (hasScissor) setCustomScissor(scissorX, scissorY, scissorW, scissorH);
        else            clearCustomScissor();
    }

private:
    struct WinTex {
        VkImage              img            = VK_NULL_HANDLE;
        VkDeviceMemory       mem            = VK_NULL_HANDLE;
        VkImageView          view           = VK_NULL_HANDLE;
        VkDescriptorSet      ds             = VK_NULL_HANDLE;
        VkBuffer             stg            = VK_NULL_HANDLE;
        VkDeviceMemory       stgMem         = VK_NULL_HANDLE;
        void*                mapped         = nullptr;
        VkDeviceSize         cap            = 0;
        int                  w              = 0;
        int                  h              = 0;
        bool                 dirty          = false;
        bool                 isAHB          = false;
        bool                 needsTransition = false;
        AHardwareBuffer*     ahb            = nullptr;
        bool                 stgBorrowed    = false;  // stg belongs to dmaBufSrcCache, not to this texture
        int                  rowPx          = 0;      // pixels per source row when stg is a dma-buf (0: tightly packed)
    };
    struct RetiredTex {
        WinTex wt;
        uint64_t serial = 0;
        AHardwareBuffer* ahb = nullptr;
    };

    struct RenderEntry { int64_t id; int x, y; };
    struct DrawEntry {
        VkImage         img            = VK_NULL_HANDLE;
        VkDescriptorSet ds             = VK_NULL_HANDLE;
        VkBuffer        upload         = VK_NULL_HANDLE;
        int             x=0, y=0, w=0, h=0;
        bool            needsTransition = false;
        bool            isAHB          = false;
        int             rowPx          = 0;
    };

    struct WinNode {
        int64_t id       = 0;
        int64_t parentId = 0;
        int64_t contentId = 0;
        int     x = 0, y = 0;
        int     width = 0, height = 0;
        bool    mapped   = false;
        bool    viewable = true;
        std::vector<int64_t> children;
    };

    std::unordered_map<int64_t, WinNode> windowTree;
    int64_t rootWindowId = 0;
    int     treeScreenW = 0, treeScreenH = 0;
    bool    treeDirty = true;

public:
    void initRootWindow(int64_t rootId, int64_t contentId, int width, int height);
    void createWindowNode(int64_t id, int64_t parentId, int64_t contentId, int x, int y, int width, int height);
    void destroyWindowNode(int64_t id);
    void mapWindowNode(int64_t id);
    void unmapWindowNode(int64_t id);
    void reparentWindowNode(int64_t id, int64_t newParentId);
    void updateWindowGeometryNode(int64_t id, int64_t contentId, int x, int y, int width, int height);
    void syncChildOrder(int64_t parentId, const int64_t* orderedChildIds, int count);
    void setWindowViewable(int64_t id, bool viewable);

private:
    void collectWindowNodes(int64_t id, int absX, int absY,
                             std::vector<RenderEntry>& out,
                             std::vector<std::pair<int,int>>& outSizes);
    void rebuildRenderListFromTree();
public:

    ANativeWindow* window;
    int surfaceWidth, surfaceHeight, containerWidth, containerHeight;
    void* adrenotoolsHandle = nullptr;
    bool validationRequested = false;
    VkDebugUtilsMessengerEXT validationMessenger = VK_NULL_HANDLE;
    int filterMode  = 0;
    int stretchMode = 0;
    int postFXMode  = 0;
    float stretchStrength = 0.40f;
    float stretchProfile  = 0.60f;
    float sharpness = 0.5f;
    bool swapRB = false;
    float maxAnisotropy           = 1.0f;
    uint32_t maxImageDimension2D = 0;
    VkPhysicalDeviceMemoryProperties memProperties{};
    VkPresentModeKHR requestedPresentMode = VK_PRESENT_MODE_FIFO_KHR;
    uint32_t graphicsQueueFamilyIndex = 0;
    std::vector<VkPresentModeKHR> availablePresentModes;

    std::unordered_map<int64_t, WinTex>         texMap;

    std::unordered_map<AHardwareBuffer*, WinTex>              ahbImportCache;
    std::unordered_map<int64_t, std::vector<AHardwareBuffer*>> windowAhbs;

    std::vector<RetiredTex> deleteQueue;
    std::atomic<bool> retirePending{false};
    uint64_t submittedSerial = 0;
    uint64_t completedSerial = 0;
    uint64_t pendingFrameSerial = 0;
    uint64_t slotSerial[MAX_FRAMES_IN_FLIGHT] = {};
    std::vector<RenderEntry> renderList;

    std::vector<DrawEntry>             frameDraws;
    std::vector<VkImageMemoryBarrier>  frameAhbTransitions;
    std::vector<VkImageMemoryBarrier>  framePreUpload;
    std::vector<VkImageMemoryBarrier>  framePostUpload;

    std::atomic<int>  pointerX{0}, pointerY{0};
    float sceneOffsetX=0.f, sceneOffsetY=0.f, sceneScaleX=1.f, sceneScaleY=1.f;

    std::atomic<bool> cursorVisible{false};
    short  cursorHotX=0, cursorHotY=0, cursorTexW=0, cursorTexH=0;
    short  cursorPendingW=0, cursorPendingH=0;
    std::vector<uint32_t>  cursorPixels;
    std::atomic<bool> isCursorImageDirty{false};
    std::atomic<bool> cursorMoved{false};

    VkImage         cursorImg   = VK_NULL_HANDLE;
    VkDeviceMemory  cursorMem   = VK_NULL_HANDLE;
    VkImageView     cursorView  = VK_NULL_HANDLE;
    VkDescriptorSet  cursorDS   = VK_NULL_HANDLE;
    VkBuffer         cursorStg[MAX_FRAMES_IN_FLIGHT] = {};
    VkDeviceMemory   cursorStgM[MAX_FRAMES_IN_FLIGHT] = {};
    void*            cursorStgP[MAX_FRAMES_IN_FLIGHT] = {};
    VkDeviceSize     cursorStgC[MAX_FRAMES_IN_FLIGHT] = {};

    VkInstance       instance;
    VkSurfaceKHR     surface;
    VkPhysicalDevice physicalDevice;
    VkDevice         device;
    VkQueue          graphicsQueue;
    VkSwapchainKHR   swapchain   = VK_NULL_HANDLE;
    VkFormat         swapchainFmt;

    VkExtent2D       swapchainExt;

    VkSurfaceTransformFlagBitsKHR surfaceTransform = VK_SURFACE_TRANSFORM_IDENTITY_BIT_KHR;

    std::vector<VkImage>       swapchainImages;
    std::vector<VkImageView>   swapchainViews;
    std::vector<VkFramebuffer> swapchainFBs;

    VkRenderPass          renderPass  = VK_NULL_HANDLE;
    VkDescriptorSetLayout dsLayout    = VK_NULL_HANDLE;
    VkPipelineLayout      pipeLayout  = VK_NULL_HANDLE;

    VkPipeline            pipeline        = VK_NULL_HANDLE;
    VkPipeline            sgsrPipeline    = VK_NULL_HANDLE;
    VkPipeline            fsr1Pipeline    = VK_NULL_HANDLE;
    VkPipeline            lanczosPipeline = VK_NULL_HANDLE;
    VkPipeline            amdFsrPipeline  = VK_NULL_HANDLE;
    VkPipeline            stretchPipeline = VK_NULL_HANDLE;
    VkPipeline            postfxPipeline  = VK_NULL_HANDLE;

    VkCommandPool                cmdPool = VK_NULL_HANDLE;
    std::vector<VkCommandBuffer> cmdBufs;

    std::vector<VkSemaphore> imgAvailSems;
    std::vector<VkSemaphore> renderDoneSems;
    std::vector<VkFence>     inFlightFences;
    std::vector<VkFence>     imgInFlight;
    uint32_t                 currentFrame = 0;

    VkSampler        sampler    = VK_NULL_HANDLE;
    VkDescriptorPool winTexPool = VK_NULL_HANDLE;

    std::atomic<bool> needsRender{false};
    std::thread       renderThread;
    std::atomic<bool> isRunning{false};
    std::atomic<bool> fbResized{false};
    std::atomic<bool> swapchainRetryPending{false};
    std::atomic<bool> rendererFailed{false};
    std::atomic<unsigned> rendererStalls{0};
    std::atomic<int> rendererWaitResult{VK_SUCCESS};
    std::atomic<const char*> rendererWaitStage{"none"};
    unsigned acquireTimeouts = 0;
    VkResult waitFrameFence(VkFence fence, const char* stage);
    void rendererError(VkResult result, const char* stage);
    std::mutex        renderMutex;
    std::mutex        dirtyMutex;
    std::atomic<int> coordinatedCap{0};
    std::atomic<int> displayRefreshHz{120};
    std::atomic<bool> presentCadenceEnabled{true};
    std::atomic<int64_t> generatedPresentPeriodNs{0};
    int64_t nextGeneratedPresentNs = 0;
    unsigned pacingVersion = 0;
    int64_t contentIntervalNs = 0;
    int64_t lastContentArrivalNs = 0;
    int64_t lastPresentSteadyNs = 0;
    int64_t nextPresentSlotSteadyNs = 0;
    int64_t lastRenderNs = 0;
    int64_t loggedSlotNs = 0;
    int64_t committedSlotNs = 0;
    int64_t lastSlotChangeNs = 0;
    int slotStepHold = 0;
    int slotStepDir = 0;
    int64_t fgLastArrivalNs = 0;
    int64_t fgLastApplyNs = 0;
    int64_t fgLastShortNs = 0;
    int64_t fgIntervalNs = 0;
    int64_t fgLoggedSlotNs = 0;
    std::atomic<int64_t> fgDisplayDelayNs{0};
    int64_t fgPresentDueNs(int64_t nowNs, int64_t lastPresentNs);
    int64_t cadencePhaseNs = 0;
    std::atomic<int64_t> producerIntervalNs{0};
    int64_t lastProducerArrivalNs = 0;
    // The last gaps between game frames, duplicates included. Starts long, so a new window counts as slow.
    std::array<int64_t, 8> producerGapsNs{{INT64_MAX, INT64_MAX, INT64_MAX, INT64_MAX, INT64_MAX, INT64_MAX, INT64_MAX, INT64_MAX}};
    size_t producerGapIndex = 0;
    int64_t lastProducerFrameNs = 0;
    std::atomic<int64_t> longestProducerGapNs{INT64_MAX};
    std::mutex producerMutex;
    int64_t vsyncPeriodNs() const;
    int64_t generatedPresentTimeNs();
    int64_t presentSlotNs();
    void noteContentArrival(int64_t nowNs);
    void noteProducerFrame();
    std::condition_variable dirtyCV;
    std::shared_mutex frameMutex;

    VkRect2D          customScissor    = {{0,0},{0,0}};
    bool              hasCustomScissor = false;

    void getPreRotationCosSin(float& cosR, float& sinR) const {
        switch (surfaceTransform) {
            case VK_SURFACE_TRANSFORM_ROTATE_90_BIT_KHR:  cosR=0.f;  sinR=1.f;  break;
            case VK_SURFACE_TRANSFORM_ROTATE_180_BIT_KHR: cosR=-1.f; sinR=0.f;  break;
            case VK_SURFACE_TRANSFORM_ROTATE_270_BIT_KHR: cosR=0.f;  sinR=-1.f; break;
            default:                                       cosR=1.f;  sinR=0.f;  break;
        }
    }

    VkRect2D rotateRectLogicalToIdentity(VkRect2D r) const {
        const int Wi = (int)swapchainExt.width;
        const int Hi = (int)swapchainExt.height;
        int x=r.offset.x, y=r.offset.y, w=(int)r.extent.width, h=(int)r.extent.height;
        int ox,oy,ow,oh;
        switch (surfaceTransform) {
            case VK_SURFACE_TRANSFORM_ROTATE_90_BIT_KHR:
                ox = Wi - h - y; oy = x; ow = h; oh = w; break;
            case VK_SURFACE_TRANSFORM_ROTATE_180_BIT_KHR:
                ox = Wi - w - x; oy = Hi - h - y; ow = w; oh = h; break;
            case VK_SURFACE_TRANSFORM_ROTATE_270_BIT_KHR:
                ox = y; oy = Hi - w - x; ow = h; oh = w; break;
            default:
                ox = x; oy = y; ow = w; oh = h; break;
        }
        return VkRect2D{{ox,oy},{(uint32_t)std::max(0,ow),(uint32_t)std::max(0,oh)}};
    }

    void createInstance();
    void createSurface();
    void pickPhysicalDevice();
    void createLogicalDevice();
    void createSwapchain();
    void createRenderPass();
    void createDSLayout();
    void createPipeline(bool blend, VkPipeline& out);
    void createSgsrPipeline();
    void createFsr1Pipeline();
    void createLanczosPipeline();
    void createAmdFsrPipeline();
    void createStretchPipeline();
    void createPostFXPipeline();
    void createFramebuffers();
    void createCmdPool();
    void createSampler();
    void createWinTexPool();
    void createCursorPipeline();
    void createCursorDS();
    void createCmdBufs();
    void createSyncObjects();
    void cleanupSwapchain();

    bool  createWinTexResources(WinTex& wt, int w, int h);
    bool  importAHBToWinTex(WinTex& wt, AHardwareBuffer* ahb);
    enum class DmaImport { Ok, Failed, PitchMismatch };
    DmaImport importDmaBufToWinTex(WinTex& wt, int fd, int w, int h, int stride, int offset);
    // A dma-buf whose row pitch the driver would not lay an image out with: imported as a buffer and copied into
    // an ordinary image on the GPU every frame, which takes any pitch.
    struct DmaBufSrc { VkBuffer buf = VK_NULL_HANDLE; VkDeviceMemory mem = VK_NULL_HANDLE; int rowPx = 0; };
    bool  importDmaBufAsBuffer(DmaBufSrc& src, int fd, int h, int stride, int offset);
    std::unordered_map<AHardwareBuffer*, DmaBufSrc>            dmaBufSrcCache;
    std::unordered_map<int64_t, std::vector<AHardwareBuffer*>> windowDmaSrcs;
    bool  hasDmaBufImport = false;
    bool hasExternalMemoryFd = false, hasDmaBufExtension = false;
    struct DmaBufDiagnostics {
        const char* stage = "not_started";
        VkResult result = VK_SUCCESS;
        int w = 0, h = 0, stride = 0, offset = 0;
        uint64_t rowPitch = 0, imageBytes = 0;
        int64_t bufferBytes = -1;
        uint32_t imageTypes = 0, fdTypes = 0;
    } dmaDiagnostics;
    uint64_t dmaUpdates = 0, dmaAccepted = 0, dmaFailures = 0;
    const bool pipelineEnabled;
    FramePipelineCounters pipe;
    int64_t pipelineTarget=0;
    uint64_t pipelineEpoch=0;
    bool displayTimingEnabled=false;
    PFN_vkGetPastPresentationTimingGOOGLE getPastTiming=nullptr;
    DisplayTimingCounters displayFeedback;
    uint64_t lastDisplayPollNs=0;
    std::atomic<int> displayTimingResult{VK_NOT_READY};
    uint32_t nextDisplayId=1;
    void pollDisplayTiming();
    std::atomic<uint64_t> rendererSubmits{0}, rendererPresents{0};
    std::atomic<int> rendererSubmitResult{VK_SUCCESS}, rendererPresentResult{VK_SUCCESS};
    std::atomic<uint32_t> rendererDraws{0};
    std::atomic<bool> performanceDiagnostics{false};
    RendererTiming fenceTiming, acquireTiming, submitTiming, presentTiming, dmaTiming;
    std::atomic<int> actualPresentMode{VK_PRESENT_MODE_FIFO_KHR};
    std::atomic<uint32_t> outputWidth{0}, outputHeight{0};
    // Stand-ins for an AHardwareBuffer in ahbImportCache: never dereferenced, never released.
    // Keep synthetic keys distinguishable from real AHardwareBuffers until GPU retirement.
    std::unordered_map<AHardwareBuffer*, uint32_t> dmaBufKeys;
    std::unordered_set<AHardwareBuffer*> releasedDmaBufs;
    void retireReleasedDmaBufs();
    bool dropDmaBufKey(AHardwareBuffer* key) {
        auto it = dmaBufKeys.find(key);
        if (it == dmaBufKeys.end()) return false;
        if (--it->second == 0) dmaBufKeys.erase(it);
        return true;
    }
    void releaseAhbKey(AHardwareBuffer* key) { if (key && !dropDmaBufKey(key)) AHardwareBuffer_release(key); }
    void  cleanupAllAHBCache();
    void  flushDeleteQueue();
    void  destroyTexNow(RetiredTex& retired);
    void  destroyWinTex(WinTex& wt);
    void  ensureCursorTex(short w, short h);
    void  cleanupCursorTex();
    void  ensureCursorStaging(VkDeviceSize sz, uint32_t slot);

    void recordCmdBuf(VkCommandBuffer cb, uint32_t imgIdx,
        const std::vector<DrawEntry>& draws,
        std::vector<VkImageMemoryBarrier>& ahbTransitions,
        std::vector<VkImageMemoryBarrier>& preUpload,
        std::vector<VkImageMemoryBarrier>& postUpload,
        VkBuffer cursorUpload, bool hasCursorUpload,
        float ox, float oy, float sx, float sy, float cw, float ch,
        short ptrX, short ptrY, short curHotX, short curHotY,
        short curW, short curH, bool curVis,
        VkRect2D scissorRect);
    void renderLoop();
    void renderFrame();

    uint32_t        findMemType(uint32_t filter, VkMemoryPropertyFlags props);
    void            createBuffer(VkDeviceSize sz, VkBufferUsageFlags usage,
                                 VkMemoryPropertyFlags props, VkBuffer& buf, VkDeviceMemory& mem);
    void            transition(VkCommandBuffer cmd, VkImage img,
                               VkImageLayout oldL, VkImageLayout newL,
                               VkAccessFlags srcA, VkAccessFlags dstA,
                               VkPipelineStageFlags srcS, VkPipelineStageFlags dstS);
    VkShaderModule  makeShader(const uint32_t* code, size_t sz);

    void noteHostSourceFrame();
    void destroyHostFrameGenerationResources();
    bool ensureHostFrameGeneration();
    bool createHostLsfgImage(VkExtent2D extent, VkImage& image, VkDeviceMemory& memory, VkImageView& view);
    void recordHostFrameGeneration(VkCommandBuffer cb, uint32_t imgIdx);
    void copyHostFrameToSwapchain(VkCommandBuffer cb, VkImage source, VkExtent2D extent, uint32_t imgIdx);
    void acquireHostGeneratedFrames();
    int64_t hostFrameDesiredPresentTime();
    int64_t hostFrameScanoutTime(int64_t due) const;
    void presentHostGeneratedFrames(int64_t firstTime);

    bool hostLsfgRequested = false;
    bool hostLsfgDeviceReady = false;
    bool hostLsfgQueueCompute = false;
    bool hostLsfgFloat16 = false;
    bool hostLsfgDispatchReady = false;
    bool hostLsfgFrameReady = false;
    uint32_t hostLsfgMultiplier = 2;
    float hostLsfgFlow = 0.80f;
    float hostLsfgRefresh = 120.f;
    std::string hostLsfgDll;
    std::string hostLsfgCache;
    std::atomic<uint64_t> hostLsfgSourceFrames{0};
    uint32_t hostLsfgGenerations = 0;
    uint32_t hostLsfgExtraCount = 0;
    VkrLsfg* hostLsfg = nullptr;
    // ZeroFG: second engine behind the same seam, chosen by the engine id from Java (frameGenEngine).
    VkrZeroFg* hostZeroFg = nullptr;
    bool hostFgZero = false;
    std::atomic<bool> hostFgUnavailable{false};
    bool hostSync2 = false;
    bool hostFgEngineLogged = false;
    VkRenderPass hostLsfgRenderPass = VK_NULL_HANDLE;
    std::vector<VkFramebuffer> hostLsfgFramebuffer;
    VkImage hostLsfgSourceImage[MAX_FRAMES_IN_FLIGHT] = {};
    VkDeviceMemory hostLsfgSourceMemory[MAX_FRAMES_IN_FLIGHT] = {};
    VkImageView hostLsfgSourceView[MAX_FRAMES_IN_FLIGHT] = {};
    VkImage hostLsfgGenImage[HOST_LSFG_MAX_GENERATIONS] = {};
    VkDeviceMemory hostLsfgGenMemory[HOST_LSFG_MAX_GENERATIONS] = {};
    VkImageView hostLsfgGenView[HOST_LSFG_MAX_GENERATIONS] = {};
    uint32_t hostLsfgExtraIndex[HOST_LSFG_MAX_GENERATIONS] = {};
    VkSemaphore hostLsfgGenAvail[MAX_FRAMES_IN_FLIGHT][HOST_LSFG_MAX_GENERATIONS] = {};
    VkFence hostLsfgBatchFence = VK_NULL_HANDLE;
    bool swapchainTransferDst = false;
    int64_t hostLsfgLastPresentNs = 0;
    int64_t hostLsfgPresentStepNs = 0;
    VkExtent2D hostLsfgExtent{};
    bool hostLsfgCanScale = false;
    VkExtent2D hostLsfgSceneExtent{};
};
