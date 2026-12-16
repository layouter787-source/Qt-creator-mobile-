#include "../modules/build/build_graph.h"
#include "../modules/workspace/workspace_guard.h"
#include "../modules/workspace/workspace_files.h"

#include <jni.h>

#include <algorithm>
#include <string>
#include <vector>

namespace {

std::string utf8(JNIEnv* env, jstring value) {
    if (value == nullptr) return {};
    const jsize length = env->GetStringUTFLength(value);
    const char* chars = env->GetStringUTFChars(value, nullptr);
    if (chars == nullptr) return {};
    std::string result(chars, static_cast<size_t>(length));
    env->ReleaseStringUTFChars(value, chars);
    return result;
}

void throwIllegalArgument(JNIEnv* env, const std::string& message) {
    jclass type = env->FindClass("java/lang/IllegalArgumentException");
    if (type != nullptr) {
        env->ThrowNew(type, message.c_str());
        env->DeleteLocalRef(type);
    }
}

std::vector<std::string> stringArray(JNIEnv* env, jobjectArray values) {
    std::vector<std::string> result;
    if (values == nullptr) return result;
    const jsize count = env->GetArrayLength(values);
    result.reserve(static_cast<size_t>(count));
    for (jsize index = 0; index < count; ++index) {
        auto value = static_cast<jstring>(env->GetObjectArrayElement(values, index));
        result.push_back(utf8(env, value));
        if (value != nullptr) env->DeleteLocalRef(value);
        if (env->ExceptionCheck()) return {};
    }
    return result;
}

}  // namespace

extern "C" JNIEXPORT jint JNICALL
Java_com_amatchstudio_code_core_NativeCore_nativeAbiVersion(JNIEnv*, jobject) {
    return 1;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_amatchstudio_code_core_NativeCore_nativeCoreVersion(JNIEnv* env, jobject) {
    return env->NewStringUTF("0.1.0");
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_amatchstudio_code_core_NativeCore_nativeIsSafeWorkspacePath(
    JNIEnv* env, jobject, jstring root, jstring relativePath) {
    const auto resolution = amatch::workspace::resolve(
        utf8(env, root),
        utf8(env, relativePath)
    );
    return resolution.ok() ? JNI_TRUE : JNI_FALSE;
}

extern "C" JNIEXPORT jobjectArray JNICALL
Java_com_amatchstudio_code_core_NativeCore_nativePlanBuildOrder(
    JNIEnv* env, jobject, jobjectArray taskIds, jobjectArray dependencyPairs) {
    const auto ids = stringArray(env, taskIds);
    const auto pairs = stringArray(env, dependencyPairs);
    if (env->ExceptionCheck()) return nullptr;

    std::vector<amatch::build::Task> tasks;
    tasks.reserve(ids.size());
    for (const auto& id : ids) tasks.push_back({id, {}});

    for (const auto& pair : pairs) {
        const auto separator = pair.find('\t');
        if (separator == std::string::npos || separator == 0 || separator + 1 >= pair.size()) {
            throwIllegalArgument(env, "Dependência inválida: esperado tarefa<TAB>pré-requisito.");
            return nullptr;
        }
        const auto taskId = pair.substr(0, separator);
        const auto dependencyId = pair.substr(separator + 1);
        const auto task = std::find_if(tasks.begin(), tasks.end(), [&](const auto& item) {
            return item.id == taskId;
        });
        if (task == tasks.end()) {
            throwIllegalArgument(env, "A dependência referencia uma tarefa não declarada.");
            return nullptr;
        }
        task->dependencies.push_back(dependencyId);
    }

    const auto plan = amatch::build::createPlan(tasks);
    if (!plan.ok()) {
        throwIllegalArgument(env, plan.error);
        return nullptr;
    }

    jclass stringClass = env->FindClass("java/lang/String");
    if (stringClass == nullptr) return nullptr;
    jobjectArray result = env->NewObjectArray(static_cast<jsize>(plan.orderedTaskIds.size()), stringClass, nullptr);
    env->DeleteLocalRef(stringClass);
    if (result == nullptr) return nullptr;

    for (jsize index = 0; index < static_cast<jsize>(plan.orderedTaskIds.size()); ++index) {
        jstring value = env->NewStringUTF(plan.orderedTaskIds[static_cast<size_t>(index)].c_str());
        if (value == nullptr) return nullptr;
        env->SetObjectArrayElement(result, index, value);
        env->DeleteLocalRef(value);
        if (env->ExceptionCheck()) return nullptr;
    }
    return result;
}


namespace {
jobjectArray makeStringArray(JNIEnv* env, const std::vector<std::string>& values) {
    jclass stringClass = env->FindClass("java/lang/String");
    if (stringClass == nullptr) return nullptr;
    jobjectArray result = env->NewObjectArray(static_cast<jsize>(values.size()), stringClass, nullptr);
    env->DeleteLocalRef(stringClass);
    if (result == nullptr) return nullptr;
    for (std::size_t i = 0; i < values.size(); ++i) {
        jstring item = env->NewStringUTF(values[i].c_str());
        if (item == nullptr) return nullptr;
        env->SetObjectArrayElement(result, static_cast<jsize>(i), item);
        env->DeleteLocalRef(item);
        if (env->ExceptionCheck()) return nullptr;
    }
    return result;
}
amatch::workspace::TreeMode workspaceMode(jint value) {
    return value == 1 ? amatch::workspace::TreeMode::AllFiles : amatch::workspace::TreeMode::Project;
}
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_amatchstudio_code_core_NativeCore_nativeIsValidEntryName(JNIEnv* env, jobject, jstring name) {
    return amatch::workspace::isValidEntryName(utf8(env, name)) ? JNI_TRUE : JNI_FALSE;
}
extern "C" JNIEXPORT jboolean JNICALL
Java_com_amatchstudio_code_core_NativeCore_nativeIsEditableText(JNIEnv* env, jobject, jstring path) {
    return amatch::workspace::isEditableText(utf8(env, path)) ? JNI_TRUE : JNI_FALSE;
}
extern "C" JNIEXPORT jobjectArray JNICALL
Java_com_amatchstudio_code_core_NativeCore_nativeVisibleTree(
    JNIEnv* env, jobject, jstring root, jobjectArray expanded, jint mode, jint sort) {
    const auto rows = amatch::workspace::visibleTree(utf8(env, root), stringArray(env, expanded),
        workspaceMode(mode), sort == 1 ? amatch::workspace::TreeSort::Type : amatch::workspace::TreeSort::Name);
    std::vector<std::string> values;
    values.reserve(rows.size() * 3);
    for (const auto& row : rows) {
        values.push_back(row.path);
        values.push_back(std::to_string(row.depth));
        values.push_back(row.directory ? "1" : "0");
    }
    return makeStringArray(env, values);
}
extern "C" JNIEXPORT jobjectArray JNICALL
Java_com_amatchstudio_code_core_NativeCore_nativeAllDirectories(
    JNIEnv* env, jobject, jstring root, jint mode, jint limit) {
    return makeStringArray(env, amatch::workspace::allDirectories(utf8(env, root), workspaceMode(mode),
        limit > 0 ? static_cast<std::size_t>(limit) : 0));
}
extern "C" JNIEXPORT jobjectArray JNICALL
Java_com_amatchstudio_code_core_NativeCore_nativeAllTextFiles(
    JNIEnv* env, jobject, jstring root, jint limit) {
    return makeStringArray(env, amatch::workspace::allTextFiles(utf8(env, root),
        limit > 0 ? static_cast<std::size_t>(limit) : 0));
}
extern "C" JNIEXPORT jobjectArray JNICALL
Java_com_amatchstudio_code_core_NativeCore_nativeSearchText(
    JNIEnv* env, jobject, jstring root, jstring query, jboolean ignoreCase, jint maxHits) {
    const auto hits = amatch::workspace::searchText(utf8(env, root), utf8(env, query),
        ignoreCase == JNI_TRUE, maxHits > 0 ? static_cast<std::size_t>(maxHits) : 0);
    std::vector<std::string> values;
    values.reserve(hits.size() * 3);
    for (const auto& hit : hits) {
        values.push_back(hit.path);
        values.push_back(std::to_string(hit.line));
        values.push_back(hit.text);
    }
    return makeStringArray(env, values);
}
extern "C" JNIEXPORT jstring JNICALL
Java_com_amatchstudio_code_core_NativeCore_nativeRelativePath(
    JNIEnv* env, jobject, jstring root, jstring file) {
    const auto path = amatch::workspace::relativePath(utf8(env, root), utf8(env, file));
    return env->NewStringUTF(path.c_str());
}
