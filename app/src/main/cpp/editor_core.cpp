#include "editor_core.h"

#include <algorithm>
#include <unordered_set>

#include "terminal_core.h"  // charWidth

namespace amatch::editor {
namespace {

constexpr size_t kMaxUndoUnits = 16u << 20;
constexpr size_t kMaxUndoSteps = 5000;
constexpr size_t kMaxIndexedWords = 4000;

bool isWord(char16_t ch) {
    return ch == u'_' || (ch >= u'0' && ch <= u'9') || (ch >= u'a' && ch <= u'z') || (ch >= u'A' && ch <= u'Z') ||
        (ch >= 0xc0 && ch != 0xd7 && ch != 0xf7 && ch < 0x2000) || (ch >= 0x2c00 && ch < 0xfe00);
}
bool isSpace(char16_t ch) { return ch == u' ' || ch == u'\t'; }
bool isHigh(char16_t ch) { return ch >= 0xd800 && ch < 0xdc00; }
bool isLow(char16_t ch) { return ch >= 0xdc00 && ch < 0xe000; }

char32_t codePointAt(const std::u16string& text, size_t at, size_t& length) {
    length = 1;
    if (isHigh(text[at]) && at + 1 < text.size() && isLow(text[at + 1])) {
        length = 2;
        return 0x10000 + ((static_cast<char32_t>(text[at]) - 0xd800) << 10) + (text[at + 1] - 0xdc00u);
    }
    return text[at];
}

int cellWidth(char32_t cp) { return cp == 0x200d || (cp >= 0xfe00 && cp <= 0xfe0f) ? 0 : term::charWidth(cp); }

char16_t closerOf(char16_t ch) {
    switch (ch) {
        case u'(': return u')';
        case u'[': return u']';
        case u'{': return u'}';
        case u'"': case u'\'': case u'`': return ch;
        default: return 0;
    }
}

std::string toUtf8(std::u16string_view text) {
    std::string out;
    for (size_t i = 0; i < text.size(); ++i) {
        char32_t cp = text[i];
        if (isHigh(text[i]) && i + 1 < text.size() && isLow(text[i + 1])) cp = 0x10000 + ((cp - 0xd800) << 10) + (text[++i] - 0xdc00u);
        if (cp < 0x80) out += static_cast<char>(cp);
        else if (cp < 0x800) { out += static_cast<char>(0xc0 | cp >> 6); out += static_cast<char>(0x80 | (cp & 0x3f)); }
        else if (cp < 0x10000) { out += static_cast<char>(0xe0 | cp >> 12); out += static_cast<char>(0x80 | (cp >> 6 & 0x3f)); out += static_cast<char>(0x80 | (cp & 0x3f)); }
        else { out += static_cast<char>(0xf0 | cp >> 18); out += static_cast<char>(0x80 | (cp >> 12 & 0x3f)); out += static_cast<char>(0x80 | (cp >> 6 & 0x3f)); out += static_cast<char>(0x80 | (cp & 0x3f)); }
    }
    return out;
}

std::u16string toUtf16(std::string_view text) {
    std::u16string out;
    for (size_t i = 0; i < text.size();) {
        const auto lead = static_cast<unsigned char>(text[i]);
        const int extra = lead < 0x80 ? 0 : lead < 0xe0 ? 1 : lead < 0xf0 ? 2 : 3;
        char32_t cp = extra == 0 ? lead : lead & (0x3f >> extra);
        for (int k = 1; k <= extra && i + static_cast<size_t>(k) < text.size(); ++k) cp = cp << 6 | (static_cast<unsigned char>(text[i + static_cast<size_t>(k)]) & 0x3f);
        i += static_cast<size_t>(extra) + 1;
        if (cp >= 0x10000) { cp -= 0x10000; out += static_cast<char16_t>(0xd800 + (cp >> 10)); out += static_cast<char16_t>(0xdc00 + (cp & 0x3ff)); }
        else out += static_cast<char16_t>(cp);
    }
    return out;
}

char lower(char ch) { return ch >= 'A' && ch <= 'Z' ? static_cast<char>(ch + 32) : ch; }

/** Pontuação de uma correspondência por subsequência; -1 se não corresponder. */
int match(std::string_view candidate, std::string_view query) {
    if (query.size() > candidate.size()) return -1;
    if (query.empty()) return 0;
    if (lower(candidate[0]) != lower(query[0]) && candidate.find(query) == std::string_view::npos) {
        // A primeira letra tem de coincidir com o início de uma parte do nome.
        bool boundary = false;
        for (size_t i = 1; i < candidate.size(); ++i) {
            const bool starts = (candidate[i] >= 'A' && candidate[i] <= 'Z') || candidate[i - 1] == '_' || candidate[i - 1] == ':' || candidate[i - 1] == '-';
            if (starts && lower(candidate[i]) == lower(query[0])) { boundary = true; break; }
        }
        if (!boundary) return -1;
    }
    int score = 0, run = 0;
    size_t q = 0;
    for (size_t i = 0; i < candidate.size() && q < query.size(); ++i) {
        if (lower(candidate[i]) != lower(query[q])) { run = 0; continue; }
        const bool boundary = i == 0 || candidate[i - 1] == '_' || (candidate[i] >= 'A' && candidate[i] <= 'Z' && !(candidate[i - 1] >= 'A' && candidate[i - 1] <= 'Z'));
        score += 10 + run * 8 + (boundary ? 15 : 0) + (candidate[i] == query[q] ? 4 : 0) + (i == q ? 12 : 0);
        ++run;
        ++q;
    }
    if (q < query.size()) return -1;
    return score * 2 - static_cast<int>(std::min<size_t>(candidate.size() - query.size(), 30));
}

template <typename Visit>
void eachWord(std::u16string_view text, Visit visit) {
    for (size_t i = 0; i < text.size();) {
        if (!isWord(text[i])) { ++i; continue; }
        const size_t start = i;
        while (i < text.size() && isWord(text[i])) ++i;
        if (text[start] < u'0' || text[start] > u'9') visit(start, i);
    }
}

template <typename Visit>
void split(std::string_view text, Visit visit) {
    for (size_t at = 0; at < text.size();) {
        const size_t end = std::min(text.find(' ', at), text.size());
        if (end > at) visit(text.substr(at, end - at));
        at = end + 1;
    }
}

Completion::Kind kindOf(std::u16string_view text, size_t start, size_t end) {
    if (end < text.size() && text[end] == u'(') return text[start] >= u'A' && text[start] <= u'Z' ? Completion::Kind::Type : Completion::Kind::Function;
    return text[start] >= u'A' && text[start] <= u'Z' ? Completion::Kind::Type : Completion::Kind::Variable;
}

}  // namespace

// ---------------------------------------------------------------- índice do projeto

void SymbolIndex::update(const std::string& path, std::u16string_view text, const Language& language) {
    // Só interessam as declarações: o nome a seguir a uma palavra como class, fun, val, def…
    static const std::unordered_set<std::u16string_view> functions = {u"fun", u"def", u"function", u"func", u"fn"};
    static const std::unordered_set<std::u16string_view> types = {u"class", u"interface", u"object", u"enum", u"struct", u"trait", u"typealias", u"record", u"type"};
    static const std::unordered_set<std::u16string_view> values = {u"val", u"var", u"let", u"const"};
    std::vector<std::pair<std::string, Completion::Kind>> found;
    std::unordered_set<std::u16string_view> seen;
    std::u16string_view previous;
    size_t previousEnd = 0;
    int depth = 0;
    size_t scanned = 0;
    eachWord(text, [&](size_t start, size_t end) {
        for (; scanned < start; ++scanned) depth += text[scanned] == u'{' ? 1 : text[scanned] == u'}' ? -1 : 0;
        const auto word = text.substr(start, end - start);
        const bool adjacent = start - previousEnd <= 1;
        const bool typeName = adjacent && types.contains(previous) && !types.contains(word);
        const bool functionName = adjacent && functions.contains(previous);
        // Variáveis locais ficam de fora: só as do ficheiro ou da classe.
        const bool valueName = adjacent && depth <= 1 && values.contains(previous);
        const bool method = depth == 1 && end < text.size() && text[end] == u'(' && adjacent && previous.size() > 1 && languageName(language) == "Java" &&
            previous != u"return" && previous != u"new" && previous != u"else";
        if ((typeName || functionName || valueName || method) && found.size() < kMaxIndexedWords && seen.insert(word).second) {
            found.emplace_back(toUtf8(word), typeName ? Completion::Kind::Type : valueName ? Completion::Kind::Variable : Completion::Kind::Function);
        }
        previous = word;
        previousEnd = end;
    });
    std::lock_guard<std::mutex> lock(mutex_);
    files_[path] = std::move(found);
}

void SymbolIndex::remove(const std::string& path) { std::lock_guard<std::mutex> lock(mutex_); files_.erase(path); }
void SymbolIndex::clear() { std::lock_guard<std::mutex> lock(mutex_); files_.clear(); }

// ---------------------------------------------------------------- texto

Editor::Editor(std::shared_ptr<const SymbolIndex> symbols)
    : lines_(1), symbols_(std::move(symbols)), language_(&languageFor("")) {}

void Editor::setText(std::u16string_view text, std::string_view fileName) {
    language_ = &languageFor(fileName);
    lines_.assign(1, Line{});
    length_ = 0;
    validLines_ = 0;
    cursor_ = anchor_ = {};
    undo_.clear();
    redo_.clear();
    undoUnits_ = 0;
    groupDepth_ = 0;
    groupOpen_ = mergeTyping_ = false;
    preferredColumn_ = -1;
    apply({0, 0}, {0, 0}, text);
    ++revision_;
}

Position Editor::clamp(Position position) const {
    position.line = std::clamp(position.line, 0, lineCount() - 1);
    const std::u16string& text = line(position.line);
    position.col = std::clamp(position.col, 0, static_cast<int>(text.size()));
    const auto col = static_cast<size_t>(position.col);
    if (col > 0 && col < text.size() && isLow(text[col]) && isHigh(text[col - 1])) --position.col;
    return position;
}

std::u16string Editor::textBetween(Position from, Position to) const {
    from = clamp(from);
    to = clamp(to);
    if (to < from) std::swap(from, to);
    if (from.line == to.line) return line(from.line).substr(static_cast<size_t>(from.col), static_cast<size_t>(to.col - from.col));
    std::u16string out = line(from.line).substr(static_cast<size_t>(from.col));
    for (int i = from.line + 1; i < to.line; ++i) { out += u'\n'; out += line(i); }
    out += u'\n';
    out.append(line(to.line), 0, static_cast<size_t>(to.col));
    return out;
}

int Editor::offset(Position position) const {
    position = clamp(position);
    int total = position.col;
    for (int i = 0; i < position.line; ++i) total += static_cast<int>(line(i).size()) + 1;
    return total;
}

Position Editor::position(int offset) const {
    offset = std::max(0, offset);
    for (int i = 0; i < lineCount(); ++i) {
        const int size = static_cast<int>(line(i).size());
        if (offset <= size) return clamp({i, offset});
        offset -= size + 1;
    }
    return end();
}

int Editor::maxColumns() const {
    size_t longest = 0;
    int index = 0;
    for (int i = 0; i < lineCount(); ++i) if (!lines_[static_cast<size_t>(i)].hidden && line(i).size() >= longest) { longest = line(i).size(); index = i; }
    return visualColumn(index, 0, static_cast<int>(longest));
}

/** Troca o texto sem tocar no histórico. Devolve o fim do texto inserido. */
Position Editor::apply(Position from, Position to, std::u16string_view text) {
    length_ += static_cast<int>(text.size()) - (offset(to) - offset(from));
    unfoldAround(from.line, to.line);
    std::vector<std::u16string> parts(1);
    for (size_t i = 0; i < text.size(); ++i) {
        const char16_t ch = text[i];
        if (ch == u'\r') { --length_; if (i + 1 < text.size() && text[i + 1] == u'\n') continue; ++length_; parts.emplace_back(); }
        else if (ch == u'\n') parts.emplace_back();
        else parts.back() += ch;
    }
    const std::u16string tail = line(to.line).substr(static_cast<size_t>(to.col));
    parts.front().insert(0, line(from.line), 0, static_cast<size_t>(from.col));
    const Position finish{from.line + static_cast<int>(parts.size()) - 1, static_cast<int>(parts.back().size())};
    parts.back() += tail;

    const auto first = lines_.begin() + from.line;
    const auto oldCount = static_cast<size_t>(to.line - from.line + 1);
    const size_t common = std::min(oldCount, parts.size());
    for (size_t i = 0; i < common; ++i) {
        Line& target = *(first + static_cast<ptrdiff_t>(i));
        target.text = std::move(parts[i]);
        target.fresh = false;
        rewrap(target);
    }
    if (parts.size() < oldCount) {
        lines_.erase(first + static_cast<ptrdiff_t>(common), first + static_cast<ptrdiff_t>(oldCount));
    } else if (parts.size() > oldCount) {
        std::vector<Line> added(parts.size() - oldCount);
        for (size_t i = 0; i < added.size(); ++i) { added[i].text = std::move(parts[common + i]); rewrap(added[i]); }
        lines_.insert(first + static_cast<ptrdiff_t>(common), std::make_move_iterator(added.begin()), std::make_move_iterator(added.end()));
    }
    validLines_ = std::min(validLines_, from.line + 1);
    ++revision_;
    return finish;
}

void Editor::record(Edit edit, bool typing) {
    redo_.clear();
    const size_t units = edit.removed.size() + edit.inserted.size() + 16;
    bool append = groupDepth_ > 0 && groupOpen_ && !undo_.empty();
    if (!append && typing && mergeTyping_ && !undo_.empty() && !undo_.back().edits.empty()) {
        // Escrita seguida na mesma palavra anula-se de uma vez.
        const Edit& last = undo_.back().edits.back();
        const bool insertion = edit.removed.empty() && last.start.line == edit.start.line && !last.inserted.empty() &&
            last.start.col + static_cast<int>(last.inserted.size()) == edit.start.col &&
            edit.inserted.find(u'\n') == std::u16string::npos && last.inserted.find(u'\n') == std::u16string::npos &&
            !(isSpace(edit.inserted.empty() ? u'x' : edit.inserted.back()) && !isSpace(last.inserted.back()));
        const bool deletion = edit.inserted.empty() && last.inserted.empty() && edit.start.line == last.start.line &&
            (edit.start.col + static_cast<int>(edit.removed.size()) == last.start.col || edit.start.col == last.start.col);
        append = insertion || deletion;
    }
    if (!append) {
        Step step;
        step.anchorBefore = anchor_;
        step.cursorBefore = cursor_;
        undo_.push_back(std::move(step));
        groupOpen_ = groupDepth_ > 0;
    }
    undo_.back().edits.push_back(std::move(edit));
    undo_.back().units += units;
    undoUnits_ += units;
    mergeTyping_ = typing;
    trimHistory();
}

void Editor::trimHistory() {
    size_t drop = 0;
    while (drop + 1 < undo_.size() && (undoUnits_ > kMaxUndoUnits || undo_.size() - drop > kMaxUndoSteps)) undoUnits_ -= undo_[drop++].units;
    if (drop) undo_.erase(undo_.begin(), undo_.begin() + static_cast<ptrdiff_t>(drop));
}

void Editor::replace(Position from, Position to, std::u16string_view text, bool typing) {
    from = clamp(from);
    to = clamp(to);
    if (to < from) std::swap(from, to);
    std::u16string clean;
    if (text.find(u'\r') != std::u16string_view::npos) {
        for (size_t i = 0; i < text.size(); ++i) {
            if (text[i] != u'\r') clean += text[i];
            else if (i + 1 >= text.size() || text[i + 1] != u'\n') clean += u'\n';
        }
        text = clean;
    }
    if (from == to && text.empty()) return;
    record({from, textBetween(from, to), std::u16string(text)}, typing);
    cursor_ = anchor_ = apply(from, to, text);
    undo_.back().cursorAfter = undo_.back().anchorAfter = cursor_;
    preferredColumn_ = -1;
}

bool Editor::undo() {
    if (undo_.empty()) return false;
    Step step = std::move(undo_.back());
    undo_.pop_back();
    undoUnits_ -= step.units;
    for (auto edit = step.edits.rbegin(); edit != step.edits.rend(); ++edit) {
        Position finish = edit->start;
        for (char16_t ch : edit->inserted) { if (ch == u'\n') { ++finish.line; finish.col = 0; } else ++finish.col; }
        apply(edit->start, finish, edit->removed);
    }
    anchor_ = clamp(step.anchorBefore);
    cursor_ = clamp(step.cursorBefore);
    redo_.push_back(std::move(step));
    mergeTyping_ = false;
    preferredColumn_ = -1;
    return true;
}

bool Editor::redo() {
    if (redo_.empty()) return false;
    Step step = std::move(redo_.back());
    redo_.pop_back();
    for (const Edit& edit : step.edits) {
        Position finish = edit.start;
        for (char16_t ch : edit.removed) { if (ch == u'\n') { ++finish.line; finish.col = 0; } else ++finish.col; }
        apply(edit.start, finish, edit.inserted);
    }
    anchor_ = clamp(step.anchorAfter);
    cursor_ = clamp(step.cursorAfter);
    undoUnits_ += step.units;
    undo_.push_back(std::move(step));
    mergeTyping_ = false;
    preferredColumn_ = -1;
    return true;
}

// ---------------------------------------------------------------- cursor

void Editor::select(Position anchor, Position cursor) {
    anchor_ = clamp(anchor);
    cursor_ = clamp(cursor);
    if (lines_[static_cast<size_t>(cursor_.line)].hidden) unfoldAround(cursor_.line, cursor_.line);
    preferredColumn_ = -1;
    mergeTyping_ = false;
}

void Editor::selectLine() {
    const auto [first, last] = selectedLines();
    if (last + 1 < lineCount()) select({first, 0}, {last + 1, 0});
    else select({first, 0}, end());
}

void Editor::selectWord(Position at) {
    at = clamp(at);
    const std::u16string& text = line(at.line);
    const int size = static_cast<int>(text.size());
    int from = at.col, to = at.col;
    const auto word = [&](int index) { return isWord(text[static_cast<size_t>(index)]); };
    while (from > 0 && word(from - 1)) --from;
    while (to < size && word(to)) ++to;
    if (from == to && to < size) ++to;
    else if (from == to && from > 0) --from;
    select({at.line, from}, {at.line, to});
}

void Editor::moveHorizontally(int direction, bool byWord, bool extend) {
    if (hasSelection() && !extend && !byWord) {
        const Position target = direction < 0 ? selectionStart() : selectionEnd();
        select(target, target);
        return;
    }
    Position target = cursor_;
    const std::u16string& text = line(target.line);
    const int size = static_cast<int>(text.size());
    if (direction < 0) {
        if (target.col == 0) {
            if (target.line > 0) { do --target.line; while (target.line > 0 && lines_[static_cast<size_t>(target.line)].hidden); target.col = static_cast<int>(line(target.line).size()); }
        } else if (byWord) {
            while (target.col > 0 && isSpace(text[static_cast<size_t>(target.col - 1)])) --target.col;
            const bool word = target.col > 0 && isWord(text[static_cast<size_t>(target.col - 1)]);
            while (target.col > 0 && !isSpace(text[static_cast<size_t>(target.col - 1)]) && isWord(text[static_cast<size_t>(target.col - 1)]) == word) --target.col;
        } else {
            // Um passo é um símbolo completo: inclui acentos combinados e sequências emoji.
            do --target.col; while (target.col > 0 && ([&] {
                size_t length;
                const auto at = static_cast<size_t>(target.col);
                return isLow(text[at]) || cellWidth(codePointAt(text, at, length)) == 0 || text[at - 1] == 0x200d;
            }()) && text[static_cast<size_t>(target.col)] != u'\t');
        }
    } else if (target.col >= size) {
        if (target.line + 1 < lineCount()) {
            int next = target.line + 1;
            while (next < lineCount() - 1 && lines_[static_cast<size_t>(next)].hidden) ++next;
            if (!lines_[static_cast<size_t>(next)].hidden) target = {next, 0};
        }
    } else if (byWord) {
        const bool word = isWord(text[static_cast<size_t>(target.col)]);
        while (target.col < size && !isSpace(text[static_cast<size_t>(target.col)]) && isWord(text[static_cast<size_t>(target.col)]) == word) ++target.col;
        while (target.col < size && isSpace(text[static_cast<size_t>(target.col)])) ++target.col;
    } else {
        do ++target.col; while (target.col < size && ([&] {
            size_t length;
            const auto at = static_cast<size_t>(target.col);
            return isLow(text[at]) || (text[at] != u'\t' && cellWidth(codePointAt(text, at, length)) == 0) || text[at - 1] == 0x200d;
        }()));
    }
    select(extend ? anchor_ : target, target);
}

void Editor::moveToLineEdge(bool toEnd, bool extend) {
    Position target = cursor_;
    const std::u16string& text = line(target.line);
    if (toEnd) target.col = static_cast<int>(text.size());
    else {
        // Alterna entre o primeiro carácter visível e a coluna zero.
        const size_t first = text.find_first_not_of(u" \t");
        const int indentation = first == std::u16string::npos ? 0 : static_cast<int>(first);
        target.col = target.col == indentation ? 0 : indentation;
    }
    select(extend ? anchor_ : target, target);
}

void Editor::moveVertically(int rows, bool extend) {
    const std::vector<int> starts = wrapStarts(cursor_.line);
    const int part = static_cast<int>(std::upper_bound(starts.begin(), starts.end(), cursor_.col) - starts.begin()) - 1;
    const int column = preferredColumn_ >= 0 ? preferredColumn_ : visualColumn(cursor_.line, starts[static_cast<size_t>(part)], cursor_.col);
    const int row = rowOfLine(cursor_.line) + part + rows;
    Position target;
    if (row < 0) target = {0, 0};
    else if (row >= rowCount()) target = {lineCount() - 1, static_cast<int>(lines_.back().text.size())};
    else {
        const auto [index, targetPart] = lineAtRow(row);
        const std::vector<int> targetStarts = wrapStarts(index);
        const bool last = targetPart + 1 >= static_cast<int>(targetStarts.size());
        const int to = last ? static_cast<int>(line(index).size()) : targetStarts[static_cast<size_t>(targetPart) + 1] - 1;
        target = {index, columnAt(index, targetStarts[static_cast<size_t>(targetPart)], to, column)};
    }
    select(extend ? anchor_ : target, target);
    preferredColumn_ = column;
}

std::pair<int, int> Editor::selectedLines() const {
    const Position from = selectionStart(), to = selectionEnd();
    return {from.line, to.line > from.line && to.col == 0 ? to.line - 1 : to.line};
}

// ---------------------------------------------------------------- edição inteligente

int Editor::indentColumns(int index) const {
    int columns = 0;
    for (char16_t ch : line(index)) {
        if (ch == u' ') ++columns;
        else if (ch == u'\t') columns += tabSize_ - columns % tabSize_;
        else return columns;
    }
    return -1;  // linha vazia
}

std::u16string Editor::indentUnit() const {
    // Um ficheiro já indentado com tabs continua com tabs.
    int seen = 0;
    for (int i = 0; i < lineCount() && seen < 50; ++i) {
        const std::u16string& text = line(i);
        if (text.empty() || !isSpace(text[0])) continue;
        ++seen;
        if (text[0] == u'\t') return u"\t";
        if (text.size() > 1 && text[1] == u' ') return std::u16string(static_cast<size_t>(tabSize_), u' ');
    }
    return languageName(*language_) == "Makefile" || languageName(*language_) == "Go" ? std::u16string(1, u'\t') : std::u16string(static_cast<size_t>(tabSize_), u' ');
}

bool Editor::inStringOrComment(Position at) {
    if (at.col == 0) return false;
    for (const Span& span : spans(at.line)) {
        if (span.start >= at.col) break;
        const bool text = span.kind == Token::String || span.kind == Token::Character || span.kind == Token::Comment || span.kind == Token::DocComment;
        if (text && (at.col < span.end || (at.col == span.end && (span.kind == Token::Comment || span.kind == Token::DocComment)))) return true;
    }
    return false;
}

void Editor::type(std::u16string_view text) {
    if (text == u"\n") { newline(); return; }
    if (text == u"\t") { indent(false); return; }
    if (text.size() != 1) { replace(selectionStart(), selectionEnd(), text, true); return; }
    const char16_t ch = text[0];
    const char16_t closer = closerOf(ch);
    const bool quote = closer == ch && closer != 0;
    if (hasSelection() && closer) {
        // Envolve a seleção em vez de a apagar.
        const Position from = selectionStart(), to = selectionEnd();
        beginGroup();
        replace(to, to, std::u16string(1, closer));
        replace(from, from, text);
        endGroup();
        const int shift = from.line == to.line ? 1 : 0;
        anchor_ = {from.line, from.col + 1};
        cursor_ = {to.line, to.col + shift};
        undo_.back().anchorAfter = anchor_;
        undo_.back().cursorAfter = cursor_;
        return;
    }
    const std::u16string& current = line(cursor_.line);
    const auto col = static_cast<size_t>(cursor_.col);
    const char16_t next = col < current.size() ? current[col] : 0;
    const char16_t previous = col > 0 ? current[col - 1] : 0;
    if (!hasSelection() && next == ch && (ch == u')' || ch == u']' || ch == u'}' || (quote && previous != u'\\'))) {
        select({cursor_.line, cursor_.col + 1}, {cursor_.line, cursor_.col + 1});
        return;
    }
    if (ch == u'}' && !hasSelection() && indentColumns(cursor_.line) == -1 && cursor_.col == static_cast<int>(current.size()) && !current.empty()) {
        // Uma chaveta de fecho numa linha vazia alinha com a de abertura.
        int depth = 1;
        for (int i = cursor_.line - 1; i >= 0 && cursor_.line - i < 5000; --i) {
            const std::u16string& above = line(i);
            for (size_t k = above.size(); k-- > 0;) {
                if (above[k] == u'}') ++depth;
                else if (above[k] == u'{' && --depth == 0) {
                    const size_t first = above.find_first_not_of(u" \t");
                    replace({cursor_.line, 0}, cursor_, above.substr(0, first) + u"}");
                    return;
                }
            }
        }
    }
    const bool canPair = next == 0 || isSpace(next) || next == u')' || next == u']' || next == u'}' || next == u',' || next == u';' || next == u'>';
    const bool prose = languageName(*language_) == "Texto" || languageName(*language_) == "Markdown";
    const bool apostrophe = quote && (isWord(previous) || previous == ch || prose);
    if (closer && canPair && !apostrophe && !(quote && inStringOrComment(cursor_)) && !(ch == u'\'' && inStringOrComment(cursor_))) {
        const Position from = selectionStart();
        replace(from, selectionEnd(), std::u16string{ch, closer});
        select({from.line, from.col + 1}, {from.line, from.col + 1});
        undo_.back().anchorAfter = undo_.back().cursorAfter = cursor_;
        return;
    }
    replace(selectionStart(), selectionEnd(), text, true);
}

void Editor::newline() {
    const Position from = selectionStart();
    const std::u16string& current = line(from.line);
    const size_t first = std::min(current.find_first_not_of(u" \t"), static_cast<size_t>(from.col));
    std::u16string indentation = current.substr(0, first);
    size_t before = static_cast<size_t>(from.col);
    while (before > 0 && isSpace(current[before - 1])) --before;
    const char16_t previous = before > 0 ? current[before - 1] : 0;
    const Position to = selectionEnd();
    const std::u16string& lastLine = line(to.line);
    size_t after = static_cast<size_t>(to.col);
    while (after < lastLine.size() && isSpace(lastLine[after])) ++after;
    const char16_t next = after < lastLine.size() ? lastLine[after] : 0;

    if (before >= 3 && current.compare(before - 3, 3, u"/**") == 0 && next == 0 && lineComment(*language_) == "//") {
        replace(from, to, u"\n" + indentation + u" * \n" + indentation + u" */");
        const Position target{from.line + 1, static_cast<int>(indentation.size()) + 3};
        select(target, target);
        undo_.back().anchorAfter = undo_.back().cursorAfter = cursor_;
        return;
    }
    // Continua os comentários de documentação.
    if (first < current.size() && current[first] == u'*' && lineComment(*language_) == "//" && from.col > static_cast<int>(first)) {
        const bool closed = before >= 2 && current.compare(before - 2, 2, u"*/") == 0;
        if (closed && !indentation.empty() && indentation.back() == u' ') indentation.pop_back();
        replace(from, to, u"\n" + indentation + (closed ? u"" : u"* "));
        return;
    }
    const bool opens = previous == u'{' || previous == u'(' || previous == u'[' || (previous == u':' && lineComment(*language_) == "#");
    const bool closes = (previous == u'{' && next == u'}') || (previous == u'(' && next == u')') || (previous == u'[' && next == u']');
    const Position eaten{to.line, static_cast<int>(after)};
    if (opens && closes) {
        const std::u16string inner = indentation + indentUnit();
        replace(from, eaten, u"\n" + inner + u"\n" + indentation);
        const Position target{from.line + 1, static_cast<int>(inner.size())};
        select(target, target);
        undo_.back().anchorAfter = undo_.back().cursorAfter = cursor_;
        return;
    }
    if (opens) indentation += indentUnit();
    replace(from, next == 0 ? to : eaten, u"\n" + indentation);
}

void Editor::backspace(bool word) {
    if (hasSelection()) { replace(selectionStart(), selectionEnd(), u""); return; }
    const Position at = cursor_;
    const std::u16string& text = line(at.line);
    const auto col = static_cast<size_t>(at.col);
    if (!word && col > 0 && col < text.size() && closerOf(text[col - 1]) == text[col] && closerOf(text[col - 1]) != 0) {
        replace({at.line, at.col - 1}, {at.line, at.col + 1}, u"");
        return;
    }
    if (!word && col > 1 && text.find_first_not_of(u' ') >= col) {
        // Na indentação apaga um nível inteiro.
        const int remove = (at.col - 1) % tabSize_ + 1;
        replace({at.line, at.col - remove}, at, u"", true);
        return;
    }
    moveHorizontally(-1, word, false);
    const Position from = cursor_;
    cursor_ = anchor_ = at;
    mergeTyping_ = !undo_.empty() && !undo_.back().edits.empty() && undo_.back().edits.back().inserted.empty() && undo_.back().cursorAfter == at;
    replace(from, at, u"", true);
}

void Editor::deleteForward(bool word) {
    if (hasSelection()) { replace(selectionStart(), selectionEnd(), u""); return; }
    const Position at = cursor_;
    moveHorizontally(1, word, false);
    const Position to = cursor_;
    cursor_ = anchor_ = at;
    replace(at, to, u"", true);
}

void Editor::indent(bool outdent) {
    if (!hasSelection() && !outdent) {
        const std::u16string unit = indentUnit();
        const int column = visualColumn(cursor_.line, 0, cursor_.col);
        replace(cursor_, cursor_, unit == u"\t" ? unit : std::u16string(static_cast<size_t>(tabSize_ - column % tabSize_), u' '));
        return;
    }
    const auto [first, last] = selectedLines();
    const std::u16string unit = indentUnit();
    Position anchor = anchor_, cursor = cursor_;
    beginGroup();
    for (int i = first; i <= last; ++i) {
        const std::u16string& text = line(i);
        int delta;
        if (outdent) {
            int remove = 0;
            if (!text.empty() && text[0] == u'\t') remove = 1;
            else while (remove < tabSize_ && remove < static_cast<int>(text.size()) && text[static_cast<size_t>(remove)] == u' ') ++remove;
            if (remove == 0) continue;
            replace({i, 0}, {i, remove}, u"");
            delta = -remove;
        } else {
            if (text.empty()) continue;
            replace({i, 0}, {i, 0}, unit);
            delta = static_cast<int>(unit.size());
        }
        for (Position* position : {&anchor, &cursor}) if (position->line == i && position->col > 0) position->col = std::max(0, position->col + delta);
    }
    endGroup();
    select(anchor, cursor);
    if (!undo_.empty()) { undo_.back().anchorAfter = anchor_; undo_.back().cursorAfter = cursor_; }
}

void Editor::toggleLineComment() {
    const std::u16string marker = toUtf16(lineComment(*language_));
    if (marker.empty()) { toggleBlockComment(); return; }
    const auto [first, last] = selectedLines();
    size_t column = std::u16string::npos;
    bool all = true;
    for (int i = first; i <= last; ++i) {
        const size_t start = line(i).find_first_not_of(u" \t");
        if (start == std::u16string::npos) continue;
        column = std::min(column, start);
        if (line(i).compare(start, marker.size(), marker) != 0) all = false;
    }
    if (column == std::u16string::npos) return;
    Position anchor = anchor_, cursor = cursor_;
    beginGroup();
    for (int i = first; i <= last; ++i) {
        const size_t start = line(i).find_first_not_of(u" \t");
        if (start == std::u16string::npos) continue;
        int at, delta;
        if (all) {
            at = static_cast<int>(start);
            int size = static_cast<int>(marker.size());
            if (start + marker.size() < line(i).size() && line(i)[start + marker.size()] == u' ') ++size;
            replace({i, at}, {i, at + size}, u"");
            delta = -size;
        } else {
            at = static_cast<int>(column);
            replace({i, at}, {i, at}, marker + u" ");
            delta = static_cast<int>(marker.size()) + 1;
        }
        for (Position* position : {&anchor, &cursor}) if (position->line == i && position->col > at) position->col = std::max(at, position->col + delta);
    }
    endGroup();
    select(anchor, cursor);
    if (!undo_.empty()) { undo_.back().anchorAfter = anchor_; undo_.back().cursorAfter = cursor_; }
}

void Editor::toggleBlockComment() {
    const std::u16string open = toUtf16(blockCommentOpen(*language_)), close = toUtf16(blockCommentClose(*language_));
    if (open.empty()) { if (!lineComment(*language_).empty()) toggleLineComment(); return; }
    Position from = selectionStart(), to = selectionEnd();
    if (from == to) { from.col = 0; const size_t first = line(from.line).find_first_not_of(u" \t"); if (first != std::u16string::npos) from.col = static_cast<int>(first); to.col = static_cast<int>(line(to.line).size()); }
    const std::u16string text = textBetween(from, to);
    if (text.size() >= open.size() + close.size() && text.starts_with(open) && text.ends_with(close)) {
        std::u16string inner = text.substr(open.size(), text.size() - open.size() - close.size());
        if (inner.size() >= 2 && inner.front() == u' ' && inner.back() == u' ') inner = inner.substr(1, inner.size() - 2);
        replace(from, to, inner);
    } else {
        replace(from, to, open + u" " + text + u" " + close);
    }
    select(from, cursor_);
}

void Editor::duplicateLines() {
    const auto [first, last] = selectedLines();
    const Position anchor = anchor_, cursor = cursor_;
    const int count = last - first + 1;
    const Position lineEnd{last, static_cast<int>(line(last).size())};
    const std::u16string text = textBetween({first, 0}, lineEnd);
    replace(lineEnd, lineEnd, u"\n" + text);
    select({anchor.line + count, anchor.col}, {cursor.line + count, cursor.col});
}

void Editor::deleteLines() {
    const auto [first, last] = selectedLines();
    const int column = cursor_.col;
    if (last + 1 < lineCount()) replace({first, 0}, {last + 1, 0}, u"");
    else if (first > 0) replace({first - 1, static_cast<int>(line(first - 1).size())}, end(), u"");
    else replace({0, 0}, end(), u"");
    const Position target{std::min(first, lineCount() - 1), column};
    select(target, target);
}

void Editor::moveLines(int direction) {
    const auto [first, last] = selectedLines();
    if (direction < 0 ? first == 0 : last + 1 >= lineCount()) return;
    const Position anchor = anchor_, cursor = cursor_;
    const int top = direction < 0 ? first - 1 : first, bottom = direction < 0 ? last : last + 1;
    const std::u16string moved = textBetween({first, 0}, {last, static_cast<int>(line(last).size())});
    const std::u16string other = line(direction < 0 ? first - 1 : last + 1);
    replace({top, 0}, {bottom, static_cast<int>(line(bottom).size())}, direction < 0 ? moved + u"\n" + other : other + u"\n" + moved);
    select({anchor.line + direction, anchor.col}, {cursor.line + direction, cursor.col});
    undo_.back().anchorAfter = anchor_;
    undo_.back().cursorAfter = cursor_;
}

void Editor::joinLines() {
    auto [first, last] = selectedLines();
    if (first == last) ++last;
    if (last >= lineCount()) return;
    beginGroup();
    for (int i = first; i < last; ++i) {
        const std::u16string& next = line(first + 1);
        const size_t start = std::min(next.find_first_not_of(u" \t"), next.size());
        const std::u16string& current = line(first);
        size_t size = current.size();
        while (size > 0 && isSpace(current[size - 1])) --size;
        replace({first, static_cast<int>(size)}, {first + 1, static_cast<int>(start)}, size > 0 && start < next.size() ? u" " : u"");
    }
    endGroup();
}

// ---------------------------------------------------------------- realce

void Editor::ensureHighlighted(int upTo) {
    for (; validLines_ <= upTo; ++validLines_) {
        Line& current = lines_[static_cast<size_t>(validLines_)];
        const LineState state = validLines_ == 0 ? 0 : lines_[static_cast<size_t>(validLines_) - 1].stateOut;
        if (current.fresh && current.stateIn == state) continue;
        current.stateIn = state;
        current.stateOut = highlight(*language_, current.text, state, current.spans);
        current.fresh = true;
    }
}

const std::vector<Span>& Editor::spans(int index) {
    Line& current = lines_[static_cast<size_t>(index)];
    if (validLines_ > index && current.fresh) return current.spans;
    validLines_ = std::min(validLines_, index);
    // Recuar até onde o estado é conhecido; as linhas intactas são só confirmadas.
    int from = validLines_;
    while (from > 0 && !lines_[static_cast<size_t>(from) - 1].fresh) --from;
    validLines_ = from;
    ensureHighlighted(index);
    return current.spans;
}

bool Editor::matchingBracket(Position& open, Position& close) {
    const auto plain = [&](Position at) {
        for (const Span& span : spans(at.line)) {
            if (span.start > at.col) break;
            if (at.col < span.end) return span.kind != Token::String && span.kind != Token::Character && span.kind != Token::Comment && span.kind != Token::DocComment;
        }
        return true;
    };
    constexpr std::u16string_view brackets = u"()[]{}";
    for (const int col : {cursor_.col, cursor_.col - 1}) {
        const std::u16string& text = line(cursor_.line);
        if (col < 0 || col >= static_cast<int>(text.size())) continue;
        const size_t kind = brackets.find(text[static_cast<size_t>(col)]);
        if (kind == std::u16string_view::npos || !plain({cursor_.line, col})) continue;
        const bool forward = kind % 2 == 0;
        const char16_t self = brackets[kind], other = brackets[kind ^ 1];
        int depth = 0;
        for (int i = cursor_.line; i >= 0 && i < lineCount() && std::abs(i - cursor_.line) < 3000; i += forward ? 1 : -1) {
            const std::u16string& scanned = line(i);
            int k = i == cursor_.line ? col : forward ? 0 : static_cast<int>(scanned.size()) - 1;
            for (; k >= 0 && k < static_cast<int>(scanned.size()); k += forward ? 1 : -1) {
                const char16_t ch = scanned[static_cast<size_t>(k)];
                if ((ch != self && ch != other) || !plain({i, k})) continue;
                depth += ch == self ? 1 : -1;
                if (depth == 0) {
                    open = forward ? Position{cursor_.line, col} : Position{i, k};
                    close = forward ? Position{i, k} : Position{cursor_.line, col};
                    return true;
                }
            }
        }
    }
    return false;
}

// ---------------------------------------------------------------- linhas visuais

int Editor::visualColumn(int index, int from, int col) const {
    const std::u16string& text = line(index);
    int column = 0;
    for (auto at = static_cast<size_t>(from); at < std::min(static_cast<size_t>(col), text.size());) {
        if (text[at] == u'\t') { column += tabSize_ - column % tabSize_; ++at; continue; }
        size_t length;
        column += cellWidth(codePointAt(text, at, length));
        at += length;
    }
    return column;
}

int Editor::columnAt(int index, int from, int to, int visual) const {
    const std::u16string& text = line(index);
    int column = 0;
    auto at = static_cast<size_t>(from);
    const auto limit = std::min(static_cast<size_t>(std::max(from, to)), text.size());
    while (at < limit) {
        size_t length = 1;
        const int width = text[at] == u'\t' ? tabSize_ - column % tabSize_ : cellWidth(codePointAt(text, at, length));
        if (width > 0 && column + (width + 1) / 2 > visual) break;
        column += width;
        at += length;
    }
    return static_cast<int>(at);
}

std::vector<int> Editor::wrapStarts(int index) const {
    std::vector<int> starts{0};
    if (wrapColumns_ <= 0) return starts;
    const std::u16string& text = line(index);
    int column = 0;
    size_t wordStart = 0;
    for (size_t at = 0; at < text.size();) {
        size_t length = 1;
        const int width = text[at] == u'\t' ? tabSize_ - column % tabSize_ : cellWidth(codePointAt(text, at, length));
        if (column + width > wrapColumns_ && at > static_cast<size_t>(starts.back())) {
            const auto start = static_cast<int>(wordStart > static_cast<size_t>(starts.back()) ? wordStart : at);
            starts.push_back(start);
            column = visualColumn(index, start, static_cast<int>(at));
        }
        if (isSpace(text[at])) wordStart = at + 1;
        column += width;
        at += length;
    }
    return starts;
}

void Editor::rewrap(Line& target) {
    // O caso normal (cabe na largura) evita percorrer a linha.
    if (wrapColumns_ <= 0 || (target.text.size() * 2 <= static_cast<size_t>(wrapColumns_) && target.text.find(u'\t') == std::u16string::npos)) { target.rows = 1; return; }
    target.rows = 0;  // calculado quando for preciso
}

void Editor::rewrapAll() { for (Line& target : lines_) rewrap(target); }

void Editor::setWrapColumns(int columns) {
    columns = columns <= 0 ? 0 : std::max(8, columns);
    if (columns == wrapColumns_) return;
    wrapColumns_ = columns;
    rewrapAll();
}

int Editor::rowCount() const { return rowOfLine(lineCount()); }

int Editor::rowOfLine(int index) const {
    int rows = 0;
    for (int i = 0; i < index; ++i) {
        const Line& current = lines_[static_cast<size_t>(i)];
        if (current.hidden) continue;
        if (current.rows == 0) const_cast<Line&>(current).rows = static_cast<int>(wrapStarts(i).size());
        rows += current.rows;
    }
    return rows;
}

std::pair<int, int> Editor::lineAtRow(int row) const {
    int last = 0;
    for (int i = 0; i < lineCount(); ++i) {
        const Line& current = lines_[static_cast<size_t>(i)];
        if (current.hidden) continue;
        if (current.rows == 0) const_cast<Line&>(current).rows = static_cast<int>(wrapStarts(i).size());
        if (row < current.rows) return {i, std::max(0, row)};
        row -= current.rows;
        last = i;
    }
    return {last, std::max(0, lines_[static_cast<size_t>(last)].rows - 1)};
}

int Editor::foldEnd(int index) const {
    const int base = indentColumns(index);
    if (base < 0) return index;
    int last = index;
    for (int i = index + 1; i < lineCount(); ++i) {
        const int columns = indentColumns(i);
        if (columns < 0) continue;
        if (columns <= base) break;
        last = i;
    }
    return last;
}

bool Editor::foldable(int index) const {
    const int base = indentColumns(index);
    if (base < 0) return false;
    for (int i = index + 1; i < lineCount(); ++i) {
        const int columns = indentColumns(i);
        if (columns >= 0) return columns > base;
    }
    return false;
}

void Editor::toggleFold(int index) {
    if (index < 0 || index >= lineCount()) return;
    Line& header = lines_[static_cast<size_t>(index)];
    const int last = foldEnd(index);
    if (!header.folded && last == index) return;
    header.folded = !header.folded;
    // Recalcula o que está escondido, respeitando as dobras interiores.
    int hiddenUntil = -1;
    for (int i = 0; i < lineCount(); ++i) {
        Line& current = lines_[static_cast<size_t>(i)];
        current.hidden = i <= hiddenUntil;
        if (current.folded) hiddenUntil = std::max(hiddenUntil, foldEnd(i));
    }
    if (lines_[static_cast<size_t>(cursor_.line)].hidden) {
        cursor_ = anchor_ = {index, static_cast<int>(line(index).size())};
        preferredColumn_ = -1;
    }
}

void Editor::unfoldAround(int from, int to) {
    bool any = false;
    for (const Line& current : lines_) if (current.folded) { any = true; break; }
    if (!any) return;
    for (int i = 0; i <= to && i < lineCount(); ++i) {
        if (lines_[static_cast<size_t>(i)].folded && foldEnd(i) >= from) lines_[static_cast<size_t>(i)].folded = false;
    }
    int hiddenUntil = -1;
    for (int i = 0; i < lineCount(); ++i) {
        Line& current = lines_[static_cast<size_t>(i)];
        current.hidden = i <= hiddenUntil;
        if (current.folded) hiddenUntil = std::max(hiddenUntil, foldEnd(i));
    }
}

// ---------------------------------------------------------------- autocompletar

std::string Editor::completionPrefix() const {
    const std::u16string& text = line(cursor_.line);
    auto from = static_cast<size_t>(cursor_.col);
    const bool xml = languageName(*language_) == "XML";
    while (from > 0 && (isWord(text[from - 1]) || (xml && (text[from - 1] == u':' || text[from - 1] == u'-')))) --from;
    if (from < text.size() && text[from] >= u'0' && text[from] <= u'9') return {};
    return toUtf8(std::u16string_view(text).substr(from, static_cast<size_t>(cursor_.col) - from));
}

std::vector<Completion> Editor::complete(size_t limit) const {
    using Kind = Completion::Kind;
    const std::string prefix = completionPrefix();
    const std::u16string& current = line(cursor_.line);
    const int start = cursor_.col - static_cast<int>(toUtf16(prefix).size());
    const bool member = start > 0 && current[static_cast<size_t>(start) - 1] == u'.';
    if (prefix.empty() && !member) return {};
    // Dentro de texto ou comentários não se sugere nada, exceto em XML, onde os atributos são texto.
    if (const_cast<Editor*>(this)->inStringOrComment({cursor_.line, cursor_.col}) && languageName(*language_) != "XML") return {};

    std::unordered_map<std::string, Completion> found;
    const auto offer = [&](std::string_view label, Kind kind, std::string_view detail, int bonus) {
        if (label == prefix && kind != Kind::Snippet) return;
        const int score = match(label, prefix);
        if (score < 0) return;
        const auto used = accepted_.find(std::string(label));
        const int total = score + bonus + (used == accepted_.end() ? 0 : std::min(used->second * 10, 60));
        std::string key = kind == Kind::Snippet ? "\x01" + std::string(label) : std::string(label);
        auto [entry, fresh] = found.try_emplace(std::move(key), Completion{kind, std::string(label), std::string(detail), total});
        if (!fresh && total > entry->second.score) {
            entry->second.score = total;
            if (entry->second.detail.empty()) entry->second.detail = detail;
            if (kind != Kind::Variable) entry->second.kind = kind;
        }
    };
    if (!member) {
        for (const Snippet& snippet : snippets(*language_)) offer(snippet.label, Kind::Snippet, snippet.detail, 6);
        split(keywords(*language_), [&](std::string_view word) { offer(word, Kind::Keyword, "", 8); });
        split(libraryTypes(*language_), [&](std::string_view word) { offer(word, Kind::Type, "", 2); });
    }
    split(libraryMembers(*language_), [&](std::string_view word) { offer(word, Kind::Function, "", member ? 14 : 0); });
    if (symbols_) symbols_->each([&](const std::string& path, const std::string& name, Kind kind) {
        offer(name, kind, std::string_view(path).substr(path.find_last_of('/') + 1), 10);
    });
    std::string word;
    for (int i = std::max(0, cursor_.line - 5000); i < std::min(lineCount(), cursor_.line + 5000); ++i) {
        const std::u16string& text = line(i);
        const int near = std::max(0, 20 - std::abs(i - cursor_.line) / 8);
        eachWord(text, [&](size_t from, size_t to) {
            if (to - from < 2 || to - from > 80 || (i == cursor_.line && static_cast<int>(from) == start)) return;
            word.clear();
            bool ascii = true;
            for (size_t k = from; k < to; ++k) { if (text[k] >= 0x80) ascii = false; word += static_cast<char>(text[k]); }
            if (!ascii) word = toUtf8(std::u16string_view(text).substr(from, to - from));
            const Kind kind = kindOf(text, from, to);
            const bool afterDot = from > 0 && text[from - 1] == u'.';
            offer(word, kind, "", 12 + near + (member && afterDot ? 12 : 0));
        });
    }
    std::vector<Completion> result;
    result.reserve(found.size());
    for (auto& [label, item] : found) result.push_back(std::move(item));
    const auto better = [](const Completion& left, const Completion& right) {
        return left.score != right.score ? left.score > right.score : left.label.size() != right.label.size() ? left.label.size() < right.label.size() : left.label < right.label;
    };
    const size_t count = std::min(limit, result.size());
    std::partial_sort(result.begin(), result.begin() + static_cast<ptrdiff_t>(count), result.end(), better);
    result.resize(count);
    return result;
}

void Editor::accept(const Completion& completion) {
    ++accepted_[completion.label];
    const int size = static_cast<int>(toUtf16(completionPrefix()).size());
    const Position from{cursor_.line, cursor_.col - size};
    const std::u16string& text = line(cursor_.line);
    if (completion.kind == Completion::Kind::Snippet) {
        for (const Snippet& snippet : snippets(*language_)) {
            if (completion.label != snippet.label) continue;
            const std::u16string indentation = text.substr(0, std::min(text.find_first_not_of(u" \t"), static_cast<size_t>(from.col)));
            const std::u16string unit = indentUnit();
            const std::u16string source = toUtf16(snippet.body);
            std::u16string body;
            Position target = from;
            int row = from.line, column = from.col;
            for (size_t i = 0; i < source.size(); ++i) {
                if (source.compare(i, 2, u"$0") == 0) { target = {row, column}; ++i; continue; }
                if (source[i] == u'\n') {
                    body += u'\n';
                    body += indentation;
                    ++row;
                    column = static_cast<int>(indentation.size());
                    // Os corpos usam quatro espaços por nível; aqui passam à indentação do ficheiro.
                    while (source.compare(i + 1, 4, u"    ") == 0) { body += unit; column += static_cast<int>(unit.size()); i += 4; }
                    continue;
                }
                body += source[i];
                ++column;
            }
            replace(from, cursor_, body);
            select(target, target);
            undo_.back().anchorAfter = undo_.back().cursorAfter = cursor_;
            return;
        }
    }
    const bool call = completion.kind == Completion::Kind::Function && !(static_cast<size_t>(cursor_.col) < text.size() && text[static_cast<size_t>(cursor_.col)] == u'(') &&
        lineComment(*language_) != "" && languageName(*language_) != "Shell" && languageName(*language_) != "Groovy";
    replace(from, cursor_, toUtf16(completion.label) + (call ? u"()" : u""));
    if (call) {
        select({cursor_.line, cursor_.col - 1}, {cursor_.line, cursor_.col - 1});
        undo_.back().anchorAfter = undo_.back().cursorAfter = cursor_;
    }
}

std::vector<std::pair<int, std::string>> Editor::outline() const {
    std::vector<std::pair<int, std::string>> result;
    for (int i = 0; i < lineCount() && result.size() < 2000; ++i) {
        const std::u16string& text = line(i);
        std::u16string_view previous;
        bool done = false;
        eachWord(text, [&](size_t from, size_t to) {
            const auto word = std::u16string_view(text).substr(from, to - from);
            if (!done && (previous == u"fun" || previous == u"class" || previous == u"interface" || previous == u"object" || previous == u"def" ||
                          previous == u"function" || previous == u"func" || previous == u"fn" || previous == u"struct" || previous == u"enum")) {
                if (word != u"class") { result.emplace_back(i, toUtf8(word)); done = true; }
            }
            previous = word;
        });
    }
    return result;
}

}  // namespace amatch::editor
