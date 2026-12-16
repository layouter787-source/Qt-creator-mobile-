#include "../modules/build/build_graph.h"
#include "../modules/project/project_model.h"
#include "../modules/workspace/workspace_guard.h"

#include <algorithm>
#include <chrono>
#include <cstdlib>
#include <filesystem>
#include <iostream>
#include <string>
#include <unistd.h>

namespace fs = std::filesystem;

namespace {

int failures = 0;

void expect(bool condition, const std::string& message) {
    if (condition) {
        std::cout << "PASS: " << message << '\n';
    } else {
        ++failures;
        std::cerr << "FAIL: " << message << '\n';
    }
}

struct TempDirectory {
    fs::path path;

    TempDirectory() {
        const auto stamp = std::chrono::steady_clock::now().time_since_epoch().count();
        path = fs::temp_directory_path() /
            ("amatch-native-core-" + std::to_string(getpid()) + "-" + std::to_string(stamp));
        fs::create_directories(path);
    }

    ~TempDirectory() {
        std::error_code ignored;
        fs::remove_all(path, ignored);
    }
};

void workspaceTests() {
    TempDirectory temporary;
    const auto root = temporary.path / "project";
    const auto outside = temporary.path / "outside";
    fs::create_directories(root / "src");
    fs::create_directories(outside);
    std::error_code linkError;
    fs::create_directory_symlink(outside, root / "linked", linkError);

    const auto valid = amatch::workspace::resolve(root, "src/Main.cpp");
    expect(valid.ok(), "allows a new project-relative file");
    expect(valid.path == fs::weakly_canonical(root / "src/Main.cpp"), "returns normalized project paths");
    expect(!amatch::workspace::resolve(root, "../outside/file").ok(), "rejects parent traversal");
    expect(!amatch::workspace::resolve(root, "/tmp/file").ok(), "rejects absolute paths");
    expect(!amatch::workspace::resolve(root, "src/../../outside").ok(), "rejects nested traversal");
    expect(!amatch::workspace::resolve(temporary.path / "missing", "file").ok(), "rejects missing project roots");
    if (!linkError) {
        expect(!amatch::workspace::resolve(root, "linked/secret.txt").ok(), "rejects symbolic-link traversal");
    } else {
        std::cout << "SKIP: symbolic-link test is unsupported by this filesystem\n";
    }
}

void projectTests() {
    using namespace amatch::project;
    Project valid{
        "Sample",
        "com.example.sample",
        {Target{"app", 26, 35, 36, EntryPoint::KotlinWrapper, {Language::Kotlin, Language::Java}}}
    };
    expect(validate(valid).ok(), "accepts a valid mixed Kotlin/Java project");

    auto invalid = valid;
    invalid.targets[0].entryPoint = EntryPoint::NativeActivity;
    expect(!validate(invalid).ok(), "rejects JVM sources in a NativeActivity target");

    invalid = valid;
    invalid.packageName = "com..broken";
    expect(!validate(invalid).ok(), "rejects malformed Android package names");
}

void buildTests() {
    using namespace amatch::build;
    const auto plan = createPlan({
        {"package", {"dex", "resources"}},
        {"dex", {"compile-java", "compile-kotlin"}},
        {"resources", {"manifest"}},
        {"manifest", {}},
        {"compile-java", {}},
        {"compile-kotlin", {"compile-java"}}
    });
    expect(plan.ok(), "plans a multi-stage Android build");
    auto position = [&](const std::string& id) {
        const auto found = std::find(plan.orderedTaskIds.begin(), plan.orderedTaskIds.end(), id);
        return static_cast<size_t>(std::distance(plan.orderedTaskIds.begin(), found));
    };
    expect(position("compile-java") < position("compile-kotlin"), "respects JVM prerequisite ordering");
    expect(position("compile-kotlin") < position("dex"), "runs DEX after language compilation");
    expect(position("resources") < position("package"), "runs packaging after resources");

    expect(!createPlan({{"a", {"b"}}, {"b", {"a"}}}).ok(), "rejects cyclic build graphs");
    expect(!createPlan({{"compile", {"missing"}}}).ok(), "rejects missing build dependencies");
    expect(!createPlan({{"compile", {}}, {"compile", {}}}).ok(), "rejects duplicate task IDs");
}

}  // namespace

int main() {
    workspaceTests();
    projectTests();
    buildTests();
    if (failures != 0) {
        std::cerr << failures << " native-core test(s) failed.\n";
        return EXIT_FAILURE;
    }
    std::cout << "All native-core tests passed.\n";
    return EXIT_SUCCESS;
}
