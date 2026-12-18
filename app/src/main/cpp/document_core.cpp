#include "document_core.h"

#include <algorithm>
#include <limits>
#include <stdexcept>
#include <utility>

namespace amatch::document {
namespace {

enum class TypingClass { Word, Whitespace, Punctuation };

TypingClass typingClass(char16_t character) {
    if (character == u' ' || character == u'\t' || character == u'\r' || character == u'\n') {
        return TypingClass::Whitespace;
    }
    if (character == u'_' || character >= 0x80 ||
        (character >= u'a' && character <= u'z') || (character >= u'A' && character <= u'Z') ||
        (character >= u'0' && character <= u'9')) {
        return TypingClass::Word;
    }
    return TypingClass::Punctuation;
}

bool sameTypingClass(std::u16string_view left, std::u16string_view right) {
    return !left.empty() && !right.empty() && typingClass(left.back()) == typingClass(right.front()) &&
        left.find_first_of(u"\r\n") == std::u16string_view::npos &&
        right.find_first_of(u"\r\n") == std::u16string_view::npos;
}

}  // namespace

size_t Document::units(const NodePtr& node) { return node ? node->units : 0; }

Document::NodePtr Document::makeNode(Piece piece, uint32_t priority, NodePtr left, NodePtr right) {
    auto node = std::make_shared<Node>();
    node->piece = piece;
    node->priority = priority;
    node->left = std::move(left);
    node->right = std::move(right);
    node->units = units(node->left) + piece.length + units(node->right);
    return node;
}

Document::NodePtr Document::merge(NodePtr left, NodePtr right) {
    if (!left) return right;
    if (!right) return left;
    if (left->priority >= right->priority) {
        return makeNode(left->piece, left->priority, left->left, merge(left->right, std::move(right)));
    }
    return makeNode(right->piece, right->priority, merge(std::move(left), right->left), right->right);
}

std::pair<Document::NodePtr, Document::NodePtr> Document::split(
        const NodePtr& root, size_t offset, uint32_t& randomState) {
    if (!root) return {};
    const size_t leftUnits = units(root->left);
    const size_t pieceEnd = leftUnits + root->piece.length;
    if (offset < leftUnits) {
        auto parts = split(root->left, offset, randomState);
        return {std::move(parts.first), makeNode(root->piece, root->priority, std::move(parts.second), root->right)};
    }
    if (offset > pieceEnd) {
        auto parts = split(root->right, offset - pieceEnd, randomState);
        return {makeNode(root->piece, root->priority, root->left, std::move(parts.first)), std::move(parts.second)};
    }
    if (offset == leftUnits) {
        return {root->left, makeNode(root->piece, root->priority, {}, root->right)};
    }
    if (offset == pieceEnd) {
        return {makeNode(root->piece, root->priority, root->left, {}), root->right};
    }

    const size_t prefixLength = offset - leftUnits;
    Piece prefix = root->piece;
    prefix.length = prefixLength;
    Piece suffix = root->piece;
    suffix.start += prefixLength;
    suffix.length -= prefixLength;
    NodePtr leftPiece = makeNode(prefix, nextPriority(randomState));
    NodePtr rightPiece = makeNode(suffix, nextPriority(randomState));
    return {merge(root->left, std::move(leftPiece)), merge(std::move(rightPiece), root->right)};
}

uint32_t Document::nextPriority() {
    return nextPriority(randomState_);
}

uint32_t Document::nextPriority(uint32_t& state) {
    state ^= state << 13U;
    state ^= state >> 17U;
    state ^= state << 5U;
    return state;
}

bool Document::reset(std::u16string text) {
    if (text.size() > kHardMaxDocumentUnits) return false;
    std::lock_guard<std::mutex> lock(mutex_);
    std::u16string nextOriginal = std::move(text);
    NodePtr nextRoot;
    if (!nextOriginal.empty()) {
        nextRoot = makeNode(Piece{false, 0, nextOriginal.size()}, nextPriority());
    }
    originalBuffer_ = std::move(nextOriginal);
    addBuffer_.clear();
    root_ = std::move(nextRoot);
    undo_.clear();
    redo_.clear();
    undoUnits_ = 0;
    redoUnits_ = 0;
    active_.reset();
    ++revision_;
    return true;
}

bool Document::beginTransaction(bool coalesceTyping) {
    std::lock_guard<std::mutex> lock(mutex_);
    if (active_.has_value()) return false;
    active_.emplace();
    active_->coalesceTyping = coalesceTyping;
    active_->committedAt = std::chrono::steady_clock::now();
    return true;
}

Document::NodePtr Document::replaceInTree(
        const NodePtr& root, size_t start, size_t end, std::u16string_view inserted) {
    const size_t oldAddSize = addBuffer_.size();
    try {
        Piece insertedPiece{true, oldAddSize, inserted.size()};
        addBuffer_.append(inserted);
        uint32_t localRandomState = randomState_;
        auto [prefixAndRemoved, suffix] = split(root, end, localRandomState);
        auto [prefix, removed] = split(prefixAndRemoved, start, localRandomState);
        (void)removed;
        NodePtr middle;
        if (insertedPiece.length > 0) {
            middle = makeNode(insertedPiece, nextPriority(localRandomState));
        }
        NodePtr nextRoot = merge(merge(std::move(prefix), std::move(middle)), std::move(suffix));
        randomState_ = localRandomState;
        return nextRoot;
    } catch (...) {
        addBuffer_.resize(oldAddSize);
        throw;
    }
}

bool Document::replace(size_t start, size_t end, const std::u16string& inserted) {
    std::lock_guard<std::mutex> lock(mutex_);
    const size_t currentSize = units(root_);
    if (!active_.has_value() || start > end || end > currentSize) return false;
    const size_t retainedSize = currentSize - (end - start);
    if (inserted.size() > kHardMaxDocumentUnits - retainedSize) return false;

    Edit edit{start, substring(root_, start, end - start), inserted};
    const size_t oldAddSize = addBuffer_.size();
    try {
        NodePtr nextRoot = replaceInTree(root_, start, end, inserted);
        active_->edits.push_back(edit);
        active_->retainedUnits += edit.removed.size() + edit.inserted.size();
        root_ = std::move(nextRoot);
    } catch (...) {
        addBuffer_.resize(oldAddSize);
        throw;
    }
    ++revision_;
    return true;
}

bool Document::endTransaction() {
    std::lock_guard<std::mutex> lock(mutex_);
    if (!active_.has_value()) return false;
    if (active_->edits.empty()) {
        active_.reset();
        return true;
    }

    const size_t retained = cost(*active_);
    const bool withinLimit = maxHistoryUnits_ == 0 || retained <= maxHistoryUnits_;
    Transaction completed = std::move(*active_);
    active_.reset();
    redo_.clear();
    redoUnits_ = 0;
    completed.retainedUnits = retained;
    completed.committedAt = std::chrono::steady_clock::now();
    if (!withinLimit) {
        undo_.clear();
        undoUnits_ = 0;
        maybeCompact();
        return true;
    }

    if (completed.coalesceTyping && completed.edits.size() == 1 && !undo_.empty()) {
        Transaction& previous = undo_.back();
        if (previous.coalesceTyping && previous.edits.size() == 1 &&
            completed.committedAt - previous.committedAt <= std::chrono::milliseconds(750)) {
            Edit& priorEdit = previous.edits.front();
            const Edit& nextEdit = completed.edits.front();
            const size_t oldCost = previous.retainedUnits;
            bool merged = false;
            if (priorEdit.removed.empty() && nextEdit.removed.empty() &&
                priorEdit.inserted.size() <= 256 && nextEdit.inserted.size() <= 2 &&
                sameTypingClass(priorEdit.inserted, nextEdit.inserted) &&
                nextEdit.start == priorEdit.start + priorEdit.inserted.size()) {
                priorEdit.inserted.append(nextEdit.inserted);
                merged = true;
            } else if (priorEdit.inserted.empty() && nextEdit.inserted.empty() &&
                       priorEdit.removed.size() <= 256 && nextEdit.removed.size() <= 2 &&
                       sameTypingClass(priorEdit.removed, nextEdit.removed)) {
                if (nextEdit.start == priorEdit.start) {
                    priorEdit.removed.append(nextEdit.removed);
                    merged = true;
                } else if (nextEdit.start + nextEdit.removed.size() == priorEdit.start) {
                    priorEdit.removed.insert(0, nextEdit.removed);
                    priorEdit.start = nextEdit.start;
                    merged = true;
                }
            }
            if (merged) {
                previous.retainedUnits = cost(previous);
                previous.committedAt = completed.committedAt;
                undoUnits_ = undoUnits_ - oldCost + previous.retainedUnits;
                trimHistory(undo_, undoUnits_);
                maybeCompact();
                return true;
            }
        }
    }

    undoUnits_ += completed.retainedUnits;
    undo_.push_back(std::move(completed));
    trimHistory(undo_, undoUnits_);
    maybeCompact();
    return true;
}

Document::NodePtr Document::applyTransaction(const NodePtr& initial, const Transaction& transaction, bool forward) {
    const size_t oldAddSize = addBuffer_.size();
    NodePtr staged = initial;
    try {
        if (forward) {
            for (const auto& edit : transaction.edits) staged = replaceInTree(staged, edit.start, edit.start + edit.removed.size(), edit.inserted);
        } else {
            for (auto edit = transaction.edits.rbegin(); edit != transaction.edits.rend(); ++edit) {
                staged = replaceInTree(staged, edit->start, edit->start + edit->inserted.size(), edit->removed);
            }
        }
    } catch (...) {
        addBuffer_.resize(oldAddSize);
        throw;
    }
    return staged;
}

bool Document::cancelTransaction() {
    std::lock_guard<std::mutex> lock(mutex_);
    if (!active_.has_value()) return false;
    requiredCapacity(*active_, false);
    const size_t editCount = active_->edits.size();
    NodePtr restored = applyTransaction(root_, *active_, false);
    root_ = std::move(restored);
    active_.reset();
    revision_ += editCount;
    maybeCompact();
    return true;
}

bool Document::undo() {
    std::lock_guard<std::mutex> lock(mutex_);
    if (active_.has_value() || undo_.empty()) return false;
    requiredCapacity(undo_.back(), false);
    const Transaction& transaction = undo_.back();
    NodePtr restored = applyTransaction(root_, transaction, false);
    Transaction completed = std::move(undo_.back());
    undo_.pop_back();
    undoUnits_ -= completed.retainedUnits;
    root_ = std::move(restored);
    revision_ += completed.edits.size();
    redoUnits_ += completed.retainedUnits;
    redo_.push_back(std::move(completed));
    trimHistory(redo_, redoUnits_);
    maybeCompact();
    return true;
}

bool Document::redo() {
    std::lock_guard<std::mutex> lock(mutex_);
    if (active_.has_value() || redo_.empty()) return false;
    requiredCapacity(redo_.back(), true);
    const Transaction& transaction = redo_.back();
    NodePtr applied = applyTransaction(root_, transaction, true);
    Transaction completed = std::move(redo_.back());
    redo_.pop_back();
    redoUnits_ -= completed.retainedUnits;
    root_ = std::move(applied);
    revision_ += completed.edits.size();
    undoUnits_ += completed.retainedUnits;
    undo_.push_back(std::move(completed));
    trimHistory(undo_, undoUnits_);
    maybeCompact();
    return true;
}

bool Document::canUndo() const {
    std::lock_guard<std::mutex> lock(mutex_);
    return !active_.has_value() && !undo_.empty();
}

bool Document::canRedo() const {
    std::lock_guard<std::mutex> lock(mutex_);
    return !active_.has_value() && !redo_.empty();
}

uint64_t Document::revision() const {
    std::lock_guard<std::mutex> lock(mutex_);
    return revision_;
}

size_t Document::size() const {
    std::lock_guard<std::mutex> lock(mutex_);
    return units(root_);
}

size_t Document::lineCount() const {
    std::lock_guard<std::mutex> lock(mutex_);
    size_t lines = 1;
    std::vector<NodePtr> stack;
    NodePtr current = root_;
    bool previousWasCarriageReturn = false;
    while (current || !stack.empty()) {
        while (current) {
            stack.push_back(current);
            current = current->left;
        }
        current = std::move(stack.back());
        stack.pop_back();
        const auto& source = current->piece.inAddBuffer ? addBuffer_ : originalBuffer_;
        const size_t end = current->piece.start + current->piece.length;
        for (size_t index = current->piece.start; index < end; ++index) {
            const char16_t character = source[index];
            if (character == u'\r') {
                ++lines;
                previousWasCarriageReturn = true;
            } else if (character == u'\n') {
                if (!previousWasCarriageReturn) ++lines;
                previousWasCarriageReturn = false;
            } else {
                previousWasCarriageReturn = false;
            }
        }
        current = current->right;
    }
    return lines;
}

void Document::appendPiece(const Piece& piece, std::u16string& output) const {
    const auto& source = piece.inAddBuffer ? addBuffer_ : originalBuffer_;
    output.append(source, piece.start, piece.length);
}

std::u16string Document::snapshot(const NodePtr& root) const {
    std::u16string result;
    result.reserve(units(root));
    std::vector<NodePtr> stack;
    NodePtr current = root;
    while (current || !stack.empty()) {
        while (current) {
            stack.push_back(current);
            current = current->left;
        }
        current = std::move(stack.back());
        stack.pop_back();
        appendPiece(current->piece, result);
        current = current->right;
    }
    return result;
}

std::u16string Document::substring(const NodePtr& root, size_t start, size_t length) const {
    if (start > units(root) || length > units(root) - start) {
        throw std::out_of_range("Document range is outside the piece table.");
    }
    std::u16string result;
    result.reserve(length);
    appendRange(root, 0, start, start + length, result);
    return result;
}

void Document::appendRange(const NodePtr& root, size_t nodeStart, size_t rangeStart, size_t rangeEnd,
                           std::u16string& output) const {
    if (!root || rangeStart >= rangeEnd) return;
    const size_t leftEnd = nodeStart + units(root->left);
    const size_t pieceEnd = leftEnd + root->piece.length;
    if (rangeStart < leftEnd) appendRange(root->left, nodeStart, rangeStart, rangeEnd, output);
    const size_t overlapStart = std::max(rangeStart, leftEnd);
    const size_t overlapEnd = std::min(rangeEnd, pieceEnd);
    if (overlapStart < overlapEnd) {
        const auto& source = root->piece.inAddBuffer ? addBuffer_ : originalBuffer_;
        const size_t sourceStart = root->piece.start + overlapStart - leftEnd;
        output.append(source, sourceStart, overlapEnd - overlapStart);
    }
    if (rangeEnd > pieceEnd) appendRange(root->right, pieceEnd, rangeStart, rangeEnd, output);
}

std::u16string Document::snapshot() const {
    std::lock_guard<std::mutex> lock(mutex_);
    return snapshot(root_);
}

char16_t Document::charAt(const NodePtr& root, size_t offset) const {
    NodePtr node = root;
    while (node) {
        const size_t leftUnits = units(node->left);
        if (offset < leftUnits) {
            node = node->left;
        } else if (offset < leftUnits + node->piece.length) {
            const auto& source = node->piece.inAddBuffer ? addBuffer_ : originalBuffer_;
            return source[node->piece.start + offset - leftUnits];
        } else {
            offset -= leftUnits + node->piece.length;
            node = node->right;
        }
    }
    throw std::out_of_range("Document offset is outside the piece table.");
}

std::vector<size_t> Document::findAll(const std::u16string& query, bool matchCase) const {
    std::vector<size_t> matches;
    if (query.empty()) return matches;
    std::lock_guard<std::mutex> lock(mutex_);
    const size_t documentUnits = units(root_);
    if (query.size() > documentUnits) return matches;
    const auto fold = [matchCase](char16_t value) {
        return !matchCase && value >= u'A' && value <= u'Z'
            ? static_cast<char16_t>(value + (u'a' - u'A')) : value;
    };
    std::vector<size_t> prefix(query.size(), 0);
    for (size_t index = 1, matched = 0; index < query.size(); ++index) {
        while (matched > 0 && fold(query[index]) != fold(query[matched])) matched = prefix[matched - 1];
        if (fold(query[index]) == fold(query[matched])) ++matched;
        prefix[index] = matched;
    }

    size_t documentOffset = 0;
    size_t matched = 0;
    std::vector<NodePtr> stack;
    NodePtr current = root_;
    while (current || !stack.empty()) {
        while (current) {
            stack.push_back(current);
            current = current->left;
        }
        current = std::move(stack.back());
        stack.pop_back();
        const auto& source = current->piece.inAddBuffer ? addBuffer_ : originalBuffer_;
        const size_t pieceEnd = current->piece.start + current->piece.length;
        for (size_t index = current->piece.start; index < pieceEnd; ++index, ++documentOffset) {
            const char16_t value = fold(source[index]);
            while (matched > 0 && value != fold(query[matched])) matched = prefix[matched - 1];
            if (value == fold(query[matched])) ++matched;
            if (matched == query.size()) {
                matches.push_back(documentOffset + 1 - query.size());
                matched = 0;  // Preserve the established non-overlapping search behavior.
            }
        }
        current = current->right;
    }
    return matches;
}

size_t Document::cost(const Transaction& transaction) {
    size_t total = 0;
    for (const auto& edit : transaction.edits) {
        const size_t part = edit.removed.size() + edit.inserted.size();
        if (part > std::numeric_limits<size_t>::max() - total) return std::numeric_limits<size_t>::max();
        total += part;
    }
    return total;
}

size_t Document::requiredCapacity(const Transaction& transaction, bool forward) const {
    size_t currentSize = units(root_);
    size_t maximum = currentSize;
    const auto account = [&](const Edit& edit, size_t& size, size_t& maxSize, bool direction) {
        const std::u16string& removed = direction ? edit.removed : edit.inserted;
        const std::u16string& inserted = direction ? edit.inserted : edit.removed;
        if (edit.start > size || removed.size() > size - edit.start) {
            throw std::logic_error("Invalid piece-table history transaction.");
        }
        size = size - removed.size() + inserted.size();
        if (size > kHardMaxDocumentUnits) throw std::logic_error("History exceeds the document safety limit.");
        maxSize = std::max(maxSize, size);
    };
    if (forward) {
        for (const auto& edit : transaction.edits) account(edit, currentSize, maximum, true);
    } else {
        for (auto edit = transaction.edits.rbegin(); edit != transaction.edits.rend(); ++edit) {
            account(*edit, currentSize, maximum, false);
        }
    }
    return maximum;
}

void Document::trimHistory(std::deque<Transaction>& history, size_t& retainedUnits) {
    while (!history.empty() &&
            ((maxHistoryTransactions_ != 0 && history.size() > maxHistoryTransactions_) ||
             (maxHistoryUnits_ != 0 && retainedUnits > maxHistoryUnits_))) {
        retainedUnits -= history.front().retainedUnits;
        history.pop_front();
    }
}

void Document::setHistoryLimits(size_t maxUnits, size_t maxTransactions) {
    std::lock_guard<std::mutex> lock(mutex_);
    maxHistoryUnits_ = maxUnits;
    maxHistoryTransactions_ = maxTransactions;
    trimHistory(undo_, undoUnits_);
    trimHistory(redo_, redoUnits_);
}

void Document::maybeCompact() {
    if (addBuffer_.size() < kCompactAddBufferUnits) return;
    try {
        std::u16string compacted = snapshot(root_);
        NodePtr compactedRoot;
        if (!compacted.empty()) compactedRoot = makeNode(Piece{false, 0, compacted.size()}, nextPriority());
        originalBuffer_ = std::move(compacted);
        addBuffer_.clear();
        root_ = std::move(compactedRoot);
    } catch (...) {
        // Compaction is opportunistic; the persistent piece table remains valid if allocation fails.
    }
}

}  // namespace amatch::document
