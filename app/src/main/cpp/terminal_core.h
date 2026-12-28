// Motor do terminal da AMATCH Studio Code: interpreta a saída VT/xterm e mantém o ecrã.
// Sem JNI nem Android; é compilado e testado no host. Não é thread-safe: a ponte JNI protege-o.
#pragma once

#include <cstdint>
#include <deque>
#include <string>
#include <string_view>
#include <unordered_map>
#include <utility>
#include <vector>

namespace amatch::term {

enum Attr : uint16_t {
    kBold = 1, kDim = 2, kItalic = 4, kUnderline = 8, kBlink = 16, kInverse = 32, kHidden = 64, kStrike = 128,
    kWide = 256,      // primeira metade de um carácter de duas colunas
    kWideTail = 512,  // segunda metade
    kPad = 1024,      // coluna deixada vazia porque um carácter largo passou para a linha seguinte
};

// Cor: 0 = predefinida; 0x01xxxxxx = índice da paleta; 0x02rrggbb = cor direta.
using Color = uint32_t;
constexpr Color kDefaultColor = 0;
constexpr Color indexed(int index) { return 0x01000000u | static_cast<uint32_t>(index); }
constexpr Color rgb(uint32_t value) { return 0x02000000u | (value & 0xffffffu); }

constexpr uint32_t kGraphemeBit = 0x80000000u;

struct Cell {
    uint32_t text = 0;  // ponto de código, 0 = vazio, ou kGraphemeBit | índice na tabela de grafemas
    Color fg = kDefaultColor;
    Color bg = kDefaultColor;
    uint16_t attr = 0;
    uint16_t link = 0;
};

struct Row {
    std::vector<Cell> cells;
    bool wrapped = false;  // continua na linha seguinte
};

struct Cursor { int row = 0, col = 0; };

enum class EventType { Title = 1, Bell = 2, Clipboard = 3, OpenUrl = 4 };
struct Event { EventType type; std::string text; };

enum Modifier { kShift = 1, kAlt = 2, kCtrl = 4 };
enum class Key {
    Up = 1, Down, Right, Left, Home, End, PageUp, PageDown, Insert, Delete, Enter, Tab, Backspace, Escape,
    F1 = 20, F12 = 31,
};
enum class MouseAction { Press = 0, Release = 1, Move = 2, WheelUp = 3, WheelDown = 4 };

int charWidth(char32_t cp);

class Terminal {
public:
    Terminal(int rows, int cols, size_t scrollbackLimit = 10000);

    void feed(const uint8_t* data, size_t size);
    void feed(std::string_view text) { feed(reinterpret_cast<const uint8_t*>(text.data()), text.size()); }
    void resize(int rows, int cols);
    /** Apaga o histórico e tudo o que está acima da linha do cursor. */
    void clearHistory();
    void setDefaultColors(uint32_t foreground, uint32_t background) { defaultFg_ = foreground; defaultBg_ = background; }

    int rows() const { return rows_; }
    int cols() const { return cols_; }
    Cursor cursor() const { return cursor_; }
    bool cursorVisible() const { return cursorVisible_; }
    int cursorShape() const { return cursorShape_; }  // DECSCUSR 0..6
    bool altScreen() const { return alt_; }
    bool synchronizedOutput() const { return synchronized_; }
    bool bracketedPaste() const { return bracketedPaste_; }
    bool applicationCursor() const { return appCursor_; }
    int mouseMode() const { return mouseMode_; }
    bool alternateScroll() const { return alternateScroll_; }
    int keyboardFlags() const { return keyboardStack_[alt_].back(); }

    // Linhas absolutas: não mudam de número quando o ecrã rola, até serem descartadas.
    int64_t firstLine() const { return dropped_; }
    int64_t screenTop() const { return dropped_ + static_cast<int64_t>(history().size()); }
    int64_t endLine() const { return screenTop() + rows_; }
    const Row* line(int64_t index) const;
    std::string lineText(int64_t index) const;
    /** Texto entre duas posições (coluna final exclusiva), juntando as linhas partidas só pela largura. */
    std::string text(int64_t startLine, int startCol, int64_t endLine, int endCol) const;
    std::string cellText(const Cell& cell) const;
    const std::u32string* grapheme(uint32_t text) const;
    const std::string* link(uint16_t id) const;

    std::string takeResponses() { return std::exchange(responses_, {}); }
    std::vector<Event> takeEvents() { return std::exchange(events_, {}); }

    std::string encodeKey(Key key, int modifiers) const;
    std::string encodeChar(char32_t cp, int modifiers) const;
    std::string encodePaste(std::string_view text) const;
    std::string encodeMouse(MouseAction action, int button, int row, int col, int modifiers) const;
    std::string encodeFocus(bool focused) const;

private:
    enum class State { Ground, Escape, EscapeIntermediate, Csi, CsiIgnore, Osc, OscEscape, Dcs, DcsEscape, Ignore, IgnoreEscape };
    struct SavedCursor {
        Cursor cursor; Cell pen; bool origin = false, pendingWrap = false; bool graphics[2] = {false, false}; int shift = 0;
    };

    const std::deque<Row>& history() const { return alt_ ? noHistory_ : scrollback_; }
    std::vector<Row>& screen() { return screens_[alt_]; }
    const std::vector<Row>& screen() const { return screens_[alt_]; }
    Row blankRow() const;
    Cell blankCell() const { Cell cell; cell.bg = pen_.bg; return cell; }

    void byte(uint8_t value);
    void control(uint8_t value);
    void escape(uint8_t value);
    void csi(char final);
    void osc();
    void dcs();
    void sgr();
    void setMode(int mode, bool on);
    int modeState(int mode) const;
    void requestMode(int mode, bool isPrivate);

    void print(char32_t cp);
    bool combine(char32_t cp);
    void lineFeed();
    void reverseLineFeed();
    void scrollUp(int top, int bottom, int count);
    void scrollDown(int top, int bottom, int count);
    void erase(int row, int from, int to);
    void eraseDisplay(int mode);
    void clearWideAt(int row, int col);
    void moveTo(int row, int col);
    void switchScreen(bool alt, bool clear);
    void saveCursor();
    void restoreCursor();
    void reset(bool full);
    void pushHistory(Row row);
    void resetTabs();
    void reflow(int rows, int cols);
    int param(size_t index, int fallback) const;
    uint16_t internLink(const std::string& url);

    int rows_, cols_;
    size_t scrollbackLimit_;
    std::vector<Row> screens_[2];
    std::deque<Row> scrollback_;
    std::deque<Row> noHistory_;
    int64_t dropped_ = 0;
    bool alt_ = false;

    Cursor cursor_;
    Cell pen_;
    bool pendingWrap_ = false;
    int top_ = 0, bottom_ = 0;
    bool origin_ = false, autoWrap_ = true, insert_ = false, newLine_ = false;
    bool graphics_[2] = {false, false};
    int shift_ = 0;
    SavedCursor saved_[2];
    std::vector<bool> tabs_;
    char32_t lastPrinted_ = 0;
    bool joinNext_ = false;

    bool cursorVisible_ = true, appCursor_ = false, bracketedPaste_ = false, synchronized_ = false;
    bool focusEvents_ = false, sgrMouse_ = false, alternateScroll_ = true;
    int mouseMode_ = 0;
    int cursorShape_ = 0;
    std::vector<int> keyboardStack_[2] = {{0}, {0}};
    uint32_t defaultFg_ = 0xd7dce5, defaultBg_ = 0x111318;

    State state_ = State::Ground;
    char prefix_ = 0;
    std::string intermediates_;
    std::vector<int> params_;      // -1 = omitido
    std::vector<bool> subparam_;   // params_[i] veio depois de ':'
    std::string string_;
    bool stringOverflow_ = false;
    char32_t utf8_ = 0;
    int utf8Left_ = 0;
    char32_t utf8Min_ = 0;

    std::vector<std::u32string> graphemes_;
    std::unordered_map<std::u32string, uint32_t> graphemeIds_;
    std::vector<std::string> links_;
    std::unordered_map<std::string, uint16_t> linkIds_;
    std::string responses_;
    std::vector<Event> events_;
};

}  // namespace amatch::term
