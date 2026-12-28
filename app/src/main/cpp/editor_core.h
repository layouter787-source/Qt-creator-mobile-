// Motor do editor de código: texto por linhas, cursor, seleção, anular/refazer, edição inteligente,
// dobragem, quebra de linha visual, realce incremental e autocompletar. Sem JNI; testado no host.
// Uma instância pertence a uma só thread (a da interface).
#pragma once

#include <algorithm>
#include <compare>
#include <cstdint>
#include <memory>
#include <mutex>
#include <string>
#include <string_view>
#include <unordered_map>
#include <vector>

#include "highlighter.h"

namespace amatch::editor {

struct Position {
    int line = 0, col = 0;  // coluna em unidades UTF-16, como no Android
    auto operator<=>(const Position&) const = default;
};

struct Completion {
    enum class Kind { Keyword, Function, Type, Variable, Snippet };
    Kind kind;
    std::string label, detail;
    int score;
};

/** Símbolos dos outros ficheiros do projeto, partilhados pelos editores abertos. Thread-safe. */
class SymbolIndex {
public:
    void update(const std::string& path, std::u16string_view text, const Language& language);
    void remove(const std::string& path);
    void clear();
    template <typename Visit> void each(Visit visit) const {
        std::lock_guard<std::mutex> lock(mutex_);
        for (const auto& [path, symbols] : files_) for (const auto& [name, kind] : symbols) visit(path, name, kind);
    }
private:
    mutable std::mutex mutex_;
    std::unordered_map<std::string, std::vector<std::pair<std::string, Completion::Kind>>> files_;
};

class Editor {
public:
    explicit Editor(std::shared_ptr<const SymbolIndex> symbols = nullptr);

    void setText(std::u16string_view text, std::string_view fileName);
    std::u16string text() const { return textBetween({0, 0}, end()); }
    std::u16string textBetween(Position from, Position to) const;
    void setTabSize(int size) { tabSize_ = size < 1 ? 1 : size > 16 ? 16 : size; rewrapAll(); }

    int lineCount() const { return static_cast<int>(lines_.size()); }
    const std::u16string& line(int index) const { return lines_[static_cast<size_t>(index)].text; }
    const std::vector<Span>& spans(int index);
    uint64_t revision() const { return revision_; }
    const Language& language() const { return *language_; }
    int offset(Position position) const;
    Position position(int offset) const;
    int length() const { return length_; }
    int maxColumns() const;

    Position cursor() const { return cursor_; }
    Position anchor() const { return anchor_; }
    Position selectionStart() const { return std::min(cursor_, anchor_); }
    Position selectionEnd() const { return std::max(cursor_, anchor_); }
    bool hasSelection() const { return cursor_ != anchor_; }
    std::u16string selectedText() const { return textBetween(selectionStart(), selectionEnd()); }
    void select(Position anchor, Position cursor);
    void selectAll() { select({0, 0}, end()); }
    void selectLine();
    void selectWord(Position at);
    /** Movimento do cursor em linhas visuais, com a coluna preferida preservada. */
    void moveVertically(int rows, bool extend);
    void moveHorizontally(int direction, bool byWord, bool extend);
    void moveToLineEdge(bool end, bool extend);

    /** Substitui um intervalo. `typing` junta edições seguidas num só passo de anular. */
    void replace(Position from, Position to, std::u16string_view text, bool typing = false);
    void insert(std::u16string_view text) { replace(selectionStart(), selectionEnd(), text); }
    /** Texto vindo do teclado: fecha parênteses e aspas, indenta e salta por cima do que já existe. */
    void type(std::u16string_view text);
    void newline();
    void backspace(bool word = false);
    void deleteForward(bool word = false);
    void indent(bool outdent);
    void toggleLineComment();
    void toggleBlockComment();
    void duplicateLines();
    void deleteLines();
    void moveLines(int direction);
    void joinLines();
    void beginGroup() { ++groupDepth_; if (groupDepth_ == 1) groupOpen_ = false; }
    void endGroup() { if (groupDepth_ > 0 && --groupDepth_ == 0) { groupOpen_ = false; mergeTyping_ = false; } }
    bool undo();
    bool redo();
    bool canUndo() const { return !undo_.empty(); }
    bool canRedo() const { return !redo_.empty(); }

    /** Posição do parêntese correspondente ao que está junto ao cursor; {-1,-1} se não houver. */
    bool matchingBracket(Position& open, Position& close);

    // Linhas visuais: consideram quebra automática e dobras.
    void setWrapColumns(int columns);
    int rowCount() const;
    int rowOfLine(int line) const;
    /** Linha do documento e índice da parte dela mostrada numa linha visual. */
    std::pair<int, int> lineAtRow(int row) const;
    std::vector<int> wrapStarts(int line) const;
    int visualColumn(int line, int from, int col) const;
    int columnAt(int line, int from, int to, int visual) const;
    bool foldable(int line) const;
    bool folded(int line) const { return lines_[static_cast<size_t>(line)].folded; }
    void toggleFold(int line);
    /** Primeira linha não escondida por dobras a partir de `line`, ou lineCount(). */
    int nextVisible(int line) const { while (line < lineCount() && lines_[static_cast<size_t>(line)].hidden) ++line; return line; }

    std::string completionPrefix() const;
    std::vector<Completion> complete(size_t limit) const;
    /** Aplica a sugestão; as escolhidas antes sobem na lista. */
    void accept(const Completion& completion);
    std::vector<std::pair<int, std::string>> outline() const;

private:
    struct Line {
        std::u16string text;
        std::vector<Span> spans;
        LineState stateIn = 0, stateOut = 0;
        bool fresh = false;  // spans correspondem ao texto e a stateIn
        bool folded = false, hidden = false;
        int rows = 1;
    };
    struct Edit { Position start; std::u16string removed, inserted; };
    struct Step {
        std::vector<Edit> edits;
        Position anchorBefore, cursorBefore, anchorAfter, cursorAfter;
        size_t units = 0;
    };

    Position end() const { return {lineCount() - 1, static_cast<int>(lines_.back().text.size())}; }
    Position clamp(Position position) const;
    Position apply(Position from, Position to, std::u16string_view text);
    void record(Edit edit, bool typing);
    void trimHistory();
    void rewrap(Line& line);
    void rewrapAll();
    void unfoldAround(int from, int to);
    int foldEnd(int line) const;
    int indentColumns(int line) const;
    std::u16string indentUnit() const;
    std::pair<int, int> selectedLines() const;
    bool inStringOrComment(Position at);
    void ensureHighlighted(int upTo);

    std::vector<Line> lines_;
    std::shared_ptr<const SymbolIndex> symbols_;
    const Language* language_;
    int length_ = 0;
    int validLines_ = 0;  // o estado inicial das linhas anteriores a esta é o correto
    uint64_t revision_ = 0;
    int tabSize_ = 4, wrapColumns_ = 0;
    int preferredColumn_ = -1;
    Position cursor_, anchor_;
    std::vector<Step> undo_, redo_;
    size_t undoUnits_ = 0;
    int groupDepth_ = 0;
    bool groupOpen_ = false, mergeTyping_ = false;
    std::unordered_map<std::string, int> accepted_;
};

}  // namespace amatch::editor
