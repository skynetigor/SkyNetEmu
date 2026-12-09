#define _GNU_SOURCE  
#include <jni.h>
#include "jni_names.h"
#include "jni_register.h"
#include <sched.h>
#include <errno.h>
#include <string.h>
#include <sys/types.h>
#include <unistd.h>

static jint set_process_affinity(jint pid, jint mask) {
    cpu_set_t cpuset;
    CPU_ZERO(&cpuset);

    for (int i = 0; i < 32; i++) {
        if (mask & (1U << i))
            CPU_SET(i, &cpuset);
    }

    int result = sched_setaffinity((pid_t) pid, sizeof(cpuset), &cpuset);

    return result == 0 ? 0 : errno;
}

static jint process_helper_nativeSetProcessAffinity(JNIEnv *env, jclass clazz, jint pid, jint mask) {
    return set_process_affinity(pid, mask);
}

static const JNINativeMethod process_helper_methods[] = {
    {"nativeSetProcessAffinity", "(II)I", (void *)process_helper_nativeSetProcessAffinity},
};

int skynet_register_process_helper(JNIEnv *env) {
    return skynet_jni_register_class(env, SKY_JNI_CLASS_PROCESS_HELPER, process_helper_methods,
                                     (jint)(sizeof(process_helper_methods) / sizeof(process_helper_methods[0])));
}

#include <fcntl.h>
#include <stdint.h>
#include <sys/resource.h>
#include "../adrenotools/src/hook/kgsl.h"

static jlong perf_session_getAffinity(JNIEnv *env, jclass cls, jint tid) {
    cpu_set_t set; CPU_ZERO(&set);
    if (sched_getaffinity(tid, sizeof(set), &set)) return -errno;
    uint32_t mask=0;
    for(int i=0;i<32;i++) if(CPU_ISSET(i,&set)) mask |= 1U << i;
    return (jlong)mask;
}
static jint perf_session_setAffinity(JNIEnv *env, jclass cls, jint tid, jint mask) {
    return set_process_affinity(tid, mask);
}
static jint perf_session_getNice(JNIEnv *env, jclass cls, jint tid) {
    errno=0;
    int value=getpriority(PRIO_PROCESS,tid);
    return errno ? 1000+errno : value;
}
static jint perf_session_setNice(JNIEnv *env, jclass cls, jint tid, jint value) {
    return setpriority(PRIO_PROCESS,tid,value)==0 ? 0 : errno;
}
static jint perf_session_setGpuTurbo(JNIEnv *env, jclass cls, jboolean enabled) {
    // Legacy PWRCTRL overrides can regress Gen8 performance. Keep only release/recovery.
    if (enabled) return EOPNOTSUPP;
    int fd=open("/dev/kgsl-3d0",O_RDWR|O_CLOEXEC);
    if(fd<0) return errno;
    uint32_t value=enabled ? 0U : 1U;
    struct kgsl_device_getproperty prop={.type=KGSL_PROP_PWRCTRL,.value=&value,.sizebytes=sizeof(value)};
    int result=ioctl(fd,IOCTL_KGSL_SETPROPERTY,&prop);
    int error=result==0 ? 0 : errno;
    close(fd);
    return error;
}

static const JNINativeMethod perf_session_methods[] = {
    {"getAffinity", "(I)J", (void *)perf_session_getAffinity},
    {"setAffinity", "(II)I", (void *)perf_session_setAffinity},
    {"getNice", "(I)I", (void *)perf_session_getNice},
    {"setNice", "(II)I", (void *)perf_session_setNice},
    {"setGpuTurbo", "(Z)I", (void *)perf_session_setGpuTurbo},
};

int skynet_register_performance_session(JNIEnv *env) {
    return skynet_jni_register_class(env, SKY_JNI_CLASS_PERFORMANCE_SESSION, perf_session_methods,
                                     (jint)(sizeof(perf_session_methods) / sizeof(perf_session_methods[0])));
}
