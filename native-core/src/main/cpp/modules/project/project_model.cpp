#include "project_model.h"

#include <algorithm>
#include <cctype>
#include <set>

namespace amatch::project {
namespace {

bool validPackageName(const std::string& packageName) {
    if (packageName.empty() || packageName.front() == '.' || packageName.back() == '.') return false;
    bool segmentStart = true;
    for (const unsigned char ch : packageName) {
        if (ch == '.') {
            if (segmentStart) return false;
            segmentStart = true;
            continue;
        }
        if (segmentStart) {
            if (std::isalpha(ch) == 0 && ch != '_') return false;
            segmentStart = false;
        } else if (std::isalnum(ch) == 0 && ch != '_') {
            return false;
        }
    }
    return !segmentStart && packageName.find('.') != std::string::npos;
}

bool contains(const std::vector<Language>& languages, Language language) {
    return std::find(languages.begin(), languages.end(), language) != languages.end();
}

}  // namespace

ValidationResult validate(const Project& project) {
    ValidationResult result;
    if (project.name.empty()) result.errors.emplace_back("O projeto precisa de um nome.");
    if (!validPackageName(project.packageName)) {
        result.errors.emplace_back("O nome do pacote Android é inválido.");
    }
    if (project.targets.empty()) result.errors.emplace_back("O projeto precisa de pelo menos um target.");

    std::set<std::string> targetIds;
    for (const auto& target : project.targets) {
        const bool validTargetId = !target.id.empty() &&
            std::all_of(target.id.begin(), target.id.end(), [](unsigned char ch) {
                return std::isalnum(ch) != 0 || ch == '_' || ch == '-';
            });
        if (!validTargetId || !targetIds.insert(target.id).second) {
            result.errors.emplace_back("Existe um target com identificador inválido, vazio ou duplicado.");
        }
        if (target.minSdk < 21 || target.minSdk > target.compileSdk) {
            result.errors.emplace_back("O minSdk do target '" + target.id + "' é inválido.");
        }
        if (target.compileSdk < 21 || target.targetSdk < target.minSdk ||
            target.targetSdk > target.compileSdk) {
            result.errors.emplace_back("Os níveis SDK do target '" + target.id + "' são inconsistentes.");
        }
        if (target.languages.empty()) {
            result.errors.emplace_back("O target '" + target.id + "' não declara linguagens.");
        }
        for (const auto language : target.languages) {
            if (language != Language::C && language != Language::Cpp &&
                language != Language::Java && language != Language::Kotlin) {
                result.errors.emplace_back("O target '" + target.id + "' declara uma linguagem desconhecida.");
                break;
            }
        }
        if (target.entryPoint == EntryPoint::NativeActivity &&
            (contains(target.languages, Language::Java) || contains(target.languages, Language::Kotlin))) {
            result.errors.emplace_back(
                "NativeActivity não pode declarar fontes Java/Kotlin; usa KotlinWrapper para projetos mistos."
            );
        }
    }
    return result;
}

}  // namespace amatch::project
