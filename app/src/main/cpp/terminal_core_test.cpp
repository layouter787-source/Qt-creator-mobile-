// Testes do motor do terminal, executados no host.
#include "terminal_core.h"

#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <random>

using namespace amatch::term;

namespace {
int failures = 0;

std::string printable(const std::string& value) {
    std::string out;
    for (unsigned char ch : value) {
        if (ch < 0x20 || ch == 0x7f) { char hex[8]; std::snprintf(hex, sizeof hex, "\\x%02x", ch); out += hex; }
        else out += static_cast<char>(ch);
    }
    return out;
}

void equal(const std::string& actual, const std::string& expected, const char* what, int line) {
    if (actual == expected) return;
    ++failures;
    std::printf("FALHOU linha %d (%s)\n  esperado: %s\n  obtido:   %s\n", line, what, printable(expected).c_str(), printable(actual).c_str());
}
void equal(int64_t actual, int64_t expected, const char* what, int line) { equal(std::to_string(actual), std::to_string(expected), what, line); }
#define EQ(actual, expected) equal(actual, expected, #actual, __LINE__)

std::string row(const Terminal& t, int index) { return t.lineText(t.screenTop() + index); }
Cell cell(const Terminal& t, int r, int c) { return t.line(t.screenTop() + r)->cells[static_cast<size_t>(c)]; }

void text() {
    Terminal t(4, 10);
    t.feed("hello\r\nworld");
    EQ(row(t, 0), "hello"); EQ(row(t, 1), "world"); EQ(t.cursor().col, 5);
    t.feed("\r\n0123456789AB");
    EQ(row(t, 2), "0123456789"); EQ(row(t, 3), "AB");
    EQ(t.text(t.screenTop() + 2, 0, t.screenTop() + 3, 10), "0123456789AB");
    t.feed("\x1b[2J\x1b[H0123456789");  // a última coluna só passa de linha com o carácter seguinte
    EQ(t.cursor().row, 0); EQ(t.cursor().col, 9);
    t.feed("\rX"); EQ(row(t, 0), "X123456789");
}

void utf8() {
    Terminal t(3, 10);
    t.feed("a\xc3"); t.feed("\xa9" "b");  // partido entre leituras
    EQ(row(t, 0), "a\xc3\xa9" "b");
    t.feed("\r\n\xe4\xbd\xa0\xe5\xa5\xbd!"); EQ(row(t, 1), "你好!"); EQ(t.cursor().col, 5);
    t.feed("\r\n\xff" "a\xe4z"); EQ(row(t, 2), "\xef\xbf\xbd" "a\xef\xbf\xbdz");
    Terminal e(2, 20);
    e.feed("\xf0\x9f\x91\xa8\xe2\x80\x8d\xf0\x9f\x92\xbb|");  // 👨‍💻 é um só símbolo de duas colunas
    EQ(e.cursor().col, 3); EQ(row(e, 0), "👨‍💻|");
    e.feed("\r\n\xe2\x9a\xa0\xef\xb8\x8f|"); EQ(e.cursor().col, 3);  // ⚠️
    e.feed("\r\x1b[Ke\xcc\x81|"); EQ(e.cursor().col, 2); EQ(row(e, 1), "e\xcc\x81|");
    e.feed("\r\x1b[K🇵🇹🇧🇷|"); EQ(e.cursor().col, 5); EQ(row(e, 1), "🇵🇹🇧🇷|");
    Terminal w(2, 4);
    w.feed("abc你"); EQ(row(w, 0), "abc"); EQ(row(w, 1), "你");
    EQ(w.text(w.screenTop(), 0, w.screenTop() + 1, 4), "abc你");
    w.feed("\x1b[2;2HX"); EQ(row(w, 1), " X");  // escrever sobre metade apaga o carácter largo
}

void colors() {
    Terminal t(2, 40);
    t.feed("\x1b[1;31mA\x1b[38;5;200mB\x1b[38;2;1;2;3;4mC\x1b[48:2::10:20:30mD\x1b[0;4:3mE\x1b[4:0;97mF\x1b[mG");
    EQ(cell(t, 0, 0).fg, indexed(1)); EQ(cell(t, 0, 0).attr, kBold);
    EQ(cell(t, 0, 1).fg, indexed(200));
    EQ(cell(t, 0, 2).fg, rgb(0x010203)); EQ(cell(t, 0, 2).attr, kBold | kUnderline);
    EQ(cell(t, 0, 3).bg, rgb(0x0a141e)); EQ(cell(t, 0, 4).attr, kUnderline);
    EQ(cell(t, 0, 5).attr, 0); EQ(cell(t, 0, 5).fg, indexed(15)); EQ(cell(t, 0, 6).fg, kDefaultColor);
    t.feed("\x1b[>4;2mH"); EQ(cell(t, 0, 7).attr, 0);  // modifyOtherKeys não é um SGR
    t.feed("\x1b[44m\x1b[K"); EQ(cell(t, 0, 20).bg, indexed(4));
}

void editing() {
    Terminal t(5, 10);
    t.feed("1\r\n2\r\n3\r\n4\r\n5\x1b[2;4r\x1b[4;1H\n");
    EQ(row(t, 0), "1"); EQ(row(t, 1), "3"); EQ(row(t, 2), "4"); EQ(row(t, 3), ""); EQ(row(t, 4), "5");
    EQ(t.screenTop(), 0);
    t.feed("\x1b[2;1H\x1bM"); EQ(row(t, 1), ""); EQ(row(t, 2), "3");
    t.feed("\x1b[r\x1b[1;1Habcdef\x1b[1;3H\x1b[2P"); EQ(row(t, 0), "abef");
    t.feed("\x1b[2@"); EQ(row(t, 0), "ab  ef");
    t.feed("\x1b[1;2H\x1b[X"); EQ(row(t, 0), "a   ef");
    t.feed("\x1b[2;1H\x1b[L"); EQ(row(t, 3), "3");
    t.feed("\x1b[M"); EQ(row(t, 2), "3");
    t.feed("\x1b[5;1H\x1b(0lqk\x1b(B"); EQ(row(t, 4), "┌─┐");
    t.feed("\x1b[1;1H\ta"); EQ(t.cursor().col, 9);
    t.feed("\x1b[99;99H\x1b[6n"); EQ(t.takeResponses(), "\x1b[5;10R");
}

void alternateScreen() {
    Terminal t(3, 10);
    t.feed("shell\x1b[?1049h"); EQ(t.altScreen(), true); EQ(row(t, 0), "");
    t.feed("\x1b[Htui\n\n\n\n\n"); EQ(t.screenTop(), 0);
    t.feed("\x1b[?1049l"); EQ(row(t, 0), "shell"); EQ(t.cursor().col, 5);
}

void scrollback() {
    Terminal t(3, 10, 5);
    for (int i = 0; i < 20; ++i) t.feed("l" + std::to_string(i) + "\r\n");
    EQ(t.endLine() - t.firstLine(), 8); EQ(row(t, 0), "l18"); EQ(t.lineText(t.firstLine()), "l13");
    EQ(t.lineText(13), "l13");  // o número absoluto da linha não muda ao rolar
    t.feed("\x1b[3J"); EQ(t.firstLine(), t.screenTop());
    t.feed("abc"); t.clearHistory(); EQ(row(t, 0), "abc"); EQ(t.cursor().row, 0);
}

void reflow() {
    Terminal t(4, 10);
    t.feed("$ 0123456789abcdef\r\nx");
    EQ(row(t, 0), "$ 01234567");
    t.resize(4, 20); EQ(row(t, 0), "$ 0123456789abcdef"); EQ(row(t, 1), "x"); EQ(t.cursor().row, 1); EQ(t.cursor().col, 1);
    t.resize(4, 6); EQ(row(t, 0), "$ 0123"); EQ(row(t, 3), "x");
    t.resize(4, 40); EQ(row(t, 0), "$ 0123456789abcdef"); EQ(row(t, 1), "x");
    Terminal k(6, 10);  // teclado abre e fecha: o conteúdo volta ao mesmo sítio
    for (int i = 0; i < 9; ++i) k.feed("l" + std::to_string(i) + "\r\n");
    k.feed("$"); const std::string before = row(k, 0);
    k.resize(3, 10); EQ(row(k, 2), "$"); EQ(row(k, 1), "l8");
    k.resize(6, 10); EQ(row(k, 5), "$"); EQ(row(k, 0), before);
    Terminal c(6, 10);  // depois de "clear" encolher não traz o histórico de volta
    for (int i = 0; i < 9; ++i) c.feed("l" + std::to_string(i) + "\r\n");
    c.feed("\x1b[H\x1b[2J$ "); c.resize(4, 10); EQ(row(c, 0), "$");
    c.resize(6, 10); EQ(row(c, 0), "$");
    Terminal w(3, 5);
    w.feed("abcd你好"); w.resize(3, 20); EQ(row(w, 0), "abcd你好"); EQ(w.cursor().col, 8);
    Terminal a(4, 10);
    a.feed("main\x1b[?1049hALT"); a.resize(8, 30); a.feed("\x1b[?1049l"); EQ(row(a, 0), "main"); EQ(a.cursor().col, 4);
}

void replies() {
    Terminal t(3, 10);
    t.feed("\x1b[c"); EQ(t.takeResponses(), "\x1b[?62;22c");
    t.feed("\x1b[>c\x1b[5n"); EQ(t.takeResponses(), "\x1b[>41;1;0c\x1b[0n");
    t.feed("\x1b[?2026$p\x1b[?9999$p"); EQ(t.takeResponses(), "\x1b[?2026;2$y\x1b[?9999;0$y");
    t.feed("\x1b]11;?\x07"); EQ(t.takeResponses(), "\x1b]11;rgb:1111/1313/1818\x1b\\");
    t.feed("\x1b]0;Ol\xc3\xa1\x07\x07\x1b]52;c;b2s=\x1b\\\x1b]52;c;?\x07\x1b]7770;open;https://claude.ai/x\x07ok");
    const auto events = t.takeEvents();
    EQ(static_cast<int64_t>(events.size()), 4);
    if (events.size() == 4) {
        EQ(events[0].text, "Olá"); EQ(static_cast<int>(events[1].type), 2); EQ(events[2].text, "ok");
        EQ(events[3].text, "https://claude.ai/x");
    }
    EQ(t.takeResponses(), ""); EQ(row(t, 0), "ok");
    t.feed("\r\x1b]8;;https://a.b\x1b\\L\x1b]8;;\x1b\\N");
    EQ(*t.link(cell(t, 0, 0).link), "https://a.b"); EQ(cell(t, 0, 1).link, 0);
    t.feed("\r\x1b_Gx=1;AAAA\x1b\\\x1bPq#0\x1b\\Z"); EQ(row(t, 0), "ZN");
}

void keys() {
    Terminal t(3, 10);
    EQ(t.encodeKey(Key::Up, 0), "\x1b[A"); EQ(t.encodeKey(Key::Up, kCtrl), "\x1b[1;5A");
    t.feed("\x1b[?1h"); EQ(t.encodeKey(Key::Up, 0), "\x1bOA"); EQ(t.encodeKey(Key::Left, kShift), "\x1b[1;2D");
    EQ(t.encodeKey(Key::F1, 0), "\x1bOP"); EQ(t.encodeKey(Key::F12, 0), "\x1b[24~");
    EQ(t.encodeKey(Key::Tab, kShift), "\x1b[Z"); EQ(t.encodeKey(Key::Enter, kAlt), "\x1b\r"); EQ(t.encodeKey(Key::Escape, 0), "\x1b");
    EQ(t.encodeChar('c', kCtrl), "\x03"); EQ(t.encodeChar('b', kAlt), "\x1b" "b"); EQ(t.encodeChar(0xe9, 0), "é");
    t.feed("\x1b[>1u\x1b[?u"); EQ(t.takeResponses(), "\x1b[?1u");
    EQ(t.encodeKey(Key::Enter, kShift), "\x1b[13;2u"); EQ(t.encodeKey(Key::Enter, 0), "\r");
    EQ(t.encodeChar('c', kCtrl), "\x1b[99;5u"); EQ(t.encodeKey(Key::Escape, 0), "\x1b[27u");
    t.feed("\x1b[<u"); EQ(t.encodeChar('c', kCtrl), "\x03");
    EQ(t.encodePaste("a\r\nb\x1b[201~"), "a\rb[201~");
    t.feed("\x1b[?2004h"); EQ(t.encodePaste("a\nb"), "\x1b[200~a\nb\x1b[201~");
    EQ(t.encodeMouse(MouseAction::Press, 0, 1, 2, 0), "");
    t.feed("\x1b[?1000h\x1b[?1006h"); EQ(t.encodeMouse(MouseAction::Press, 0, 1, 2, 0), "\x1b[<0;3;2M");
    EQ(t.encodeMouse(MouseAction::WheelUp, 0, 0, 0, 0), "\x1b[<64;1;1M");
}

// Entrada aleatória: nunca pode sair dos limites nem deixar o ecrã inconsistente.
void fuzz() {
    std::mt19937 random(7);
    const std::string pieces[] = {"\x1b[", "\x1b]", "\x1bP", "\x1b", ";", ":", "?", ">", "9", "31", "H", "J", "K", "L", "M", "P", "@", "X", "r",
        "m", "h", "l", "1049", "S", "T", "b", "\n", "\r", "\t", "\b", "你", "👨‍💻", "\xef\xb8\x8f", "e\xcc\x81", "abc", "\x07", "\x1b\\", "4", "7", "\xff", "🇵🇹"};
    Terminal t(5, 8, 50);
    for (int i = 0; i < 400000; ++i) {
        t.feed(pieces[random() % std::size(pieces)]);
        if (random() % 200 == 0) t.resize(1 + static_cast<int>(random() % 12), 2 + static_cast<int>(random() % 20));
        if (random() % 5000 == 0) t.clearHistory();
        const Cursor c = t.cursor();
        if (c.row < 0 || c.row >= t.rows() || c.col < 0 || c.col >= t.cols()) { EQ(std::string("cursor fora do ecrã"), ""); return; }
        if (i % 50 == 0) for (int64_t line = t.screenTop(); line < t.endLine(); ++line) {
            if (static_cast<int>(t.line(line)->cells.size()) != t.cols()) { EQ(std::string("linha com largura errada"), ""); return; }
        }
        if (i % 1000 == 0) { t.takeEvents(); t.takeResponses(); (void)t.text(t.firstLine(), 0, t.endLine(), 5); }
    }
}

void speed() {
    std::string block;
    for (int i = 0; i < 20000; ++i) block += "\x1b[3" + std::to_string(i % 8) + "m    at com.amatch.File.method(File.kt:" + std::to_string(i) + ")\x1b[0m ✔ ok\r\n";
    Terminal t(50, 120);
    const auto start = std::chrono::steady_clock::now();
    size_t bytes = 0;
    for (int i = 0; i < 20; ++i) { t.feed(block); bytes += block.size(); }
    const double seconds = std::chrono::duration<double>(std::chrono::steady_clock::now() - start).count();
    std::printf("Velocidade: %.0f MB/s\n", static_cast<double>(bytes) / 1e6 / seconds);
    const auto resizeStart = std::chrono::steady_clock::now();
    t.resize(30, 60);
    std::printf("Reajuste de 10000 linhas: %.1f ms\n", std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - resizeStart).count());
}
}  // namespace

int main() {
    text(); utf8(); colors(); editing(); alternateScreen(); scrollback(); reflow(); replies(); keys(); fuzz(); speed();
    if (failures) { std::printf("%d verificações falharam.\n", failures); return EXIT_FAILURE; }
    std::puts("Todos os testes do motor do terminal passaram.");
}
