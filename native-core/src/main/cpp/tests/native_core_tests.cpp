#include "../modules/build/build_graph.h"
#include "../modules/project/project_model.h"
#include "../modules/workspace/workspace_guard.h"
#include "../modules/workspace/workspace_files.h"

#include <algorithm>
#include <chrono>
#include <cstdlib>
#include <filesystem>
#include <fstream>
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


void workspaceFileTests() {
    TempDirectory temporary;
    const auto root = temporary.path / "file-project";
    fs::create_directories(root / "src" / "main");
    fs::create_directories(root / "build" / "generated");
    fs::create_directories(root / ".git");
    {
        std::ofstream(root / "src" / "main" / "Main.kt") << "package demo\nfun Needle() = 42\n";
        std::ofstream(root / "README.md") << "  AMATCH workspace core\n";
        std::ofstream(root / "build" / "generated" / "Generated.kt") << "fun HiddenBuild() = 0\n";
        std::ofstream(root / ".git" / "config") << "[core]\n";
        const char binary[] = {'a', '\0', 'b'};
        std::ofstream out(root / "binary.dat", std::ios::binary);
        out.write(binary, sizeof(binary));
    }
    using namespace amatch::workspace;
    expect(isValidEntryName("MainActivity.kt"), "workspace accepts valid file names");
    expect(!isValidEntryName("../escape"), "workspace rejects traversal file names");
    expect(isEditableText(root / "README.md"), "workspace recognizes editable text files");
    expect(!isEditableText(root / "binary.dat"), "workspace rejects binary files");

    const auto collapsed = visibleTree(root, {}, TreeMode::Project, TreeSort::Name);
    bool sawSrc = false, sawBuild = false, sawGit = false;
    for (const auto& row : collapsed) {
        if (row.path == (root / "src").string()) sawSrc = row.directory && row.depth == 0;
        if (row.path.find("/build") != std::string::npos) sawBuild = true;
        if (row.path.find("/.git") != std::string::npos) sawGit = true;
    }
    expect(sawSrc && !sawBuild && !sawGit, "workspace tree filters build and Git internals");
    const auto expanded = visibleTree(root, {(root / "src").string()}, TreeMode::Project, TreeSort::Name);
    bool sawMain = false;
    for (const auto& row : expanded)
        if (row.path == (root / "src" / "main").string()) sawMain = row.directory && row.depth == 1;
    expect(sawMain, "workspace tree expands only selected folders");

    const auto hits = searchText(root, "needle");
    expect(hits.size() == 1 && hits[0].line == 2, "workspace search returns file and one-based line");
    expect(relativePath(root, root / "src" / "main" / "Main.kt") == "src/main/Main.kt",
        "workspace returns portable relative paths");
    const auto files = allTextFiles(root);
    expect(std::find(files.begin(), files.end(), (root / "build" / "generated" / "Generated.kt").string()) == files.end(),
        "workspace file index excludes generated build output");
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

    invalid = valid;
    invalid.targets[0].id = "bad target";
    expect(!validate(invalid).ok(), "rejects invalid target identifiers");

    invalid = valid;
    invalid.targets[0].targetSdk = 25;
    expect(!validate(invalid).ok(), "rejects targetSdk below minSdk");

    invalid = valid;
    invalid.name.clear();
    expect(!validate(invalid).ok(), "rejects projects without a name");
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

    const auto sourceBuild = createPlan({
        {"compile:app:src/main/kotlin/Main.kt", {}},
        {"compile:app:src/main/java/Main.java", {}},
        {"compile:app:src/main/kotlin/Olá Mundo.kt", {}},
        {"link:app", {"compile:app:src/main/kotlin/Main.kt", "compile:app:src/main/java/Main.java", "compile:app:src/main/kotlin/Olá Mundo.kt"}}
    });
    expect(sourceBuild.ok(), "accepts compiler task IDs containing language, spaces and UTF-8 source paths");
    if (sourceBuild.ok()) {
        const auto link = std::find(sourceBuild.orderedTaskIds.begin(), sourceBuild.orderedTaskIds.end(), "link:app");
        const auto kotlin = std::find(sourceBuild.orderedTaskIds.begin(), sourceBuild.orderedTaskIds.end(), "compile:app:src/main/kotlin/Main.kt");
        expect(kotlin < link, "native build planner places source compilation before linking");
    }
}

}  // namespace

int main() {
    workspaceTests();
    workspaceFileTests();
    projectTests();
    buildTests();
    if (failures != 0) {
        std::cerr << failures << " native-core test(s) failed.\n";
        return EXIT_FAILURE;
    }
    std::cout << "All native-core tests passed.\n";
    return EXIT_SUCCESS;
}
