#include "../modules/build/build_graph.h"
#include "../modules/workspace/workspace_guard.h"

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
