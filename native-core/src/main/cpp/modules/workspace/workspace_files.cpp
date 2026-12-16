#include "workspace_files.h"
#include <algorithm>
#include <cctype>
#include <fstream>
#include <functional>
#include <system_error>
#include <unordered_set>

namespace amatch::workspace {
namespace fs = std::filesystem;
namespace {
const std::unordered_set<std::string> kProjectHidden{".git", ".gradle", ".idea", ".DS_Store"};
const std::unordered_set<std::string> kAllHidden{".git", ".DS_Store"};
std::string lower(std::string value) {
    std::transform(value.begin(), value.end(), value.begin(),
        [](unsigned char c) { return static_cast<char>(std::tolower(c)); });
    return value;
}
bool within(const fs::path& root, const fs::path& candidate) {
    auto r = root.begin(), c = candidate.begin();
    for (; r != root.end(); ++r, ++c) if (c == candidate.end() || *r != *c) return false;
    return true;
}
std::string absoluteString(const fs::path& path) {
    std::error_code ec;
    const auto result = fs::absoluteString(path, ec);
    return ec ? path.string() : result.lexically_normal().string();
}
bool hidden(const fs::directory_entry& entry, TreeMode mode, bool isDirectory) {
    const auto name = entry.path().filename().string();
    return mode == TreeMode::Project
        ? kProjectHidden.count(name) != 0 || (isDirectory && name == "build")
        : kAllHidden.count(name) != 0;
}
std::vector<fs::directory_entry> visibleChildren(const fs::path& directory, TreeMode mode,
        TreeSort sort, const fs::path& canonicalRoot) {
    std::vector<fs::directory_entry> result;
    std::error_code ec;
    fs::directory_iterator it(directory, fs::directory_options::skip_permission_denied, ec), end;
    for (; !ec && it != end; it.increment(ec)) {
        const auto& entry = *it;
        std::error_code typeError;
        const bool isDirectory = entry.is_directory(typeError);
        if (typeError || hidden(entry, mode, isDirectory)) continue;
        std::error_code canonicalError;
        const auto canonical = fs::canonical(entry.path(), canonicalError);
        if (canonicalError || !within(canonicalRoot, canonical)) continue;
        result.push_back(entry);
    }
    std::sort(result.begin(), result.end(), [sort](const auto& a, const auto& b) {
        std::error_code ae, be;
        const bool ad = a.is_directory(ae) && !ae, bd = b.is_directory(be) && !be;
        if (ad != bd) return ad;
        if (sort == TreeSort::Type && !ad) {
            const auto ax = lower(a.path().extension().string());
            const auto bx = lower(b.path().extension().string());
            if (ax != bx) return ax < bx;
        }
        return lower(a.path().filename().string()) < lower(b.path().filename().string());
    });
    return result;
}
std::size_t utf8Limit(const std::string& text, std::size_t maxCharacters) {
    std::size_t bytes = 0, characters = 0;
    while (bytes < text.size() && characters < maxCharacters) {
        const auto ch = static_cast<unsigned char>(text[bytes]);
        std::size_t width = (ch & 0x80u) == 0 ? 1 : ((ch & 0xE0u) == 0xC0u ? 2 :
            ((ch & 0xF0u) == 0xE0u ? 3 : ((ch & 0xF8u) == 0xF0u ? 4 : 1)));
        if (bytes + width > text.size()) width = 1;
        bytes += width;
        ++characters;
    }
    return bytes;
}
}

bool isValidEntryName(const std::string& name) {
    if (name.empty() || name.size() > 100 || name == "." || name == "..") return false;
    for (const unsigned char ch : name) {
        if (ch == '/' || ch == '\\' || ch == 0 || ch == ':' || ch == '*' ||
            ch == '?' || ch == '"' || ch == '<' || ch == '>' || ch == '|') return false;
    }
    return std::any_of(name.begin(), name.end(),
        [](unsigned char ch) { return !std::isspace(ch); });
}

bool isEditableText(const fs::path& path) {
    std::error_code ec;
    if (!fs::is_regular_file(path, ec) || ec) return false;
    const auto size = fs::file_size(path, ec);
    if (ec || size > kMaxEditableFileBytes) return false;
    std::ifstream input(path, std::ios::binary);
    if (!input) return false;
    char buffer[8000];
    input.read(buffer, sizeof(buffer));
    for (std::streamsize i = 0; i < input.gcount(); ++i) if (buffer[i] == '\0') return false;
    return true;
}

std::vector<FileEntry> visibleTree(const fs::path& root, const std::vector<std::string>& expanded,
        TreeMode mode, TreeSort sort) {
    std::vector<FileEntry> rows;
    std::error_code ec;
    const auto canonicalRoot = fs::canonical(root, ec);
    if (ec || !fs::is_directory(canonicalRoot, ec) || ec) return rows;
    const std::unordered_set<std::string> expandedPaths(expanded.begin(), expanded.end());
    std::unordered_set<std::string> visited;
    std::function<void(const fs::path&, int)> walk = [&](const fs::path& directory, int depth) {
        std::error_code ce;
        const auto canonical = fs::canonical(directory, ce);
        if (ce || !within(canonicalRoot, canonical) || !visited.insert(canonical.string()).second) return;
        for (const auto& child : visibleChildren(canonical, mode, sort, canonicalRoot)) {
            std::error_code te;
            const bool isDirectory = child.is_directory(te) && !te;
            const auto path = absoluteString(child.path());
            rows.push_back({path, depth, isDirectory});
            if (isDirectory && expandedPaths.count(path)) walk(child.path(), depth + 1);
        }
    };
    walk(canonicalRoot, 0);
    return rows;
}

std::vector<std::string> allDirectories(const fs::path& root, TreeMode mode, std::size_t limit) {
    std::vector<std::string> result;
    if (!limit) return result;
    std::error_code ec;
    const auto canonicalRoot = fs::canonical(root, ec);
    if (ec || !fs::is_directory(canonicalRoot, ec) || ec) return result;
    std::unordered_set<std::string> visited;
    std::function<void(const fs::path&, std::size_t)> walk =
        [&](const fs::path& directory, std::size_t depth) {
            if (depth >= 64 || result.size() >= limit) return;
            std::error_code ce;
            const auto canonical = fs::canonical(directory, ce);
            if (ce || !within(canonicalRoot, canonical) || !visited.insert(canonical.string()).second) return;
            std::error_code ie;
            fs::directory_iterator it(canonical, fs::directory_options::skip_permission_denied, ie), end;
            for (; !ie && it != end; it.increment(ie)) {
                const auto& child = *it;
                std::error_code te;
                if (!child.is_directory(te) || te || hidden(child, mode, true)) continue;
                std::error_code childError;
                const auto childCanonical = fs::canonical(child.path(), childError);
                if (childError || !within(canonicalRoot, childCanonical)) continue;
                result.push_back(absoluteString(child.path()));
                if (result.size() >= limit) break;
                walk(child.path(), depth + 1);
            }
        };
    walk(canonicalRoot, 0);
    return result;
}

std::vector<std::string> allTextFiles(const fs::path& root, std::size_t limit) {
    std::vector<std::string> result;
    if (!limit) return result;
    std::error_code ec;
    const auto canonicalRoot = fs::canonical(root, ec);
    if (ec || !fs::is_directory(canonicalRoot, ec) || ec) return result;
    std::unordered_set<std::string> visited;
    std::function<void(const fs::path&)> walk = [&](const fs::path& directory) {
        if (result.size() >= limit) return;
        std::error_code ce;
        const auto canonical = fs::canonical(directory, ce);
        if (ce || !within(canonicalRoot, canonical) || !visited.insert(canonical.string()).second) return;
        std::error_code ie;
        fs::directory_iterator it(canonical, fs::directory_options::skip_permission_denied, ie), end;
        for (; !ie && it != end; it.increment(ie)) {
            const auto& child = *it;
            const auto name = child.path().filename().string();
            if (kProjectHidden.count(name) || name == "build") continue;
            std::error_code se;
            if (child.is_symlink(se) && !se) continue;
            std::error_code te;
            if (child.is_directory(te) && !te) walk(child.path());
            else if (!te && isEditableText(child.path())) result.push_back(absoluteString(child.path()));
            if (result.size() >= limit) break;
        }
    };
    walk(canonicalRoot);
    return result;
}

std::vector<SearchHit> searchText(const fs::path& root, const std::string& query,
        bool ignoreCase, std::size_t maxHits) {
    std::vector<SearchHit> hits;
    if (query.empty() || maxHits == 0) return hits;
    const auto needle = ignoreCase ? lower(query) : query;
    for (const auto& file : allTextFiles(root)) {
        std::ifstream input(file);
        if (!input) continue;
        std::string line;
        int lineNumber = 0;
        while (std::getline(input, line)) {
            ++lineNumber;
            const auto haystack = ignoreCase ? lower(line) : line;
            if (haystack.find(needle) == std::string::npos) continue;
            const auto first = line.find_first_not_of(" \t\r\n");
            if (first == std::string::npos) line.clear();
            else line.erase(0, first);
            if (line.size() > 200) line.resize(utf8Limit(line, 200));
            hits.push_back({file, lineNumber, line});
            if (hits.size() >= maxHits) return hits;
        }
    }
    return hits;
}

std::string relativePath(const fs::path& root, const fs::path& file) {
    return file.lexically_relative(root).generic_string();
}
}
