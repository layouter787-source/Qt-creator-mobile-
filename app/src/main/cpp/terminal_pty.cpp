// Ponte JNI fina sobre pty_core. Toda a logica de PTY esta em pty_core.cpp (testavel no host).
#include <jni.h>

#include <algorithm>
#include <cstdint>
#include <mutex>
#include <string>
#include <unistd.h>
#include <vector>

#ifdef __ANDROID__
#include <android/log.h>
#define amatch_LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "amatch_pty", __VA_ARGS__)
#else
#define amatch_LOGE(...) ((void)0)
#endif

#include "pty_core.h"

namespace {

// Cada chamada de escrita espera no maximo isto; o Kotlin repete o restante. Assim nenhuma thread
// fica presa para sempre quando o programa filho nao esta lendo a entrada.
constexpr int kWriteSliceMillis = 250;
constexpr int kMaxReadBytes = 64 * 1024;

std::mutex gErrorMutex;
std::string gLastSpawnError;

void setLastError(const std::string& message) {
    std::lock_guard<std::mutex> lock(gErrorMutex);
    gLastSpawnError = message;
}

}  // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_com_amatchstudio_code_ide_TerminalPtyBridge_spawn(
        JNIEnv* env, jclass, jstring workingDirectory, jobjectArray environment,
        jint rows, jint columns) {
    setLastError("");
    if (workingDirectory == nullptr) {
        setLastError("diretorio de trabalho nulo");
        return 0;
    }

    const char* cwdChars = env->GetStringUTFChars(workingDirectory, nullptr);
    if (cwdChars == nullptr) return 0;
    const std::string cwd(cwdChars);
    env->ReleaseStringUTFChars(workingDirectory, cwdChars);

    std::vector<std::string> variables;
    std::string shell = "/system/bin/sh";
    if (environment != nullptr) {
        const jsize count = env->GetArrayLength(environment);
        variables.reserve(static_cast<size_t>(count));
        for (jsize i = 0; i < count; ++i) {
            auto item = static_cast<jstring>(env->GetObjectArrayElement(environment, i));
            if (item == nullptr) continue;
            const char* chars = env->GetStringUTFChars(item, nullptr);
            if (chars != nullptr) {
                std::string entry(chars);
                env->ReleaseStringUTFChars(item, chars);
                // Respeita SHELL=<caminho> se for um executavel; senao fica o /system/bin/sh.
                if (entry.rfind("SHELL=", 0) == 0) {
                    const std::string candidate = entry.substr(6);
                    if (!candidate.empty() && access(candidate.c_str(), X_OK) == 0) shell = candidate;
                }
                variables.push_back(std::move(entry));
            }
            env->DeleteLocalRef(item);
        }
    }

    amatch::pty::SpawnFailure failure;
    const int64_t handle = amatch::pty::spawn(cwd, variables, shell, rows, columns, &failure);
    if (handle == amatch::pty::kInvalidHandle) {
        const std::string description = failure.describe();
        setLastError(description);
        amatch_LOGE("spawn falhou: %s", description.c_str());
        return 0;
    }
    return static_cast<jlong>(handle);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_amatchstudio_code_ide_TerminalPtyBridge_lastSpawnError(JNIEnv* env, jclass) {
    std::string message;
    {
        std::lock_guard<std::mutex> lock(gErrorMutex);
        message = gLastSpawnError;
    }
    return env->NewStringUTF(message.c_str());
}

extern "C" JNIEXPORT jint JNICALL
Java_com_amatchstudio_code_ide_TerminalPtyBridge_read(
        JNIEnv* env, jclass, jlong rawHandle, jbyteArray output, jint timeoutMillis) {
    if (output == nullptr) return -1;
    const jsize capacity = env->GetArrayLength(output);
    if (capacity <= 0) return 0;

    // Le para um buffer nativo e copia com SetByteArrayRegion: nunca segura o array do Java
    // (GetPrimitiveArrayCritical/GetByteArrayElements durante uma espera bloquearia o GC).
    thread_local std::vector<uint8_t> buffer;
    const int size = std::min<int>(capacity, kMaxReadBytes);
    buffer.resize(static_cast<size_t>(size));

    const int result = amatch::pty::read(static_cast<int64_t>(rawHandle), buffer.data(), size, timeoutMillis);
    if (result > 0) {
        env->SetByteArrayRegion(output, 0, result, reinterpret_cast<const jbyte*>(buffer.data()));
    }
    return result;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_amatchstudio_code_ide_TerminalPtyBridge_write(
        JNIEnv* env, jclass, jlong rawHandle, jbyteArray input, jint offset, jint length) {
    if (input == nullptr) return -1;
    const jsize size = env->GetArrayLength(input);
    if (offset < 0 || length < 0 || offset > size || length > size - offset) return -1;
    if (length == 0) return 0;

    std::vector<uint8_t> copy(static_cast<size_t>(length));
    env->GetByteArrayRegion(input, offset, length, reinterpret_cast<jbyte*>(copy.data()));
    if (env->ExceptionCheck()) return -1;

    return amatch::pty::write(static_cast<int64_t>(rawHandle), copy.data(), length, kWriteSliceMillis);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_amatchstudio_code_ide_TerminalPtyBridge_currentDirectory(
        JNIEnv* env, jclass, jlong rawHandle) {
    const std::string path = amatch::pty::currentDirectory(static_cast<int64_t>(rawHandle));
    return env->NewStringUTF(path.c_str());
}

extern "C" JNIEXPORT jint JNICALL
Java_com_amatchstudio_code_ide_TerminalPtyBridge_resize(
        JNIEnv*, jclass, jlong rawHandle, jint rows, jint columns) {
    return amatch::pty::resize(static_cast<int64_t>(rawHandle), rows, columns);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_amatchstudio_code_ide_TerminalPtyBridge_sendSignal(
        JNIEnv*, jclass, jlong rawHandle, jint signalNumber) {
    return amatch::pty::sendSignal(static_cast<int64_t>(rawHandle), signalNumber);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_amatchstudio_code_ide_TerminalPtyBridge_waitForExit(
        JNIEnv*, jclass, jlong rawHandle, jint timeoutMillis) {
    return amatch::pty::waitForExit(static_cast<int64_t>(rawHandle), timeoutMillis);
}

extern "C" JNIEXPORT void JNICALL
Java_com_amatchstudio_code_ide_TerminalPtyBridge_close(
        JNIEnv*, jclass, jlong rawHandle) {
    amatch::pty::close(static_cast<int64_t>(rawHandle));
}
