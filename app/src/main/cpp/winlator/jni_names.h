/*
 * Java class names (JNI form, '/' separated) and the Java members native code looks up by name. This is the only file in
 * which a first-party Java class name, or the name or signature of a Java member called or read from C, may appear: a
 * moved or renamed class or member has to be edited here and nowhere else on the C side.
 *
 * - SKY_JNI_CLASS_*: classes registered with RegisterNatives (tables next to each implementation) or looked up with FindClass.
 * - SKY_JNI_METHOD_<CLASS>__<NAME>, SKY_JNI_STATIC_METHOD_<CLASS>__<NAME>, SKY_JNI_FIELD_<CLASS>__<NAME>: member name and
 *   signature as two string literals ("name", "sig"), used as the last two arguments of GetMethodID, GetStaticMethodID or
 *   GetFieldID. <CLASS> is the suffix of the SKY_JNI_CLASS_<CLASS> macro of the declaring class (two underscores separate it
 *   from the member).
 * - SKY_JNI_L(class): the field descriptor of a class macro, for signatures.
 *
 * scripts/jni-check.py checks every class macro against the Java sources, every member macro against the Java declaration
 * (name and signature) and every RegisterNatives table, and fails on a first-party class name literal elsewhere in C.
 */
#ifndef SKYNET_JNI_NAMES_H
#define SKYNET_JNI_NAMES_H

#define SKY_JNI_CLASS_SHM_FENCE "com/winlator/cmod/xserver/ShmFence"
#define SKY_JNI_CLASS_PROCESS_HELPER "com/winlator/cmod/core/ProcessHelper"
#define SKY_JNI_CLASS_PERFORMANCE_SESSION "com/winlator/cmod/perf/PerformanceSession"
#define SKY_JNI_CLASS_NATIVE_INPUT_TRANSPORT "com/winlator/cmod/inputcontrols/NativeInputTransport"
#define SKY_JNI_CLASS_ALSA_CLIENT "com/winlator/cmod/alsaserver/ALSAClient"
#define SKY_JNI_CLASS_GPU_INFORMATION "com/winlator/cmod/core/GPUInformation"
#define SKY_JNI_CLASS_GPU_IMAGE "com/winlator/cmod/renderer/GPUImage"
#define SKY_JNI_CLASS_SYSV_SHARED_MEMORY "com/winlator/cmod/sysvshm/SysVSharedMemory"
#define SKY_JNI_CLASS_DRAWABLE "com/winlator/cmod/xserver/Drawable"
#define SKY_JNI_CLASS_PIXMAP "com/winlator/cmod/xserver/Pixmap"
#define SKY_JNI_CLASS_XCONNECTOR_EPOLL "com/winlator/cmod/xconnector/XConnectorEpoll"
#define SKY_JNI_CLASS_CLIENT_SOCKET "com/winlator/cmod/xconnector/ClientSocket"
#define SKY_JNI_CLASS_XSERVER_VIEW "com/winlator/cmod/widget/XServerView"
/* Registered by the vulkan_renderer library (its own JNI_OnLoad in renderer/vulkan/vulkan_jni.cpp). */
#define SKY_JNI_CLASS_VULKAN_XSERVER_VIEW "com/winlator/cmod/widget/VulkanXServerView"


#define SKY_JNI_L(cls) "L" cls ";"

#define SKY_JNI_CLASS_APP_UTILS "com/winlator/cmod/core/AppUtils"
#define SKY_JNI_CLASS_ADRENOTOOLS_MANAGER "com/winlator/cmod/contents/AdrenotoolsManager"
/* Platform classes (not checked against the Java sources). */
#define SKY_JNI_CLASS_ANDROID_CONTEXT "android/content/Context"
#define SKY_JNI_CLASS_JAVA_FILE "java/io/File"
#define SKY_JNI_CLASS_JAVA_STRING "java/lang/String"
#define SKY_JNI_CLASS_JAVA_ILLEGAL_STATE_EXCEPTION "java/lang/IllegalStateException"

/* xconnector_epoll.c: callbacks into the connector and the client socket. */
#define SKY_JNI_METHOD_XCONNECTOR_EPOLL__HANDLE_NEW_CONNECTION "handleNewConnection", "(I)V"
#define SKY_JNI_METHOD_XCONNECTOR_EPOLL__HANDLE_EXISTING_CONNECTION "handleExistingConnection", "(I)V"
#define SKY_JNI_METHOD_CLIENT_SOCKET__ADD_ANCILLARY_FD "addAncillaryFd", "(I)V"
#define SKY_JNI_FIELD_CLIENT_SOCKET__FD "fd", "I"

/* gpu_image.c and drawable.c: hardware buffer results written back into the Java objects. */
#define SKY_JNI_METHOD_GPU_IMAGE__SET_STRIDE "setStride", "(S)V"
#define SKY_JNI_METHOD_GPU_IMAGE__SET_DIMENSIONS "setDimensions", "(II)V"
#define SKY_JNI_FIELD_GPU_IMAGE__FORMAT "format", "I"
#define SKY_JNI_FIELD_DRAWABLE__STRIDE "stride", "S"

/* vulkan.c: driver path and library name lookups. */
#define SKY_JNI_STATIC_METHOD_APP_UTILS__GET_NATIVE_LIB_DIR "getNativeLibDir", "(Landroid/content/Context;)Ljava/lang/String;"
#define SKY_JNI_METHOD_ADRENOTOOLS_MANAGER__INIT "<init>", "(Landroid/content/Context;)V"
#define SKY_JNI_METHOD_ADRENOTOOLS_MANAGER__GET_LIBRARY_NAME "getLibraryName", "(Ljava/lang/String;)Ljava/lang/String;"
#define SKY_JNI_METHOD_ANDROID_CONTEXT__GET_FILES_DIR "getFilesDir", "()Ljava/io/File;"
#define SKY_JNI_METHOD_JAVA_FILE__GET_ABSOLUTE_PATH "getAbsolutePath", "()Ljava/lang/String;"

/* renderer_jni.hpp: the JNI cache (FindClass and member lookups of JNICache::init, from JNI_OnLoad). */
#define SKY_JNI_CLASS_XSERVER "com/winlator/cmod/xserver/XServer"
#define SKY_JNI_CLASS_WINDOW "com/winlator/cmod/xserver/Window"
#define SKY_JNI_CLASS_WINDOW_ATTRIBUTES "com/winlator/cmod/xserver/WindowAttributes"
#define SKY_JNI_CLASS_WINDOW_MANAGER "com/winlator/cmod/xserver/WindowManager"
#define SKY_JNI_CLASS_INPUT_DEVICE_MANAGER "com/winlator/cmod/xserver/InputDeviceManager"
#define SKY_JNI_CLASS_CURSOR "com/winlator/cmod/xserver/Cursor"
#define SKY_JNI_CLASS_XSERVER_DISPLAY_ACTIVITY "com/winlator/cmod/XServerDisplayActivity"
#define SKY_JNI_METHOD_XSERVER__GET_DISPLAY_DRIVER "getDisplayDriver", "()Ljava/lang/String;"
#define SKY_JNI_FIELD_XSERVER__INPUT_DEVICE_MANAGER "inputDeviceManager", SKY_JNI_L(SKY_JNI_CLASS_INPUT_DEVICE_MANAGER)
#define SKY_JNI_METHOD_INPUT_DEVICE_MANAGER__GET_POINT_WINDOW "getPointWindow", "()" SKY_JNI_L(SKY_JNI_CLASS_WINDOW)
#define SKY_JNI_FIELD_XSERVER__WINDOW_MANAGER "windowManager", SKY_JNI_L(SKY_JNI_CLASS_WINDOW_MANAGER)
#define SKY_JNI_FIELD_WINDOW_MANAGER__ROOT_WINDOW "rootWindow", SKY_JNI_L(SKY_JNI_CLASS_WINDOW)
#define SKY_JNI_METHOD_WINDOW__GET_HEIGHT "getHeight", "()S"
#define SKY_JNI_METHOD_WINDOW__GET_WIDTH "getWidth", "()S"
#define SKY_JNI_METHOD_WINDOW__GET_X "getX", "()S"
#define SKY_JNI_METHOD_WINDOW__GET_Y "getY", "()S"
#define SKY_JNI_METHOD_WINDOW__GET_CLASS_NAME "getClassName", "()Ljava/lang/String;"
#define SKY_JNI_METHOD_WINDOW__IS_INPUT_OUTPUT "isInputOutput", "()Z"
#define SKY_JNI_METHOD_WINDOW_ATTRIBUTES__IS_ENABLED "isEnabled", "()Z"
#define SKY_JNI_METHOD_WINDOW__GET_CONTENT "getContent", "()" SKY_JNI_L(SKY_JNI_CLASS_DRAWABLE)
#define SKY_JNI_FIELD_WINDOW__ID "id", "I"
#define SKY_JNI_FIELD_WINDOW__ATTRIBUTES "attributes", SKY_JNI_L(SKY_JNI_CLASS_WINDOW_ATTRIBUTES)
#define SKY_JNI_FIELD_DRAWABLE__ID "id", "I"
#define SKY_JNI_FIELD_DRAWABLE__WIDTH "width", "S"
#define SKY_JNI_FIELD_DRAWABLE__HEIGHT "height", "S"
#define SKY_JNI_FIELD_DRAWABLE__BACKING_AHB "backingAHB", "J"
#define SKY_JNI_FIELD_DRAWABLE__FORMAT "format", "I"
#define SKY_JNI_METHOD_CURSOR__IS_VISIBLE "isVisible", "()Z"
#define SKY_JNI_FIELD_CURSOR__ID "id", "I"
#define SKY_JNI_FIELD_CURSOR__HOT_SPOT_X "hotSpotX", "I"
#define SKY_JNI_FIELD_CURSOR__HOT_SPOT_Y "hotSpotY", "I"
#define SKY_JNI_FIELD_CURSOR__CURSOR_IMAGE "cursorImage", SKY_JNI_L(SKY_JNI_CLASS_DRAWABLE)
#define SKY_JNI_METHOD_GPU_IMAGE__GET_STRIDE "getStride", "()S"
#define SKY_JNI_FIELD_GPU_IMAGE__HARDWARE_BUFFER_PTR "hardwareBufferPtr", "J"
#define SKY_JNI_METHOD_XSERVER_DISPLAY_ACTIVITY__UPDATE_FRAME_RATING "updateFrameRating", "(" SKY_JNI_L(SKY_JNI_CLASS_WINDOW) ")V"
#define SKY_JNI_METHOD_XSERVER_DISPLAY_ACTIVITY__IS_SHOW_FPS "isShowFPS", "()Z"
#define SKY_JNI_METHOD_XSERVER_DISPLAY_ACTIVITY__GET_REFRESH_RATE "getRefreshRate", "()F"
#define SKY_JNI_FIELD_XSERVER_DISPLAY_ACTIVITY__PERFORMANCE_MODE "performanceMode", "Z"
#define SKY_JNI_FIELD_XSERVER_DISPLAY_ACTIVITY__PRESENT_RR "presentRR", "Z"
#define SKY_JNI_FIELD_XSERVER_DISPLAY_ACTIVITY__BACK_PRESSURE "backPressure", "Z"
#define SKY_JNI_FIELD_XSERVER_DISPLAY_ACTIVITY__PRECISE_PRESENTATION "precisePresentation", "Z"
#define SKY_JNI_FIELD_XSERVER_DISPLAY_ACTIVITY__TEXTURE_FILTER "textureFilter", "I"
#define SKY_JNI_METHOD_ANDROID_CONTEXT__GET_ASSETS "getAssets", "()Landroid/content/res/AssetManager;"

#endif
