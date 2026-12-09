/*
 * Java class names (JNI form, '/' separated) of the classes whose native methods the winlator and vulkan_renderer libraries
 * register themselves in JNI_OnLoad (RegisterNatives). This is the only place a moved or renamed class has to be edited on the C
 * side. The method names and signatures live in the table next to each implementation; scripts/jni-check.py checks
 * every table against the Java declarations.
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

#endif
