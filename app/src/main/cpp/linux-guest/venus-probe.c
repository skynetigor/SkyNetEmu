/*
 * Resolve Vulkan and Xlib through the same Box64 wrappers as the game.
 * Build the assets/linux/venus-probe-x86_64 executable with the Vulkan SDK headers:
 * zig cc -target x86_64-linux-gnu.2.17 -O2 -s -I <Vulkan headers> venus-probe.c -ldl -o venus-probe-x86_64
 */
#include <dlfcn.h>
#include <stdio.h>
#include <stdlib.h>
#include <vulkan/vulkan_core.h>

typedef struct _XDisplay Display;
typedef unsigned long Window;
typedef unsigned long VisualID;
#include <vulkan/vulkan_xlib.h>

int main(void)
{
    const char *stage = "loader";
    VkResult result = VK_ERROR_INITIALIZATION_FAILED;
    uint32_t count = 0, api = 0, driver = 0;
    int graphics_present = 0;
    void *vulkan = dlopen("libvulkan.so.1", RTLD_NOW | RTLD_LOCAL);
    if (!vulkan) goto report;
    PFN_vkGetInstanceProcAddr get_proc = dlsym(vulkan, "vkGetInstanceProcAddr");
    if (!get_proc) goto report;
    PFN_vkCreateInstance create_instance = (PFN_vkCreateInstance)get_proc(NULL, "vkCreateInstance");
    if (!create_instance) goto report;

    stage = "instance";
    const char *extensions[] = {VK_KHR_SURFACE_EXTENSION_NAME, VK_KHR_XLIB_SURFACE_EXTENSION_NAME};
    VkApplicationInfo app = {
        .sType = VK_STRUCTURE_TYPE_APPLICATION_INFO,
        .pApplicationName = "SkyNetEmu Vulkan probe",
        .apiVersion = VK_API_VERSION_1_2,
    };
    VkInstanceCreateInfo info = {
        .sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO,
        .pApplicationInfo = &app,
        .enabledExtensionCount = 2,
        .ppEnabledExtensionNames = extensions,
    };
    VkInstance instance;
    result = create_instance(&info, NULL, &instance);
    if (result != VK_SUCCESS) goto report;

#define LOAD(name) PFN_vk##name name = (PFN_vk##name)get_proc(instance, "vk" #name)
    LOAD(EnumeratePhysicalDevices);
    LOAD(GetPhysicalDeviceProperties2);
    LOAD(GetPhysicalDeviceQueueFamilyProperties);
    LOAD(GetPhysicalDeviceSurfaceSupportKHR);
    LOAD(CreateXlibSurfaceKHR);
    LOAD(DestroySurfaceKHR);
    LOAD(DestroyInstance);
#undef LOAD
    stage = "instance_functions";
    if (!EnumeratePhysicalDevices || !GetPhysicalDeviceProperties2 || !GetPhysicalDeviceQueueFamilyProperties
            || !GetPhysicalDeviceSurfaceSupportKHR || !CreateXlibSurfaceKHR || !DestroySurfaceKHR || !DestroyInstance) {
        result = VK_ERROR_INITIALIZATION_FAILED;
        if (DestroyInstance) DestroyInstance(instance, NULL);
        goto report;
    }

    stage = "enumerate";
    VkPhysicalDevice devices[16];
    uint32_t available = 16;
    result = EnumeratePhysicalDevices(instance, &count, NULL);
    if (result != VK_SUCCESS || !count) goto destroy_instance;
    result = EnumeratePhysicalDevices(instance, &available, devices);
    if (result != VK_SUCCESS && result != VK_INCOMPLETE) goto destroy_instance;

    // Prefer reporting Venus if it is visible, even when it cannot present.
    int venus = 0;
    for (uint32_t i = 0; i < available; i++) {
        VkPhysicalDeviceDriverProperties properties = {
            .sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_DRIVER_PROPERTIES,
        };
        VkPhysicalDeviceProperties2 device = {
            .sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2,
            .pNext = &properties,
        };
        GetPhysicalDeviceProperties2(devices[i], &device);
        if (i == 0 || properties.driverID == VK_DRIVER_ID_MESA_VENUS) {
            devices[0] = devices[i];
            api = device.properties.apiVersion;
            driver = properties.driverID;
        }
        if (driver == VK_DRIVER_ID_MESA_VENUS) {
            venus = 1;
            break;
        }
    }

    stage = "x11";
    result = VK_ERROR_INITIALIZATION_FAILED;
    void *xlib = dlopen("libX11.so.6", RTLD_NOW | RTLD_LOCAL);
    if (!xlib) goto destroy_instance;
    Display *(*open_display)(const char *) = dlsym(xlib, "XOpenDisplay");
    Window (*root_window)(Display *) = dlsym(xlib, "XDefaultRootWindow");
    Window (*create_window)(Display *, Window, int, int, unsigned, unsigned, unsigned,
                            unsigned long, unsigned long) = dlsym(xlib, "XCreateSimpleWindow");
    int (*sync_display)(Display *, int) = dlsym(xlib, "XSync");
    int (*close_display)(Display *) = dlsym(xlib, "XCloseDisplay");
    if (!open_display || !root_window || !create_window || !sync_display || !close_display) goto destroy_instance;
    Display *display = open_display(NULL);
    if (!display) goto destroy_instance;
    Window window = create_window(display, root_window(display), 0, 0, 16, 16, 0, 0, 0);
    sync_display(display, 0);

    stage = "surface";
    VkXlibSurfaceCreateInfoKHR surface_info = {
        .sType = VK_STRUCTURE_TYPE_XLIB_SURFACE_CREATE_INFO_KHR,
        .dpy = display,
        .window = window,
    };
    VkSurfaceKHR surface;
    result = CreateXlibSurfaceKHR(instance, &surface_info, NULL, &surface);
    if (result == VK_SUCCESS) {
        stage = venus ? "present" : "unexpected_driver";
        uint32_t queues = 0;
        GetPhysicalDeviceQueueFamilyProperties(devices[0], &queues, NULL);
        VkQueueFamilyProperties queue_properties[64];
        if (queues > 64) queues = 64;
        GetPhysicalDeviceQueueFamilyProperties(devices[0], &queues, queue_properties);
        for (uint32_t i = 0; i < queues; i++) {
            if (!(queue_properties[i].queueFlags & VK_QUEUE_GRAPHICS_BIT)) continue;
            VkBool32 supported = VK_FALSE;
            result = GetPhysicalDeviceSurfaceSupportKHR(devices[0], i, surface, &supported);
            if (result == VK_SUCCESS && supported) {
                graphics_present = 1;
                break;
            }
        }
        DestroySurfaceKHR(instance, surface, NULL);
    }
    close_display(display);
destroy_instance:
    DestroyInstance(instance, NULL);
report:
    printf("Vulkan probe stage=%s result=%d devices=%u driverID=%u api=%u.%u.%u graphicsPresent=%d\n",
           stage, result, count, driver, VK_API_VERSION_MAJOR(api), VK_API_VERSION_MINOR(api),
           VK_API_VERSION_PATCH(api), graphics_present);
    return 0;
}
