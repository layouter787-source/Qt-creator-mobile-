#include <jni.h>

#include <cerrno>
#include <csignal>
#include <cstdint>
#include <cstdlib>
#include <cstring>
#include <fcntl.h>
#include <poll.h>
#include <string>
#include <sys/ioctl.h>
#include <sys/types.h>
#include <sys/wait.h>
#include <termios.h>
#include <unistd.h>
#include <vector>

namespace {

struct PtyHandle {
    int masterFd = -1;
    pid_t childPid = -1;
    bool reaped = false;
    int waitStatus = 0;
};

PtyHandle* fromHandle(jlong value) {
    return reinterpret_cast<PtyHandle*>(static_cast<intptr_t>(value));
}

int normalizedExitCode(int status) {
    if (WIFEXITED(status)) return WEXITSTATUS(status);
    if (WIFSIGNALED(status)) return 128 + WTERMSIG(status);
    return 1;
}

int collectExit(PtyHandle* handle) {
    if (handle == nullptr) return 127;
    if (!handle->reaped && handle->childPid > 0) {
        int status = 0;
        pid_t result;
        do {
            result = waitpid(handle->childPid, &status, WNOHANG);
        } while (result < 0 && errno == EINTR);

        if (result == handle->childPid) {
            handle->waitStatus = status;
            handle->reaped = true;
        }
    }
    return handle->reaped ? normalizedExitCode(handle->waitStatus) : -1;
}

void signalProcessGroupId(pid_t processGroup, int signalNumber) {
    if (processGroup > 0) {
        kill(-processGroup, signalNumber);
    }
}

void signalProcessGroup(PtyHandle* handle, int signalNumber) {
    if (handle == nullptr || handle->childPid <= 0 || handle->reaped) return;
    if (kill(-handle->childPid, signalNumber) != 0 && errno == ESRCH) {
        kill(handle->childPid, signalNumber);
    }
}

pid_t foregroundProcessGroup(PtyHandle* handle) {
    if (handle == nullptr || handle->masterFd < 0) return -1;
    pid_t foreground = -1;
    if (ioctl(handle->masterFd, TIOCGPGRP, &foreground) != 0) return -1;
    return foreground > 0 ? foreground : -1;
}

void signalForegroundProcessGroup(PtyHandle* handle, int signalNumber) {
    const pid_t foreground = foregroundProcessGroup(handle);
    if (foreground > 0) {
        if (kill(-foreground, signalNumber) == 0 || errno != ESRCH) return;
    }
    signalProcessGroup(handle, signalNumber);
}

bool waitChild(PtyHandle* handle, int timeoutMillis) {
    const int stepMicros = 10000;
    const int attempts = timeoutMillis <= 0 ? 1 : (timeoutMillis * 1000 / stepMicros);
    for (int i = 0; i <= attempts; ++i) {
        if (collectExit(handle) >= 0) return true;
        usleep(stepMicros);
    }
    return collectExit(handle) >= 0;
}

}  // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_com_qtcreatormobile_app_ide_TerminalPtyBridge_spawn(
        JNIEnv* env, jclass, jstring workingDirectory, jobjectArray environment,
        jint rows, jint columns) {
    if (workingDirectory == nullptr || rows <= 0 || columns <= 0) return 0;

    const char* cwdChars = env->GetStringUTFChars(workingDirectory, nullptr);
    if (cwdChars == nullptr) return 0;
    const std::string cwd(cwdChars);
    env->ReleaseStringUTFChars(workingDirectory, cwdChars);

    std::vector<std::string> envStrings;
    if (environment != nullptr) {
        const jsize count = env->GetArrayLength(environment);
        envStrings.reserve(static_cast<size_t>(count));
        for (jsize i = 0; i < count; ++i) {
            auto item = static_cast<jstring>(env->GetObjectArrayElement(environment, i));
            if (item == nullptr) continue;
            const char* chars = env->GetStringUTFChars(item, nullptr);
            if (chars != nullptr) {
                envStrings.emplace_back(chars);
                env->ReleaseStringUTFChars(item, chars);
            }
            env->DeleteLocalRef(item);
        }
    }

    std::vector<char*> envp;
    envp.reserve(envStrings.size() + 1);
    for (auto& item : envStrings) envp.push_back(item.data());
    envp.push_back(nullptr);

    const std::string shell = "/system/bin/sh";
    const std::string shellName = "sh";
    const std::string interactiveFlag = "-i";
    char* argv[] = {
        const_cast<char*>(shellName.c_str()),
        const_cast<char*>(interactiveFlag.c_str()),
        nullptr,
    };

    const int master = posix_openpt(O_RDWR | O_NOCTTY | O_CLOEXEC);
    if (master < 0) return 0;
    if (grantpt(master) != 0 || unlockpt(master) != 0) {
        close(master);
        return 0;
    }

    char slaveName[256] = {};
    if (ptsname_r(master, slaveName, sizeof(slaveName)) != 0) {
        close(master);
        return 0;
    }

    const int slave = open(slaveName, O_RDWR | O_NOCTTY | O_CLOEXEC);
    if (slave < 0) {
        close(master);
        return 0;
    }

    struct winsize windowSize {};
    windowSize.ws_row = static_cast<unsigned short>(rows);
    windowSize.ws_col = static_cast<unsigned short>(columns);
    ioctl(master, TIOCSWINSZ, &windowSize);

    const pid_t child = fork();
    if (child < 0) {
        close(slave);
        close(master);
        return 0;
    }

    if (child == 0) {
        close(master);
        if (setsid() < 0) _exit(126);
        if (ioctl(slave, TIOCSCTTY, 0) < 0) _exit(126);
        if (dup2(slave, STDIN_FILENO) < 0) _exit(126);
        if (dup2(slave, STDOUT_FILENO) < 0) _exit(126);
        if (dup2(slave, STDERR_FILENO) < 0) _exit(126);
        if (slave > STDERR_FILENO) close(slave);
        if (chdir(cwd.c_str()) != 0) _exit(126);
        execve(shell.c_str(), argv, envp.data());
        _exit(127);
    }

    close(slave);
    auto* handle = new PtyHandle();
    handle->masterFd = master;
    handle->childPid = child;
    return static_cast<jlong>(reinterpret_cast<intptr_t>(handle));
}

extern "C" JNIEXPORT jint JNICALL
Java_com_qtcreatormobile_app_ide_TerminalPtyBridge_read(
        JNIEnv* env, jclass, jlong rawHandle, jbyteArray output, jint timeoutMillis) {
    auto* handle = fromHandle(rawHandle);
    if (handle == nullptr || handle->masterFd < 0 || output == nullptr) return -1;
    const jsize capacity = env->GetArrayLength(output);
    if (capacity <= 0) return 0;

    struct pollfd descriptor {};
    descriptor.fd = handle->masterFd;
    descriptor.events = POLLIN | POLLHUP | POLLERR;
    int pollResult;
    do {
        pollResult = poll(&descriptor, 1, timeoutMillis);
    } while (pollResult < 0 && errno == EINTR);

    if (pollResult == 0) {
        return collectExit(handle) >= 0 ? -1 : 0;
    }
    if (pollResult < 0) return -1;

    std::vector<jbyte> buffer(static_cast<size_t>(capacity));
    ssize_t count;
    do {
        count = ::read(handle->masterFd, buffer.data(), buffer.size());
    } while (count < 0 && errno == EINTR);

    if (count > 0) {
        env->SetByteArrayRegion(output, 0, static_cast<jsize>(count), buffer.data());
        return static_cast<jint>(count);
    }
    if (count == 0 || errno == EIO || errno == EBADF || (descriptor.revents & (POLLHUP | POLLERR))) {
        return -1;
    }
    return errno == EAGAIN ? 0 : -1;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_qtcreatormobile_app_ide_TerminalPtyBridge_write(
        JNIEnv* env, jclass, jlong rawHandle, jbyteArray input, jint offset, jint length) {
    auto* handle = fromHandle(rawHandle);
    if (handle == nullptr || handle->masterFd < 0 || input == nullptr) return -1;
    const jsize size = env->GetArrayLength(input);
    if (offset < 0 || length < 0 || offset + length > size) return -1;
    if (length == 0) return 0;

    jbyte* bytes = env->GetByteArrayElements(input, nullptr);
    if (bytes == nullptr) return -1;

    ssize_t total = 0;
    while (total < length) {
        const ssize_t written = ::write(handle->masterFd, bytes + offset + total,
                                        static_cast<size_t>(length - total));
        if (written > 0) {
            total += written;
        } else if (written < 0 && errno == EINTR) {
            continue;
        } else {
            break;
        }
    }
    env->ReleaseByteArrayElements(input, bytes, JNI_ABORT);
    return static_cast<jint>(total);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_qtcreatormobile_app_ide_TerminalPtyBridge_resize(
        JNIEnv*, jclass, jlong rawHandle, jint rows, jint columns) {
    auto* handle = fromHandle(rawHandle);
    if (handle == nullptr || handle->masterFd < 0 || rows <= 0 || columns <= 0) return -1;

    struct winsize windowSize {};
    windowSize.ws_row = static_cast<unsigned short>(rows);
    windowSize.ws_col = static_cast<unsigned short>(columns);
    if (ioctl(handle->masterFd, TIOCSWINSZ, &windowSize) != 0) return -1;
    // TIOCSWINSZ itself sends SIGWINCH to the PTY foreground process group.
    return 0;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_qtcreatormobile_app_ide_TerminalPtyBridge_sendSignal(
        JNIEnv*, jclass, jlong rawHandle, jint signalNumber) {
    auto* handle = fromHandle(rawHandle);
    if (handle == nullptr || handle->masterFd < 0) return -1;
    signalForegroundProcessGroup(handle, signalNumber);
    return 0;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_qtcreatormobile_app_ide_TerminalPtyBridge_waitForExit(
        JNIEnv*, jclass, jlong rawHandle, jint timeoutMillis) {
    return collectExit(fromHandle(rawHandle)) >= 0
        ? collectExit(fromHandle(rawHandle))
        : (waitChild(fromHandle(rawHandle), timeoutMillis)
            ? collectExit(fromHandle(rawHandle))
            : -1);
}

extern "C" JNIEXPORT void JNICALL
Java_com_qtcreatormobile_app_ide_TerminalPtyBridge_close(
        JNIEnv*, jclass, jlong rawHandle) {
    auto* handle = fromHandle(rawHandle);
    if (handle == nullptr) return;

    const pid_t foreground = foregroundProcessGroup(handle);
    signalProcessGroupId(foreground, SIGHUP);
    signalProcessGroup(handle, SIGHUP);

    waitChild(handle, 300);
    signalProcessGroupId(foreground, SIGTERM);
    signalProcessGroup(handle, SIGTERM);
    if (!waitChild(handle, 300)) {
        signalProcessGroupId(foreground, SIGKILL);
        signalProcessGroup(handle, SIGKILL);
        waitChild(handle, 500);
    } else {
        // The shell may have exited before its foreground child; do not leave that
        // process group attached to a PTY whose owner is going away.
        signalProcessGroupId(foreground, SIGKILL);
    }

    if (handle->masterFd >= 0) close(handle->masterFd);
    delete handle;
}
