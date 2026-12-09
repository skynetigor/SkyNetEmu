#include "jni_register.h"

#include <android/log.h>

#define TAG "SkyNetJni"

int skynet_jni_register_class(JNIEnv *env, const char *name, const JNINativeMethod *methods, jint count) {
    jclass cls = (*env)->FindClass(env, name);
    if (!cls) {
        __android_log_print(ANDROID_LOG_ERROR, TAG, "RegisterNatives: class %s not found", name);
        if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
        return JNI_ERR;
    }
    jint result = (*env)->RegisterNatives(env, cls, methods, count);
    (*env)->DeleteLocalRef(env, cls);
    if (result != JNI_OK) {
        __android_log_print(ANDROID_LOG_ERROR, TAG, "RegisterNatives failed for %s (%d methods)", name, (int)count);
        if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
        return JNI_ERR;
    }
    return JNI_OK;
}
