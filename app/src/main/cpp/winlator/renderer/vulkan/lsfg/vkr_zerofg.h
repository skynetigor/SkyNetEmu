// ZeroFG: a second engine behind the same seam as vkr_lsfg.h (the functions mirror it one to one).
#pragma once

#include <stdbool.h>
#include <stdint.h>

#include "../vk_dispatch.h"

#ifdef __cplusplus
extern "C" {
#endif

typedef struct VkrZeroFg VkrZeroFg;

/* Balanced (ReallyZero) mode only: see kZeroFgQuality in vkr_zerofg.cpp. */
VkrZeroFg* vkr_zerofg_create(VkInstance instance, VkPhysicalDevice physical_device, VkDevice device,
                             PFN_vkGetInstanceProcAddr gipa, bool sync2_enabled, bool float16_enabled);
/* True once the engine could not be built or gave up after repeated failures: real frames only. */
bool vkr_zerofg_unavailable(const VkrZeroFg* z);
void vkr_zerofg_destroy(VkrZeroFg* z);
void vkr_zerofg_configure(VkrZeroFg* z, uint32_t multiplier, uint32_t target_rate, float refresh_rate);
void vkr_zerofg_set_refresh_rate(VkrZeroFg* z, float refresh_rate);
bool vkr_zerofg_needs_rebuild(const VkrZeroFg* z, uint32_t width, uint32_t height, VkFormat format);
bool vkr_zerofg_prepare(VkrZeroFg* z, uint32_t width, uint32_t height, VkFormat format);
uint32_t vkr_zerofg_plan(VkrZeroFg* z, uint32_t capacity, uint64_t source_frames);
void vkr_zerofg_process(VkrZeroFg* z, VkCommandBuffer cmd, VkImage source, VkExtent2D source_extent,
                        VkExtent2D extent, uint32_t generations);
void vkr_zerofg_generate_into(VkrZeroFg* z, VkCommandBuffer cmd, uint32_t generation, uint32_t target_index,
                              VkImage target_image, VkImageView target_view, uint32_t width, uint32_t height);
void vkr_zerofg_forget_targets(VkrZeroFg* z);
void vkr_zerofg_reset(VkrZeroFg* z);

#ifdef __cplusplus
}
#endif
