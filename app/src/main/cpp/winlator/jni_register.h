/*
 * RegisterNatives plumbing for the winlator library. JNI_OnLoad (renderer/renderer_jni.cpp) calls every
 * skynet_register_* function; each returns JNI_OK or JNI_ERR, and a failure makes JNI_OnLoad return JNI_ERR so the
 * library does not load (loud, at System.loadLibrary, instead of an UnsatisfiedLinkError at the first call).
 */
#ifndef SKYNET_JNI_REGISTER_H
#define SKYNET_JNI_REGISTER_H

#include <jni.h>

#ifdef __cplusplus
extern "C" {
#endif

/* Registers `count` methods on the class `name` (JNI form). Returns JNI_OK, or JNI_ERR after logging the reason. */
int skynet_jni_register_class(JNIEnv *env, const char *name, const JNINativeMethod *methods, jint count);

int skynet_register_shm_fence(JNIEnv *env);
int skynet_register_process_helper(JNIEnv *env);
int skynet_register_performance_session(JNIEnv *env);
int skynet_register_native_input_transport(JNIEnv *env);
int skynet_register_sysv_shared_memory(JNIEnv *env);
int skynet_register_alsa_client(JNIEnv *env);
int skynet_register_gpu_information(JNIEnv *env);
int skynet_register_gpu_image(JNIEnv *env);
int skynet_register_drawable(JNIEnv *env);
int skynet_register_pixmap(JNIEnv *env);
int skynet_register_xconnector_epoll(JNIEnv *env);
int skynet_register_client_socket(JNIEnv *env);
int skynet_register_xserver_view(JNIEnv *env);

#ifdef __cplusplus
}
#endif

#endif
