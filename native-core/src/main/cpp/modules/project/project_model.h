#pragma once

#include <string>
#include <vector>

namespace amatch::project {

enum class Language { C, Cpp, Java, Kotlin };

enum class EntryPoint { NativeActivity, KotlinWrapper };

struct Target {
    std::string id;
    int minSdk = 26;
    int targetSdk = 26;
    int compileSdk = 36;
    EntryPoint entryPoint = EntryPoint::KotlinWrapper;
    std::vector<Language> languages;
};

struct Project {
    std::string name;
    std::string packageName;
    std::vector<Target> targets;
};

struct ValidationResult {
    std::vector<std::string> errors;
    bool ok() const { return errors.empty(); }
};

/** Validates project invariants; parsing and Android storage remain separate adapters. */
ValidationResult validate(const Project& project);

}  // namespace amatch::project
