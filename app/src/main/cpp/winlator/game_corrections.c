/* MIT. Corrections of known faults in games, made in memory while Wine reads the program's code; the game's files are never changed.
 * Preloaded only for a game whose adapter asks for it (GameCorrections.java). Bytes that are not exactly the known ones are left as they are.
 *
 * Detroit: Become Human can stop on a black screen at its start. Its main thread creates the shader compiler's thread and then looks at a flag
 * that only that thread sets. When the thread is late (often, translated), the main thread takes it for finished, waits for its end and never
 * draws again. The correction sets the flag before the thread is created. */
#define _GNU_SOURCE
#include <dlfcn.h>
#include <errno.h>
#include <string.h>
#include <sys/syscall.h>
#include <unistd.h>
#ifdef __ANDROID__
#include <android/log.h>
#endif

/* Offsets in DetroitBecomeHuman.exe: where the thread is created, and unused bytes at the end of the code. */
#define START_AT 0x85ef8b
#define FREE_AT 0x18b3f00
/* mov r9d,2; mov byte [rsp+0x30],1; lea r8,[name]; xor edx,edx; lea rcx,[thread function] */
static const unsigned char kStart[] = { 0x41,0xb9,0x02,0,0,0, 0xc6,0x44,0x24,0x30,0x01, 0x4c,0x8d,0x05,0x2b,0x30,0x5d,0x01, 0x33,0xd2, 0x48,0x8d,0x0d,0xda,0x06,0,0 };
/* jmp to the free bytes; nop */
static const unsigned char kJump[] = { 0xe9,0x70,0x4f,0x05,0x01, 0x90 };
/* mov r9d,2; mov byte [flag],1; jmp back */
static const unsigned char kCode[] = { 0x41,0xb9,0x02,0,0,0, 0xc6,0x05,0x08,0x29,0x16,0x01,0x01, 0xe9,0x7f,0xb0,0xfa,0xfe };

/* data holds size bytes of a file from offset on; returns 1 when it was the game's code and is corrected */
static int correct(unsigned char *data, size_t size, off_t offset) {
    if (offset < 0 || offset > START_AT || (size_t)offset + size < FREE_AT + sizeof(kCode)) return 0;
    unsigned char *start = data + (START_AT - offset), *room = data + (FREE_AT - offset);
    if (memcmp(start, kStart, sizeof(kStart))) return 0;
    for (size_t i = 0; i < sizeof(kCode); i++) if (room[i]) return 0;
    memcpy(room, kCode, sizeof(kCode));
    memcpy(start, kJump, sizeof(kJump));
    return 1;
}

#ifndef SKY_CORRECTIONS_TEST
static ssize_t (*next_pread)(int, void *, size_t, off_t);
__attribute__((constructor)) static void resolve(void) { next_pread = dlsym(RTLD_NEXT, "pread"); }

__attribute__((visibility("default"))) ssize_t pread(int fd, void *data, size_t size, off_t offset) {
    ssize_t n = next_pread ? next_pread(fd, data, size, offset) : syscall(SYS_pread64, fd, data, size, offset);
    if (n > FREE_AT - START_AT) {
        int saved = errno;
        if (correct(data, (size_t)n, offset)) {
#ifdef __ANDROID__
            __android_log_print(ANDROID_LOG_INFO, "GameCorrections", "Detroit: start of the shader compiler corrected");
#endif
        }
        errno = saved;
    }
    return n;
}
__attribute__((visibility("default"))) ssize_t pread64(int fd, void *data, size_t size, off64_t offset) { return pread(fd, data, size, (off_t)offset); }
#endif
