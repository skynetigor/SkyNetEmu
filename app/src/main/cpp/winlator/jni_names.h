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

#endif
