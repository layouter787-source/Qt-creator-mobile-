#include <jni.h>

#include <algorithm>
#include <atomic>
#include <cstdint>
#include <limits>
#include <memory>
#include <mutex>
#include <new>
#include <string>
#include <unordered_map>
#include <vector>

#include "document_core.h"
#include "completion_core.h"
#include "syntax_core.h"

namespace {
constexpr size_t kMaxNativeHighlightUnits = 350'000;
constexpr size_t kMaxNativeCompletionUnits = 500'000;
std::mutex registryMutex;
std::unordered_map<jlong, std::shared_ptr<amatch::document::Document>> documents;
std::atomic<jlong> nextHandle{1};

std::shared_ptr<amatch::document::Document> lookup(jlong handle) {
    std::lock_guard<std::mutex> lock(registryMutex);
    const auto found = documents.find(handle);
    return found == documents.end() ? nullptr : found->second;
}

std::u16string fromJava(JNIEnv* env, jstring value) {
    if (value == nullptr) return {};
    const jsize length = env->GetStringLength(value);
    const jchar* chars = env->GetStringChars(value, nullptr);
    if (chars == nullptr) throw std::bad_alloc();
    struct StringCharsGuard {
        JNIEnv* env;
        jstring value;
        const jchar* chars;
        ~StringCharsGuard() { env->ReleaseStringChars(value, chars); }
    } guard{env, value, chars};
    std::u16string result;
    if (length > 0) result.assign(reinterpret_cast<const char16_t*>(chars), static_cast<size_t>(length));
    return result;
}

jstring toJava(JNIEnv* env, const std::u16string& value) {
    return env->NewString(reinterpret_cast<const jchar*>(value.data()), static_cast<jsize>(value.size()));
}

void reportNativeFailure(JNIEnv* env, const char* type, const char* message) noexcept {
    if (env->ExceptionCheck()) return;
    jclass exception = env->FindClass(type);
    if (exception != nullptr) {
        env->ThrowNew(exception, message);
        env->DeleteLocalRef(exception);
    }
}

template <typename Result, typename Operation>
Result guarded(JNIEnv* env, Result fallback, Operation&& operation) noexcept {
    try {
        return operation();
    } catch (const std::bad_alloc&) {
        reportNativeFailure(env, "java/lang/OutOfMemoryError", "Native document memory allocation failed.");
    } catch (...) {
        reportNativeFailure(env, "java/lang/IllegalStateException", "Native document operation failed.");
    }
    return fallback;
}
}  // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_com_amatchstudio_code_ide_NativeDocumentBridge_create(JNIEnv* env, jclass) {
    return guarded<jlong>(env, 0, [&]() {
        const jlong handle = nextHandle.fetch_add(1, std::memory_order_relaxed);
        auto document = std::make_shared<amatch::document::Document>();
        std::lock_guard<std::mutex> lock(registryMutex);
        documents.emplace(handle, std::move(document));
        return handle;
    });
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_amatchstudio_code_ide_NativeDocumentBridge_reset(JNIEnv* env, jclass, jlong handle, jstring text) {
    return guarded<jboolean>(env, JNI_FALSE, [&]() {
        auto document = lookup(handle);
        return document && document->reset(fromJava(env, text)) ? JNI_TRUE : JNI_FALSE;
    });
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_amatchstudio_code_ide_NativeDocumentBridge_beginTransaction(JNIEnv* env, jclass, jlong handle) {
    return guarded<jboolean>(env, JNI_FALSE, [&]() {
        auto document = lookup(handle);
        return document && document->beginTransaction() ? JNI_TRUE : JNI_FALSE;
    });
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_amatchstudio_code_ide_NativeDocumentBridge_beginTypingTransaction(JNIEnv* env, jclass, jlong handle) {
    return guarded<jboolean>(env, JNI_FALSE, [&]() {
        auto document = lookup(handle);
        return document && document->beginTransaction(true) ? JNI_TRUE : JNI_FALSE;
    });
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_amatchstudio_code_ide_NativeDocumentBridge_replace(
        JNIEnv* env, jclass, jlong handle, jint start, jint end, jstring inserted) {
    return guarded<jboolean>(env, JNI_FALSE, [&]() {
        if (start < 0 || end < 0) return JNI_FALSE;
        auto document = lookup(handle);
        return document && document->replace(static_cast<size_t>(start), static_cast<size_t>(end), fromJava(env, inserted))
                ? JNI_TRUE : JNI_FALSE;
    });
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_amatchstudio_code_ide_NativeDocumentBridge_endTransaction(JNIEnv* env, jclass, jlong handle) {
    return guarded<jboolean>(env, JNI_FALSE, [&]() {
        auto document = lookup(handle);
        return document && document->endTransaction() ? JNI_TRUE : JNI_FALSE;
    });
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_amatchstudio_code_ide_NativeDocumentBridge_cancelTransaction(JNIEnv* env, jclass, jlong handle) {
    return guarded<jboolean>(env, JNI_FALSE, [&]() {
        auto document = lookup(handle);
        return document && document->cancelTransaction() ? JNI_TRUE : JNI_FALSE;
    });
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_amatchstudio_code_ide_NativeDocumentBridge_undo(JNIEnv* env, jclass, jlong handle) {
    return guarded<jboolean>(env, JNI_FALSE, [&]() {
        auto document = lookup(handle);
        return document && document->undo() ? JNI_TRUE : JNI_FALSE;
    });
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_amatchstudio_code_ide_NativeDocumentBridge_redo(JNIEnv* env, jclass, jlong handle) {
    return guarded<jboolean>(env, JNI_FALSE, [&]() {
        auto document = lookup(handle);
        return document && document->redo() ? JNI_TRUE : JNI_FALSE;
    });
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_amatchstudio_code_ide_NativeDocumentBridge_canUndo(JNIEnv* env, jclass, jlong handle) {
    return guarded<jboolean>(env, JNI_FALSE, [&]() {
        auto document = lookup(handle);
        return document && document->canUndo() ? JNI_TRUE : JNI_FALSE;
    });
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_amatchstudio_code_ide_NativeDocumentBridge_canRedo(JNIEnv* env, jclass, jlong handle) {
    return guarded<jboolean>(env, JNI_FALSE, [&]() {
        auto document = lookup(handle);
        return document && document->canRedo() ? JNI_TRUE : JNI_FALSE;
    });
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_amatchstudio_code_ide_NativeDocumentBridge_revision(JNIEnv* env, jclass, jlong handle) {
    return guarded<jlong>(env, -1, [&]() {
        auto document = lookup(handle);
        return document ? static_cast<jlong>(document->revision()) : -1;
    });
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_amatchstudio_code_ide_NativeDocumentBridge_snapshot(JNIEnv* env, jclass, jlong handle) {
    return guarded<jstring>(env, nullptr, [&]() {
        auto document = lookup(handle);
        return document ? toJava(env, document->snapshot()) : nullptr;
    });
}

extern "C" JNIEXPORT jobject JNICALL
Java_com_amatchstudio_code_ide_NativeDocumentBridge_tokenize(
        JNIEnv* env, jclass, jlong handle, jstring fileName) {
    return guarded<jobject>(env, nullptr, [&]() {
        auto document = lookup(handle);
        if (!document) return static_cast<jobject>(nullptr);
        if (document->size() > kMaxNativeHighlightUnits) return static_cast<jobject>(nullptr);
        const std::u16string source = document->snapshot();
        const std::u16string fileName16 = fromJava(env, fileName);
        std::string fileNameUtf8;
        fileNameUtf8.reserve(fileName16.size());
        for (char16_t ch : fileName16) {
            fileNameUtf8.push_back(ch <= 0x7f ? static_cast<char>(ch) : '?');
        }
        const auto tokens = amatch::syntax::SyntaxEngine::tokenizeDocument(
                static_cast<uint64_t>(handle), source, fileNameUtf8);
        if (tokens.size() > static_cast<size_t>(std::numeric_limits<jsize>::max() / 4)) {
            return static_cast<jobject>(nullptr);
        }
        std::unordered_map<std::string, jint> scopeIndexes;
        std::vector<std::string> scopes;
        std::vector<jint> packed;
        packed.reserve(tokens.size() * 4);
        for (const auto& token : tokens) {
            if (token.start > static_cast<size_t>(std::numeric_limits<jint>::max()) ||
                token.end > static_cast<size_t>(std::numeric_limits<jint>::max())) {
                return static_cast<jobject>(nullptr);
            }
            auto [scope, inserted] = scopeIndexes.emplace(token.scope, static_cast<jint>(scopes.size()));
            if (inserted) scopes.push_back(token.scope);
            packed.push_back(static_cast<jint>(token.start));
            packed.push_back(static_cast<jint>(token.end));
            packed.push_back(static_cast<jint>(token.kind));
            packed.push_back(scope->second);
        }
        jintArray nativeTokens = env->NewIntArray(static_cast<jsize>(packed.size()));
        if (nativeTokens == nullptr) return static_cast<jobject>(nullptr);
        if (!packed.empty()) {
            env->SetIntArrayRegion(nativeTokens, 0, static_cast<jsize>(packed.size()), packed.data());
        }
        jclass stringClass = env->FindClass("java/lang/String");
        if (stringClass == nullptr) return static_cast<jobject>(nullptr);
        jobjectArray nativeScopes = env->NewObjectArray(static_cast<jsize>(scopes.size()), stringClass, nullptr);
        env->DeleteLocalRef(stringClass);
        if (nativeScopes == nullptr) return static_cast<jobject>(nullptr);
        for (size_t index = 0; index < scopes.size(); ++index) {
            jstring scope = env->NewStringUTF(scopes[index].c_str());
            if (scope == nullptr) return static_cast<jobject>(nullptr);
            env->SetObjectArrayElement(nativeScopes, static_cast<jsize>(index), scope);
            env->DeleteLocalRef(scope);
        }
        jclass batchClass = env->FindClass("com/amatchstudio/code/ide/NativeTokenBatch");
        if (batchClass == nullptr) return static_cast<jobject>(nullptr);
        jmethodID constructor = env->GetMethodID(batchClass, "<init>", "([I[Ljava/lang/String;)V");
        if (constructor == nullptr) { env->DeleteLocalRef(batchClass); return static_cast<jobject>(nullptr); }
        jobject result = env->NewObject(batchClass, constructor, nativeTokens, nativeScopes);
        env->DeleteLocalRef(batchClass);
        env->DeleteLocalRef(nativeTokens);
        env->DeleteLocalRef(nativeScopes);
        return result;
    });
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_amatchstudio_code_ide_NativeDocumentBridge_registerGrammar(
        JNIEnv* env, jclass, jstring grammarJson) {
    return guarded<jboolean>(env, JNI_FALSE, [&]() {
        if (grammarJson == nullptr) return JNI_FALSE;
        const char* chars = env->GetStringUTFChars(grammarJson, nullptr);
        if (chars == nullptr) return JNI_FALSE;
        struct UtfCharsGuard {
            JNIEnv* env;
            jstring value;
            const char* chars;
            ~UtfCharsGuard() { env->ReleaseStringUTFChars(value, chars); }
        } guard{env, grammarJson, chars};
        const jsize length = env->GetStringUTFLength(grammarJson);
        const bool registered = amatch::syntax::SyntaxEngine::registerGrammar(
                std::string_view(chars, static_cast<size_t>(length)));
        return registered ? JNI_TRUE : JNI_FALSE;
    });
}

extern "C" JNIEXPORT jobjectArray JNICALL
Java_com_amatchstudio_code_ide_NativeDocumentBridge_complete(
        JNIEnv* env, jclass, jlong handle, jstring fileName, jint cursor, jstring prefix, jint limit) {
    return guarded<jobjectArray>(env, nullptr, [&]() {
        auto document = lookup(handle);
        if (!document || cursor < 0 || limit <= 0) return static_cast<jobjectArray>(nullptr);
        if (document->size() > kMaxNativeCompletionUnits) return static_cast<jobjectArray>(nullptr);
        const std::u16string source = document->snapshot();
        const std::u16string fileName16 = fromJava(env, fileName);
        const std::u16string prefix16 = fromJava(env, prefix);
        std::string fileNameUtf8;
        std::string prefixUtf8;
        fileNameUtf8.reserve(fileName16.size());
        prefixUtf8.reserve(prefix16.size());
        for (char16_t ch : fileName16) fileNameUtf8.push_back(ch <= 0x7f ? static_cast<char>(ch) : '?');
        for (char16_t ch : prefix16) prefixUtf8.push_back(ch <= 0x7f ? static_cast<char>(ch) : '?');
        const auto suggestions = amatch::completion::CompletionEngine::complete(
            source, static_cast<size_t>(cursor), prefixUtf8, fileNameUtf8,
            std::min<size_t>(static_cast<size_t>(limit), 50));
        jclass stringClass = env->FindClass("java/lang/String");
        if (stringClass == nullptr) return static_cast<jobjectArray>(nullptr);
        jobjectArray result = env->NewObjectArray(static_cast<jsize>(suggestions.size()), stringClass, nullptr);
        env->DeleteLocalRef(stringClass);
        if (result == nullptr) return result;
        for (size_t index = 0; index < suggestions.size(); ++index) {
            jstring label = env->NewStringUTF(suggestions[index].label.c_str());
            if (label == nullptr) return result;
            env->SetObjectArrayElement(result, static_cast<jsize>(index), label);
            env->DeleteLocalRef(label);
            if (env->ExceptionCheck()) return result;
        }
        return result;
    });
}

extern "C" JNIEXPORT void JNICALL
Java_com_amatchstudio_code_ide_NativeDocumentBridge_noteCompletion(JNIEnv* env, jclass, jstring label) {
    try {
        const std::u16string value = fromJava(env, label);
        std::string ascii;
        ascii.reserve(value.size());
        for (char16_t ch : value) ascii.push_back(ch <= 0x7f ? static_cast<char>(ch) : '?');
        amatch::completion::CompletionEngine::noteAccepted(ascii);
    } catch (...) {
        reportNativeFailure(env, "java/lang/IllegalStateException", "Native completion update failed.");
    }
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_amatchstudio_code_ide_NativeDocumentBridge_findAll(
        JNIEnv* env, jclass, jlong handle, jstring query, jboolean matchCase) {
    return guarded<jintArray>(env, nullptr, [&]() {
        auto document = lookup(handle);
        if (!document) return env->NewIntArray(0);
        const auto matches = document->findAll(fromJava(env, query), matchCase == JNI_TRUE);
        if (matches.size() > static_cast<size_t>(std::numeric_limits<jsize>::max())) return env->NewIntArray(0);
        std::vector<jint> indices;
        indices.reserve(matches.size());
        for (const size_t match : matches) {
            if (match > static_cast<size_t>(std::numeric_limits<jint>::max())) return env->NewIntArray(0);
            indices.push_back(static_cast<jint>(match));
        }
        jintArray result = env->NewIntArray(static_cast<jsize>(indices.size()));
        if (result != nullptr && !indices.empty()) env->SetIntArrayRegion(result, 0, static_cast<jsize>(indices.size()), indices.data());
        return result;
    });
}

extern "C" JNIEXPORT void JNICALL
Java_com_amatchstudio_code_ide_NativeDocumentBridge_close(JNIEnv* env, jclass, jlong handle) {
    try {
        std::lock_guard<std::mutex> lock(registryMutex);
        documents.erase(handle);
        amatch::syntax::SyntaxEngine::closeDocument(static_cast<uint64_t>(handle));
    } catch (...) {
        reportNativeFailure(env, "java/lang/IllegalStateException", "Native document close failed.");
    }
}
