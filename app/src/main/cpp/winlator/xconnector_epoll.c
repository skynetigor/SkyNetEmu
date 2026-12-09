#include "jni_names.h"
#include "jni_register.h"

#include <jni.h>
#include <sys/epoll.h>
#include <sys/poll.h>
#include <sys/socket.h>
#include <sys/types.h>
#include <sys/eventfd.h>
#include <sys/un.h>
#include <unistd.h>
#include <string.h>
#include <malloc.h>
#include <jni.h>
#include <android/log.h>
#include <errno.h>
#include "xconnector_send_packet.h"

/* Linux X11 output is serialized on one cancellable worker per client. */
static jboolean client_socket_sendPacket(JNIEnv *env, jobject obj,
                                                         jobject data, jint length, jint ancillaryFd) {
    jclass cls = (*env)->GetObjectClass(env, obj);
    int fd = (*env)->GetIntField(env, obj, (*env)->GetFieldID(env, cls, SKY_JNI_FIELD_CLIENT_SOCKET__FD));
    char *bytes = (*env)->GetDirectBufferAddress(env, data);
    return xconnector_send_packet(fd, bytes, length, ancillaryFd) ? JNI_TRUE : JNI_FALSE;
}

static void client_socket_abort(JNIEnv *env, jobject obj) {
    jclass cls = (*env)->GetObjectClass(env, obj);
    int fd = (*env)->GetIntField(env, obj, (*env)->GetFieldID(env, cls, SKY_JNI_FIELD_CLIENT_SOCKET__FD));
    shutdown(fd, SHUT_RDWR); /* The connector owns close(). */
}

#define printf(...) __android_log_print(ANDROID_LOG_DEBUG, "System.out", __VA_ARGS__);
#define MAX_EVENTS 10
#define MAX_FDS 32

struct epoll_event events[MAX_EVENTS];

static jint xconnector_createAFUnixSocket(JNIEnv *env, jobject obj,
                                                                jstring path) {
    int fd = socket(AF_UNIX, SOCK_STREAM, 0);
    if (fd < 0) return -1;

    struct sockaddr_un serverAddr;
    memset(&serverAddr, 0, sizeof(serverAddr));
    serverAddr.sun_family = AF_LOCAL;

    const char *pathPtr = (*env)->GetStringUTFChars(env, path, 0);

    int addrLength = sizeof(sa_family_t) + strlen(pathPtr);
    strncpy(serverAddr.sun_path, pathPtr, sizeof(serverAddr.sun_path) - 1);

    (*env)->ReleaseStringUTFChars(env, path, pathPtr);

    unlink(serverAddr.sun_path);
    if (bind(fd, (struct sockaddr*) &serverAddr, addrLength) < 0) goto error;
    if (listen(fd, MAX_EVENTS) < 0) goto error;

    return fd;
    error:
    close(fd);
    return -1;
}

static jint xconnector_createEpollFd(JNIEnv *env, jobject obj) {
    return epoll_create(MAX_EVENTS);
}

static void xconnector_closeFd(JNIEnv *env, jobject obj, jint fd) {
    close(fd);
}

static jboolean xconnector_doEpollIndefinitely(JNIEnv *env, jobject obj,
                                                                 jint epollFd, jint serverFd,
                                                                 jboolean addClientToEpoll) {
    jclass cls = (*env)->GetObjectClass(env, obj);
    jmethodID handleNewConnection = (*env)->GetMethodID(env, cls, SKY_JNI_METHOD_XCONNECTOR_EPOLL__HANDLE_NEW_CONNECTION);
    jmethodID handleExistingConnection = (*env)->GetMethodID(env, cls, SKY_JNI_METHOD_XCONNECTOR_EPOLL__HANDLE_EXISTING_CONNECTION);

    int numFds = epoll_wait(epollFd, events, MAX_EVENTS, -1);
    for (int i = 0; i < numFds; i++) {
        if (events[i].data.fd == serverFd) {
            int clientFd = accept(serverFd, NULL, NULL);
            if (clientFd >= 0) {
                if (addClientToEpoll) {
                    struct epoll_event event;
                    event.data.fd = clientFd;
                    event.events = EPOLLIN;

                    if (epoll_ctl(epollFd, EPOLL_CTL_ADD, clientFd, &event) >= 0) {
                        (*env)->CallVoidMethod(env, obj, handleNewConnection, clientFd);
                    }
                }
                else (*env)->CallVoidMethod(env, obj, handleNewConnection, clientFd);
            }
        }
        else if (events[i].events & EPOLLIN) {
            (*env)->CallVoidMethod(env, obj, handleExistingConnection, events[i].data.fd);
        }
    }

    return numFds >= 0;
}

static jboolean xconnector_addFdToEpoll(JNIEnv *env, jobject obj,
                                                          jint epollFd,
                                                          jint fd) {
    struct epoll_event event;
    event.data.fd = fd;
    event.events = EPOLLIN;
    if (epoll_ctl(epollFd, EPOLL_CTL_ADD, fd, &event) < 0) return JNI_FALSE;
    return JNI_TRUE;
}

static void xconnector_removeFdFromEpoll(JNIEnv *env, jobject obj,
                                                               jint epollFd, jint fd) {
    epoll_ctl(epollFd, EPOLL_CTL_DEL, fd, NULL);
}

static jint client_socket_read(JNIEnv *env, jobject obj, jint fd, jobject data,
                                               jint offset, jint length) {
    char *dataAddr = (*env)->GetDirectBufferAddress(env, data);
    return read(fd, dataAddr + offset, length);
}

static jint client_socket_write(JNIEnv *env, jobject obj, jint fd, jobject data,
                                                jint length) {
    char *dataAddr = (*env)->GetDirectBufferAddress(env, data);
    return write(fd, dataAddr, length);
}

static jint xconnector_createEventFd(JNIEnv *env, jobject obj) {
    return eventfd(0, EFD_NONBLOCK);
}

static jint client_socket_recvAncillaryMsg(JNIEnv *env, jobject obj, jint clientFd, jobject data,
                                                           jint offset, jint length) {
    char *dataAddr = (*env)->GetDirectBufferAddress(env, data);

    struct iovec iovmsg = {.iov_base = dataAddr + offset, .iov_len = length};
    struct {
        struct cmsghdr align;
        int fds[MAX_FDS];
    } ctrlmsg;

    struct msghdr msg = {
        .msg_name = NULL,
        .msg_namelen = 0,
        .msg_iov = &iovmsg,
        .msg_iovlen = 1,
        .msg_control = &ctrlmsg,
        .msg_controllen = sizeof(struct cmsghdr) + MAX_FDS * sizeof(int)
    };

    int size = recvmsg(clientFd, &msg, 0);
    if (size < 0) __android_log_print(ANDROID_LOG_WARN, "XConnector", "recvmsg fd=%d failed: errno=%d (%s)", clientFd, errno, strerror(errno));
    else if (msg.msg_flags & (MSG_CTRUNC | MSG_TRUNC)) __android_log_print(ANDROID_LOG_WARN, "XConnector", "recvmsg fd=%d truncated flags=0x%x", clientFd, msg.msg_flags);

    if (size >= 0) {
        struct cmsghdr *cmsg;
        for (cmsg = CMSG_FIRSTHDR(&msg); cmsg; cmsg = CMSG_NXTHDR(&msg, cmsg)) {
            if (cmsg->cmsg_level == SOL_SOCKET && cmsg->cmsg_type == SCM_RIGHTS) {
                int numFds = (cmsg->cmsg_len - CMSG_LEN(0)) / sizeof(int);
                if (numFds > 0) {
                    jclass cls = (*env)->GetObjectClass(env, obj);
                    jmethodID addAncillaryFd = (*env)->GetMethodID(env, cls, SKY_JNI_METHOD_CLIENT_SOCKET__ADD_ANCILLARY_FD);
                    for (int i = 0; i < numFds; i++) {
                        int ancillaryFd = ((int*)CMSG_DATA(cmsg))[i];
                        (*env)->CallVoidMethod(env, obj, addAncillaryFd, ancillaryFd);
                    }
                }
            }
        }
    }
    return size;
}

static jint client_socket_sendAncillaryMsg(JNIEnv *env, jobject obj, jint clientFd,
                                                           jobject data, jint length, jint ancillaryFd) {
    char *dataAddr = (*env)->GetDirectBufferAddress(env, data);

    struct iovec iovmsg = {.iov_base = dataAddr, .iov_len = length};
    struct {
        struct cmsghdr align;
        int fds[1];
    } ctrlmsg;

    struct msghdr msg = {
        .msg_name = NULL,
        .msg_namelen = 0,
        .msg_iov = &iovmsg,
        .msg_iovlen = 1,
        .msg_flags = 0,
        .msg_control = &ctrlmsg,
        .msg_controllen = sizeof(struct cmsghdr) + sizeof(int)
    };

    struct cmsghdr *cmsg = CMSG_FIRSTHDR(&msg);
    cmsg->cmsg_level = SOL_SOCKET;
    cmsg->cmsg_type = SCM_RIGHTS;
    cmsg->cmsg_len = msg.msg_controllen;
    ((int*)CMSG_DATA(cmsg))[0] = ancillaryFd;

    return sendmsg(clientFd, &msg, 0);
}

static jboolean xconnector_waitForSocketRead(JNIEnv *env, jobject obj, jint clientFd, jint shutdownFd) {
    struct pollfd pfds[2];
    pfds[0].fd = clientFd;
    pfds[0].events = POLLIN;

    pfds[1].fd = shutdownFd;
    pfds[1].events = POLLIN;

    int res = poll(pfds, 2, -1);
    if (res < 0 || (pfds[1].revents & POLLIN)) return JNI_FALSE;

    if (pfds[0].revents & POLLIN) {
        jclass cls = (*env)->GetObjectClass(env, obj);
        jmethodID handleExistingConnection = (*env)->GetMethodID(env, cls, SKY_JNI_METHOD_XCONNECTOR_EPOLL__HANDLE_EXISTING_CONNECTION);
        (*env)->CallVoidMethod(env, obj, handleExistingConnection, clientFd);
    }
    return JNI_TRUE;
}


static const JNINativeMethod xconnector_epoll_methods[] = {
    {"closeFd", "(I)V", (void *)xconnector_closeFd},
    {"createEpollFd", "()I", (void *)xconnector_createEpollFd},
    {"createEventFd", "()I", (void *)xconnector_createEventFd},
    {"doEpollIndefinitely", "(IIZ)Z", (void *)xconnector_doEpollIndefinitely},
    {"addFdToEpoll", "(II)Z", (void *)xconnector_addFdToEpoll},
    {"removeFdFromEpoll", "(II)V", (void *)xconnector_removeFdFromEpoll},
    {"waitForSocketRead", "(II)Z", (void *)xconnector_waitForSocketRead},
    {"createAFUnixSocket", "(Ljava/lang/String;)I", (void *)xconnector_createAFUnixSocket},
};

static const JNINativeMethod client_socket_methods[] = {
    {"read", "(ILjava/nio/ByteBuffer;II)I", (void *)client_socket_read},
    {"write", "(ILjava/nio/ByteBuffer;I)I", (void *)client_socket_write},
    {"recvAncillaryMsg", "(ILjava/nio/ByteBuffer;II)I", (void *)client_socket_recvAncillaryMsg},
    {"sendAncillaryMsg", "(ILjava/nio/ByteBuffer;II)I", (void *)client_socket_sendAncillaryMsg},
    {"sendPacket", "(Ljava/nio/ByteBuffer;II)Z", (void *)client_socket_sendPacket},
    {"abort", "()V", (void *)client_socket_abort},
};

int skynet_register_xconnector_epoll(JNIEnv *env) {
    return skynet_jni_register_class(env, SKY_JNI_CLASS_XCONNECTOR_EPOLL, xconnector_epoll_methods,
                                     (jint)(sizeof(xconnector_epoll_methods) / sizeof(xconnector_epoll_methods[0])));
}

int skynet_register_client_socket(JNIEnv *env) {
    return skynet_jni_register_class(env, SKY_JNI_CLASS_CLIENT_SOCKET, client_socket_methods,
                                     (jint)(sizeof(client_socket_methods) / sizeof(client_socket_methods[0])));
}
