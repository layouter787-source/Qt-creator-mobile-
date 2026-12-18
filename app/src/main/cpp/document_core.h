#pragma once

#include <cstddef>
#include <cstdint>
#include <chrono>
#include <deque>
#include <memory>
#include <mutex>
#include <optional>
#include <string>
#include <string_view>
#include <utility>
#include <vector>

namespace amatch::document {

// Implicit-treap piece table. Indices are UTF-16 code units to match the Android IME/JNI API.
// Replacements split and merge O(log pieces) nodes; source text is never shifted in place.
class Document final {
public:
    static constexpr size_t kDefaultMaxHistoryUnits = 4U * 1024U * 1024U;
    static constexpr size_t kDefaultMaxHistoryTransactions = 10'000;

    struct Edit {
        size_t start;
        std::u16string removed;
        std::u16string inserted;
    };

    struct Transaction {
        std::vector<Edit> edits;
        size_t retainedUnits = 0;
        bool coalesceTyping = false;
        std::chrono::steady_clock::time_point committedAt{};
    };

    bool reset(std::u16string text);
    bool beginTransaction(bool coalesceTyping = false);
    bool replace(size_t start, size_t end, const std::u16string& inserted);
    bool endTransaction();
    bool cancelTransaction();

    bool undo();
    bool redo();
    bool canUndo() const;
    bool canRedo() const;
    uint64_t revision() const;
    size_t size() const;
    size_t lineCount() const;
    std::u16string snapshot() const;
    std::vector<size_t> findAll(const std::u16string& query, bool matchCase = true) const;

    // `0` means unlimited. The hard document safety ceiling remains 64 Mi UTF-16 units.
    // Limits apply independently to the undo and redo stacks.
    void setHistoryLimits(size_t maxUnits, size_t maxTransactions);

private:
    static constexpr size_t kHardMaxDocumentUnits = 64U * 1024U * 1024U;
    // Each undo/redo stack uses the public defaults above. The explicit setter can tune them;
    // zero means unlimited.
    static constexpr size_t kCompactAddBufferUnits = 16U * 1024U * 1024U;

    struct Piece {
        bool inAddBuffer;
        size_t start;
        size_t length;
    };
    struct Node;
    using NodePtr = std::shared_ptr<const Node>;
    struct Node {
        Piece piece;
        uint32_t priority;
        size_t units;
        NodePtr left;
        NodePtr right;
    };

    static size_t units(const NodePtr& node);
    static NodePtr makeNode(Piece piece, uint32_t priority, NodePtr left = {}, NodePtr right = {});
    static NodePtr merge(NodePtr left, NodePtr right);
    static std::pair<NodePtr, NodePtr> split(const NodePtr& root, size_t offset, uint32_t& randomState);
    static size_t cost(const Transaction& transaction);
    static uint32_t nextPriority(uint32_t& state);

    uint32_t nextPriority();
    char16_t charAt(const NodePtr& root, size_t offset) const;
    std::u16string snapshot(const NodePtr& root) const;
    std::u16string substring(const NodePtr& root, size_t start, size_t length) const;
    void appendRange(const NodePtr& root, size_t nodeStart, size_t rangeStart, size_t rangeEnd,
                     std::u16string& output) const;
    void appendPiece(const Piece& piece, std::u16string& output) const;
    NodePtr replaceInTree(const NodePtr& root, size_t start, size_t end, std::u16string_view inserted);
    NodePtr applyTransaction(const NodePtr& initial, const Transaction& transaction, bool forward);
    size_t requiredCapacity(const Transaction& transaction, bool forward) const;
    void trimHistory(std::deque<Transaction>& history, size_t& retainedUnits);
    void maybeCompact();

    mutable std::mutex mutex_;
    std::u16string originalBuffer_;
    std::u16string addBuffer_;
    NodePtr root_;
    uint32_t randomState_ = 0x6d2b79f5U;
    uint64_t revision_ = 0;
    std::deque<Transaction> undo_;
    std::deque<Transaction> redo_;
    size_t undoUnits_ = 0;
    size_t redoUnits_ = 0;
    size_t maxHistoryUnits_ = kDefaultMaxHistoryUnits;
    size_t maxHistoryTransactions_ = kDefaultMaxHistoryTransactions;
    std::optional<Transaction> active_;
};

}  // namespace amatch::document
