#include "completion_core.h"

#include "syntax_core.h"

#include <algorithm>
#include <cctype>
#include <iterator>
#include <mutex>
#include <string>
#include <unordered_map>
#include <unordered_set>
#include <utility>

namespace amatch::completion {
namespace {

std::mutex stateMutex;
std::unordered_map<std::string, size_t> acceptedCounts;
std::unordered_map<std::string, std::shared_ptr<const Provider>> providers;

char lowerAscii(char value) {
    return static_cast<char>(std::tolower(static_cast<unsigned char>(value)));
}

bool isIdentifierStart(char16_t ch) {
    return ch == u'_' || ch == u'$' || ch >= 0x80 || (ch >= u'a' && ch <= u'z') || (ch >= u'A' && ch <= u'Z');
}

bool isIdentifier(char16_t ch) { return isIdentifierStart(ch) || (ch >= u'0' && ch <= u'9'); }

std::string toAscii(std::u16string_view value) {
    std::string result;
    result.reserve(value.size());
    for (char16_t ch : value) result.push_back(ch <= 0x7f ? static_cast<char>(ch) : '?');
    return result;
}

bool isTypeName(std::string_view candidate) {
    return !candidate.empty() && std::isupper(static_cast<unsigned char>(candidate.front()));
}

int fuzzyScore(std::string_view candidate, std::string_view query, std::vector<size_t>& matches) {
    if (query.empty() || candidate.empty() || query.size() > candidate.size()) return -1;
    size_t queryIndex = 0;
    int score = 0;
    size_t previous = std::string_view::npos;
    for (size_t index = 0; index < candidate.size() && queryIndex < query.size(); ++index) {
        if (lowerAscii(candidate[index]) != lowerAscii(query[queryIndex])) continue;
        matches.push_back(index);
        score += 20;
        if (index == queryIndex) score += 35;
        if (previous != std::string_view::npos) {
            const size_t gap = index - previous - 1;
            score += gap == 0 ? 18 : -static_cast<int>(std::min<size_t>(gap * 3, 30));
        }
        const bool boundary = index == 0 || candidate[index - 1] == '_' || candidate[index - 1] == '-' ||
            (std::islower(static_cast<unsigned char>(candidate[index - 1])) &&
             std::isupper(static_cast<unsigned char>(candidate[index])));
        if (boundary) score += 22;
        if (candidate[index] == query[queryIndex]) score += 3;
        previous = index;
        ++queryIndex;
    }
    if (queryIndex != query.size()) return -1;
    score -= static_cast<int>(candidate.size() - query.size());
    if (candidate.size() >= query.size() &&
        std::equal(query.begin(), query.end(), candidate.begin(), [](char left, char right) {
            return lowerAscii(left) == lowerAscii(right);
        })) score += 100;
    return score;
}

}  // namespace

std::vector<Item> CompletionEngine::complete(std::u16string_view source, size_t cursor,
                                             std::string_view prefix, std::string_view fileName,
                                             size_t limit) {
    if (prefix.empty() || limit == 0) return {};
    cursor = std::min(cursor, source.size());

    std::unordered_map<std::string, Kind> candidates;
    std::unordered_map<std::string, size_t> nearestUse;
    candidates.reserve(256);
    nearestUse.reserve(1024);

    for (std::string& keyword : syntax::SyntaxEngine::keywordCompletions(fileName)) {
        candidates.emplace(std::move(keyword), Kind::Keyword);
    }
    const std::vector<std::pair<std::string_view, Kind>> snippets = {
        {"for", Kind::Snippet}, {"while", Kind::Snippet}, {"if", Kind::Snippet},
        {"switch", Kind::Snippet}, {"main", Kind::Snippet}, {"class", Kind::Snippet},
        {"struct", Kind::Snippet}, {"fun", Kind::Snippet}, {"try", Kind::Snippet},
        {"override", Kind::Snippet}, {"when", Kind::Snippet}, {"foreach", Kind::Snippet},
    };
    for (const auto& [snippet, kind] : snippets) candidates.emplace(std::string(snippet), kind);

    for (size_t index = 0; index < source.size();) {
        if (!isIdentifierStart(source[index])) { ++index; continue; }
        const size_t start = index++;
        while (index < source.size() && isIdentifier(source[index])) ++index;
        if (index - start < 2) continue;
        std::string label = toAscii(source.substr(start, index - start));
        if (label == prefix) continue;
        size_t next = index;
        while (next < source.size() && (source[next] == u' ' || source[next] == u'\t' || source[next] == u'\r' || source[next] == u'\n')) ++next;
        Kind kind = isTypeName(label) ? Kind::Type :
            (next < source.size() && source[next] == u'(' ? Kind::Function : Kind::Variable);
        candidates.try_emplace(label, kind);
        if (start < cursor) nearestUse[label] = start;
    }

    std::unordered_map<std::string, size_t> usage;
    std::vector<std::shared_ptr<const Provider>> providerSnapshot;
    {
        std::lock_guard<std::mutex> lock(stateMutex);
        usage = acceptedCounts;
        providerSnapshot.reserve(providers.size());
        for (const auto& [id, provider] : providers) {
            (void)id;
            providerSnapshot.push_back(provider);
        }
    }
    std::vector<Item> providedItems;
    for (const auto& provider : providerSnapshot) {
        auto items = provider->complete(source, cursor, prefix, fileName);
        providedItems.insert(providedItems.end(),
                             std::make_move_iterator(items.begin()),
                             std::make_move_iterator(items.end()));
    }
    std::vector<Item> result;
    result.reserve(candidates.size() + providedItems.size());
    for (const auto& [label, kind] : candidates) {
        std::vector<size_t> matches;
        int score = fuzzyScore(label, prefix, matches);
        if (score < 0) continue;
        const auto used = usage.find(label);
        if (used != usage.end()) score += static_cast<int>(std::min<size_t>(used->second * 7, 70));
        const auto nearest = nearestUse.find(label);
        if (nearest != nearestUse.end()) {
            const size_t distance = cursor > nearest->second ? cursor - nearest->second : nearest->second - cursor;
            score += static_cast<int>(std::max<size_t>(0, 45 - std::min<size_t>(45, distance / 128)));
        }
        result.push_back(Item{label, kind, score, std::move(matches)});
    }
    for (auto& item : providedItems) {
        std::vector<size_t> matches;
        const int fuzzy = fuzzyScore(item.label, prefix, matches);
        if (fuzzy < 0) continue;
        item.score += fuzzy;
        item.matchedCharacters = std::move(matches);
        result.push_back(std::move(item));
    }
    std::sort(result.begin(), result.end(), [](const Item& left, const Item& right) {
        if (left.score != right.score) return left.score > right.score;
        if (left.label.size() != right.label.size()) return left.label.size() < right.label.size();
        return left.label < right.label;
    });
    std::unordered_set<std::string> seen;
    result.erase(std::remove_if(result.begin(), result.end(), [&](const Item& item) {
        return !seen.insert(item.label).second;
    }), result.end());
    if (result.size() > limit) result.resize(limit);
    return result;
}

void CompletionEngine::registerProvider(std::string id, std::shared_ptr<const Provider> provider) {
    if (id.empty() || !provider) return;
    std::lock_guard<std::mutex> lock(stateMutex);
    providers[std::move(id)] = provider;
}

void CompletionEngine::unregisterProvider(std::string_view id) {
    std::lock_guard<std::mutex> lock(stateMutex);
    providers.erase(std::string(id));
}

void CompletionEngine::noteAccepted(std::string_view label) {
    std::lock_guard<std::mutex> lock(stateMutex);
    ++acceptedCounts[std::string(label)];
}

}  // namespace amatch::completion
