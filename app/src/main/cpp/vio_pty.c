#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <jni.h>
#include <pty.h>
#include <signal.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/wait.h>
#include <termios.h>
#include <unistd.h>
#include <android/log.h>

#define LOG_TAG "VioPtyJni"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

static void set_cloexec(int fd) {
    int flags = fcntl(fd, F_GETFD);
    if (flags >= 0) {
        fcntl(fd, F_SETFD, flags | FD_CLOEXEC);
    }
}

JNIEXPORT jintArray JNICALL
Java_com_example_domain_terminal_NativePtyBridge_nativeCreateSubprocess(
        JNIEnv *env,
        jobject thiz,
        jstring executablePath,
        jstring cwdPath,
        jobjectArray argvArray,
        jobjectArray envpArray,
        jint rows,
        jint cols) {
    (void) thiz;
    const char *exe = (*env)->GetStringUTFChars(env, executablePath, NULL);
    const char *cwd = (*env)->GetStringUTFChars(env, cwdPath, NULL);

    jsize argc = argvArray ? (*env)->GetArrayLength(env, argvArray) : 0;
    char **argv = calloc((size_t) argc + 2, sizeof(char *));
    if (!argv) {
        (*env)->ReleaseStringUTFChars(env, executablePath, exe);
        (*env)->ReleaseStringUTFChars(env, cwdPath, cwd);
        return NULL;
    }
    argv[0] = strdup(exe);
    for (jsize i = 0; i < argc; i++) {
        jstring arg = (jstring) (*env)->GetObjectArrayElement(env, argvArray, i);
        const char *c_arg = (*env)->GetStringUTFChars(env, arg, NULL);
        argv[i + 1] = strdup(c_arg);
        (*env)->ReleaseStringUTFChars(env, arg, c_arg);
        (*env)->DeleteLocalRef(env, arg);
    }
    argv[argc + 1] = NULL;

    jsize envc = envpArray ? (*env)->GetArrayLength(env, envpArray) : 0;
    char **envp = NULL;
    if (envc > 0) {
        envp = calloc((size_t) envc + 1, sizeof(char *));
        for (jsize i = 0; i < envc; i++) {
            jstring kv = (jstring) (*env)->GetObjectArrayElement(env, envpArray, i);
            const char *c_kv = (*env)->GetStringUTFChars(env, kv, NULL);
            envp[i] = strdup(c_kv);
            (*env)->ReleaseStringUTFChars(env, kv, c_kv);
            (*env)->DeleteLocalRef(env, kv);
        }
        envp[envc] = NULL;
    }

    struct winsize ws;
    memset(&ws, 0, sizeof(ws));
    ws.ws_row = (unsigned short) (rows > 0 ? rows : 24);
    ws.ws_col = (unsigned short) (cols > 0 ? cols : 80);

    int master_fd = -1;
    pid_t pid = forkpty(&master_fd, NULL, NULL, &ws);
    if (pid < 0) {
        LOGE("forkpty failed: %s", strerror(errno));
        for (jsize i = 0; i <= argc; i++) free(argv[i]);
        free(argv);
        if (envp) {
            for (jsize i = 0; i < envc; i++) free(envp[i]);
            free(envp);
        }
        (*env)->ReleaseStringUTFChars(env, executablePath, exe);
        (*env)->ReleaseStringUTFChars(env, cwdPath, cwd);
        return NULL;
    }

    if (pid == 0) {
        // Child process: detach signals, set UTF-8 termios, change cwd, exec
        sigset_t mask;
        sigemptyset(&mask);
        sigprocmask(SIG_SETMASK, &mask, NULL);

        struct termios tios;
        if (tcgetattr(STDIN_FILENO, &tios) == 0) {
#ifdef IUTF8
            tios.c_iflag |= IUTF8;
#endif
            tios.c_lflag |= (ICANON | ECHO | ISIG);
            tcsetattr(STDIN_FILENO, TCSANOW, &tios);
        }

        if (cwd && cwd[0] != '\0') {
            chdir(cwd);
        }
        if (envp) {
            execve(exe, argv, envp);
        } else {
            execv(exe, argv);
        }
        _exit(127);
    }

    // Parent process
    set_cloexec(master_fd);

    for (jsize i = 0; i <= argc; i++) free(argv[i]);
    free(argv);
    if (envp) {
        for (jsize i = 0; i < envc; i++) free(envp[i]);
        free(envp);
    }
    (*env)->ReleaseStringUTFChars(env, executablePath, exe);
    (*env)->ReleaseStringUTFChars(env, cwdPath, cwd);

    jint pair[2] = {(jint) pid, (jint) master_fd};
    jintArray result = (*env)->NewIntArray(env, 2);
    (*env)->SetIntArrayRegion(env, result, 0, 2, pair);
    return result;
}

JNIEXPORT jint JNICALL
Java_com_example_domain_terminal_NativePtyBridge_nativeResizePty(
        JNIEnv *env,
        jobject thiz,
        jint masterFd,
        jint rows,
        jint cols) {
    (void) env;
    (void) thiz;
    if (masterFd < 0) return -1;
    struct winsize ws;
    memset(&ws, 0, sizeof(ws));
    ws.ws_row = (unsigned short) (rows > 0 ? rows : 24);
    ws.ws_col = (unsigned short) (cols > 0 ? cols : 80);
    return ioctl((int) masterFd, TIOCSWINSZ, &ws);
}

JNIEXPORT jint JNICALL
Java_com_example_domain_terminal_NativePtyBridge_nativeReadFd(
        JNIEnv *env,
        jobject thiz,
        jint fd,
        jbyteArray buffer,
        jint maxLen) {
    (void) thiz;
    if (fd < 0 || !buffer || maxLen <= 0) return -1;
    jbyte *nativeBuf = (*env)->GetByteArrayElements(env, buffer, NULL);
    if (!nativeBuf) return -1;
    ssize_t n;
    do {
        n = read((int) fd, nativeBuf, (size_t) maxLen);
    } while (n < 0 && errno == EINTR);
    (*env)->ReleaseByteArrayElements(env, buffer, nativeBuf, 0);
    return (jint) n;
}

JNIEXPORT jint JNICALL
Java_com_example_domain_terminal_NativePtyBridge_nativeWriteFd(
        JNIEnv *env,
        jobject thiz,
        jint fd,
        jbyteArray data,
        jint length) {
    (void) thiz;
    if (fd < 0 || !data || length <= 0) return -1;
    jbyte *nativeData = (*env)->GetByteArrayElements(env, data, NULL);
    if (!nativeData) return -1;
    ssize_t written = 0;
    while (written < length) {
        ssize_t n = write((int) fd, nativeData + written, (size_t) (length - written));
        if (n < 0) {
            if (errno == EINTR) continue;
            written = -1;
            break;
        }
        written += n;
    }
    (*env)->ReleaseByteArrayElements(env, data, nativeData, JNI_ABORT);
    return (jint) written;
}

JNIEXPORT jint JNICALL
Java_com_example_domain_terminal_NativePtyBridge_nativeSendSignal(
        JNIEnv *env,
        jobject thiz,
        jint pid,
        jint signalNumber) {
    (void) env;
    (void) thiz;
    if (pid <= 0) return -1;
    // Send to foreground process group first (forkpty establishes session & pgid == pid)
    int rc = kill((pid_t) (-pid), (int) signalNumber);
    if (rc != 0) {
        rc = kill((pid_t) pid, (int) signalNumber);
    }
    return rc;
}

JNIEXPORT jint JNICALL
Java_com_example_domain_terminal_NativePtyBridge_nativeWaitForPid(
        JNIEnv *env,
        jobject thiz,
        jint pid) {
    (void) env;
    (void) thiz;
    if (pid <= 0) return -1;
    int status = 0;
    while (waitpid((pid_t) pid, &status, 0) < 0) {
        if (errno != EINTR) return -1;
    }
    if (WIFEXITED(status)) return WEXITSTATUS(status);
    if (WIFSIGNALED(status)) return 128 + WTERMSIG(status);
    return status;
}

JNIEXPORT void JNICALL
Java_com_example_domain_terminal_NativePtyBridge_nativeCloseFd(
        JNIEnv *env,
        jobject thiz,
        jint fd) {
    (void) env;
    (void) thiz;
    if (fd >= 0) {
        close((int) fd);
    }
}
