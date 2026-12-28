#include "terminal_core.h"

#include <algorithm>
#include <array>
#include <cstdio>

#include "terminal_width.h"

namespace amatch::term {
namespace {

constexpr int kMaxParams = 32;
constexpr size_t kMaxString = 1024 * 1024;
constexpr size_t kMaxGraphemes = 1 << 16;
constexpr size_t kMaxClusterLength = 16;
constexpr size_t kMaxKeyboardStack = 16;

template <size_t N>
bool contains(const Range (&ranges)[N], char32_t cp) {
    const Range* found = std::lower_bound(std::begin(ranges), std::end(ranges), cp,
                                          [](const Range& range, char32_t value) { return range.last < value; });
    return found != std::end(ranges) && cp >= found->first;
}

void appendUtf8(std::string& out, char32_t cp) {
    if (cp < 0x80) {
        out += static_cast<char>(cp);
    } else if (cp < 0x800) {
        out += static_cast<char>(0xc0 | (cp >> 6));
        out += static_cast<char>(0x80 | (cp & 0x3f));
    } else if (cp < 0x10000) {
        out += static_cast<char>(0xe0 | (cp >> 12));
        out += static_cast<char>(0x80 | ((cp >> 6) & 0x3f));
        out += static_cast<char>(0x80 | (cp & 0x3f));
    } else {
        out += static_cast<char>(0xf0 | (cp >> 18));
        out += static_cast<char>(0x80 | ((cp >> 12) & 0x3f));
        out += static_cast<char>(0x80 | ((cp >> 6) & 0x3f));
        out += static_cast<char>(0x80 | (cp & 0x3f));
    }
}

// Desenho de linhas DEC (ESC ( 0), de '_' a '~'.
constexpr std::array<char16_t, 32> kLineDrawing = {
    0x00a0, 0x25c6, 0x2592, 0x2409, 0x240c, 0x240d, 0x240a, 0x00b0, 0x00b1, 0x2424, 0x240b, 0x2518, 0x2510, 0x250c,
    0x2514, 0x253c, 0x23ba, 0x23bb, 0x2500, 0x23bc, 0x23bd, 0x251c, 0x2524, 0x2534, 0x252c, 0x2502, 0x2264, 0x2265,
    0x03c0, 0x2260, 0x00a3, 0x00b7,
};

std::string base64Decode(std::string_view input) {
    std::string out;
    uint32_t bits = 0;
    int count = 0;
    for (char ch : input) {
        int value;
        if (ch >= 'A' && ch <= 'Z') value = ch - 'A';
        else if (ch >= 'a' && ch <= 'z') value = ch - 'a' + 26;
        else if (ch >= '0' && ch <= '9') value = ch - '0' + 52;
        else if (ch == '+') value = 62;
        else if (ch == '/') value = 63;
        else continue;
        bits = (bits << 6) | static_cast<uint32_t>(value);
        count += 6;
        if (count >= 8) {
            count -= 8;
            out += static_cast<char>((bits >> count) & 0xff);
        }
    }
    return out;
}

bool isBlank(const Cell& cell) {
    return cell.text == 0 && cell.bg == kDefaultColor && (cell.attr & (kInverse | kUnderline | kStrike)) == 0;
}

size_t usedLength(const Row& row) {
    size_t length = row.cells.size();
    while (length > 0 && isBlank(row.cells[length - 1])) --length;
    return length;
}

}  // namespace

int charWidth(char32_t cp) {
    if (cp < 0x300) return 1;
    if (contains(kZeroWidthRanges, cp)) return 0;
    return contains(kWideRanges, cp) ? 2 : 1;
}

Terminal::Terminal(int rows, int cols, size_t scrollbackLimit)
    : rows_(std::clamp(rows, 1, 1000)), cols_(std::clamp(cols, 2, 1000)), scrollbackLimit_(scrollbackLimit) {
    bottom_ = rows_ - 1;
    for (auto& screen : screens_) screen.assign(static_cast<size_t>(rows_), blankRow());
    resetTabs();
}

Row Terminal::blankRow() const {
    Row row;
    row.cells.assign(static_cast<size_t>(cols_), blankCell());
    return row;
}

void Terminal::resetTabs() {
    tabs_.assign(static_cast<size_t>(cols_), false);
    for (int col = 8; col < cols_; col += 8) tabs_[static_cast<size_t>(col)] = true;
}

// ---------------------------------------------------------------- parser

void Terminal::feed(const uint8_t* data, size_t size) {
    size_t index = 0;
    while (index < size) {
        // Caminho rápido: texto ASCII simples, que é a maior parte da saída.
        if (state_ == State::Ground && utf8Left_ == 0 && !insert_ && !graphics_[shift_]) {
            while (index < size && data[index] >= 0x20 && data[index] < 0x7f) {
                if (pendingWrap_ || cursor_.col >= cols_ - 1) {
                    print(data[index++]);
                    continue;
                }
                std::vector<Cell>& cells = screen()[static_cast<size_t>(cursor_.row)].cells;
                while (index < size && data[index] >= 0x20 && data[index] < 0x7f && cursor_.col < cols_ - 1) {
                    Cell& cell = cells[static_cast<size_t>(cursor_.col)];
                    if (cell.attr & (kWide | kWideTail)) clearWideAt(cursor_.row, cursor_.col);
                    cell = pen_;
                    cell.text = data[index];
                    lastPrinted_ = data[index++];
                    ++cursor_.col;
                }
                joinNext_ = false;
            }
            if (index >= size) return;
        }
        byte(data[index++]);
    }
}

void Terminal::byte(uint8_t value) {
    switch (state_) {
        case State::Osc:
        case State::Dcs:
        case State::Ignore: {
            const bool isOsc = state_ == State::Osc;
            if (value == 0x1b) {
                state_ = isOsc ? State::OscEscape : state_ == State::Dcs ? State::DcsEscape : State::IgnoreEscape;
            } else if (value == 0x18 || value == 0x1a) {
                state_ = State::Ground;
            } else if (value == 0x07 && isOsc) {
                state_ = State::Ground;
                osc();
            } else if (state_ != State::Ignore) {
                if (string_.size() < kMaxString) string_ += static_cast<char>(value);
                else stringOverflow_ = true;
            }
            return;
        }
        case State::OscEscape:
        case State::DcsEscape:
        case State::IgnoreEscape: {
            const State previous = state_;
            state_ = State::Ground;
            if (previous == State::OscEscape) osc();
            if (previous == State::DcsEscape && value == '\\') dcs();
            if (value != '\\') {
                // Não era ST: a sequência foi interrompida por outra.
                state_ = State::Escape;
                intermediates_.clear();
                byte(value);
            }
            return;
        }
        default: break;
    }

    if (value < 0x20) {
        if (utf8Left_ > 0) { utf8Left_ = 0; print(0xfffd); }
        if (value == 0x1b) {
            state_ = State::Escape;
            intermediates_.clear();
        } else if (value == 0x18 || value == 0x1a) {
            state_ = State::Ground;
        } else {
            control(value);
        }
        return;
    }

    switch (state_) {
        case State::Ground: {
            if (utf8Left_ > 0) {
                if ((value & 0xc0) == 0x80) {
                    utf8_ = (utf8_ << 6) | (value & 0x3f);
                    if (--utf8Left_ == 0) {
                        const bool valid = utf8_ >= utf8Min_ && utf8_ <= 0x10ffff && !(utf8_ >= 0xd800 && utf8_ <= 0xdfff);
                        // C1 em UTF-8 (U+0080..U+009F) não é texto visível.
                        if (!valid) print(0xfffd);
                        else if (utf8_ >= 0xa0) print(utf8_);
                    }
                    return;
                }
                utf8Left_ = 0;
                print(0xfffd);
            }
            if (value < 0x7f) print(value);
            else if (value == 0x7f) return;
            else if (value >= 0xc2 && value <= 0xdf) { utf8_ = value & 0x1f; utf8Left_ = 1; utf8Min_ = 0x80; }
            else if (value >= 0xe0 && value <= 0xef) { utf8_ = value & 0x0f; utf8Left_ = 2; utf8Min_ = 0x800; }
            else if (value >= 0xf0 && value <= 0xf4) { utf8_ = value & 0x07; utf8Left_ = 3; utf8Min_ = 0x10000; }
            else print(0xfffd);
            return;
        }
        case State::Escape:
        case State::EscapeIntermediate:
            if (value <= 0x2f) {
                intermediates_ += static_cast<char>(value);
                state_ = State::EscapeIntermediate;
            } else {
                state_ = State::Ground;
                escape(value);
            }
            return;
        case State::Csi:
            if (value >= '0' && value <= '9') {
                if (params_.empty()) { params_.push_back(-1); subparam_.push_back(false); }
                int& current = params_.back();
                current = std::min((current < 0 ? 0 : current) * 10 + (value - '0'), 99999);
            } else if (value == ';' || value == ':') {
                if (params_.empty()) { params_.push_back(-1); subparam_.push_back(false); }
                if (params_.size() >= kMaxParams) { state_ = State::CsiIgnore; return; }
                params_.push_back(-1);
                subparam_.push_back(value == ':');
            } else if (value >= '<' && value <= '?') {
                if (params_.empty() && prefix_ == 0) prefix_ = static_cast<char>(value);
                else state_ = State::CsiIgnore;
            } else if (value <= 0x2f) {
                intermediates_ += static_cast<char>(value);
            } else if (value < 0x7f) {
                state_ = State::Ground;
                csi(static_cast<char>(value));
            }
            return;
        case State::CsiIgnore:
            if (value >= 0x40 && value < 0x7f) state_ = State::Ground;
            return;
        default: return;
    }
}

void Terminal::control(uint8_t value) {
    switch (value) {
        case 0x07: events_.push_back({EventType::Bell, {}}); break;
        case 0x08: if (cursor_.col > 0) --cursor_.col; pendingWrap_ = false; break;
        case 0x09:
            do { ++cursor_.col; } while (cursor_.col < cols_ - 1 && !tabs_[static_cast<size_t>(cursor_.col)]);
            cursor_.col = std::min(cursor_.col, cols_ - 1);
            break;
        case 0x0a: case 0x0b: case 0x0c:
            lineFeed();
            if (newLine_) cursor_.col = 0;
            break;
        case 0x0d: cursor_.col = 0; pendingWrap_ = false; break;
        case 0x0e: shift_ = 1; break;
        case 0x0f: shift_ = 0; break;
        default: break;
    }
}

void Terminal::escape(uint8_t value) {
    if (!intermediates_.empty()) {
        const char kind = intermediates_[0];
        if (kind == '(' || kind == ')') graphics_[kind == ')'] = value == '0';
        else if (kind == '#' && value == '8') {
            for (Row& row : screen()) for (Cell& cell : row.cells) { cell = Cell{}; cell.text = 'E'; }
        }
        return;
    }
    switch (value) {
        case '[': state_ = State::Csi; params_.clear(); subparam_.clear(); prefix_ = 0; intermediates_.clear(); break;
        case ']': state_ = State::Osc; string_.clear(); stringOverflow_ = false; break;
        case 'P': state_ = State::Dcs; string_.clear(); stringOverflow_ = false; break;
        case 'X': case '^': case '_': state_ = State::Ignore; break;
        case '7': saveCursor(); break;
        case '8': restoreCursor(); break;
        case 'D': lineFeed(); break;
        case 'E': lineFeed(); cursor_.col = 0; break;
        case 'M': reverseLineFeed(); break;
        case 'H': tabs_[static_cast<size_t>(cursor_.col)] = true; break;
        case 'c': reset(true); break;
        default: break;  // inclui '=' e '>' (teclado numérico), sem efeito num ecrã tátil
    }
}

int Terminal::param(size_t index, int fallback) const {
    return index < params_.size() && params_[index] >= 0 ? params_[index] : fallback;
}

void Terminal::csi(char final) {
    const int first = param(0, 0);
    const int count = std::max(1, param(0, 1));

    if (prefix_ == '?') {
        if (final == 'h' || final == 'l') {
            for (size_t i = 0; i < params_.size(); ++i) setMode(param(i, 0), final == 'h');
        } else if (final == 'p' && intermediates_ == "$") {
            requestMode(first, true);
        } else if (final == 'u') {
            responses_ += "\x1b[?" + std::to_string(keyboardFlags()) + "u";
        } else if (final == 'J') {
            eraseDisplay(first);
        } else if (final == 'K') {
            erase(cursor_.row, first == 0 ? cursor_.col : 0, first == 1 ? cursor_.col + 1 : cols_);
        } else if (final == 'n' && first == 6) {
            responses_ += "\x1b[?" + std::to_string(cursor_.row + 1) + ";" + std::to_string(cursor_.col + 1) + "R";
        }
        return;
    }
    if (prefix_ == '>' || prefix_ == '<' || prefix_ == '=') {
        auto& stack = keyboardStack_[alt_];
        if (final == 'c' && prefix_ == '>') {
            responses_ += "\x1b[>41;1;0c";
        } else if (final == 'q' && prefix_ == '>') {
            responses_ += "\x1bP>|AMATCH Studio Code\x1b\\";
        } else if (final == 'u') {
            // Protocolo de teclado Kitty: só a flag 1 (desambiguar) é suportada e anunciada.
            if (prefix_ == '>') {
                if (stack.size() >= kMaxKeyboardStack) stack.erase(stack.begin() + 1);
                stack.push_back(first & 1);
            } else if (prefix_ == '<') {
                for (int i = 0; i < count && stack.size() > 1; ++i) stack.pop_back();
            } else {
                const int how = param(1, 1);
                int& flags = stack.back();
                flags = (how == 1 ? first : how == 2 ? flags | first : flags & ~first) & 1;
            }
        }
        return;
    }
    if (!intermediates_.empty()) {
        if (intermediates_ == " " && final == 'q') cursorShape_ = std::clamp(first, 0, 6);
        else if (intermediates_ == "!" && final == 'p') reset(false);
        else if (intermediates_ == "$" && final == 'p') requestMode(first, false);
        return;
    }

    std::vector<Row>& rows = screen();
    const int lowLimit = cursor_.row > bottom_ ? rows_ - 1 : bottom_;
    const int highLimit = cursor_.row < top_ ? 0 : top_;
    switch (final) {
        case 'A': moveTo(std::max(highLimit, cursor_.row - count), cursor_.col); break;
        case 'B': case 'e': moveTo(std::min(lowLimit, cursor_.row + count), cursor_.col); break;
        case 'C': case 'a': moveTo(cursor_.row, cursor_.col + count); break;
        case 'D': moveTo(cursor_.row, cursor_.col - count); break;
        case 'E': moveTo(std::min(lowLimit, cursor_.row + count), 0); break;
        case 'F': moveTo(std::max(highLimit, cursor_.row - count), 0); break;
        case 'G': case '`': moveTo(cursor_.row, count - 1); break;
        case 'H': case 'f': {
            const int column = std::max(1, param(1, 1)) - 1;
            moveTo(origin_ ? std::min(top_ + count - 1, bottom_) : count - 1, column);
            break;
        }
        case 'd': moveTo(origin_ ? std::min(top_ + count - 1, bottom_) : count - 1, cursor_.col); break;
        case 'I': for (int i = 0; i < std::min(count, cols_); ++i) control(0x09); break;
        case 'Z':
            for (int i = 0; i < std::min(count, cols_) && cursor_.col > 0; ++i) {
                do { --cursor_.col; } while (cursor_.col > 0 && !tabs_[static_cast<size_t>(cursor_.col)]);
            }
            pendingWrap_ = false;
            break;
        case 'J': eraseDisplay(first); break;
        case 'K': erase(cursor_.row, first == 0 ? cursor_.col : 0, first == 1 ? cursor_.col + 1 : cols_); break;
        case 'L':
            if (cursor_.row >= top_ && cursor_.row <= bottom_) { scrollDown(cursor_.row, bottom_, count); moveTo(cursor_.row, 0); }
            break;
        case 'M':
            if (cursor_.row >= top_ && cursor_.row <= bottom_) {
                // DL não alimenta o histórico, mesmo no topo do ecrã.
                const int amount = std::min(count, bottom_ - cursor_.row + 1);
                std::rotate(rows.begin() + cursor_.row, rows.begin() + cursor_.row + amount, rows.begin() + bottom_ + 1);
                for (int i = 0; i < amount; ++i) rows[static_cast<size_t>(bottom_ - i)] = blankRow();
                moveTo(cursor_.row, 0);
            }
            break;
        case '@': case 'P': {
            clearWideAt(cursor_.row, cursor_.col);
            std::vector<Cell>& cells = rows[static_cast<size_t>(cursor_.row)].cells;
            const int amount = std::min(count, cols_ - cursor_.col);
            const auto begin = cells.begin() + cursor_.col;
            if (final == 'P') {
                clearWideAt(cursor_.row, std::min(cols_ - 1, cursor_.col + amount));
                std::move(begin + amount, cells.end(), begin);
                std::fill(cells.end() - amount, cells.end(), blankCell());
            } else {
                clearWideAt(cursor_.row, cols_ - amount);
                std::move_backward(begin, cells.end() - amount, cells.end());
                std::fill(begin, begin + amount, blankCell());
            }
            pendingWrap_ = false;
            break;
        }
        case 'X': erase(cursor_.row, cursor_.col, std::min(cols_, cursor_.col + count)); break;
        case 'S': scrollUp(top_, bottom_, count); break;
        case 'T': if (params_.size() <= 1) scrollDown(top_, bottom_, count); break;
        case 'b': if (lastPrinted_) for (int i = 0; i < std::min(count, rows_ * cols_); ++i) print(lastPrinted_); break;
        case 'c': if (first == 0) responses_ += "\x1b[?62;22c"; break;
        case 'g':
            if (first == 0) tabs_[static_cast<size_t>(cursor_.col)] = false;
            else if (first == 3) std::fill(tabs_.begin(), tabs_.end(), false);
            break;
        case 'h': case 'l':
            for (size_t i = 0; i < params_.size(); ++i) {
                if (params_[i] == 4) insert_ = final == 'h';
                else if (params_[i] == 20) newLine_ = final == 'h';
            }
            break;
        case 'm': sgr(); break;
        case 'n':
            if (first == 5) responses_ += "\x1b[0n";
            else if (first == 6) {
                const int row = origin_ ? cursor_.row - top_ : cursor_.row;
                responses_ += "\x1b[" + std::to_string(row + 1) + ";" + std::to_string(cursor_.col + 1) + "R";
            }
            break;
        case 'r': {
            const int top = std::max(1, param(0, 1)) - 1;
            int bottom = param(1, rows_);
            bottom = (bottom == 0 ? rows_ : std::min(bottom, rows_)) - 1;
            if (top < bottom) {
                top_ = top;
                bottom_ = bottom;
                moveTo(origin_ ? top_ : 0, 0);
            }
            break;
        }
        case 's': saveCursor(); break;
        case 'u': restoreCursor(); break;
        case 't': if (first == 18) responses_ += "\x1b[8;" + std::to_string(rows_) + ";" + std::to_string(cols_) + "t"; break;
        default: break;
    }
}

void Terminal::sgr() {
    if (params_.empty()) { params_.push_back(0); subparam_.push_back(false); }
    for (size_t i = 0; i < params_.size(); ++i) {
        const int code = param(i, 0);
        // Subparâmetros (4:3, 38:2::r:g:b) pertencem ao código anterior.
        size_t end = i + 1;
        while (end < params_.size() && subparam_[end]) ++end;
        const bool hasSub = end > i + 1;
        switch (code) {
            case 0: { pen_ = Cell{.link = pen_.link}; break; }
            case 1: pen_.attr |= kBold; break;
            case 2: pen_.attr |= kDim; break;
            case 3: pen_.attr |= kItalic; break;
            case 4:
                if (hasSub && param(i + 1, 1) == 0) pen_.attr &= ~kUnderline;
                else pen_.attr |= kUnderline;
                break;
            case 5: case 6: pen_.attr |= kBlink; break;
            case 7: pen_.attr |= kInverse; break;
            case 8: pen_.attr |= kHidden; break;
            case 9: pen_.attr |= kStrike; break;
            case 21: pen_.attr |= kUnderline; break;
            case 22: pen_.attr &= ~(kBold | kDim); break;
            case 23: pen_.attr &= ~kItalic; break;
            case 24: pen_.attr &= ~kUnderline; break;
            case 25: pen_.attr &= ~kBlink; break;
            case 27: pen_.attr &= ~kInverse; break;
            case 28: pen_.attr &= ~kHidden; break;
            case 29: pen_.attr &= ~kStrike; break;
            case 39: pen_.fg = kDefaultColor; break;
            case 49: pen_.bg = kDefaultColor; break;
            case 38: case 48: case 58: {
                Color color = kDefaultColor;
                bool valid = false;
                const int kind = param(i + 1, 0);
                size_t next = i + 1;
                if (kind == 5 && i + 2 < params_.size()) {
                    color = indexed(std::clamp(param(i + 2, 0), 0, 255));
                    valid = true;
                    next = i + 3;
                } else if (kind == 2) {
                    // Com ':' pode existir um id de espaço de cor antes do vermelho.
                    const size_t red = hasSub && end - i >= 6 ? i + 3 : i + 2;
                    if (red + 2 < params_.size()) {
                        uint32_t value = 0;
                        for (size_t k = 0; k < 3; ++k) value = value << 8 | static_cast<uint32_t>(std::clamp(param(red + k, 0), 0, 255));
                        color = rgb(value);
                        valid = true;
                    }
                    next = red + 3;
                }
                if (valid && code == 38) pen_.fg = color;
                if (valid && code == 48) pen_.bg = color;
                if (!hasSub) end = std::min(next, params_.size());
                break;
            }
            default:
                if (code >= 30 && code <= 37) pen_.fg = indexed(code - 30);
                else if (code >= 40 && code <= 47) pen_.bg = indexed(code - 40);
                else if (code >= 90 && code <= 97) pen_.fg = indexed(code - 90 + 8);
                else if (code >= 100 && code <= 107) pen_.bg = indexed(code - 100 + 8);
                break;
        }
        i = end - 1;
    }
}

void Terminal::setMode(int mode, bool on) {
    switch (mode) {
        case 1: appCursor_ = on; break;
        case 6: origin_ = on; moveTo(on ? top_ : 0, 0); break;
        case 7: autoWrap_ = on; if (!on) pendingWrap_ = false; break;
        case 9: case 1000: case 1002: case 1003: mouseMode_ = on ? mode : 0; break;
        case 25: cursorVisible_ = on; break;
        case 1004: focusEvents_ = on; break;
        case 1006: sgrMouse_ = on; break;
        case 1007: alternateScroll_ = on; break;
        case 47: case 1047: switchScreen(on, !on && alt_); break;
        case 1048: if (on) saveCursor(); else restoreCursor(); break;
        case 1049:
            if (on == alt_) break;
            if (on) { saveCursor(); switchScreen(true, true); }
            else { switchScreen(false, false); restoreCursor(); }
            break;
        case 2004: bracketedPaste_ = on; break;
        case 2026: synchronized_ = on; break;
        default: break;
    }
}

int Terminal::modeState(int mode) const {
    const auto state = [](bool on) { return on ? 1 : 2; };
    switch (mode) {
        case 1: return state(appCursor_);
        case 6: return state(origin_);
        case 7: return state(autoWrap_);
        case 9: case 1000: case 1002: case 1003: return state(mouseMode_ == mode);
        case 25: return state(cursorVisible_);
        case 47: case 1047: case 1049: return state(alt_);
        case 1004: return state(focusEvents_);
        case 1006: return state(sgrMouse_);
        case 1007: return state(alternateScroll_);
        case 2004: return state(bracketedPaste_);
        case 2026: return state(synchronized_);
        default: return 0;
    }
}

void Terminal::requestMode(int mode, bool isPrivate) {
    const int state = isPrivate ? modeState(mode) : mode == 4 ? (insert_ ? 1 : 2) : mode == 20 ? (newLine_ ? 1 : 2) : 0;
    responses_ += std::string("\x1b[") + (isPrivate ? "?" : "") + std::to_string(mode) + ";" + std::to_string(state) + "$y";
}

void Terminal::osc() {
    if (stringOverflow_) return;
    const size_t separator = string_.find(';');
    const std::string code = string_.substr(0, separator);
    const std::string body = separator == std::string::npos ? std::string() : string_.substr(separator + 1);
    if (code == "0" || code == "2") {
        events_.push_back({EventType::Title, body.substr(0, 256)});
    } else if (code == "8") {
        const size_t url = body.find(';');
        pen_.link = url == std::string::npos || url + 1 >= body.size() ? 0 : internLink(body.substr(url + 1));
    } else if ((code == "10" || code == "11") && body == "?") {
        const uint32_t color = code == "10" ? defaultFg_ : defaultBg_;
        char reply[64];
        const unsigned red = (color >> 16) & 0xff, green = (color >> 8) & 0xff, blue = color & 0xff;
        std::snprintf(reply, sizeof reply, "\x1b]%s;rgb:%02x%02x/%02x%02x/%02x%02x\x1b\\", code.c_str(), red, red, green, green, blue, blue);
        responses_ += reply;
    } else if (code == "52") {
        // Escrever na área de transferência é permitido; lê-la ('?') nunca é respondido.
        const size_t data = body.find(';');
        if (data != std::string::npos && body.substr(data + 1) != "?") {
            events_.push_back({EventType::Clipboard, base64Decode(std::string_view(body).substr(data + 1))});
        }
    } else if (code == "7770" && body.rfind("open;", 0) == 0) {
        events_.push_back({EventType::OpenUrl, body.substr(5, 4096)});
    }
}

void Terminal::dcs() {
    // DECRQSS: só para o programa não ficar à espera de resposta.
    if (string_.rfind("$q", 0) == 0) responses_ += "\x1bP0$r\x1b\\";
    // XTGETTCAP: capacidade desconhecida.
    else if (string_.rfind("+q", 0) == 0) responses_ += "\x1bP0+r\x1b\\";
}

// ---------------------------------------------------------------- ecrã

void Terminal::moveTo(int row, int col) {
    cursor_.row = std::clamp(row, 0, rows_ - 1);
    cursor_.col = std::clamp(col, 0, cols_ - 1);
    pendingWrap_ = false;
}

void Terminal::clearWideAt(int row, int col) {
    std::vector<Cell>& cells = screen()[static_cast<size_t>(row)].cells;
    const auto blank = [&](int at) {
        if (at < 0 || at >= cols_) return;
        Cell& cell = cells[static_cast<size_t>(at)];
        cell.text = 0;
        cell.attr &= static_cast<uint16_t>(~(kWide | kWideTail));
    };
    const uint16_t attr = cells[static_cast<size_t>(col)].attr;
    if (attr & kWide) { blank(col); blank(col + 1); }
    else if (attr & kWideTail) { blank(col - 1); blank(col); }
}

bool Terminal::combine(char32_t cp) {
    int row = cursor_.row;
    int col = pendingWrap_ ? cursor_.col : cursor_.col - 1;
    if (col < 0) return false;
    std::vector<Cell>& cells = screen()[static_cast<size_t>(row)].cells;
    if (cells[static_cast<size_t>(col)].attr & kWideTail) --col;
    if (col < 0) return false;
    Cell& cell = cells[static_cast<size_t>(col)];
    if (cell.text == 0) return false;
    const std::u32string* existing = grapheme(cell.text);
    std::u32string cluster = existing ? *existing : std::u32string(1, static_cast<char32_t>(cell.text));
    if (cluster.size() >= kMaxClusterLength) return true;
    cluster += cp;
    const auto found = graphemeIds_.find(cluster);
    if (found != graphemeIds_.end()) {
        cell.text = kGraphemeBit | found->second;
    } else if (graphemes_.size() < kMaxGraphemes) {
        const auto id = static_cast<uint32_t>(graphemes_.size());
        graphemes_.push_back(cluster);
        graphemeIds_.emplace(std::move(cluster), id);
        cell.text = kGraphemeBit | id;
    }
    // U+FE0F pede a versão emoji, que ocupa duas colunas.
    if (cp == 0xfe0f && !(cell.attr & kWide) && !pendingWrap_ && cursor_.col < cols_ && col + 1 == cursor_.col) {
        clearWideAt(row, cursor_.col);
        cell.attr |= kWide;
        Cell& tail = cells[static_cast<size_t>(cursor_.col)];
        tail = cell;
        tail.text = 0;
        tail.attr = static_cast<uint16_t>((cell.attr & ~kWide) | kWideTail);
        if (cursor_.col == cols_ - 1) pendingWrap_ = autoWrap_;
        else ++cursor_.col;
    }
    return true;
}

void Terminal::print(char32_t cp) {
    if (graphics_[shift_] && cp >= 0x5f && cp <= 0x7e) cp = kLineDrawing[cp - 0x5f];
    int width = charWidth(cp);
    const bool regional = cp >= 0x1f1e6 && cp <= 0x1f1ff;
    const bool skinTone = cp >= 0x1f3fb && cp <= 0x1f3ff;
    // Bandeiras: dois indicadores regionais seguidos formam um só símbolo.
    const bool secondRegional = regional && lastPrinted_ >= 0x1f1e6 && lastPrinted_ <= 0x1f1ff;
    if (width == 0 || joinNext_ || skinTone || secondRegional) {
        const bool combined = combine(cp);
        joinNext_ = cp == 0x200d && combined;
        if (combined) { if (secondRegional) lastPrinted_ = 0; return; }
        if (width == 0) return;
    }
    if (regional) width = 2;
    lastPrinted_ = cp;

    if (pendingWrap_ || (width == 2 && cursor_.col == cols_ - 1)) {
        if (autoWrap_) {
            Row& row = screen()[static_cast<size_t>(cursor_.row)];
            if (!pendingWrap_) {
                clearWideAt(cursor_.row, cursor_.col);
                row.cells[static_cast<size_t>(cursor_.col)] = blankCell();
                row.cells[static_cast<size_t>(cursor_.col)].attr = kPad;
            }
            row.wrapped = true;
            lineFeed();
            cursor_.col = 0;
        } else if (width == 2) {
            return;
        }
        pendingWrap_ = false;
    }

    std::vector<Cell>& cells = screen()[static_cast<size_t>(cursor_.row)].cells;
    if (insert_) {
        clearWideAt(cursor_.row, cursor_.col);
        clearWideAt(cursor_.row, cols_ - width);
        std::move_backward(cells.begin() + cursor_.col, cells.end() - width, cells.end());
    }
    clearWideAt(cursor_.row, cursor_.col);
    Cell cell = pen_;
    cell.text = cp;
    if (width == 2) {
        clearWideAt(cursor_.row, cursor_.col + 1);
        cell.attr |= kWide;
        Cell tail = pen_;
        tail.attr |= kWideTail;
        cells[static_cast<size_t>(cursor_.col + 1)] = tail;
    }
    cells[static_cast<size_t>(cursor_.col)] = cell;
    if (cursor_.col + width >= cols_) {
        cursor_.col = cols_ - 1;
        pendingWrap_ = autoWrap_;
    } else {
        cursor_.col += width;
    }
}

void Terminal::lineFeed() {
    pendingWrap_ = false;
    if (cursor_.row == bottom_) scrollUp(top_, bottom_, 1);
    else if (cursor_.row < rows_ - 1) ++cursor_.row;
}

void Terminal::reverseLineFeed() {
    pendingWrap_ = false;
    if (cursor_.row == top_) scrollDown(top_, bottom_, 1);
    else if (cursor_.row > 0) --cursor_.row;
}

void Terminal::pushHistory(Row row) {
    if (scrollbackLimit_ == 0) { ++dropped_; return; }
    row.cells.resize(row.wrapped ? row.cells.size() : usedLength(row));
    row.cells.shrink_to_fit();
    scrollback_.push_back(std::move(row));
    if (scrollback_.size() > scrollbackLimit_) {
        scrollback_.pop_front();
        ++dropped_;
    }
}

void Terminal::scrollUp(int top, int bottom, int count) {
    std::vector<Row>& rows = screen();
    count = std::min(count, bottom - top + 1);
    if (!alt_ && top == 0) {
        for (int i = 0; i < count; ++i) pushHistory(std::move(rows[static_cast<size_t>(i)]));
    }
    std::rotate(rows.begin() + top, rows.begin() + top + count, rows.begin() + bottom + 1);
    for (int i = 0; i < count; ++i) rows[static_cast<size_t>(bottom - i)] = blankRow();
}

void Terminal::scrollDown(int top, int bottom, int count) {
    std::vector<Row>& rows = screen();
    count = std::min(count, bottom - top + 1);
    std::rotate(rows.begin() + top, rows.begin() + bottom + 1 - count, rows.begin() + bottom + 1);
    for (int i = 0; i < count; ++i) rows[static_cast<size_t>(top + i)] = blankRow();
}

void Terminal::erase(int row, int from, int to) {
    if (from >= to) return;
    clearWideAt(row, from);
    clearWideAt(row, to - 1);
    Row& target = screen()[static_cast<size_t>(row)];
    std::fill(target.cells.begin() + from, target.cells.begin() + to, blankCell());
    if (to == cols_) target.wrapped = false;
    pendingWrap_ = false;
}

void Terminal::eraseDisplay(int mode) {
    switch (mode) {
        case 0:
            erase(cursor_.row, cursor_.col, cols_);
            for (int row = cursor_.row + 1; row < rows_; ++row) erase(row, 0, cols_);
            break;
        case 1:
            for (int row = 0; row < cursor_.row; ++row) erase(row, 0, cols_);
            erase(cursor_.row, 0, cursor_.col + 1);
            break;
        case 2: for (int row = 0; row < rows_; ++row) erase(row, 0, cols_); break;
        case 3:
            if (!alt_) { dropped_ += static_cast<int64_t>(scrollback_.size()); scrollback_.clear(); }
            break;
        default: break;
    }
}

void Terminal::clearHistory() {
    if (alt_) return;
    dropped_ += static_cast<int64_t>(scrollback_.size());
    scrollback_.clear();
    std::vector<Row>& rows = screen();
    const int shift = cursor_.row;
    std::rotate(rows.begin(), rows.begin() + shift, rows.end());
    for (int row = rows_ - shift; row < rows_; ++row) rows[static_cast<size_t>(row)] = blankRow();
    cursor_.row = 0;
}

void Terminal::switchScreen(bool alt, bool clear) {
    if (clear && alt_) for (Row& row : screens_[1]) row = blankRow();
    if (alt == alt_) return;
    alt_ = alt;
    top_ = 0;
    bottom_ = rows_ - 1;
    pendingWrap_ = false;
    if (alt && clear) for (Row& row : screens_[1]) row = blankRow();
}

void Terminal::saveCursor() {
    saved_[alt_] = {cursor_, pen_, origin_, pendingWrap_, {graphics_[0], graphics_[1]}, shift_};
}

void Terminal::restoreCursor() {
    const SavedCursor& saved = saved_[alt_];
    pen_ = saved.pen;
    origin_ = saved.origin;
    graphics_[0] = saved.graphics[0];
    graphics_[1] = saved.graphics[1];
    shift_ = saved.shift;
    moveTo(saved.cursor.row, saved.cursor.col);
    pendingWrap_ = saved.pendingWrap && cursor_.col == cols_ - 1;
}

void Terminal::reset(bool full) {
    pen_ = Cell{};
    top_ = 0;
    bottom_ = rows_ - 1;
    origin_ = insert_ = newLine_ = appCursor_ = false;
    autoWrap_ = cursorVisible_ = true;
    graphics_[0] = graphics_[1] = false;
    shift_ = 0;
    pendingWrap_ = false;
    saved_[0] = saved_[1] = SavedCursor{};
    keyboardStack_[0] = keyboardStack_[1] = {0};
    if (!full) return;
    alt_ = false;
    for (auto& screen : screens_) for (Row& row : screen) row = blankRow();
    dropped_ += static_cast<int64_t>(scrollback_.size());
    scrollback_.clear();
    cursor_ = {};
    mouseMode_ = cursorShape_ = 0;
    bracketedPaste_ = synchronized_ = focusEvents_ = sgrMouse_ = false;
    alternateScroll_ = true;
    resetTabs();
}

void Terminal::resize(int rows, int cols) {
    rows = std::clamp(rows, 1, 1000);
    cols = std::clamp(cols, 2, 1000);
    if (rows == rows_ && cols == cols_) return;
    // O ecrã alternativo é redesenhado pela aplicação; só o principal é reajustado.
    const Cell pen = std::exchange(pen_, Cell{});
    const Cursor altCursor = cursor_;
    if (alt_) cursor_ = saved_[0].cursor;
    reflow(rows, cols);
    if (alt_) { saved_[0].cursor = cursor_; saved_[0].pendingWrap = false; cursor_ = altCursor; }
    else {
        saved_[0].cursor = {std::min(saved_[0].cursor.row, rows - 1), std::min(saved_[0].cursor.col, cols - 1)};
        saved_[0].pendingWrap = false;
    }

    rows_ = rows;
    cols_ = cols;
    std::vector<Row>& alternate = screens_[1];
    if (alt_ && static_cast<int>(alternate.size()) > rows && cursor_.row >= rows) {
        const int shift = cursor_.row - rows + 1;
        alternate.erase(alternate.begin(), alternate.begin() + shift);
        cursor_.row -= shift;
    }
    alternate.resize(static_cast<size_t>(rows));
    for (Row& row : alternate) {
        row.cells.resize(static_cast<size_t>(cols));
        Cell& last = row.cells.back();
        if (last.attr & kWide) last = Cell{};
        row.wrapped = false;
    }
    top_ = 0;
    bottom_ = rows_ - 1;
    pendingWrap_ = false;
    cursor_.row = std::clamp(cursor_.row, 0, rows_ - 1);
    cursor_.col = std::clamp(cursor_.col, 0, cols_ - 1);
    pen_ = pen;
    resetTabs();
}

void Terminal::reflow(int rows, int cols) {
    std::vector<Row>& visible = screens_[0];
    int used = cursor_.row + 1;
    for (int row = rows_ - 1; row >= used; --row) {
        if (usedLength(visible[static_cast<size_t>(row)]) > 0) { used = row + 1; break; }
    }
    const size_t historyCount = scrollback_.size();
    const size_t total = historyCount + static_cast<size_t>(used);
    const auto source = [&](size_t index) -> Row& {
        return index < historyCount ? scrollback_[index] : visible[index - historyCount];
    };

    std::deque<Row> out;
    size_t cursorOut = 0, screenOut = 0;
    int cursorCol = cursor_.col;
    if (cols == cols_) {
        for (size_t i = 0; i < total; ++i) out.push_back(std::move(source(i)));
        cursorOut = historyCount + static_cast<size_t>(cursor_.row);
        screenOut = historyCount;
    } else {
        const size_t cursorIndex = historyCount + static_cast<size_t>(cursor_.row);
        for (size_t i = 0; i < total;) {
            // Junta as linhas partidas pela largura numa só linha lógica.
            std::vector<Cell> logical;
            size_t cursorAt = std::string::npos;
            const size_t firstOut = out.size();
            size_t screenAt = std::string::npos;
            bool more = true;
            for (; more && i < total; ++i) {
                Row& row = source(i);
                more = row.wrapped && i + 1 < total;
                if (i == historyCount) screenAt = logical.size();
                if (i == cursorIndex) cursorAt = logical.size() + static_cast<size_t>(cursor_.col) + (pendingWrap_ && !alt_ ? 1 : 0);
                const size_t length = more ? row.cells.size() : usedLength(row);
                for (size_t k = 0; k < length; ++k) if (!(row.cells[k].attr & kPad)) logical.push_back(row.cells[k]);
            }
            size_t at = 0;
            bool cursorPlaced = cursorAt == std::string::npos;
            do {
                Row row;
                const size_t start = at;
                while (at < logical.size() && row.cells.size() < static_cast<size_t>(cols)) {
                    if ((logical[at].attr & kWide) && row.cells.size() + 2 > static_cast<size_t>(cols)) {
                        Cell pad;
                        pad.attr = kPad;
                        row.cells.push_back(pad);
                        break;
                    }
                    row.cells.push_back(logical[at++]);
                }
                row.wrapped = at < logical.size();
                if (!cursorPlaced && (cursorAt < at || !row.wrapped)) {
                    cursorOut = out.size();
                    size_t column = cursorAt - start;
                    if (column >= static_cast<size_t>(cols)) {
                        if (cursorAt <= logical.size() && column == static_cast<size_t>(cols)) {
                            // O cursor estava logo a seguir ao fim da linha: passa para a seguinte.
                            row.wrapped = true;
                            out.push_back(std::move(row));
                            row = Row{};
                            cursorOut = out.size();
                            column = 0;
                        } else {
                            column = static_cast<size_t>(cols) - 1;
                        }
                    }
                    cursorCol = static_cast<int>(column);
                    cursorPlaced = true;
                }
                out.push_back(std::move(row));
            } while (at < logical.size());
            if (screenAt != std::string::npos) screenOut = std::min(out.size() - 1, firstOut + screenAt / static_cast<size_t>(cols));
        }
    }

    // Mantém o topo do ecrã; só empurra ou recupera histórico quando é preciso.
    const size_t count = out.size();
    const auto height = static_cast<size_t>(rows);
    size_t top = screenOut;
    if (count - top > height) top = count - height;
    else if (rows > rows_) {
        const auto grown = static_cast<size_t>(rows - rows_);
        const size_t wanted = top > grown ? top - grown : 0;
        // Só recupera linhas se o ecrã estava cheio até ao cursor (não depois de um "clear").
        if (cursor_.row == rows_ - 1 || used == rows_) top = std::max(wanted, count > height ? count - height : 0);
    }
    top = std::min(top, cursorOut);

    std::vector<Row> next;
    next.reserve(height);
    for (size_t i = top; i < count && next.size() < height; ++i) next.push_back(std::move(out[i]));
    next.resize(height);
    for (Row& row : next) row.cells.resize(static_cast<size_t>(cols));
    scrollback_.clear();
    const int64_t before = dropped_;
    for (size_t i = 0; i < top; ++i) pushHistory(std::move(out[i]));
    // As posições antigas deixam de fazer sentido depois de mudar a largura.
    if (cols != cols_) dropped_ = before + static_cast<int64_t>(historyCount) + rows_;
    visible = std::move(next);
    cursor_ = {static_cast<int>(cursorOut - top), std::min(cursorCol, cols - 1)};
}

// ---------------------------------------------------------------- leitura

const Row* Terminal::line(int64_t index) const {
    const int64_t top = screenTop();
    if (index < dropped_ || index >= top + rows_) return nullptr;
    return index < top ? &history()[static_cast<size_t>(index - dropped_)] : &screen()[static_cast<size_t>(index - top)];
}

const std::u32string* Terminal::grapheme(uint32_t text) const {
    const uint32_t id = text & ~kGraphemeBit;
    return (text & kGraphemeBit) && id < graphemes_.size() ? &graphemes_[id] : nullptr;
}

const std::string* Terminal::link(uint16_t id) const {
    return id > 0 && id <= links_.size() ? &links_[id - 1u] : nullptr;
}

uint16_t Terminal::internLink(const std::string& url) {
    const auto found = linkIds_.find(url);
    if (found != linkIds_.end()) return found->second;
    if (links_.size() >= 0xfffe || url.size() > 4096) return 0;
    links_.push_back(url);
    const auto id = static_cast<uint16_t>(links_.size());
    linkIds_.emplace(url, id);
    return id;
}

std::string Terminal::cellText(const Cell& cell) const {
    std::string out;
    if (const std::u32string* cluster = grapheme(cell.text)) for (char32_t cp : *cluster) appendUtf8(out, cp);
    else if (cell.text != 0) appendUtf8(out, cell.text);
    else if (!(cell.attr & (kWideTail | kPad))) out = " ";
    return out;
}

std::string Terminal::text(int64_t startLine, int startCol, int64_t endLine, int endCol) const {
    std::string out;
    for (int64_t index = std::max(startLine, dropped_); index <= endLine; ++index) {
        const Row* row = line(index);
        if (!row) break;
        const auto size = static_cast<int>(row->cells.size());
        const int from = index == startLine ? std::clamp(startCol, 0, size) : 0;
        const int to = index == endLine ? std::clamp(endCol, from, size) : size;
        std::string part;
        for (int col = from; col < to; ++col) part += cellText(row->cells[static_cast<size_t>(col)]);
        const bool joined = row->wrapped && index != endLine;
        if (!joined) part.erase(part.find_last_not_of(' ') + 1);
        out += part;
        if (!joined && index != endLine) out += '\n';
    }
    return out;
}

std::string Terminal::lineText(int64_t index) const { return text(index, 0, index, cols_); }

// ---------------------------------------------------------------- entrada

std::string Terminal::encodeKey(Key key, int modifiers) const {
    const std::string modifier = std::to_string(1 + modifiers);
    const bool kitty = keyboardFlags() & 1;
    const auto letter = [&](char final) {
        if (modifiers) return "\x1b[1;" + modifier + final;
        return std::string(appCursor_ ? "\x1bO" : "\x1b[") + final;
    };
    const auto tilde = [&](int number) {
        return "\x1b[" + std::to_string(number) + (modifiers ? ";" + modifier : "") + "~";
    };
    const auto simple = [&](int code, std::string plain) {
        if (kitty && modifiers) return "\x1b[" + std::to_string(code) + ";" + modifier + "u";
        return (modifiers & kAlt ? "\x1b" : "") + plain;
    };
    switch (key) {
        case Key::Up: return letter('A');
        case Key::Down: return letter('B');
        case Key::Right: return letter('C');
        case Key::Left: return letter('D');
        case Key::Home: return letter('H');
        case Key::End: return letter('F');
        case Key::PageUp: return tilde(5);
        case Key::PageDown: return tilde(6);
        case Key::Insert: return tilde(2);
        case Key::Delete: return tilde(3);
        case Key::Enter: return simple(13, "\r");
        case Key::Tab: return modifiers == kShift ? "\x1b[Z" : simple(9, "\t");
        case Key::Backspace: return simple(127, modifiers & kCtrl ? "\x08" : "\x7f");
        case Key::Escape: return kitty ? "\x1b[27" + (modifiers ? ";" + modifier : std::string()) + "u" : simple(27, "\x1b");
        default: break;
    }
    const int number = static_cast<int>(key) - static_cast<int>(Key::F1) + 1;
    if (number >= 1 && number <= 4) {
        const char final = static_cast<char>('P' + number - 1);
        return modifiers ? "\x1b[1;" + modifier + final : std::string("\x1bO") + final;
    }
    constexpr std::array<int, 8> codes = {15, 17, 18, 19, 20, 21, 23, 24};
    return number >= 5 && number <= 12 ? tilde(codes[static_cast<size_t>(number - 5)]) : std::string();
}

std::string Terminal::encodeChar(char32_t cp, int modifiers) const {
    if ((keyboardFlags() & 1) && (modifiers & (kCtrl | kAlt)) && cp >= 0x20 && cp < 0x7f) {
        const char32_t base = cp >= 'A' && cp <= 'Z' ? cp + 32 : cp;
        return "\x1b[" + std::to_string(static_cast<uint32_t>(base)) + ";" + std::to_string(1 + modifiers) + "u";
    }
    std::string out = modifiers & kAlt ? "\x1b" : "";
    if (modifiers & kCtrl) {
        if ((cp >= '@' && cp <= '_') || (cp >= 'a' && cp <= 'z')) cp &= 0x1f;
        else if (cp == ' ' || cp == '2') cp = 0;
        else if (cp == '/') cp = 0x1f;
        else if (cp == '?') cp = 0x7f;
    }
    appendUtf8(out, cp);
    return out;
}

std::string Terminal::encodePaste(std::string_view text) const {
    std::string clean;
    clean.reserve(text.size() + 12);
    for (size_t i = 0; i < text.size(); ++i) {
        const char ch = text[i];
        if (ch == '\r' && i + 1 < text.size() && text[i + 1] == '\n') continue;
        if (ch == '\n' || ch == '\r') clean += bracketedPaste_ ? '\n' : '\r';
        // Sem ESC o texto colado não consegue fechar o modo de colagem nem enviar comandos ao terminal.
        else if (static_cast<uint8_t>(ch) >= 0x20 || ch == '\t') { if (ch != 0x7f) clean += ch; }
    }
    return bracketedPaste_ ? "\x1b[200~" + clean + "\x1b[201~" : clean;
}

std::string Terminal::encodeMouse(MouseAction action, int button, int row, int col, int modifiers) const {
    if (mouseMode_ == 0) return {};
    if (action == MouseAction::Move && mouseMode_ < 1002) return {};
    if (action == MouseAction::Release && mouseMode_ == 9) return {};
    row = std::clamp(row, 0, rows_ - 1);
    col = std::clamp(col, 0, cols_ - 1);
    int code = action == MouseAction::WheelUp ? 64 : action == MouseAction::WheelDown ? 65 : button;
    if (action == MouseAction::Move) code += 32;
    code += (modifiers & kShift ? 4 : 0) + (modifiers & kAlt ? 8 : 0) + (modifiers & kCtrl ? 16 : 0);
    if (sgrMouse_) {
        return "\x1b[<" + std::to_string(code) + ";" + std::to_string(col + 1) + ";" + std::to_string(row + 1) +
            (action == MouseAction::Release ? "m" : "M");
    }
    if (action == MouseAction::Release) code = (code & ~3) | 3;
    if (row > 222 || col > 222) return {};
    return std::string("\x1b[M") + static_cast<char>(32 + code) + static_cast<char>(33 + col) + static_cast<char>(33 + row);
}

std::string Terminal::encodeFocus(bool focused) const {
    return focusEvents_ ? (focused ? "\x1b[I" : "\x1b[O") : "";
}

}  // namespace amatch::term
