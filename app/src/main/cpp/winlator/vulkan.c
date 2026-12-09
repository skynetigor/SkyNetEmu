#include <vulkan/vulkan.h>

#include <jni.h>
#include <dlfcn.h>
#include <android/log.h>
#include <sys/stat.h>
#include <unistd.h>
#include <stdlib.h>
#include <string.h>
#include <fcntl.h>
#include <android/api-level.h>
#include "../adrenotools/include/adrenotools/driver.h"
#include "jni_names.h"
#include "jni_register.h"

#define LOG_TAG "System.out"
#define printf(...) __android_log_print(ANDROID_LOG_DEBUG, LOG_TAG, __VA_ARGS__)

VkInstance instance;
VkPhysicalDevice physicalDevice = VK_NULL_HANDLE;
PFN_vkGetPhysicalDeviceProperties getPhysicalDeviceProperties;
PFN_vkEnumerateDeviceExtensionProperties enumerateDeviceExtensionProperties;
PFN_vkEnumeratePhysicalDevices enumeratePhysicalDevices;
PFN_vkDestroyInstance destroyInstance;

static void *vulkan_handle = NULL;


static char *get_native_library_dir(JNIEnv *env, jobject context) {
    char *native_libdir = NULL;

    if (context != NULL) {
        jclass class_ = (*env)->FindClass(env, SKY_JNI_CLASS_APP_UTILS);
        jmethodID getNativeLibraryDir = (*env)->GetStaticMethodID(env, class_,
                                                               SKY_JNI_STATIC_METHOD_APP_UTILS__GET_NATIVE_LIB_DIR);
        jstring nativeLibDir = (jstring)(*env)->CallStaticObjectMethod(env, class_,
                                                                     getNativeLibraryDir,
                                                                     context);
        if (nativeLibDir)
            native_libdir = (char *)(*env)->GetStringUTFChars(env, nativeLibDir, NULL);
    }

    return native_libdir;
}

static char *get_driver_path(JNIEnv *env, jobject context, const char *driver_name) {
    char *driver_path = NULL;
    char *absolute_path;

    if (!context) return NULL;
    // ContextImpl (including an instrumentation target context) is not a ContextWrapper. Resolve the virtual method
    // on Context so the method ID is valid for every Context implementation passed by the Java API.
    jclass contextClass = (*env)->FindClass(env, SKY_JNI_CLASS_ANDROID_CONTEXT);
    if (!contextClass) return NULL;
    jmethodID getFilesDir = (*env)->GetMethodID(env, contextClass, SKY_JNI_METHOD_ANDROID_CONTEXT__GET_FILES_DIR);
    if (!getFilesDir) return NULL;
    jobject  filesDirObj = (*env)->CallObjectMethod(env, context, getFilesDir);
    if (!filesDirObj || (*env)->ExceptionCheck(env)) return NULL;
    jclass fileClass = (*env)->GetObjectClass(env, filesDirObj);
    jmethodID getAbsolutePath = (*env)->GetMethodID(env, fileClass, SKY_JNI_METHOD_JAVA_FILE__GET_ABSOLUTE_PATH);
    jstring absolutePath = (jstring)(*env)->CallObjectMethod(env,filesDirObj,
                                                             getAbsolutePath);

    if (absolutePath) {
        absolute_path = (char *)(*env)->GetStringUTFChars(env,absolutePath, NULL);
        asprintf(&driver_path, "%s/contents/adrenotools/%s/", absolute_path, driver_name);
        (*env)->ReleaseStringUTFChars(env,absolutePath, absolute_path);
    }

    return driver_path;
}

static char *get_library_name(JNIEnv *env, jobject context, const char *driver_name) {
    char *library_name = NULL;

    jclass adrenotoolsManager = (*env)->FindClass(env, SKY_JNI_CLASS_ADRENOTOOLS_MANAGER);
    jmethodID constructor = (*env)->GetMethodID(env, adrenotoolsManager, SKY_JNI_METHOD_ADRENOTOOLS_MANAGER__INIT);
    jobject  adrenotoolsManagerObj = (*env)->NewObject(env, adrenotoolsManager, constructor, context);
    jmethodID getLibraryName = (*env)->GetMethodID(env, adrenotoolsManager, SKY_JNI_METHOD_ADRENOTOOLS_MANAGER__GET_LIBRARY_NAME);
    jstring driverName = (*env)->NewStringUTF(env, driver_name);
    jstring libraryName = (jstring)(*env)->CallObjectMethod(env, adrenotoolsManagerObj,getLibraryName, driverName);

    if (libraryName)
        library_name = (char *)(*env)->GetStringUTFChars(env, libraryName, NULL);

    return library_name;
}

static void preload_first_existing(const char **candidates) {
    for (int i = 0; candidates[i]; i++) {
        if (dlopen(candidates[i], RTLD_GLOBAL | RTLD_NOW))
            return;
    }
}

static void preload_vendor_icd_deps() {
    const char *jpeg_candidates[] = {
        "/system/lib64/libjpeg.so",
        "/system_ext/lib64/libjpeg.so",
        "libjpeg.so",
        NULL,
    };
    preload_first_existing(jpeg_candidates);

    const char *crypto_candidates[] = {
        "libcrypto.so",
        NULL,
    };
    preload_first_existing(crypto_candidates);
}

static void init_original_vulkan() {
    vulkan_handle = dlopen("/system/lib64/libvulkan.so", RTLD_LOCAL | RTLD_NOW);
}

static void init_vulkan(JNIEnv  *env, jobject context, const char *driver_name) {
    char *tmpdir = NULL;
    char *library_name = NULL;
    char *native_library_dir = NULL;
    vulkan_handle = NULL;
    preload_vendor_icd_deps();

    const char *driver_path = get_driver_path(env, context, driver_name);

    if (driver_path && (access(driver_path, F_OK) == 0)) {
        library_name = get_library_name(env, context, driver_name);
        native_library_dir = get_native_library_dir(env, context);
        asprintf(&tmpdir, "%s%s", driver_path, "temp");
        if (tmpdir) mkdir(tmpdir, S_IRWXU | S_IRWXG);
    }

    if (tmpdir && native_library_dir && library_name && library_name[0])
        vulkan_handle = adrenotools_open_libvulkan(RTLD_LOCAL | RTLD_NOW, ADRENOTOOLS_DRIVER_CUSTOM, tmpdir, native_library_dir, driver_path, library_name, NULL, NULL);
    free(tmpdir);
    free((void *)driver_path);
}

static VkResult create_instance(jstring driverName, JNIEnv *env, jobject context) {
    VkResult result;
    VkInstanceCreateInfo create_info = {};
    char *driver_name = NULL;

    if (driverName != NULL)
        driver_name = (char *)(*env)->GetStringUTFChars(env, driverName, NULL);

    if (driver_name && strcmp(driver_name, "System"))
        init_vulkan(env, context, driver_name);
    else
        init_original_vulkan();

    if (!vulkan_handle)
        return VK_ERROR_INITIALIZATION_FAILED;

    PFN_vkGetInstanceProcAddr gip = (PFN_vkGetInstanceProcAddr)dlsym(vulkan_handle, "vkGetInstanceProcAddr");
    PFN_vkCreateInstance createInstance = (PFN_vkCreateInstance)dlsym(vulkan_handle, "vkCreateInstance");
    PFN_vkEnumerateInstanceVersion enumerateInstanceVersion = (PFN_vkEnumerateInstanceVersion)dlsym(vulkan_handle, "vkEnumerateInstanceVersion");

    if (!gip || !createInstance || !enumerateInstanceVersion)
        return VK_ERROR_INITIALIZATION_FAILED;

    int apiLevel = android_get_device_api_level();

    VkApplicationInfo app_info = {};
    app_info.sType = VK_STRUCTURE_TYPE_APPLICATION_INFO;
    app_info.pApplicationName = "Winlator";
    app_info.applicationVersion = VK_MAKE_VERSION(1, 0, 0);
    app_info.pEngineName = "Winlator";
    app_info.engineVersion = VK_MAKE_VERSION(1, 0, 0);
    if (apiLevel > 32)
        app_info.apiVersion = VK_API_VERSION_1_0;
    else
        enumerateInstanceVersion(&app_info.apiVersion);

    create_info.sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO;
    create_info.pNext = NULL;
    create_info.flags = 0;
    create_info.pApplicationInfo = &app_info;
    create_info.enabledLayerCount = 0;
    create_info.enabledExtensionCount = 0;

    result = createInstance(&create_info, NULL, &instance);

    if (result != VK_SUCCESS)
        return result;

    getPhysicalDeviceProperties = (PFN_vkGetPhysicalDeviceProperties)gip(instance, "vkGetPhysicalDeviceProperties");
    destroyInstance = (PFN_vkDestroyInstance)gip(instance, "vkDestroyInstance");
    enumerateDeviceExtensionProperties = (PFN_vkEnumerateDeviceExtensionProperties)gip(instance, "vkEnumerateDeviceExtensionProperties");
    enumeratePhysicalDevices = (PFN_vkEnumeratePhysicalDevices)gip(instance, "vkEnumeratePhysicalDevices");

    if (!getPhysicalDeviceProperties || !destroyInstance || !enumerateDeviceExtensionProperties || !enumeratePhysicalDevices)
        return VK_ERROR_INITIALIZATION_FAILED;

    return VK_SUCCESS;
}

static VkResult enumerate_physical_devices() {
    VkResult result;
    uint32_t deviceCount;

    result = enumeratePhysicalDevices(instance, &deviceCount, NULL);

    if (result != VK_SUCCESS)
        return result;

    if (deviceCount < 1)
        return VK_ERROR_INITIALIZATION_FAILED;

    VkPhysicalDevice *pdevices = malloc(sizeof(VkPhysicalDevice) * deviceCount);
    if (!pdevices)
        return VK_ERROR_OUT_OF_HOST_MEMORY;

    result = enumeratePhysicalDevices(instance, &deviceCount, pdevices);

    if (result != VK_SUCCESS)
        return result;

    physicalDevice = pdevices[0];

    if (physicalDevice == VK_NULL_HANDLE)
        return VK_ERROR_INITIALIZATION_FAILED;

    return VK_SUCCESS;
}

static jstring
gpu_information_getVulkanVersion(JNIEnv *env, jclass obj, jstring driverName, jobject context) {
    VkPhysicalDeviceProperties props = {};
    char *driverVersion;

    if  (create_instance(driverName, env, context) != VK_SUCCESS) {
        printf("Failed to create instance");
        return (*env)->NewStringUTF(env, "Unknown");
    }

    if (enumerate_physical_devices() != VK_SUCCESS) {
        printf("Failed to query physical devices");
        return (*env)->NewStringUTF(env, "Unknown");
    }

    getPhysicalDeviceProperties(physicalDevice, &props);
    uint32_t api_version_major = VK_VERSION_MAJOR(props.apiVersion);
    uint32_t api_version_minor = VK_VERSION_MINOR(props.apiVersion);
    uint32_t api_version_patch = VK_VERSION_PATCH(props.apiVersion);
    asprintf(&driverVersion, "%d.%d.%d", api_version_major, api_version_minor, api_version_patch);

    destroyInstance(instance, NULL);

    if (vulkan_handle)
        dlclose(vulkan_handle);

    return (*env)->NewStringUTF(env, driverVersion);
}

static jint
gpu_information_getVendorID(JNIEnv *env, jclass obj, jstring driverName, jobject context) {
    VkPhysicalDeviceProperties props = {};
    uint32_t vendorID;

    if  (create_instance(driverName, env, context) != VK_SUCCESS) {
        printf("Failed to create instance");
        return 0;
    }

    if (enumerate_physical_devices() != VK_SUCCESS) {
        printf("Failed to query physical devices");
        return 0;
    }

    getPhysicalDeviceProperties(physicalDevice, &props);
    vendorID = props.vendorID;

    destroyInstance(instance, NULL);

    if (vulkan_handle)
        dlclose(vulkan_handle);

    return vendorID;
}


static jstring
gpu_information_getRenderer(JNIEnv *env, jclass obj, jstring driverName, jobject context) {
    VkPhysicalDeviceProperties props = {};
    char *renderer;


    if  (create_instance(driverName, env, context) != VK_SUCCESS) {
        printf("Failed to create instance");
        return (*env)->NewStringUTF(env, "Unknown");
    }

    if (enumerate_physical_devices() != VK_SUCCESS) {
        printf("Failed to query physical devices");
        return (*env)->NewStringUTF(env, "Unknown");
    }

    getPhysicalDeviceProperties(physicalDevice, &props);
    asprintf(&renderer, "%s", props.deviceName);

    destroyInstance(instance, NULL);

    if (vulkan_handle)
        dlclose(vulkan_handle);

    return (*env)->NewStringUTF(env, renderer);
}

static jobjectArray
gpu_information_enumerateExtensions(JNIEnv *env, jclass obj, jstring driverName, jobject context) {
    jobjectArray extensions;
    VkResult result;
    uint32_t extensionCount;

    if  (create_instance(driverName, env, context) != VK_SUCCESS) {
        printf("Failed to create instance");
        return (*env)->NewObjectArray(env, 0, (*env)->FindClass(env, SKY_JNI_CLASS_JAVA_STRING), NULL);
    }

    if (enumerate_physical_devices() != VK_SUCCESS) {
        printf("Failed to query physical devices");
        return (*env)->NewObjectArray(env, 0, (*env)->FindClass(env, SKY_JNI_CLASS_JAVA_STRING), NULL);
    }

    result = enumerateDeviceExtensionProperties(physicalDevice, NULL, &extensionCount, NULL);

    if (result != VK_SUCCESS || extensionCount < 1) {
        printf("Failed to query extension count");
        return (*env)->NewObjectArray(env, 0, (*env)->FindClass(env, SKY_JNI_CLASS_JAVA_STRING), NULL);
    }

    VkExtensionProperties *extensionProperties = malloc(sizeof(VkExtensionProperties) * extensionCount);
    enumerateDeviceExtensionProperties(physicalDevice, NULL, &extensionCount,
                                       extensionProperties);

    if (result != VK_SUCCESS) {
        printf("Failed to query extensions");
        return (*env)->NewObjectArray(env, 0, (*env)->FindClass(env, SKY_JNI_CLASS_JAVA_STRING), NULL);
    }

    extensions = (jobjectArray) (*env)->NewObjectArray(env, extensionCount,
                                                       (*env)->FindClass(env, SKY_JNI_CLASS_JAVA_STRING),
                                                       NULL);
    for (int i = 0; i < extensionCount; i++) {
        (*env)->SetObjectArrayElement(env, extensions, i,
                                      (*env)->NewStringUTF(env, extensionProperties[i].extensionName));
    }

    destroyInstance(instance, NULL);

    if (vulkan_handle)
        dlclose(vulkan_handle);

    return extensions;
}

static const JNINativeMethod gpu_information_methods[] = {
    {"getVulkanVersion", "(Ljava/lang/String;Landroid/content/Context;)Ljava/lang/String;", (void *)gpu_information_getVulkanVersion},
    {"getVendorID", "(Ljava/lang/String;Landroid/content/Context;)I", (void *)gpu_information_getVendorID},
    {"getRenderer", "(Ljava/lang/String;Landroid/content/Context;)Ljava/lang/String;", (void *)gpu_information_getRenderer},
    {"enumerateExtensions", "(Ljava/lang/String;Landroid/content/Context;)[Ljava/lang/String;", (void *)gpu_information_enumerateExtensions},
};

int skynet_register_gpu_information(JNIEnv *env) {
    return skynet_jni_register_class(env, SKY_JNI_CLASS_GPU_INFORMATION, gpu_information_methods,
                                     (jint)(sizeof(gpu_information_methods) / sizeof(gpu_information_methods[0])));
}
