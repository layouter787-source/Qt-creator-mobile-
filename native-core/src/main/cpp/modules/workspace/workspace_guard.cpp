#include "workspace_guard.h"

#include <cctype>
#include <system_error>

namespace amatch::workspace {
namespace {

ResolvedPath fail(PathError error, std::string message) {
    ResolvedPath result;
    result.error = error;
    result.message = std::move(message);
    return result;
}

bool isWithin(const std::filesystem::path& root, const std::filesystem::path& candidate) {
    auto parent = root.begin();
    auto child = candidate.begin();
    for (; parent != root.end(); ++parent, ++child) {
        if (child == candidate.end() || *parent != *child) return false;
    }
    return true;
}

}  // namespace

ResolvedPath resolve(const std::filesystem::path& rootInput, const std::string& relativeInput) {
    if (rootInput.empty() || relativeInput.find('\0') != std::string::npos) {
        return fail(PathError::InvalidRoot, "Raiz ou caminho relativo inválido.");
    }

    std::error_code error;
    const auto root = std::filesystem::canonical(rootInput, error);
    if (error || !std::filesystem::is_directory(root, error) || error) {
        return fail(PathError::InvalidRoot, "A raiz do projeto não existe ou não é acessível.");
    }

    if (relativeInput.empty() || relativeInput == ".") {
        ResolvedPath result;
        result.path = root;
        return result;
    }

    const std::filesystem::path relative(relativeInput);
    if (relative.is_absolute() || relative.has_root_name() || relative.has_root_directory() ||
        relativeInput.front() == '/' || relativeInput.front() == '\\') {
        return fail(PathError::InvalidRelativePath, "O caminho deve ser relativo ao projeto.");
    }
    if (relativeInput.size() >= 2 &&
        std::isalpha(static_cast<unsigned char>(relativeInput[0])) != 0 &&
        relativeInput[1] == ':') {
        return fail(PathError::InvalidRelativePath, "Caminho absoluto de outra plataforma não permitido.");
    }

    auto current = root;
    for (const auto& segment : relative) {
        if (segment.empty() || segment == "." || segment == "..") {
            return fail(PathError::Traversal, "O caminho contém uma tentativa de sair do projeto.");
        }

        current /= segment;
        std::error_code statusError;
        const auto status = std::filesystem::symlink_status(current, statusError);
        if (!statusError && std::filesystem::is_symlink(status)) {
            return fail(PathError::SymbolicLink, "Links simbólicos não são aceites no workspace.");
        }
        if (statusError && statusError != std::errc::no_such_file_or_directory &&
            statusError != std::errc::not_a_directory) {
            return fail(PathError::IoError, "Não foi possível inspecionar um segmento do caminho.");
        }
    }

    const auto candidate = std::filesystem::weakly_canonical(root / relative, error);
    if (error) return fail(PathError::IoError, "Não foi possível normalizar o caminho.");
    if (!isWithin(root, candidate)) {
        return fail(PathError::OutsideWorkspace, "O caminho fica fora da raiz do projeto.");
    }

    ResolvedPath result;
    result.path = candidate;
    return result;
}

}  // namespace amatch::workspace
