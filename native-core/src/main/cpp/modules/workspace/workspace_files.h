#pragma once
#include <cstddef>
#include <cstdint>
#include <filesystem>
#include <string>
#include <vector>
namespace amatch::workspace {
enum class TreeMode { Project = 0, AllFiles = 1 };
enum class TreeSort { Name = 0, Type = 1 };
struct FileEntry { std::string path; int depth = 0; bool directory = false; };
struct SearchHit { std::string path; int line = 0; std::string text; };
constexpr std::uintmax_t kMaxEditableFileBytes = 2u * 1024u * 1024u;
bool isValidEntryName(const std::string& name);
bool isEditableText(const std::filesystem::path& path);
std::vector<FileEntry> visibleTree(const std::filesystem::path& root,
    const std::vector<std::string>& expanded, TreeMode mode, TreeSort sort);
std::vector<std::string> allDirectories(const std::filesystem::path& root,
    TreeMode mode, std::size_t limit = 2000);
std::vector<std::string> allTextFiles(const std::filesystem::path& root,
    std::size_t limit = 5000);
std::vector<SearchHit> searchText(const std::filesystem::path& root,
    const std::string& query, bool ignoreCase = true, std::size_t maxHits = 300);
std::string relativePath(const std::filesystem::path& root, const std::filesystem::path& file);
}
