#include "input_transport.h"
#include <errno.h>
#include <jni.h>
#include "jni_names.h"
#include "jni_register.h"

static jint
input_transport_nativeStart(JNIEnv *env, jclass type, jstring directory) {
    (void)type;
    const char *path = (*env)->GetStringUTFChars(env, directory, NULL);
    if (!path) return ENOMEM;
    int error = sky_input_start(path) < 0 ? errno : 0;
    (*env)->ReleaseStringUTFChars(env, directory, path);
    return error;
}
static void
input_transport_nativeStop(JNIEnv *env, jclass type) {
    (void)env; (void)type;
    sky_input_stop();
}
static jint
input_transport_nativeActivate(JNIEnv *env, jclass type, jint slot) {
    (void)env; (void)type;
    return sky_input_activate(slot) < 0 ? errno : 0;
}
static void
input_transport_disconnect(JNIEnv *env, jclass type, jint slot) {
    (void)env; (void)type;
    sky_input_disconnect(slot);
}
static jint
input_transport_nativePublish(JNIEnv *env, jclass type,
        jint slot, jobject data, jint offset, jint bytes) {
    (void)type;
    unsigned char *address = (*env)->GetDirectBufferAddress(env, data);
    jlong capacity = (*env)->GetDirectBufferCapacity(env, data);
    if (!address || offset < 0 || bytes < 0 || (jlong)offset + bytes > capacity) return -EINVAL;
    int result = sky_input_publish(slot, address + offset, (size_t)bytes);
    return result < 0 ? -errno : result;
}

static const JNINativeMethod input_transport_methods[] = {
    {"disconnect", "(I)V", (void *)input_transport_disconnect},
    {"nativeStart", "(Ljava/lang/String;)I", (void *)input_transport_nativeStart},
    {"nativeStop", "()V", (void *)input_transport_nativeStop},
    {"nativeActivate", "(I)I", (void *)input_transport_nativeActivate},
    {"nativePublish", "(ILjava/nio/ByteBuffer;II)I", (void *)input_transport_nativePublish},
};

int skynet_register_native_input_transport(JNIEnv *env) {
    return skynet_jni_register_class(env, SKY_JNI_CLASS_NATIVE_INPUT_TRANSPORT, input_transport_methods,
                                     (jint)(sizeof(input_transport_methods) / sizeof(input_transport_methods[0])));
}
