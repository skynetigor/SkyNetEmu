#include <stdio.h>
#include <stdlib.h>
#include <sys/mman.h>
#include <sys/socket.h>
#include <sys/un.h>
#include <unistd.h>
#include <string.h>
#include <fcntl.h>
#include <stdbool.h>
#include <pthread.h>
#include <sys/ipc.h>
#include <sys/syscall.h>
#include <jni.h>
#include "jni_names.h"
#include "jni_register.h"
#include <android/log.h>

#define __u32 uint32_t
#include <linux/ashmem.h>

#define printf(...) __android_log_print(ANDROID_LOG_DEBUG, "System.out", __VA_ARGS__);

static int ashmemCreateRegion(const char* name, int64_t size) {
    int fd = open("/dev/ashmem", O_RDWR);
    if (fd < 0) return -1;

    char nameBuffer[ASHMEM_NAME_LEN] = {0};
    strncpy(nameBuffer, name, sizeof(nameBuffer));
    nameBuffer[sizeof(nameBuffer) - 1] = 0;

    int ret = ioctl(fd, ASHMEM_SET_NAME, nameBuffer);
    if (ret < 0) goto error;

    ret = ioctl(fd, ASHMEM_SET_SIZE, size);
    if (ret < 0) goto error;

    return fd;
    error:
    close(fd);
    return -1;
}

static int memfd_create(const char *name, unsigned int flags) {
#ifdef __NR_memfd_create
    return syscall(__NR_memfd_create, name, flags);
#else
    return -1;
#endif
}

static jint
sysv_shm_ashmemCreateRegion(JNIEnv *env, jobject obj, jint index,
                                                              jlong size) {
    char name[32];
    sprintf(name, "sysvshm-%d", index);
    return ashmemCreateRegion(name, size);
}

static jobject
sysv_shm_mapSHMSegment(JNIEnv *env, jobject obj, jint fd, jlong size, jint offset, jboolean readonly) {
    char *data = mmap(NULL, size, readonly ? PROT_READ : PROT_WRITE | PROT_READ, MAP_SHARED, fd, offset);
    if (data == MAP_FAILED) return NULL;
    return (*env)->NewDirectByteBuffer(env, data, size);
}

static void
sysv_shm_unmapSHMSegment(JNIEnv *env, jobject obj, jobject data,
                                                           jlong size) {
    char *dataAddr = (*env)->GetDirectBufferAddress(env, data);
    munmap(dataAddr, size);
}

static jint
sysv_shm_createMemoryFd(JNIEnv *env, jclass obj, jstring name,
                                                          jint size) {
    const char *namePtr = (*env)->GetStringUTFChars(env, name, 0);

    int fd = memfd_create(namePtr, MFD_ALLOW_SEALING);
    (*env)->ReleaseStringUTFChars(env, name, namePtr);

    if (fd < 0) return -1;

    int res = ftruncate(fd, size);
    if (res < 0) {
        close(fd);
        return -1;
    }

    return fd;
}

static const JNINativeMethod sysv_shm_methods[] = {
    {"createMemoryFd", "(Ljava/lang/String;I)I", (void *)sysv_shm_createMemoryFd},
    {"ashmemCreateRegion", "(IJ)I", (void *)sysv_shm_ashmemCreateRegion},
    {"mapSHMSegment", "(IJIZ)Ljava/nio/ByteBuffer;", (void *)sysv_shm_mapSHMSegment},
    {"unmapSHMSegment", "(Ljava/nio/ByteBuffer;J)V", (void *)sysv_shm_unmapSHMSegment},
};

int skynet_register_sysv_shared_memory(JNIEnv *env) {
    return skynet_jni_register_class(env, SKY_JNI_CLASS_SYSV_SHARED_MEMORY, sysv_shm_methods,
                                     (jint)(sizeof(sysv_shm_methods) / sizeof(sysv_shm_methods[0])));
}
