#include <jni.h>

#include <cstdint>
#include <memory>
#include <string>

#include "qtcm/Document.h"

namespace {

qtcm::Document* fromHandle(jlong handle) noexcept {
    return reinterpret_cast<qtcm::Document*>(static_cast<std::uintptr_t>(handle));
}

std::string fromJavaString(JNIEnv* env, jstring value) {
    if (value == nullptr) {
        return {};
    }

    const char* chars = env->GetStringUTFChars(value, nullptr);
    if (chars == nullptr) {
        return {};
    }

    std::string result(chars);
    env->ReleaseStringUTFChars(value, chars);
    return result;
}

} // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_com_qtcreatormobile_app_ide_NativeDocument_nativeCreate(JNIEnv*, jobject) {
    auto document = std::make_unique<qtcm::Document>();
    return static_cast<jlong>(reinterpret_cast<std::uintptr_t>(document.release()));
}

extern "C" JNIEXPORT void JNICALL
Java_com_qtcreatormobile_app_ide_NativeDocument_nativeDestroy(
    JNIEnv*, jobject, jlong handle
) {
    delete fromHandle(handle);
}

extern "C" JNIEXPORT void JNICALL
Java_com_qtcreatormobile_app_ide_NativeDocument_nativeSetText(
    JNIEnv* env, jobject, jlong handle, jstring value
) {
    if (auto* document = fromHandle(handle)) {
        document->setText(fromJavaString(env, value));
    }
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_qtcreatormobile_app_ide_NativeDocument_nativeGetText(
    JNIEnv* env, jobject, jlong handle
) {
    const auto* document = fromHandle(handle);
    if (document == nullptr) {
        return env->NewStringUTF("");
    }

    return env->NewStringUTF(document->text().c_str());
}

extern "C" JNIEXPORT jint JNICALL
Java_com_qtcreatormobile_app_ide_NativeDocument_nativeLineCount(
    JNIEnv*, jobject, jlong handle
) {
    const auto* document = fromHandle(handle);
    if (document == nullptr) {
        return 0;
    }

    return static_cast<jint>(document->lineCount());
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_qtcreatormobile_app_ide_NativeDocument_nativeIsModified(
    JNIEnv*, jobject, jlong handle
) {
    const auto* document = fromHandle(handle);
    return document != nullptr && document->isModified() ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT void JNICALL
Java_com_qtcreatormobile_app_ide_NativeDocument_nativeMarkSaved(
    JNIEnv*, jobject, jlong handle
) {
    if (auto* document = fromHandle(handle)) {
        document->markSaved();
    }
}
