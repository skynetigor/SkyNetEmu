#include <jni.h>
#include <android/native_window_jni.h>
#include <dlfcn.h>
#include <sys/stat.h>
#include <unistd.h>
#include <cstdlib>
#include <cstring>
#include <algorithm>
#include <string>
#include <exception>
#include "../../../adrenotools/include/adrenotools/driver.h"
#include "VulkanRendererContext.h"
#include "../../jni_names.h"
#include "../../jni_register.h"

static void* openAdrenotoolsDriver(const char* driverPath, const char* libraryName,
                                   const char* nativeLibDir) {
    if (!driverPath || !libraryName || !libraryName[0] || !nativeLibDir) return nullptr;
    if (access(driverPath, F_OK) != 0) {
        __android_log_print(ANDROID_LOG_ERROR,"Winlator_Renderer",
            "openAdrenotoolsDriver: driverPath not accessible: %s", driverPath);
        return nullptr;
    }
    char tmpdir[512];
    snprintf(tmpdir, sizeof(tmpdir), "%stemp", driverPath);
    mkdir(tmpdir, S_IRWXU | S_IRWXG);
    __android_log_print(ANDROID_LOG_DEBUG,"Winlator_Renderer",
        "openAdrenotoolsDriver: driverPath=%s lib=%s nativeLibDir=%s tmp=%s",
        driverPath, libraryName, nativeLibDir, tmpdir);
    setenv("ADRENOTOOLS_DRIVER_PATH", driverPath, 1);
    setenv("ADRENOTOOLS_DRIVER_NAME", libraryName, 1);
    setenv("ADRENOTOOLS_HOOKS_PATH", nativeLibDir, 1);
    const char* redirectDir = getenv("ADRENOTOOLS_REDIRECT_DIR");
    int featureFlags = ADRENOTOOLS_DRIVER_CUSTOM;
    if (redirectDir && redirectDir[0] != '\0') {
        featureFlags |= ADRENOTOOLS_DRIVER_FILE_REDIRECT;
    } else {
        unsetenv("ADRENOTOOLS_DRIVER_FILE_REDIRECT");
    }
    void* handle = adrenotools_open_libvulkan(
        RTLD_LOCAL | RTLD_NOW,
        featureFlags,
        tmpdir,
        nativeLibDir,
        driverPath,
        libraryName,
        (redirectDir && redirectDir[0] != '\0') ? redirectDir : nullptr,
        nullptr);
    if (!handle) {
        __android_log_print(ANDROID_LOG_ERROR,"Winlator_Renderer",
            "openAdrenotoolsDriver: adrenotools_open_libvulkan failed");
    } else {
        __android_log_print(ANDROID_LOG_DEBUG,"Winlator_Renderer",
            "openAdrenotoolsDriver: SUCCESS handle=%p", handle);
    }
    return handle;
}

static jlong vulkanview_nativeInit(
    JNIEnv* env, jobject ,
    jobject surface, jint w, jint h,
    jstring jDriverPath, jstring jLibraryName, jstring jNativeLibDir,
    jboolean validationEnabled, jboolean requireDmaBufImport, jboolean requireSelectedDriver, jboolean pipelineEnabled)
{
    ANativeWindow* win = ANativeWindow_fromSurface(env, surface);
    if (!win) return 0;

    if (validationEnabled == JNI_TRUE) {
        const char* nativeLibDir = jNativeLibDir
            ? env->GetStringUTFChars(jNativeLibDir, nullptr) : nullptr;
        if (nativeLibDir) {
            std::string layerPath = std::string(nativeLibDir) + "/libVkLayer_khronos_validation.so";
            const bool layerPresent = access(layerPath.c_str(), R_OK) == 0;
            __android_log_print(layerPresent
                    ? ANDROID_LOG_INFO : ANDROID_LOG_ERROR, "Winlator_VulkanValidation",
                "requested layer=%s present=%d", layerPath.c_str(),
                layerPresent ? 1 : 0);
            env->ReleaseStringUTFChars(jNativeLibDir, nativeLibDir);
        }
    }

    void* adrenotoolsHandle = nullptr;
    if (jDriverPath && jLibraryName && jNativeLibDir) {
        const char* dp  = env->GetStringUTFChars(jDriverPath,   nullptr);
        const char* lib = env->GetStringUTFChars(jLibraryName,  nullptr);
        const char* nld = env->GetStringUTFChars(jNativeLibDir, nullptr);
        adrenotoolsHandle = openAdrenotoolsDriver(dp, lib, nld);
        env->ReleaseStringUTFChars(jDriverPath,   dp);
        env->ReleaseStringUTFChars(jLibraryName,  lib);
        env->ReleaseStringUTFChars(jNativeLibDir, nld);
    }

    const bool strict = requireDmaBufImport == JNI_TRUE;
    const bool strictDriver = strict || requireSelectedDriver == JNI_TRUE;
    if (strictDriver && jDriverPath &&
            (!adrenotoolsHandle || !dlsym(adrenotoolsHandle, "vkGetInstanceProcAddr"))) {
        ANativeWindow_release(win);
        if (adrenotoolsHandle) dlclose(adrenotoolsHandle);
        env->ThrowNew(env->FindClass(SKY_JNI_CLASS_JAVA_ILLEGAL_STATE_EXCEPTION),
                      "The selected renderer driver could not be loaded. No system-driver fallback was used.");
        return 0;
    }
    VulkanRendererContext* renderer = nullptr;
    try {
        renderer = new VulkanRendererContext(win, w, h, adrenotoolsHandle,
                                             validationEnabled == JNI_TRUE, pipelineEnabled == JNI_TRUE);
    } catch (const std::exception& error) {
        ANativeWindow_release(win);
        if (adrenotoolsHandle) dlclose(adrenotoolsHandle);
        if (strictDriver) env->ThrowNew(env->FindClass(SKY_JNI_CLASS_JAVA_ILLEGAL_STATE_EXCEPTION), error.what());
        return 0;
    } catch (...) {
        ANativeWindow_release(win);
        if (adrenotoolsHandle) dlclose(adrenotoolsHandle);
        if (strictDriver) env->ThrowNew(env->FindClass(SKY_JNI_CLASS_JAVA_ILLEGAL_STATE_EXCEPTION), "Vulkan renderer initialization failed.");
        return 0;
    }
    if (strict && !renderer->supportsDmaBufImport()) {
        __android_log_print(ANDROID_LOG_ERROR, "Winlator_Renderer", "Native output unavailable: %s",
                           renderer->rendererDiagnostics().c_str());
        delete renderer;
        ANativeWindow_release(win);
        env->ThrowNew(env->FindClass(SKY_JNI_CLASS_JAVA_ILLEGAL_STATE_EXCEPTION),
                      "The selected renderer driver does not support DMA-BUF import required for native Vulkan output.");
        return 0;
    }
    return reinterpret_cast<jlong>(renderer);
}

static void vulkanview_nativeResize(
    JNIEnv*, jobject, jlong h, jint w, jint ht)
{
    auto* r = reinterpret_cast<VulkanRendererContext*>(h);
    if (r) r->onSurfaceResized(w, ht);
}

static void vulkanview_nativeDestroy(
    JNIEnv*, jobject, jlong h)
{
    delete reinterpret_cast<VulkanRendererContext*>(h);
}

static void vulkanview_nativeUpdateWindowContent(
    JNIEnv* env, jobject, jlong handle, jlong id, jobject buf,
    jshort w, jshort h, jshort stride, jint x, jint y)
{
    auto* r = reinterpret_cast<VulkanRendererContext*>(handle);
    if (!r || !buf) return;
    void* px = env->GetDirectBufferAddress(buf);
    if (px && env->GetDirectBufferCapacity(buf) >= (jlong)w * h * 4)
        r->updateWindowContent(id, px, w, h, stride, x, y);
}

static void vulkanview_nativeUpdateWindowContentAHB(
    JNIEnv*, jobject, jlong handle, jlong id, jlong ahbPtr,
    jshort w, jshort h, jint x, jint y)
{
    auto* r = reinterpret_cast<VulkanRendererContext*>(handle);
    if (r && ahbPtr)
        r->updateWindowContentAHB(id, reinterpret_cast<AHardwareBuffer*>(ahbPtr), w, h, x, y);
}

static jboolean vulkanview_nativeUpdateWindowContentDmaBuf(
    JNIEnv*, jobject, jlong handle, jlong id, jlong key, jint fd,
    jint w, jint h, jint stride, jint offset)
{
    auto* r = reinterpret_cast<VulkanRendererContext*>(handle);
    return r && r->updateWindowContentDmaBuf(id, key, fd, w, h, stride, offset) ? JNI_TRUE : JNI_FALSE;
}

static void vulkanview_nativeReleaseDmaBuf(
    JNIEnv*, jobject, jlong handle, jlong key)
{
    auto* r = reinterpret_cast<VulkanRendererContext*>(handle);
    if (r) r->releaseDmaBuf(key);
}

static jstring vulkanview_nativeRendererDiagnostics(
    JNIEnv* env, jobject, jlong handle)
{
    auto* r = reinterpret_cast<VulkanRendererContext*>(handle);
    try {
        return env->NewStringUTF(r ? r->rendererDiagnostics().c_str() : "renderer=unavailable");
    } catch (...) {
        // Diagnostics must never unwind through JNI into a rendering callback.
        return nullptr;
    }

}

static jlong vulkanview_nativePresentedFrameCount(
    JNIEnv*, jobject, jlong handle)
{
    auto* r = reinterpret_cast<VulkanRendererContext*>(handle);
    return r ? static_cast<jlong>(r->presentedFrameCount()) : 0;
}

static jboolean vulkanview_nativeRendererFailed(
    JNIEnv*, jobject, jlong handle) {
    auto* r = reinterpret_cast<VulkanRendererContext*>(handle);
    return r && r->rendererFailed.load();
}

static void vulkanview_nativeSetTransformAndScissor(
    JNIEnv*, jobject, jlong handle,
    jfloat ox, jfloat oy, jfloat sx, jfloat sy,
    jboolean hasScissor, jint scX, jint scY, jint scW, jint scH)
{
    auto* r = reinterpret_cast<VulkanRendererContext*>(handle);
    if (r) r->setTransformAndScissor(ox, oy, sx, sy, (bool)hasScissor, scX, scY, scW, scH);
}

static void vulkanview_nativeSetScreenSize(
    JNIEnv*, jobject, jlong handle, jint w, jint h)
{
    auto* r = reinterpret_cast<VulkanRendererContext*>(handle);
    if (r) r->setScreenSize(w, h);
}

static void vulkanview_nativeSetPointerPos(
    JNIEnv*, jobject, jlong handle, jshort x, jshort y)
{
    auto* r = reinterpret_cast<VulkanRendererContext*>(handle);
    if (r) r->updatePointerPosition(x, y);
}

static void vulkanview_nativeSetCursorVisible(
    JNIEnv*, jobject, jlong handle, jboolean v)
{
    auto* r = reinterpret_cast<VulkanRendererContext*>(handle);
    if (r) r->setCursorVisible(v);
}

static void vulkanview_nativeUpdateCursorImage(
    JNIEnv* env, jobject, jlong handle, jobject buf,
    jshort w, jshort h, jshort stride, jshort hotX, jshort hotY)
{
    auto* r = reinterpret_cast<VulkanRendererContext*>(handle);
    if (!r || !buf) return;
    void* px = env->GetDirectBufferAddress(buf);
    jlong required = (jlong)std::max((int)stride, (int)w) * h * 4;
    if (px && env->GetDirectBufferCapacity(buf) >= required)
        r->updateCursorImage(px, w, h, stride, hotX, hotY);
}

static void vulkanview_nativeRemoveWindow(
    JNIEnv*, jobject, jlong handle, jlong id)
{
    auto* r = reinterpret_cast<VulkanRendererContext*>(handle);
    if (r) r->removeWindow(id);
}

static void vulkanview_nativeInitRootWindow(
    JNIEnv*, jobject, jlong handle, jlong rootId, jlong contentId, jint width, jint height)
{
    auto* r = reinterpret_cast<VulkanRendererContext*>(handle);
    if (r) r->initRootWindow(rootId, contentId, width, height);
}

static void vulkanview_nativeCreateWindow(
    JNIEnv*, jobject, jlong handle, jlong id, jlong parentId, jlong contentId,
    jint x, jint y, jint width, jint height)
{
    auto* r = reinterpret_cast<VulkanRendererContext*>(handle);
    if (r) r->createWindowNode(id, parentId, contentId, x, y, width, height);
}

static void vulkanview_nativeDestroyWindow(
    JNIEnv*, jobject, jlong handle, jlong id)
{
    auto* r = reinterpret_cast<VulkanRendererContext*>(handle);
    if (r) r->destroyWindowNode(id);
}

static void vulkanview_nativeMapWindow(
    JNIEnv*, jobject, jlong handle, jlong id)
{
    auto* r = reinterpret_cast<VulkanRendererContext*>(handle);
    if (r) r->mapWindowNode(id);
}

static void vulkanview_nativeUnmapWindow(
    JNIEnv*, jobject, jlong handle, jlong id)
{
    auto* r = reinterpret_cast<VulkanRendererContext*>(handle);
    if (r) r->unmapWindowNode(id);
}

static void vulkanview_nativeReparentWindow(
    JNIEnv*, jobject, jlong handle, jlong id, jlong newParentId)
{
    auto* r = reinterpret_cast<VulkanRendererContext*>(handle);
    if (r) r->reparentWindowNode(id, newParentId);
}

static void vulkanview_nativeUpdateWindowGeometry(
    JNIEnv*, jobject, jlong handle, jlong id, jlong contentId,
    jint x, jint y, jint width, jint height)
{
    auto* r = reinterpret_cast<VulkanRendererContext*>(handle);
    if (r) r->updateWindowGeometryNode(id, contentId, x, y, width, height);
}

static void vulkanview_nativeSyncChildOrder(
    JNIEnv* env, jobject, jlong handle, jlong parentId, jlongArray jorderedIds, jint count)
{
    auto* r = reinterpret_cast<VulkanRendererContext*>(handle);
    if (!r || count <= 0) return;
    jlong* ids = (jlong*)env->GetPrimitiveArrayCritical(jorderedIds, nullptr);
    r->syncChildOrder(parentId, reinterpret_cast<const int64_t*>(ids), count);
    env->ReleasePrimitiveArrayCritical(jorderedIds, ids, JNI_ABORT);
}

static void vulkanview_nativeSetWindowViewable(
    JNIEnv*, jobject, jlong handle, jlong id, jboolean viewable)
{
    auto* r = reinterpret_cast<VulkanRendererContext*>(handle);
    if (r) r->setWindowViewable(id, viewable);
}

static void vulkanview_nativeSetVerboseLog(
    JNIEnv*, jobject, jlong handle, jboolean v)
{
    auto* r = reinterpret_cast<VulkanRendererContext*>(handle);
    if (r) r->setVerboseLog((bool)v);
}

static void vulkanview_nativeDumpRendererInfo(
    JNIEnv*, jobject, jlong handle)
{
    auto* r = reinterpret_cast<VulkanRendererContext*>(handle);
    if (r) r->dumpRendererInfo();
}

static void vulkanview_nativeSetFilterMode(
    JNIEnv*, jobject, jlong handle, jint mode)
{
    auto* r = reinterpret_cast<VulkanRendererContext*>(handle);
    if (r) r->setFilterMode((int)mode);
}

static void vulkanview_nativeSetStretchMode(
    JNIEnv*, jobject, jlong handle, jint mode)
{
    auto* r = reinterpret_cast<VulkanRendererContext*>(handle);
    if (r) r->setStretchMode((int)mode);
}

static void vulkanview_nativeSetPostFXMode(
    JNIEnv*, jobject, jlong handle, jint mode)
{
    auto* r = reinterpret_cast<VulkanRendererContext*>(handle);
    if (r) r->setPostFXMode((int)mode);
}

static void vulkanview_nativeSetSharpness(
    JNIEnv*, jobject, jlong handle, jfloat s)
{
    auto* r = reinterpret_cast<VulkanRendererContext*>(handle);
    if (r) r->setSharpness((float)s);
}

static void vulkanview_nativeSetSwapRB(
    JNIEnv*, jobject, jlong handle, jboolean enabled)
{
    auto* r = reinterpret_cast<VulkanRendererContext*>(handle);
    if (r) r->setSwapRB(enabled == JNI_TRUE);
}

static void vulkanview_nativeSetPresentMode(
    JNIEnv*, jobject, jlong handle, jint mode)
{
    auto* r = reinterpret_cast<VulkanRendererContext*>(handle);
    if (r) r->setPresentMode((VkPresentModeKHR)mode);
}

static void vulkanview_nativeSetFrameCoordination(
    JNIEnv*, jobject, jlong handle, jint cap)
{
    auto* r = reinterpret_cast<VulkanRendererContext*>(handle);
    if (r) r->setFrameCoordination(cap);
}

static void vulkanview_nativeSetDisplayRefreshHz(
    JNIEnv*, jobject, jlong handle, jint hz)
{
    auto* r = reinterpret_cast<VulkanRendererContext*>(handle);
    if (r) r->setDisplayRefreshHz(hz);
}

static void vulkanview_nativeSetPresentCadence(
    JNIEnv*, jobject, jlong handle, jboolean enabled)
{
    auto* r = reinterpret_cast<VulkanRendererContext*>(handle);
    if (r) r->setPresentCadence(enabled == JNI_TRUE);
}

static void vulkanview_nativeSetGeneratedPresentPeriod(
    JNIEnv*, jobject, jlong handle, jlong periodNs)
{
    auto* r = reinterpret_cast<VulkanRendererContext*>(handle);
    if (r) r->setGeneratedPresentPeriodNs(periodNs);
}

static void vulkanview_nativeSetHostFrameGeneration(
    JNIEnv* env, jobject, jlong handle, jboolean enabled, jint multiplier, jfloat flow, jfloat refreshHz,
    jstring dllPath, jstring cachePath, jint engine)
{
    auto* r = reinterpret_cast<VulkanRendererContext*>(handle);
    if (!r) return;
    const char* dll = dllPath ? env->GetStringUTFChars(dllPath, nullptr) : "";
    const char* cache = cachePath ? env->GetStringUTFChars(cachePath, nullptr) : "";
    r->configureHostFrameGeneration(enabled == JNI_TRUE, (uint32_t)std::max(0, (int)multiplier),
        flow, refreshHz, dll ? dll : "", cache ? cache : "", (int)engine);
    if (dllPath && dll) env->ReleaseStringUTFChars(dllPath, dll);
    if (cachePath && cache) env->ReleaseStringUTFChars(cachePath, cache);
}

static jboolean vulkanview_nativeHostFrameGenerationUnavailable(
    JNIEnv*, jobject, jlong handle)
{
    auto* r = reinterpret_cast<VulkanRendererContext*>(handle);
    return r && r->hostFrameGenerationUnavailable() ? JNI_TRUE : JNI_FALSE;
}

static jintArray vulkanview_nativeGetSupportedPresentModes(
    JNIEnv* env, jobject, jlong handle)
{
    auto* r = reinterpret_cast<VulkanRendererContext*>(handle);
    if (!r) return env->NewIntArray(0);
    auto modes = r->getSupportedPresentModes();
    jintArray arr = env->NewIntArray((jsize)modes.size());
    if (!modes.empty())
        env->SetIntArrayRegion(arr, 0, (jsize)modes.size(), modes.data());
    return arr;
}

static jintArray vulkanview_nativeGetSwapchainSize(
    JNIEnv* env, jobject, jlong handle)
{
    jintArray arr = env->NewIntArray(2);
    auto* r = reinterpret_cast<VulkanRendererContext*>(handle);
    if (!r) return arr;
    VkExtent2D ext = r->getSwapchainExtent();
    jint vals[2] = { (jint)ext.width, (jint)ext.height };
    env->SetIntArrayRegion(arr, 0, 2, vals);
    return arr;
}

static void vulkanview_nativeDetachSurface(
    JNIEnv*, jobject, jlong handle)
{
    auto* r = reinterpret_cast<VulkanRendererContext*>(handle);
    if (r) r->detachSurface();
}

static jboolean vulkanview_nativeReattachSurface(
    JNIEnv* env, jobject, jlong handle, jobject surface)
{
    auto* r = reinterpret_cast<VulkanRendererContext*>(handle);
    if (!r || !surface) return JNI_FALSE;
    ANativeWindow* win = ANativeWindow_fromSurface(env, surface);
    if (!win) return JNI_FALSE;
    bool ok = r->reattachSurface(win);
    return (jboolean)ok;
}

static void vulkanview_nativeSetPipelineTarget(JNIEnv*,jobject,jlong h,jlong id) {
    auto* r=reinterpret_cast<VulkanRendererContext*>(h);if(r)r->setPipelineTarget(id);
}
static jstring vulkanview_nativePipelineDiagnostics(JNIEnv* env,jobject,jlong h) {
    auto* r=reinterpret_cast<VulkanRendererContext*>(h);
    return env->NewStringUTF(r?r->pipelineDiagnostics().c_str():"pipe_available=0");
}

static const JNINativeMethod vulkan_view_methods[] = {
    {"nativeInit", "(Landroid/view/Surface;IILjava/lang/String;Ljava/lang/String;Ljava/lang/String;ZZZZ)J", (void *)vulkanview_nativeInit},
    {"nativeResize", "(JII)V", (void *)vulkanview_nativeResize},
    {"nativeDestroy", "(J)V", (void *)vulkanview_nativeDestroy},
    {"nativeDetachSurface", "(J)V", (void *)vulkanview_nativeDetachSurface},
    {"nativeReattachSurface", "(JLandroid/view/Surface;)Z", (void *)vulkanview_nativeReattachSurface},
    {"nativeGetSwapchainSize", "(J)[I", (void *)vulkanview_nativeGetSwapchainSize},
    {"nativeUpdateWindowContent", "(JJLjava/nio/ByteBuffer;SSSII)V", (void *)vulkanview_nativeUpdateWindowContent},
    {"nativeUpdateWindowContentDmaBuf", "(JJJIIIII)Z", (void *)vulkanview_nativeUpdateWindowContentDmaBuf},
    {"nativeRendererDiagnostics", "(J)Ljava/lang/String;", (void *)vulkanview_nativeRendererDiagnostics},
    {"nativePresentedFrameCount", "(J)J", (void *)vulkanview_nativePresentedFrameCount},
    {"nativeRendererFailed", "(J)Z", (void *)vulkanview_nativeRendererFailed},
    {"nativePipelineDiagnostics", "(J)Ljava/lang/String;", (void *)vulkanview_nativePipelineDiagnostics},
    {"nativeSetPipelineTarget", "(JJ)V", (void *)vulkanview_nativeSetPipelineTarget},
    {"nativeUpdateWindowContentAHB", "(JJJSSII)V", (void *)vulkanview_nativeUpdateWindowContentAHB},
    {"nativeSetTransformAndScissor", "(JFFFFZIIII)V", (void *)vulkanview_nativeSetTransformAndScissor},
    {"nativeSetPointerPos", "(JSS)V", (void *)vulkanview_nativeSetPointerPos},
    {"nativeSetCursorVisible", "(JZ)V", (void *)vulkanview_nativeSetCursorVisible},
    {"nativeSetScreenSize", "(JII)V", (void *)vulkanview_nativeSetScreenSize},
    {"nativeUpdateCursorImage", "(JLjava/nio/ByteBuffer;SSSSS)V", (void *)vulkanview_nativeUpdateCursorImage},
    {"nativeRemoveWindow", "(JJ)V", (void *)vulkanview_nativeRemoveWindow},
    {"nativeReleaseDmaBuf", "(JJ)V", (void *)vulkanview_nativeReleaseDmaBuf},
    {"nativeSetVerboseLog", "(JZ)V", (void *)vulkanview_nativeSetVerboseLog},
    {"nativeSetSharpness", "(JF)V", (void *)vulkanview_nativeSetSharpness},
    {"nativeDumpRendererInfo", "(J)V", (void *)vulkanview_nativeDumpRendererInfo},
    {"nativeSetFilterMode", "(JI)V", (void *)vulkanview_nativeSetFilterMode},
    {"nativeSetStretchMode", "(JI)V", (void *)vulkanview_nativeSetStretchMode},
    {"nativeSetPostFXMode", "(JI)V", (void *)vulkanview_nativeSetPostFXMode},
    {"nativeSetSwapRB", "(JZ)V", (void *)vulkanview_nativeSetSwapRB},
    {"nativeSetPresentMode", "(JI)V", (void *)vulkanview_nativeSetPresentMode},
    {"nativeSetFrameCoordination", "(JI)V", (void *)vulkanview_nativeSetFrameCoordination},
    {"nativeSetDisplayRefreshHz", "(JI)V", (void *)vulkanview_nativeSetDisplayRefreshHz},
    {"nativeSetPresentCadence", "(JZ)V", (void *)vulkanview_nativeSetPresentCadence},
    {"nativeSetGeneratedPresentPeriod", "(JJ)V", (void *)vulkanview_nativeSetGeneratedPresentPeriod},
    {"nativeSetHostFrameGeneration", "(JZIFFLjava/lang/String;Ljava/lang/String;I)V", (void *)vulkanview_nativeSetHostFrameGeneration},
    {"nativeHostFrameGenerationUnavailable", "(J)Z", (void *)vulkanview_nativeHostFrameGenerationUnavailable},
    {"nativeGetSupportedPresentModes", "(J)[I", (void *)vulkanview_nativeGetSupportedPresentModes},
    {"nativeInitRootWindow", "(JJJII)V", (void *)vulkanview_nativeInitRootWindow},
    {"nativeCreateWindow", "(JJJJIIII)V", (void *)vulkanview_nativeCreateWindow},
    {"nativeDestroyWindow", "(JJ)V", (void *)vulkanview_nativeDestroyWindow},
    {"nativeMapWindow", "(JJ)V", (void *)vulkanview_nativeMapWindow},
    {"nativeUnmapWindow", "(JJ)V", (void *)vulkanview_nativeUnmapWindow},
    {"nativeReparentWindow", "(JJJ)V", (void *)vulkanview_nativeReparentWindow},
    {"nativeUpdateWindowGeometry", "(JJJIIII)V", (void *)vulkanview_nativeUpdateWindowGeometry},
    {"nativeSyncChildOrder", "(JJ[JI)V", (void *)vulkanview_nativeSyncChildOrder},
    {"nativeSetWindowViewable", "(JJZ)V", (void *)vulkanview_nativeSetWindowViewable},
};

extern "C" jint JNI_OnLoad(JavaVM* vm, void*) {
    JNIEnv* env = nullptr;
    if (vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) != JNI_OK) return JNI_ERR;
    // A failed registration stops System.loadLibrary("vulkan_renderer") instead of surfacing at the first call.
    if (skynet_jni_register_class(env, SKY_JNI_CLASS_VULKAN_XSERVER_VIEW, vulkan_view_methods,
                                  (jint)(sizeof(vulkan_view_methods) / sizeof(vulkan_view_methods[0]))) != JNI_OK)
        return JNI_ERR;
    return JNI_VERSION_1_6;
}
