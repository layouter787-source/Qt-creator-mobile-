#include "grammar_engine.h"

#include <algorithm>
#include <cctype>
#include <map>
#include <memory>
#include <mutex>
#include <regex>
#include <string>
#include <unordered_map>
#include <unordered_set>
#include <utility>
#include <vector>

namespace amatch::syntax::grammar {
namespace {

constexpr size_t kMaxJsonBytes = 256U * 1024U;
constexpr size_t kMaxRules = 2048U;
constexpr size_t kMaxDepth = 32U;
constexpr size_t kMaxLineUnits = 16U * 1024U;
constexpr size_t kMaxMatchesPerLine = 4096U;

struct JsonValue {
    enum class Type { Null, Boolean, Number, String, Array, Object } type = Type::Null;
    std::string string;
    std::vector<JsonValue> array;
    std::unordered_map<std::string, JsonValue> object;

    const JsonValue* get(std::string_view key) const {
        if (type != Type::Object) return nullptr;
        const auto found = object.find(std::string(key));
        return found == object.end() ? nullptr : &found->second;
    }
    std::string_view stringValue() const { return type == Type::String ? std::string_view(string) : std::string_view(); }
};

class JsonParser final {
public:
    explicit JsonParser(std::string_view input) : input_(input) {}

    bool parse(JsonValue& result, std::string& error) {
        skipWhitespace();
        if (!parseValue(result, 0, error)) return false;
        skipWhitespace();
        if (position_ != input_.size()) return fail(error, "trailing data after JSON value");
        return true;
    }

private:
    std::string_view input_;
    size_t position_ = 0;

    bool fail(std::string& error, std::string_view message) const {
        error = std::string(message) + " at byte " + std::to_string(position_);
        return false;
    }

    void skipWhitespace() {
        while (position_ < input_.size() && (input_[position_] == ' ' || input_[position_] == '\t' ||
               input_[position_] == '\r' || input_[position_] == '\n')) ++position_;
    }

    bool parseString(std::string& result, std::string& error) {
        if (position_ >= input_.size() || input_[position_++] != '"') return fail(error, "expected string");
        result.clear();
        while (position_ < input_.size()) {
            const char ch = input_[position_++];
            if (ch == '"') return true;
            if (static_cast<unsigned char>(ch) < 0x20) return fail(error, "control character in JSON string");
            if (ch != '\\') {
                result.push_back(ch);
                continue;
            }
            if (position_ >= input_.size()) return fail(error, "unfinished JSON escape");
            const char escaped = input_[position_++];
            switch (escaped) {
                case '"': result.push_back('"'); break;
                case '\\': result.push_back('\\'); break;
                case '/': result.push_back('/'); break;
                case 'b': result.push_back('\b'); break;
                case 'f': result.push_back('\f'); break;
                case 'n': result.push_back('\n'); break;
                case 'r': result.push_back('\r'); break;
                case 't': result.push_back('\t'); break;
                case 'u': {
                    if (position_ + 4 > input_.size()) return fail(error, "short unicode escape");
                    unsigned value = 0;
                    for (size_t i = 0; i < 4; ++i) {
                        const char digit = input_[position_++];
                        value <<= 4U;
                        if (digit >= '0' && digit <= '9') value |= static_cast<unsigned>(digit - '0');
                        else if (digit >= 'a' && digit <= 'f') value |= static_cast<unsigned>(digit - 'a' + 10);
                        else if (digit >= 'A' && digit <= 'F') value |= static_cast<unsigned>(digit - 'A' + 10);
                        else return fail(error, "invalid unicode escape");
                    }
                    if (value <= 0x7fU) result.push_back(static_cast<char>(value));
                    else if (value <= 0x7ffU) {
                        result.push_back(static_cast<char>(0xc0U | (value >> 6U)));
                        result.push_back(static_cast<char>(0x80U | (value & 0x3fU)));
                    } else {
                        result.push_back(static_cast<char>(0xe0U | (value >> 12U)));
                        result.push_back(static_cast<char>(0x80U | ((value >> 6U) & 0x3fU)));
                        result.push_back(static_cast<char>(0x80U | (value & 0x3fU)));
                    }
                    break;
                }
                default: return fail(error, "unsupported JSON escape");
            }
        }
        return fail(error, "unterminated JSON string");
    }

    bool parseValue(JsonValue& result, size_t depth, std::string& error) {
        if (depth > kMaxDepth) return fail(error, "JSON nesting limit exceeded");
        skipWhitespace();
        if (position_ >= input_.size()) return fail(error, "unexpected end of JSON");
        const char ch = input_[position_];
        if (ch == '"') {
            result.type = JsonValue::Type::String;
            return parseString(result.string, error);
        }
        if (ch == '{') {
            ++position_;
            result.type = JsonValue::Type::Object;
            result.object.clear();
            skipWhitespace();
            if (position_ < input_.size() && input_[position_] == '}') { ++position_; return true; }
            while (position_ < input_.size()) {
                skipWhitespace();
                std::string key;
                if (!parseString(key, error)) return false;
                skipWhitespace();
                if (position_ >= input_.size() || input_[position_++] != ':') return fail(error, "expected colon");
                JsonValue value;
                if (!parseValue(value, depth + 1, error)) return false;
                result.object.insert_or_assign(std::move(key), std::move(value));
                skipWhitespace();
                if (position_ >= input_.size()) return fail(error, "unterminated object");
                if (input_[position_] == '}') { ++position_; return true; }
                if (input_[position_++] != ',') return fail(error, "expected comma in object");
            }
            return fail(error, "unterminated object");
        }
        if (ch == '[') {
            ++position_;
            result.type = JsonValue::Type::Array;
            result.array.clear();
            skipWhitespace();
            if (position_ < input_.size() && input_[position_] == ']') { ++position_; return true; }
            while (position_ < input_.size()) {
                if (result.array.size() >= kMaxRules) return fail(error, "array entry limit exceeded");
                JsonValue value;
                if (!parseValue(value, depth + 1, error)) return false;
                result.array.push_back(std::move(value));
                skipWhitespace();
                if (position_ >= input_.size()) return fail(error, "unterminated array");
                if (input_[position_] == ']') { ++position_; return true; }
                if (input_[position_++] != ',') return fail(error, "expected comma in array");
            }
            return fail(error, "unterminated array");
        }
        if (input_.substr(position_, 4) == "true" || input_.substr(position_, 5) == "false") {
            result.type = JsonValue::Type::Boolean;
            position_ += input_.substr(position_, 4) == "true" ? 4 : 5;
            return true;
        }
        if (input_.substr(position_, 4) == "null") {
            result.type = JsonValue::Type::Null;
            position_ += 4;
            return true;
        }
        if (ch == '-' || (ch >= '0' && ch <= '9')) {
            result.type = JsonValue::Type::Number;
            const size_t start = position_++;
            while (position_ < input_.size() && (std::isdigit(static_cast<unsigned char>(input_[position_])) ||
                   input_[position_] == '.' || input_[position_] == 'e' || input_[position_] == 'E' ||
                   input_[position_] == '+' || input_[position_] == '-')) ++position_;
            result.string.assign(input_.substr(start, position_ - start));
            return true;
        }
        return fail(error, "unexpected JSON value");
    }
};

struct Rule;
using RulePtr = std::shared_ptr<Rule>;

struct Rule {
    std::string name;
    std::string contentName;
    std::string include;
    std::string matchText;
    std::string beginText;
    std::string endText;
    std::regex match;
    std::regex begin;
    std::regex end;
    bool hasMatch = false;
    bool hasBeginEnd = false;
    std::map<size_t, std::string> captures;
    std::map<size_t, std::string> beginCaptures;
    std::map<size_t, std::string> endCaptures;
    std::vector<RulePtr> patterns;
};

struct Grammar {
    std::string scopeName;
    std::vector<std::string> fileTypes;
    std::vector<RulePtr> patterns;
    std::unordered_map<std::string, RulePtr> repository;
};

std::mutex registryMutex;
std::unordered_map<std::string, std::shared_ptr<const Grammar>> grammars;

std::string lowercase(std::string_view input) {
    std::string output(input);
    std::transform(output.begin(), output.end(), output.begin(), [](unsigned char ch) {
        return static_cast<char>(std::tolower(ch));
    });
    return output;
}

const JsonValue* field(const JsonValue& value, std::string_view name) { return value.get(name); }

std::string stringField(const JsonValue& value, std::string_view name) {
    const auto* item = field(value, name);
    return item == nullptr ? std::string() : std::string(item->stringValue());
}

bool compileRegex(const std::string& pattern, std::regex& output, std::string& error) {
    if (pattern.empty()) { error = "empty regex pattern"; return false; }
    if (pattern.size() > 512U) { error = "regex pattern exceeds 512 bytes"; return false; }
    try {
        output = std::regex(pattern, std::regex_constants::ECMAScript | std::regex_constants::optimize);
        return true;
    } catch (const std::regex_error& exception) {
        error = std::string("invalid ECMAScript regex subset: ") + exception.what();
        return false;
    }
}

bool readCaptures(const JsonValue* value, std::map<size_t, std::string>& captures, std::string& error) {
    if (value == nullptr) return true;
    if (value->type != JsonValue::Type::Object) { error = "captures must be an object"; return false; }
    for (const auto& [key, item] : value->object) {
        size_t used = 0;
        size_t group = 0;
        try { group = static_cast<size_t>(std::stoul(key, &used)); }
        catch (...) { error = "capture keys must be numeric"; return false; }
        if (used != key.size() || item.type != JsonValue::Type::Object) {
            error = "capture entries require numeric keys and objects";
            return false;
        }
        const std::string scope = stringField(item, "name");
        if (!scope.empty()) captures.emplace(group, scope);
    }
    return true;
}

RulePtr parseRule(const JsonValue& value, size_t depth, size_t& ruleCount, std::string& error) {
    if (depth > kMaxDepth || ruleCount++ >= kMaxRules || value.type != JsonValue::Type::Object) {
        error = "grammar rule limit exceeded or rule is not an object";
        return nullptr;
    }
    auto rule = std::make_shared<Rule>();
    rule->name = stringField(value, "name");
    rule->contentName = stringField(value, "contentName");
    rule->include = stringField(value, "include");
    rule->matchText = stringField(value, "match");
    rule->beginText = stringField(value, "begin");
    rule->endText = stringField(value, "end");
    if (!rule->matchText.empty()) {
        if (!compileRegex(rule->matchText, rule->match, error)) return nullptr;
        rule->hasMatch = true;
        if (!readCaptures(field(value, "captures"), rule->captures, error)) return nullptr;
    } else if (!rule->beginText.empty() || !rule->endText.empty()) {
        if (rule->beginText.empty() || rule->endText.empty()) {
            error = "begin and end must be supplied together";
            return nullptr;
        }
        if (!compileRegex(rule->beginText, rule->begin, error) || !compileRegex(rule->endText, rule->end, error)) return nullptr;
        rule->hasBeginEnd = true;
        if (!readCaptures(field(value, "beginCaptures"), rule->beginCaptures, error) ||
            !readCaptures(field(value, "endCaptures"), rule->endCaptures, error)) return nullptr;
    }
    if (const auto* patterns = field(value, "patterns")) {
        if (patterns->type != JsonValue::Type::Array) { error = "patterns must be an array"; return nullptr; }
        for (const auto& child : patterns->array) {
            auto parsed = parseRule(child, depth + 1, ruleCount, error);
            if (!parsed) return nullptr;
            rule->patterns.push_back(std::move(parsed));
        }
    }
    return rule;
}

std::shared_ptr<const Grammar> parseGrammar(std::string_view json, std::string& error) {
    if (json.empty() || json.size() > kMaxJsonBytes) { error = "grammar JSON is empty or exceeds 256 KiB"; return nullptr; }
    JsonValue root;
    JsonParser parser(json);
    if (!parser.parse(root, error) || root.type != JsonValue::Type::Object) return nullptr;
    auto grammar = std::make_shared<Grammar>();
    grammar->scopeName = stringField(root, "scopeName");
    if (grammar->scopeName.empty()) { error = "scopeName is required"; return nullptr; }
    const auto* fileTypes = field(root, "fileTypes");
    if (fileTypes == nullptr || fileTypes->type != JsonValue::Type::Array) { error = "fileTypes array is required"; return nullptr; }
    for (const auto& item : fileTypes->array) {
        if (item.type == JsonValue::Type::String && !item.string.empty()) grammar->fileTypes.push_back(lowercase(item.string));
    }
    if (grammar->fileTypes.empty()) { error = "fileTypes has no usable extension"; return nullptr; }
    size_t ruleCount = 0;
    const auto* repository = field(root, "repository");
    if (repository != nullptr) {
        if (repository->type != JsonValue::Type::Object) { error = "repository must be an object"; return nullptr; }
        for (const auto& [name, definition] : repository->object) {
            auto parsed = parseRule(definition, 0, ruleCount, error);
            if (!parsed) return nullptr;
            grammar->repository.emplace(name, std::move(parsed));
        }
    }
    const auto* patterns = field(root, "patterns");
    if (patterns == nullptr || patterns->type != JsonValue::Type::Array) { error = "patterns array is required"; return nullptr; }
    for (const auto& definition : patterns->array) {
        auto parsed = parseRule(definition, 0, ruleCount, error);
        if (!parsed) return nullptr;
        grammar->patterns.push_back(std::move(parsed));
    }
    return grammar;
}

struct OpenRule { RulePtr rule; };
using State = std::vector<OpenRule>;

bool sameState(const State& left, const State& right) {
    if (left.size() != right.size()) return false;
    for (size_t i = 0; i < left.size(); ++i) if (left[i].rule.get() != right[i].rule.get()) return false;
    return true;
}

struct LineRecord {
    std::u16string text;
    State input;
    State output;
    std::vector<Token> tokens;
};

struct DocumentCache {
    std::mutex mutex;
    std::string fileName;
    std::shared_ptr<const Grammar> grammar;
    std::vector<LineRecord> lines;
};

std::mutex cacheMapMutex;
std::unordered_map<uint64_t, std::shared_ptr<DocumentCache>> documentCaches;

std::shared_ptr<DocumentCache> cacheFor(uint64_t documentId) {
    std::lock_guard<std::mutex> lock(cacheMapMutex);
    auto& cache = documentCaches[documentId];
    if (!cache) cache = std::make_shared<DocumentCache>();
    return cache;
}

struct LineView { std::u16string text; size_t start = 0; };

std::vector<LineView> splitLines(std::u16string_view source) {
    std::vector<LineView> lines;
    size_t start = 0;
    while (start <= source.size()) {
        size_t end = start;
        while (end < source.size() && source[end] != u'\n' && source[end] != u'\r') ++end;
        lines.push_back(LineView{std::u16string(source.substr(start, end - start)), start});
        if (end == source.size()) break;
        if (source[end] == u'\r' && end + 1 < source.size() && source[end + 1] == u'\n') start = end + 2;
        else start = end + 1;
    }
    return lines;
}

std::string asciiLine(std::u16string_view text, std::vector<size_t>& offsets) {
    std::string output;
    output.reserve(text.size());
    offsets.clear();
    offsets.reserve(text.size() + 1);
    offsets.push_back(0);
    for (size_t i = 0; i < text.size(); ++i) {
        const char16_t code = text[i];
        output.push_back(code <= 0x7f ? static_cast<char>(code) : '?');
        offsets.push_back(i + 1);
    }
    return output;
}

std::string rootScope(const Grammar& grammar, const State& state, bool includeContent) {
    std::string scope = grammar.scopeName;
    for (size_t i = 0; i < state.size(); ++i) {
        const auto& rule = *state[i].rule;
        if (!rule.name.empty()) scope += " " + rule.name;
        if (includeContent && !rule.contentName.empty()) scope += " " + rule.contentName;
    }
    return scope;
}

TokenKind kindForScope(std::string_view scope) {
    const auto lastSpace = scope.find_last_of(' ');
    const std::string_view leaf = lastSpace == std::string_view::npos ? scope : scope.substr(lastSpace + 1);
    if (leaf.find("todo") != std::string_view::npos || leaf.find("fixme") != std::string_view::npos) return TokenKind::Todo;
    if (leaf.starts_with("keyword.operator")) return TokenKind::Operator;
    if (leaf.starts_with("keyword.control") || leaf.starts_with("storage.modifier")) return TokenKind::Keyword;
    if (leaf.starts_with("storage.type") || leaf.starts_with("entity.name.type") || leaf.starts_with("entity.name.class") || leaf.starts_with("entity.name.namespace")) return TokenKind::Type;
    if (leaf.starts_with("entity.name.function") || leaf.starts_with("support.function")) return TokenKind::Function;
    if (leaf.starts_with("variable.parameter")) return TokenKind::Variable;
    if (leaf.starts_with("variable")) return TokenKind::Variable;
    if (leaf.starts_with("constant.character")) return TokenKind::Character;
    if (leaf.starts_with("constant.numeric")) return TokenKind::Number;
    if (leaf.starts_with("constant")) return TokenKind::Constant;
    if (leaf.starts_with("string.regexp")) return TokenKind::String;
    if (leaf.starts_with("string")) return TokenKind::String;
    if (leaf.starts_with("comment.line.documentation") || leaf.starts_with("comment.block.documentation")) return TokenKind::DocComment;
    if (leaf.starts_with("comment")) return TokenKind::Comment;
    if (leaf.starts_with("entity.name.tag")) return TokenKind::Tag;
    if (leaf.starts_with("entity.other.attribute-name")) return TokenKind::Attribute;
    if (leaf.starts_with("storage.annotation") || leaf.starts_with("meta.annotation")) return TokenKind::Annotation;
    if (leaf.starts_with("meta.preprocessor")) return TokenKind::Preprocessor;
    if (leaf.starts_with("invalid")) return TokenKind::Error;
    if (leaf.starts_with("punctuation")) return TokenKind::Punctuation;
    if (leaf.starts_with("keyword.other.documentation")) return TokenKind::DocTag;
    return TokenKind::Operator;
}

void emit(std::vector<Token>& tokens, size_t start, size_t end, std::string scope) {
    if (start < end && !scope.empty()) tokens.push_back(Token{start, end, kindForScope(scope), std::move(scope)});
}

void expandPatterns(const std::vector<RulePtr>& patterns, const Grammar& grammar,
                    std::vector<RulePtr>& output, std::unordered_set<std::string>& includeStack,
                    size_t depth = 0) {
    if (depth > kMaxDepth) return;
    for (const auto& rule : patterns) {
        if (!rule->include.empty()) {
            if (rule->include == "$self" || rule->include == "$base") {
                if (includeStack.insert("$self").second) {
                    expandPatterns(grammar.patterns, grammar, output, includeStack, depth + 1);
                    includeStack.erase("$self");
                }
            } else if (rule->include.front() == '#') {
                const std::string name = rule->include.substr(1);
                const auto found = grammar.repository.find(name);
                if (found != grammar.repository.end() && includeStack.insert(name).second) {
                    const auto& target = found->second;
                    if (target->hasMatch || target->hasBeginEnd) output.push_back(target);
                    else expandPatterns(target->patterns, grammar, output, includeStack, depth + 1);
                    includeStack.erase(name);
                }
            }
            continue;
        }
        if (rule->hasMatch || rule->hasBeginEnd) output.push_back(rule);
        else if (!rule->patterns.empty()) expandPatterns(rule->patterns, grammar, output, includeStack, depth + 1);
    }
}

struct Candidate {
    size_t searchFrom = 0;
    size_t start = 0;
    size_t length = 0;
    RulePtr rule;
    std::smatch match;
    bool isEnd = false;
};

bool findCandidate(const std::string& line, size_t from, const RulePtr& rule, bool isEnd, Candidate& candidate) {
    if (from > line.size()) return false;
    const std::regex& expression = isEnd ? rule->end : (rule->hasBeginEnd ? rule->begin : rule->match);
    std::smatch match;
    auto first = line.cbegin() + static_cast<std::ptrdiff_t>(from);
    const auto flags = from == 0
            ? std::regex_constants::match_default
            : (std::regex_constants::match_prev_avail | std::regex_constants::match_not_bol);
    if (!std::regex_search(first, line.cend(), match, expression, flags)) return false;
    candidate.searchFrom = from;
    candidate.start = from + static_cast<size_t>(match.position(0));
    candidate.length = static_cast<size_t>(match.length(0));
    candidate.rule = rule;
    candidate.match = std::move(match);
    candidate.isEnd = isEnd;
    return true;
}

void emitMatch(const Grammar& grammar, const State& state, const RulePtr& rule,
               const std::smatch& match, size_t searchFrom, size_t matchStart, size_t lineStart,
               const std::vector<size_t>& byteToUnit, std::vector<Token>& tokens,
               const std::map<size_t, std::string>& captures) {
    const std::string parent = rootScope(grammar, state, true);
    const size_t matchEnd = matchStart + static_cast<size_t>(match.length(0));
    std::vector<std::pair<std::pair<size_t, size_t>, std::string>> ranges;
    for (const auto& [group, scopeName] : captures) {
        if (group >= match.size() || !match[group].matched) continue;
        const size_t start = searchFrom + static_cast<size_t>(match.position(group));
        const size_t end = start + static_cast<size_t>(match.length(group));
        if (start < end) ranges.push_back({{start, end}, scopeName});
    }
    std::sort(ranges.begin(), ranges.end(), [](const auto& left, const auto& right) {
        return left.first.first < right.first.first;
    });
    if (ranges.empty()) {
        const std::string scope = parent + (rule->name.empty() ? "" : " " + rule->name);
        if (matchStart < byteToUnit.size() && matchEnd < byteToUnit.size()) {
            emit(tokens, lineStart + byteToUnit[matchStart], lineStart + byteToUnit[matchEnd], scope);
        }
        return;
    }
    const std::string base = parent + (rule->name.empty() ? "" : " " + rule->name);
    size_t cursor = matchStart;
    for (const auto& range : ranges) {
        const size_t start = std::max(cursor, range.first.first);
        const size_t end = std::min(matchEnd, range.first.second);
        if (start >= end) continue;
        if (cursor < start && cursor < byteToUnit.size() && start < byteToUnit.size()) {
            emit(tokens, lineStart + byteToUnit[cursor], lineStart + byteToUnit[start], base);
        }
        if (start < byteToUnit.size() && end < byteToUnit.size()) {
            emit(tokens, lineStart + byteToUnit[start], lineStart + byteToUnit[end], base + " " + range.second);
        }
        cursor = end;
    }
    if (cursor < matchEnd && cursor < byteToUnit.size() && matchEnd < byteToUnit.size()) {
        emit(tokens, lineStart + byteToUnit[cursor], lineStart + byteToUnit[matchEnd], base);
    }
}

LineRecord tokenizeLine(const Grammar& grammar, const std::u16string& lineText, const State& input) {
    LineRecord record;
    record.text = lineText;
    record.input = input;
    record.output = input;
    if (lineText.size() > kMaxLineUnits) {
        // An opaque oversized line must not leak a stale multiline scope into following lines.
        record.output.clear();
        return record;
    }
    std::vector<size_t> byteToUnit;
    const std::string line = asciiLine(lineText, byteToUnit);
    size_t cursor = 0;
    size_t matchCount = 0;
    while (cursor < line.size() && matchCount++ < kMaxMatchesPerLine) {
        Candidate best;
        bool hasBest = false;
        if (!record.output.empty()) {
            const auto& active = record.output.back().rule;
            Candidate endCandidate;
            if (findCandidate(line, cursor, active, true, endCandidate)) {
                best = std::move(endCandidate);
                hasBest = true;
            }
        }
        std::vector<RulePtr> patterns;
        std::unordered_set<std::string> includeStack;
        const auto& activePatterns = record.output.empty() ? grammar.patterns : record.output.back().rule->patterns;
        expandPatterns(activePatterns, grammar, patterns, includeStack);
        for (const auto& rule : patterns) {
            Candidate candidate;
            if (!findCandidate(line, cursor, rule, false, candidate)) continue;
            if (!hasBest || candidate.start < best.start ||
                (candidate.start == best.start && candidate.isEnd)) {
                best = std::move(candidate);
                hasBest = true;
            }
        }
        if (!hasBest) break;
        if (!record.output.empty() && best.start > cursor) {
            const std::string scope = rootScope(grammar, record.output, true);
            if (cursor < byteToUnit.size() && best.start < byteToUnit.size()) {
                emit(record.tokens, byteToUnit[cursor], byteToUnit[best.start], scope);
            }
        }
        if (best.length == 0) {
            if (best.isEnd && !record.output.empty()) {
                State enclosing = record.output;
                enclosing.pop_back();
                emitMatch(grammar, enclosing, best.rule, best.match, best.searchFrom, best.start, 0,
                          byteToUnit, record.tokens, best.rule->endCaptures);
                record.output.pop_back();
                cursor = best.start;
            } else {
                cursor = std::min(line.size(), best.start + 1);
            }
            continue;
        }
        if (best.isEnd) {
            State enclosing = record.output;
            enclosing.pop_back();
            emitMatch(grammar, enclosing, best.rule, best.match, best.searchFrom, best.start, 0,
                      byteToUnit, record.tokens, best.rule->endCaptures);
            record.output.pop_back();
        } else if (best.rule->hasBeginEnd) {
            emitMatch(grammar, record.output, best.rule, best.match, best.searchFrom, best.start, 0,
                      byteToUnit, record.tokens, best.rule->beginCaptures);
            record.output.push_back(OpenRule{best.rule});
        } else {
            emitMatch(grammar, record.output, best.rule, best.match, best.searchFrom, best.start, 0,
                      byteToUnit, record.tokens, best.rule->captures);
        }
        cursor = best.start + best.length;
    }
    if (cursor < line.size() && !record.output.empty() && cursor < byteToUnit.size() && line.size() < byteToUnit.size()) {
        emit(record.tokens, byteToUnit[cursor], byteToUnit[line.size()], rootScope(grammar, record.output, true));
    }
    return record;
}

std::shared_ptr<const Grammar> grammarFor(std::string_view fileName) {
    const size_t slash = fileName.find_last_of("/\\");
    const std::string_view base = slash == std::string_view::npos ? fileName : fileName.substr(slash + 1);
    const std::string loweredBase = lowercase(base);
    const size_t dot = base.find_last_of('.');
    const std::string ext = dot == std::string_view::npos ? loweredBase : lowercase(base.substr(dot + 1));
    std::lock_guard<std::mutex> lock(registryMutex);
    for (const auto& [_, grammar] : grammars) {
        for (const auto& fileType : grammar->fileTypes) {
            // Dotted entries name special files such as CMakeLists.txt; ordinary entries are extensions.
            if ((fileType.find('.') != std::string::npos && fileType == loweredBase) || fileType == ext) return grammar;
        }
    }
    return nullptr;
}

std::optional<std::vector<Token>> tokenizeWithGrammar(uint64_t documentId, std::u16string_view source,
                                                      std::string_view fileName,
                                                      const std::shared_ptr<const Grammar>& grammar) {
    auto cache = cacheFor(documentId);
    std::lock_guard<std::mutex> lock(cache->mutex);
    if (cache->fileName != fileName || cache->grammar.get() != grammar.get()) {
        cache->fileName = std::string(fileName);
        cache->grammar = grammar;
        cache->lines.clear();
    }

    const auto lines = splitLines(source);
    size_t prefix = 0;
    while (prefix < lines.size() && prefix < cache->lines.size() && lines[prefix].text == cache->lines[prefix].text) ++prefix;
    size_t suffix = 0;
    while (suffix < lines.size() - prefix && suffix < cache->lines.size() - prefix &&
           lines[lines.size() - suffix - 1].text == cache->lines[cache->lines.size() - suffix - 1].text) ++suffix;

    std::vector<LineRecord> updated;
    updated.reserve(lines.size());
    for (size_t i = 0; i < prefix; ++i) updated.push_back(cache->lines[i]);
    State state = prefix == 0 ? State{} : updated.back().output;
    const size_t changedEnd = lines.size() - suffix;
    bool reusedSuffix = false;
    for (size_t i = prefix; i < lines.size(); ++i) {
        if (i >= changedEnd) {
            const size_t oldIndex = cache->lines.size() - (lines.size() - i);
            if (oldIndex < cache->lines.size() && cache->lines[oldIndex].text == lines[i].text &&
                sameState(state, cache->lines[oldIndex].input)) {
                for (size_t j = i; j < lines.size(); ++j) {
                    const size_t mapped = cache->lines.size() - (lines.size() - j);
                    updated.push_back(cache->lines[mapped]);
                }
                reusedSuffix = true;
                break;
            }
        }
        auto record = tokenizeLine(*grammar, lines[i].text, state);
        state = record.output;
        updated.push_back(std::move(record));
    }
    (void)reusedSuffix;
    cache->lines = std::move(updated);

    std::vector<Token> tokens;
    for (size_t lineIndex = 0; lineIndex < cache->lines.size(); ++lineIndex) {
        const size_t lineStart = lines[lineIndex].start;
        for (const auto& token : cache->lines[lineIndex].tokens) {
            Token absolute = token;
            absolute.start += lineStart;
            absolute.end += lineStart;
            tokens.push_back(std::move(absolute));
        }
    }
    return tokens;
}

}  // namespace

bool registerGrammar(std::string_view json, std::string* error) {
    std::string parseError;
    auto grammar = parseGrammar(json, parseError);
    if (!grammar) {
        if (error != nullptr) *error = std::move(parseError);
        return false;
    }
    std::lock_guard<std::mutex> lock(registryMutex);
    for (const auto& extension : grammar->fileTypes) {
        for (auto iterator = grammars.begin(); iterator != grammars.end();) {
            auto& types = iterator->second->fileTypes;
            if (std::find(types.begin(), types.end(), extension) != types.end()) iterator = grammars.erase(iterator);
            else ++iterator;
        }
    }
    grammars.insert_or_assign(grammar->scopeName, std::move(grammar));
    return true;
}

std::optional<std::vector<Token>> tokenize(uint64_t documentId, std::u16string_view text,
                                          std::string_view fileName) {
    auto grammar = grammarFor(fileName);
    if (!grammar) return std::nullopt;
    return tokenizeWithGrammar(documentId, text, fileName, grammar);
}

void closeDocument(uint64_t documentId) {
    std::lock_guard<std::mutex> lock(cacheMapMutex);
    documentCaches.erase(documentId);
}

}  // namespace amatch::syntax::grammar
