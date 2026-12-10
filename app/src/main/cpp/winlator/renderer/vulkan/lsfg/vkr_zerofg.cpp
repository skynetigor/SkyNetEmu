// ZeroFG adapter. The renderer owns device, queue, command buffer and presentation; ZeroFG only records into
// the command buffer given to it. The adapter keeps two ping-pong copies of the real frames, numbers them, and maps
// the seam's "generation g of G" onto ZeroFG phase (g+1)/(G+1) between the previous and the current real frame.
#include "vkr_zerofg.h"

#include "lsfg_pacer.hpp"
#include "zerofg/zerofg.h"

#include <algorithm>
#include <chrono>
#include <cstdio>
#include <memory>

#include <android/log.h>

#define ZLOG(...) __android_log_print(ANDROID_LOG_INFO, "ZeroFG", __VA_ARGS__)
#define ZLOGW(...) __android_log_print(ANDROID_LOG_WARN, "ZeroFG", __VA_ARGS__)

namespace {

// Quality (Mode::kZero) cost 11 to 13 ms and 29 real FPS at native on the tablet: unusable, not offered to users.
// Flip this one constant to try it in a development build.
constexpr bool kZeroFgQuality = false;
// A gap longer than this between two real frames (pause, loading, minimise) makes the previous frame stale.
constexpr std::chrono::milliseconds kStaleGap{500};

constexpr uint32_t kMaxGenerations = 3;
constexpr uint32_t kQuerySlots = 4;
constexpr uint32_t kMaxTargets = 7;
constexpr VkImageUsageFlags kSlotUsage = VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_STORAGE_BIT |
                                         VK_IMAGE_USAGE_TRANSFER_DST_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT;

VkImageMemoryBarrier Barrier(VkImage image, VkAccessFlags src, VkAccessFlags dst, VkImageLayout from,
                             VkImageLayout to) {
    VkImageMemoryBarrier b{};
    b.sType = VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER;
    b.srcAccessMask = src;
    b.dstAccessMask = dst;
    b.oldLayout = from;
    b.newLayout = to;
    b.srcQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
    b.dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
    b.image = image;
    b.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
    return b;
}

struct Slot {
    VkImage image = VK_NULL_HANDLE;
    VkDeviceMemory memory = VK_NULL_HANDLE;
    VkImageView view = VK_NULL_HANDLE;
    VkImageLayout layout = VK_IMAGE_LAYOUT_UNDEFINED;
};

struct Target {
    VkImage image = VK_NULL_HANDLE;
    VkImageLayout layout = VK_IMAGE_LAYOUT_UNDEFINED;
};

}  // namespace

struct VkrZeroFg {
    VkInstance instance{};
    VkPhysicalDevice physical{};
    VkDevice device{};
    PFN_vkGetInstanceProcAddr gipa{};
    PFN_vkDeviceWaitIdle deviceWaitIdle{};
    PFN_vkCmdResetQueryPool cmdResetQueryPool{};
    PFN_vkCmdWriteTimestamp cmdWriteTimestamp{};
    PFN_vkCreateQueryPool createQueryPool{};
    PFN_vkDestroyQueryPool destroyQueryPool{};
    PFN_vkGetQueryPoolResults getQueryPoolResults{};
    VkQueryPool queryPool{};
    float timestampPeriod{1.f};

    bool float16{};
    bool quality{};
    std::chrono::steady_clock::time_point lastProcess{};
    zerofg::CreateInfo createInfo{};
    std::unique_ptr<zerofg::Interpolator> engine;

    lsfg::LsfgPacer pacer;
    lsfg::LsfgPlan plan{};
    uint32_t multiplier{2};
    uint32_t contexts{3};

    VkExtent2D built_extent{};
    VkFormat built_format{VK_FORMAT_UNDEFINED};
    uint32_t built_contexts{};
    Slot slots[2];
    Target targets[kMaxTargets];

    uint64_t frame_count{};
    uint64_t base_count{};  // frames before this (a reset) are not a valid "previous"
    uint64_t last_count{};
    uint32_t last_generations{};
    uint32_t warm_streak{};
    bool warm{};
    bool generated{};
    bool unavailable{};
    uint32_t failures{};
    uint64_t context_ring{};

    bool queryWritten[kQuerySlots]{};
    double gpuMsSum{};
    uint32_t gpuMsCount{};
    double gpuMsMax{};
    uint64_t pairs{};
    std::chrono::steady_clock::time_point lastLog{};
};

static uint32_t FindMemType(VkrZeroFg* z, uint32_t bits) {
    VkPhysicalDeviceMemoryProperties mp{};
    vkd.GetPhysicalDeviceMemoryProperties(z->physical, &mp);
    for (uint32_t i = 0; i < mp.memoryTypeCount; ++i)
        if ((bits & (1u << i)) && (mp.memoryTypes[i].propertyFlags & VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT)) return i;
    return 0;
}

static void FreeSlots(VkrZeroFg* z) {
    for (auto& s : z->slots) {
        if (s.view) vkd.DestroyImageView(z->device, s.view, nullptr);
        if (s.image) vkd.DestroyImage(z->device, s.image, nullptr);
        if (s.memory) vkd.FreeMemory(z->device, s.memory, nullptr);
        s = Slot{};
    }
}

static bool MakeSlots(VkrZeroFg* z, VkExtent2D extent, VkFormat format) {
    for (auto& s : z->slots) {
        VkImageCreateInfo ii{VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO};
        ii.imageType = VK_IMAGE_TYPE_2D;
        ii.format = format;
        ii.extent = {extent.width, extent.height, 1};
        ii.mipLevels = 1;
        ii.arrayLayers = 1;
        ii.samples = VK_SAMPLE_COUNT_1_BIT;
        ii.tiling = VK_IMAGE_TILING_OPTIMAL;
        ii.usage = kSlotUsage;
        ii.initialLayout = VK_IMAGE_LAYOUT_UNDEFINED;
        if (vkd.CreateImage(z->device, &ii, nullptr, &s.image) != VK_SUCCESS) return false;
        VkMemoryRequirements req{};
        vkd.GetImageMemoryRequirements(z->device, s.image, &req);
        VkMemoryAllocateInfo ai{VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO};
        ai.allocationSize = req.size;
        ai.memoryTypeIndex = FindMemType(z, req.memoryTypeBits);
        if (vkd.AllocateMemory(z->device, &ai, nullptr, &s.memory) != VK_SUCCESS) return false;
        vkd.BindImageMemory(z->device, s.image, s.memory, 0);
        VkImageViewCreateInfo vi{VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO};
        vi.image = s.image;
        vi.viewType = VK_IMAGE_VIEW_TYPE_2D;
        vi.format = format;
        vi.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
        if (vkd.CreateImageView(z->device, &vi, nullptr, &s.view) != VK_SUCCESS) return false;
    }
    return true;
}

VkrZeroFg* vkr_zerofg_create(VkInstance instance, VkPhysicalDevice physical_device, VkDevice device,
                             PFN_vkGetInstanceProcAddr gipa, bool sync2_enabled, bool float16_enabled) {
    const bool quality = kZeroFgQuality;
    if (!instance || !physical_device || !device || !gipa) return nullptr;
    if (!sync2_enabled) {
        ZLOGW("synchronization2 is not enabled on the device: ZeroFG unavailable");
        return nullptr;
    }
    auto* z = new VkrZeroFg();
    z->instance = instance;
    z->physical = physical_device;
    z->device = device;
    z->gipa = gipa;
    z->float16 = float16_enabled;
    z->quality = quality;
    auto getDev = reinterpret_cast<PFN_vkGetDeviceProcAddr>(gipa(instance, "vkGetDeviceProcAddr"));
    auto dev = [&](const char* n) { return getDev ? getDev(device, n) : nullptr; };
    z->deviceWaitIdle = reinterpret_cast<PFN_vkDeviceWaitIdle>(dev("vkDeviceWaitIdle"));
    z->cmdResetQueryPool = reinterpret_cast<PFN_vkCmdResetQueryPool>(dev("vkCmdResetQueryPool"));
    z->cmdWriteTimestamp = reinterpret_cast<PFN_vkCmdWriteTimestamp>(dev("vkCmdWriteTimestamp"));
    z->createQueryPool = reinterpret_cast<PFN_vkCreateQueryPool>(dev("vkCreateQueryPool"));
    z->destroyQueryPool = reinterpret_cast<PFN_vkDestroyQueryPool>(dev("vkDestroyQueryPool"));
    z->getQueryPoolResults = reinterpret_cast<PFN_vkGetQueryPoolResults>(dev("vkGetQueryPoolResults"));
    auto getProps2 = reinterpret_cast<PFN_vkGetPhysicalDeviceProperties2>(gipa(instance, "vkGetPhysicalDeviceProperties2"));
    auto getProps = reinterpret_cast<PFN_vkGetPhysicalDeviceProperties>(gipa(instance, "vkGetPhysicalDeviceProperties"));
    VkPhysicalDeviceProperties props{};
    if (getProps) getProps(physical_device, &props);
    z->timestampPeriod = props.limits.timestampPeriod;
    if (z->createQueryPool && z->cmdWriteTimestamp && z->cmdResetQueryPool && z->getQueryPoolResults &&
        props.limits.timestampComputeAndGraphics) {
        VkQueryPoolCreateInfo qi{VK_STRUCTURE_TYPE_QUERY_POOL_CREATE_INFO};
        qi.queryType = VK_QUERY_TYPE_TIMESTAMP;
        qi.queryCount = kQuerySlots * 2;
        if (z->createQueryPool(device, &qi, nullptr, &z->queryPool) != VK_SUCCESS) z->queryPool = VK_NULL_HANDLE;
    }

    zerofg::CreateInfo& info = z->createInfo;
    info.vulkan.instance = instance;
    info.vulkan.physical_device = physical_device;
    info.vulkan.device = device;
    info.vulkan.get_instance_proc_addr = gipa;
    info.mode = quality ? zerofg::Mode::kZero : zerofg::Mode::kReallyZero;
    info.capabilities.effective_api_version = VK_API_VERSION_1_3;
    info.capabilities.synchronization2_enabled = true;
    info.capabilities.shader_storage_image_extended_formats_enabled = true;
    info.capabilities.shader_float16_supported = float16_enabled;
    info.capabilities.shader_float16_enabled = float16_enabled;
    uint32_t subgroupSize = 0;
    if (getProps2) {
        VkPhysicalDeviceSubgroupProperties sg{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_SUBGROUP_PROPERTIES};
        VkPhysicalDeviceProperties2 p2{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2};
        p2.pNext = &sg;
        getProps2(physical_device, &p2);
        subgroupSize = sg.subgroupSize;
        info.capabilities.subgroup_size = sg.subgroupSize;
        info.capabilities.subgroup_min_size = sg.subgroupSize;
        info.capabilities.subgroup_max_size = sg.subgroupSize;
        info.capabilities.subgroup_supported_operations = sg.supportedOperations;
        info.capabilities.subgroup_supported_stages = sg.supportedStages;
    }
    ZLOG("create: device %s api %u.%u.%u, sync2 on, float16 %s, subgroup %u, timestamp period %.2f ns, timing %s, mode %s",
         props.deviceName, VK_VERSION_MAJOR(props.apiVersion), VK_VERSION_MINOR(props.apiVersion),
         VK_VERSION_PATCH(props.apiVersion), float16_enabled ? "on" : "off", subgroupSize, z->timestampPeriod,
         z->queryPool ? "on" : "off", quality ? "Zero (Quality)" : "ReallyZero (Balanced)");
    z->lastLog = std::chrono::steady_clock::now();
    return z;
}

static void Idle(VkrZeroFg* z) {
    if (z->deviceWaitIdle) z->deviceWaitIdle(z->device);
}

bool vkr_zerofg_unavailable(const VkrZeroFg* z) {
    return !z || z->unavailable;
}

// The engine and its images are destroyed only after the device is idle: no submission that used them may still run
// (INTEGRATION.md, "Threading and teardown"). The renderer destroys this before the device.
void vkr_zerofg_destroy(VkrZeroFg* z) {
    if (!z) return;
    Idle(z);
    z->engine.reset();
    FreeSlots(z);
    if (z->queryPool && z->destroyQueryPool) z->destroyQueryPool(z->device, z->queryPool, nullptr);
    delete z;
}

void vkr_zerofg_configure(VkrZeroFg* z, uint32_t multiplier, uint32_t target_rate, float refresh_rate) {
    if (!z) return;
    lsfg::LsfgPacerConfig config = z->pacer.Config();
    config.multiplier = multiplier;
    config.target_rate = target_rate;
    config.refresh_rate = refresh_rate;
    z->pacer.SetConfig(config);
    z->multiplier = std::clamp(multiplier, 2u, 4u);
    // INTEGRATION.md: frame_context_count at least N + 1 for xN.
    z->contexts = z->multiplier + 1;
}

void vkr_zerofg_set_refresh_rate(VkrZeroFg* z, float refresh_rate) {
    if (!z) return;
    lsfg::LsfgPacerConfig config = z->pacer.Config();
    if (config.refresh_rate == refresh_rate) return;
    config.refresh_rate = refresh_rate;
    z->pacer.SetConfig(config);
}

bool vkr_zerofg_needs_rebuild(const VkrZeroFg* z, uint32_t width, uint32_t height, VkFormat format) {
    if (!z || z->unavailable) return false;
    return !z->engine || z->built_extent.width != width || z->built_extent.height != height ||
           z->built_format != format || z->built_contexts != z->contexts;
}

static bool BuildEngine(VkrZeroFg* z, uint32_t width, uint32_t height, VkFormat format) {
    const zerofg::Backend backends[2] = {zerofg::Backend::kAuto, zerofg::Backend::kCompat};
    for (int attempt = 0; attempt < 2; ++attempt) {
        z->createInfo.backend = backends[attempt];
        z->createInfo.frame_context_count = z->contexts;
        zerofg::Status status = zerofg::Status::kSuccess;
        z->engine = zerofg::Interpolator::Create(z->createInfo, &status);
        if (!z->engine) {
            ZLOGW("Create failed (backend %s): status %d", attempt ? "compat" : "auto", (int)status);
            continue;
        }
        // Our generated targets are RGBA8 with TRANSFER_DST and STORAGE, not A2B10G10R10: ZeroFG writes an
        // internal A2B10G10R10 image and blits into the target.
        status = z->engine->Resize(width, height, format, format);
        if (status == zerofg::Status::kSuccess) {
            ZLOG("ready: %ux%u format %d, backend %s (auto = modern), contexts %u, multiplier x%u", width, height,
                 (int)format, attempt ? "compat" : "auto", z->contexts, z->multiplier);
            return true;
        }
        ZLOGW("Resize %ux%u failed (backend %s): status %d", width, height, attempt ? "compat" : "auto", (int)status);
        z->engine.reset();
    }
    return false;
}

bool vkr_zerofg_prepare(VkrZeroFg* z, uint32_t width, uint32_t height, VkFormat format) {
    if (!z || z->unavailable) return false;
    if (width == 0 || height == 0 || format == VK_FORMAT_UNDEFINED) return false;
    if (!vkr_zerofg_needs_rebuild(z, width, height, format)) return z->engine != nullptr;

    Idle(z);
    z->engine.reset();
    FreeSlots(z);
    for (auto& t : z->targets) t = Target{};
    if (!MakeSlots(z, VkExtent2D{width, height}, format) || !BuildEngine(z, width, height, format)) {
        ZLOGW("engine build failed at %ux%u; frame generation unavailable (real frames only)", width, height);
        FreeSlots(z);
        z->unavailable = true;
        return false;
    }
    z->built_extent = VkExtent2D{width, height};
    z->built_format = format;
    z->built_contexts = z->contexts;
    z->base_count = z->frame_count;
    z->warm_streak = 0;
    z->warm = false;
    z->generated = false;
    z->failures = 0;
    z->pacer.Reset();
    return true;
}

uint32_t vkr_zerofg_plan(VkrZeroFg* z, uint32_t capacity, uint64_t source_frames) {
    if (!z || z->unavailable) return 0;
    z->plan = z->pacer.Plan(std::min<size_t>(capacity, kMaxGenerations), source_frames);
    z->warm = z->plan.warm && z->frame_count >= z->base_count + 1;
    z->warm_streak = z->warm ? z->warm_streak + 1 : 0;
    z->generated = z->warm && z->warm_streak >= 2 && z->plan.generations > 0;
    return z->generated ? static_cast<uint32_t>(z->plan.generations) : 0;
}

void vkr_zerofg_process(VkrZeroFg* z, VkCommandBuffer cmd, VkImage source, VkExtent2D source_extent,
                        VkExtent2D extent, uint32_t generations) {
    if (!z || !z->engine || z->unavailable) return;
    const uint64_t count = z->frame_count++;
    {
        // Pause, loading screen or a stalled game: do not interpolate towards a frame from long ago.
        auto stamp = std::chrono::steady_clock::now();
        if (z->lastProcess.time_since_epoch().count() != 0 && stamp - z->lastProcess > kStaleGap) {
            z->base_count = count;
            z->warm_streak = 0;
            z->pacer.Reset();
        }
        z->lastProcess = stamp;
    }
    z->last_count = count;
    z->last_generations = generations;
    Slot& dst = z->slots[count & 1];

    if (z->queryPool) {
        const uint32_t q = static_cast<uint32_t>(count % kQuerySlots);
        if (z->queryWritten[q]) {
            uint64_t ts[2] = {};
            if (z->getQueryPoolResults(z->device, z->queryPool, q * 2, 2, sizeof(ts), ts, sizeof(uint64_t),
                                       VK_QUERY_RESULT_64_BIT) == VK_SUCCESS) {
                double ms = (double)(ts[1] - ts[0]) * (double)z->timestampPeriod / 1e6;
                z->gpuMsSum += ms;
                z->gpuMsMax = std::max(z->gpuMsMax, ms);
                ++z->gpuMsCount;
            }
            z->queryWritten[q] = false;
        }
        z->cmdResetQueryPool(cmd, z->queryPool, q * 2, 2);
    }
    auto now = std::chrono::steady_clock::now();
    if (now - z->lastLog > std::chrono::seconds(5)) {
        ZLOG("frames %llu, pairs %llu, gpu per pair-set avg %.2f ms max %.2f ms (n=%u), x%u, generations %u, picture %ux%u, failures %u",
             (unsigned long long)z->frame_count, (unsigned long long)z->pairs, z->gpuMsCount ? z->gpuMsSum / z->gpuMsCount : 0.0, z->gpuMsMax,
             z->gpuMsCount, z->multiplier, generations, z->built_extent.width, z->built_extent.height, z->failures);
        z->gpuMsSum = 0;
        z->gpuMsCount = 0;
        z->gpuMsMax = 0;
        z->lastLog = now;
    }

    const VkImageMemoryBarrier before[] = {
        Barrier(source, VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT, VK_ACCESS_TRANSFER_READ_BIT, VK_IMAGE_LAYOUT_GENERAL,
                VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL),
        Barrier(dst.image, VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_SHADER_WRITE_BIT | VK_ACCESS_TRANSFER_READ_BIT,
                VK_ACCESS_TRANSFER_WRITE_BIT, dst.layout, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL),
    };
    vkd.CmdPipelineBarrier(cmd,
                           VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT | VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT |
                               VK_PIPELINE_STAGE_TRANSFER_BIT,
                           VK_PIPELINE_STAGE_TRANSFER_BIT, 0, 0, nullptr, 0, nullptr, 2, before);
    if (source_extent.width == extent.width && source_extent.height == extent.height) {
        VkImageCopy region{};
        region.srcSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
        region.dstSubresource = region.srcSubresource;
        region.extent = {extent.width, extent.height, 1};
        vkd.CmdCopyImage(cmd, source, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, dst.image,
                         VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, &region);
    } else {
        VkImageBlit region{};
        region.srcSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
        region.dstSubresource = region.srcSubresource;
        region.srcOffsets[1] = {(int32_t)source_extent.width, (int32_t)source_extent.height, 1};
        region.dstOffsets[1] = {(int32_t)extent.width, (int32_t)extent.height, 1};
        vkd.CmdBlitImage(cmd, source, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, dst.image,
                         VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, &region, VK_FILTER_LINEAR);
    }
    const VkImageMemoryBarrier after[] = {
        Barrier(source, VK_ACCESS_TRANSFER_READ_BIT, VK_ACCESS_TRANSFER_READ_BIT | VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT,
                VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, VK_IMAGE_LAYOUT_GENERAL),
        Barrier(dst.image, VK_ACCESS_TRANSFER_WRITE_BIT, VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_TRANSFER_READ_BIT,
                VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_IMAGE_LAYOUT_GENERAL),
    };
    vkd.CmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_TRANSFER_BIT,
                           VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT | VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT |
                               VK_PIPELINE_STAGE_TRANSFER_BIT,
                           0, 0, nullptr, 0, nullptr, 2, after);
    dst.layout = VK_IMAGE_LAYOUT_GENERAL;
}

void vkr_zerofg_generate_into(VkrZeroFg* z, VkCommandBuffer cmd, uint32_t generation, uint32_t target_index,
                              VkImage target_image, VkImageView target_view, uint32_t width, uint32_t height) {
    if (!z || !z->engine || z->unavailable || z->last_count < z->base_count + 1 || target_index >= kMaxTargets) return;
    const uint32_t total = std::max(1u, z->last_generations);
    const Slot& cur = z->slots[z->last_count & 1];
    const Slot& prev = z->slots[(z->last_count - 1) & 1];
    Target& out = z->targets[target_index];
    if (out.image != target_image) {
        out.image = target_image;
        out.layout = VK_IMAGE_LAYOUT_UNDEFINED;
    }
    if (out.layout != VK_IMAGE_LAYOUT_GENERAL) {
        VkImageMemoryBarrier b = Barrier(target_image, 0, VK_ACCESS_SHADER_WRITE_BIT | VK_ACCESS_TRANSFER_WRITE_BIT,
                                         out.layout, VK_IMAGE_LAYOUT_GENERAL);
        vkd.CmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT,
                               VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT | VK_PIPELINE_STAGE_TRANSFER_BIT, 0, 0, nullptr, 0,
                               nullptr, 1, &b);
        out.layout = VK_IMAGE_LAYOUT_GENERAL;
    }

    const uint32_t q = static_cast<uint32_t>(z->last_count % kQuerySlots);
    if (z->queryPool && generation == 0)
        z->cmdWriteTimestamp(cmd, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, z->queryPool, q * 2);

    auto wrap = [&](const Slot& s, uint64_t sequence) {
        zerofg::Image img;
        img.image = s.image;
        img.view = s.view;
        img.layout = VK_IMAGE_LAYOUT_GENERAL;
        img.format = z->built_format;
        img.width = z->built_extent.width;
        img.height = z->built_extent.height;
        img.usage = kSlotUsage;
        img.sequence = sequence;
        return img;
    };
    // Sequence = real frame number + 1 (0 means unknown): strictly increasing, consecutive pairs share a frame.
    zerofg::Image previous = wrap(prev, z->last_count);
    zerofg::Image current = wrap(cur, z->last_count + 1);
    zerofg::Image output;
    output.image = target_image;
    output.view = target_view;
    output.layout = VK_IMAGE_LAYOUT_GENERAL;
    output.format = z->built_format;
    output.width = width;
    output.height = height;
    output.usage = VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_STORAGE_BIT | VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT |
                   VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT;
    const float phase = static_cast<float>(generation + 1) / static_cast<float>(total + 1);
    const uint32_t context = static_cast<uint32_t>(z->context_ring++ % z->contexts);
    zerofg::Status status = z->engine->Interpolate(cmd, context, previous, current, phase, output);
    if (status != zerofg::Status::kSuccess) {
        if (++z->failures <= 5 || z->failures % 300 == 0)
            ZLOGW("Interpolate failed: status %d (phase %.2f, ctx %u, failures %u)", (int)status, phase, context,
                  z->failures);
        if (z->failures > 120) {
            ZLOGW("too many Interpolate failures: real frames only");
            z->unavailable = true;
        }
    } else {
        z->failures = 0;
        ++z->pairs;
    }
    // Make ZeroFG's writes visible to the renderer's copy of the generated frame to the swapchain.
    VkMemoryBarrier mb{VK_STRUCTURE_TYPE_MEMORY_BARRIER};
    mb.srcAccessMask = VK_ACCESS_MEMORY_WRITE_BIT;
    mb.dstAccessMask = VK_ACCESS_TRANSFER_READ_BIT | VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_MEMORY_READ_BIT;
    vkd.CmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT,
                           VK_PIPELINE_STAGE_TRANSFER_BIT | VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT, 0, 1, &mb, 0, nullptr,
                           0, nullptr);
    if (z->queryPool && generation + 1 == total) {
        z->cmdWriteTimestamp(cmd, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT, z->queryPool, q * 2 + 1);
        z->queryWritten[q] = true;
    }
}

void vkr_zerofg_forget_targets(VkrZeroFg* z) {
    if (!z) return;
    for (auto& t : z->targets) t = Target{};
}

void vkr_zerofg_reset(VkrZeroFg* z) {
    if (!z) return;
    z->pacer.Reset();
    z->warm_streak = 0;
    z->warm = false;
    z->generated = false;
    z->plan = {};
    // A new scene or size: the previous real frame is stale; the sequence keeps increasing.
    z->base_count = z->frame_count;
}
