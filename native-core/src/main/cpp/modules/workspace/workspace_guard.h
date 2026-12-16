#pragma once

#include <filesystem>
#include <string>

namespace amatch::workspace {

enum class PathError {
    None,
    InvalidRoot,
    InvalidRelativePath,
    Traversal,
    SymbolicLink,
    OutsideWorkspace,
    IoError,
};

struct ResolvedPath {
    std::filesystem::path path;
    PathError error = PathError::None;
    std::string message;

    bool ok() const { return error == PathError::None; }
};

/**
 * Validates a relative path against an existing project root.
 * The final path may not exist yet; existing symlinks in any segment are rejected.
 */
ResolvedPath resolve(const std::filesystem::path& root, const std::string& relativePath);

}  // namespace amatch::workspace
