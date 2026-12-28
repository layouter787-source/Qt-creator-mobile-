#include "editor_core.h"

#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <random>

using namespace amatch::editor;

static int failures = 0;
#define CHECK(condition) do { if (!(condition)) { std::printf("FALHOU linha %d: %s\n", __LINE__, #condition); ++failures; } } while (0)

static std::string ascii(const std::u16string& text) { std::string out; for (char16_t ch : text) out += ch < 128 ? static_cast<char>(ch) : '?'; return out; }
static void checkText(const Editor& editor, const char* expected, int line) {
    const std::string actual = ascii(editor.text());
    if (actual != expected) { std::printf("FALHOU linha %d:\n--- obtido\n%s\n--- esperado\n%s\n", line, actual.c_str(), expected); ++failures; }
}
#define TEXT(editor, expected) checkText(editor, expected, __LINE__)
static void typeAll(Editor& editor, std::u16string_view text) { for (char16_t ch : text) editor.type(std::u16string_view(&ch, 1)); }
static Token kindAt(Editor& editor, int line, int col) { for (const Span& span : editor.spans(line)) if (col >= span.start && col < span.end) return span.kind; return Token::Punctuation; }
static bool offers(const Editor& editor, const char* label) { for (const auto& item : editor.complete(40)) if (item.label == label) return true; return false; }

static void editing() {
    Editor editor;
    editor.setText(u"", "A.kt");
    typeAll(editor, u"fun main() {\nprintln(\"oi\")\n");
    TEXT(editor, "fun main() {\n    println(\"oi\")\n    \n}");
    CHECK((editor.cursor() == Position{2, 4}));
    while (editor.undo()) {}
    TEXT(editor, "");
    while (editor.redo()) {}
    TEXT(editor, "fun main() {\n    println(\"oi\")\n    \n}");

    editor.setText(u"abc", "a.txt");
    editor.select({0, 3}, {0, 3});
    typeAll(editor, u"def");
    CHECK(editor.undo());
    TEXT(editor, "abc");
    CHECK((editor.cursor() == Position{0, 3}));
    typeAll(editor, u"don't");
    TEXT(editor, "abcdon't");

    editor.setText(u"a\r\nb\rc", "a.txt");
    TEXT(editor, "a\nb\nc");
    CHECK(editor.length() == 5);

    editor.setText(u"()", "A.kt");
    editor.select({0, 1}, {0, 1});
    editor.backspace();
    TEXT(editor, "");
    editor.setText(u"        x", "A.kt");
    editor.select({0, 8}, {0, 8});
    editor.backspace();
    TEXT(editor, "    x");
    editor.setText(u"foo", "A.kt");
    editor.selectAll();
    editor.type(u"(");
    TEXT(editor, "(foo)");
    CHECK(ascii(editor.selectedText()) == "foo");

    editor.setText(u"x\U0001F600y", "A.kt");
    editor.select({0, 3}, {0, 3});
    editor.backspace();
    TEXT(editor, "xy");
    editor.setText(u"a\ne\u0301", "A.kt");
    editor.select({1, 2}, {1, 2});
    editor.moveHorizontally(-1, false, false);
    CHECK((editor.cursor() == Position{1, 0}));
    editor.setText(u"if (a) {\n    b\n    ", "A.kt");
    editor.select({2, 4}, {2, 4});
    editor.type(u"}");
    TEXT(editor, "if (a) {\n    b\n}");
}

static void lines() {
    Editor editor;
    editor.setText(u"a\n  b\nc", "A.kt");
    editor.select({0, 0}, {1, 3});
    editor.toggleLineComment();
    TEXT(editor, "// a\n//   b\nc");
    editor.toggleLineComment();
    TEXT(editor, "a\n  b\nc");
    editor.indent(false);
    TEXT(editor, "    a\n      b\nc");
    editor.undo();
    TEXT(editor, "a\n  b\nc");
    editor.select({0, 1}, {0, 1});
    editor.moveLines(1);
    TEXT(editor, "  b\na\nc");
    CHECK((editor.cursor() == Position{1, 1}));
    editor.duplicateLines();
    TEXT(editor, "  b\na\na\nc");
    editor.deleteLines();
    TEXT(editor, "  b\na\nc");
    editor.select({0, 0}, {0, 0});
    editor.joinLines();
    TEXT(editor, "  b a\nc");
    editor.selectAll();
    editor.toggleBlockComment();
    TEXT(editor, "/*   b a\nc */");
    editor.toggleBlockComment();
    TEXT(editor, "  b a\nc");
    editor.select({1, 0}, {1, 0});
    editor.deleteLines();
    TEXT(editor, "  b a");
}

static void highlighting() {
    Editor editor;
    editor.setText(u"val a = \"x ${b + \"y\"} $c\" // TODO z\n/* um\ndois */ fun f() = 1\n\"\"\"\nraw\n\"\"\"\nclass A", "A.kt");
    CHECK(kindAt(editor, 0, 0) == Token::Keyword);
    CHECK(kindAt(editor, 0, 9) == Token::String);
    CHECK(kindAt(editor, 0, 13) == Token::Variable);
    CHECK(kindAt(editor, 0, 18) == Token::String);
    CHECK(kindAt(editor, 0, 23) == Token::Variable);
    CHECK(kindAt(editor, 0, 30) == Token::Todo);
    CHECK(kindAt(editor, 2, 0) == Token::Comment);
    CHECK(kindAt(editor, 2, 8) == Token::Keyword);
    CHECK(kindAt(editor, 2, 12) == Token::Function);
    CHECK(kindAt(editor, 4, 0) == Token::String);
    CHECK(kindAt(editor, 6, 0) == Token::Keyword);
    CHECK(kindAt(editor, 6, 6) == Token::Type);
    // Abrir um comentário muda as linhas de baixo; anular repõe-nas.
    editor.select({0, 0}, {0, 0});
    editor.insert(u"/*");
    CHECK(kindAt(editor, 1, 0) == Token::Comment);
    editor.undo();
    CHECK(kindAt(editor, 6, 0) == Token::Keyword);

    editor.setText(u"<a x=\"1\"\n  y='2'>t &amp; <!-- c\nd --></a>", "a.xml");
    CHECK(kindAt(editor, 0, 1) == Token::Tag);
    CHECK(kindAt(editor, 0, 3) == Token::Attribute);
    CHECK(kindAt(editor, 1, 2) == Token::Attribute);
    CHECK(kindAt(editor, 1, 11) == Token::Constant);
    CHECK(kindAt(editor, 2, 0) == Token::Comment);
    CHECK(kindAt(editor, 2, 5) == Token::Tag);
    editor.setText(u"{\"k\": [1, true, \"v\"]}", "a.json");
    CHECK(kindAt(editor, 0, 1) == Token::Attribute);
    CHECK(kindAt(editor, 0, 7) == Token::Number);
    CHECK(kindAt(editor, 0, 10) == Token::Constant);
    CHECK(kindAt(editor, 0, 16) == Token::String);
    editor.setText(u"def f(x):\n    return '''a\nb''' # c", "a.py");
    CHECK(kindAt(editor, 0, 4) == Token::Function);
    CHECK(kindAt(editor, 2, 0) == Token::String);
    CHECK(kindAt(editor, 2, 5) == Token::Comment);
    editor.setText(u"#include <vector>\nint main() { return 0; }", "a.cpp");
    CHECK(kindAt(editor, 0, 0) == Token::Preprocessor);
    CHECK(kindAt(editor, 0, 9) == Token::String);
    CHECK(kindAt(editor, 1, 0) == Token::Type);
    CHECK(languageName(languageFor("CMakeLists.txt")) == "CMake");
    CHECK(languageName(languageFor("notas.txt")) == "Texto");
}

static void view() {
    Editor editor;
    editor.setText(u"fun a() {\n    b\n    if (c) {\n        d\n    }\n}\nfim", "A.kt");
    CHECK(editor.foldable(0) && editor.foldable(2) && !editor.foldable(1));
    editor.toggleFold(0);
    CHECK(editor.rowCount() == 3);
    CHECK(editor.lineAtRow(1).first == 5);
    editor.select({0, 0}, {0, 0});
    editor.moveVertically(1, false);
    CHECK(editor.cursor().line == 5);
    editor.toggleFold(0);
    CHECK(editor.rowCount() == 7);
    editor.setText(u"aaaa bbbb cccc dddd\nx", "a.txt");
    editor.setWrapColumns(10);
    CHECK((editor.wrapStarts(0) == std::vector<int>{0, 10}));
    CHECK(editor.rowCount() == 3 && editor.rowOfLine(1) == 2);
    Position open, close;
    editor.setText(u"f(a, \")\", [b])", "A.kt");
    editor.select({0, 1}, {0, 1});
    CHECK(editor.matchingBracket(open, close));
    CHECK((close == Position{0, 13}));
}

static void completion() {
    auto index = std::make_shared<SymbolIndex>();
    index->update("/p/Outro.kt", u"class PainelPrincipal {\n    fun abrirPainel() {\n        val local = 1\n    }\n}", languageFor("Outro.kt"));
    Editor editor(index);
    editor.setText(u"val contadorTotal = 1\nfun usar() {\n    cont\n}", "A.kt");
    editor.select({2, 8}, {2, 8});
    CHECK(!editor.complete(5).empty() && editor.complete(5)[0].label == "contadorTotal");
    editor.accept(editor.complete(5)[0]);
    CHECK(ascii(editor.line(2)) == "    contadorTotal");
    editor.setText(u"    abrir", "A.kt");
    editor.select({0, 9}, {0, 9});
    CHECK(offers(editor, "abrirPainel"));
    editor.setText(u"loc", "A.kt");
    editor.select({0, 3}, {0, 3});
    CHECK(!offers(editor, "local"));
    editor.setText(u"PP", "A.kt");
    editor.select({0, 2}, {0, 2});
    CHECK(offers(editor, "PainelPrincipal"));
    editor.setText(u"    whe", "A.kt");
    editor.select({0, 7}, {0, 7});
    for (const auto& item : editor.complete(20)) if (item.kind == Completion::Kind::Snippet && item.label == "when") { editor.accept(item); break; }
    TEXT(editor, "    when () {\n        else -> \n    }");
    CHECK((editor.cursor() == Position{0, 10}));
    editor.setText(u"// con", "A.kt");
    editor.select({0, 6}, {0, 6});
    CHECK(editor.complete(5).empty());
}

/** Edições ao acaso contra um modelo simples; realce incremental igual ao calculado de raiz. */
static void fuzz(unsigned seed, int steps) {
    std::mt19937 random(seed);
    const std::u16string pieces[] = {u"a", u"\n", u"{", u"}", u"\"", u"/*", u"*/", u"//", u"$", u"${", u"\"\"\"", u" ", u"\t", u"\U0001F600", u"é", u"(", u")", u"fun x", u"\r\n", u"'"};
    Editor editor;
    editor.setText(u"fun a() {\n    val b = 1\n}\n", "A.kt");
    std::u16string start = editor.text();
    const auto position = [&] { return editor.position(static_cast<int>(random() % static_cast<unsigned>(editor.length() + 1))); };
    int undoable = 0;
    for (int i = 0; i < steps; ++i) {
        const std::u16string before = editor.text();
        switch (random() % 16) {
            case 0: editor.select(position(), position()); break;
            case 1: { const Position at = position(); editor.select(at, at); break; }
            case 2: editor.backspace(random() % 2); break;
            case 3: editor.deleteForward(random() % 2); break;
            case 4: editor.newline(); break;
            case 5: editor.indent(random() % 2); break;
            case 6: editor.toggleLineComment(); break;
            case 7: editor.moveLines(random() % 2 ? 1 : -1); break;
            case 8: if (random() % 3 == 0) editor.duplicateLines(); else editor.deleteLines(); break;
            case 9: editor.joinLines(); break;
            case 10: editor.toggleFold(static_cast<int>(random() % static_cast<unsigned>(editor.lineCount()))); break;
            case 11: editor.moveVertically(static_cast<int>(random() % 9) - 4, random() % 2); break;
            case 12: editor.setWrapColumns(static_cast<int>(random() % 3) * 12); break;
            case 13: { const auto items = editor.complete(5); if (!items.empty()) editor.accept(items[random() % items.size()]); break; }
            case 14: if (editor.undo()) { const std::u16string undone = editor.text(); editor.redo(); if (editor.text() != before) { std::printf("refazer diferente (semente %u passo %d)\n", seed, i); ++failures; return; } editor.undo(); if (editor.text() != undone) { ++failures; return; } } break;
            default: editor.type(pieces[random() % std::size(pieces)]);
        }
        ++undoable;
        const std::u16string now = editor.text();
        if (editor.length() != static_cast<int>(now.size())) { std::printf("tamanho errado (semente %u passo %d)\n", seed, i); ++failures; return; }
        if (editor.offset(editor.position(editor.offset(editor.cursor()))) != editor.offset(editor.cursor())) { ++failures; return; }
        const int rows = editor.rowCount();
        if (rows < 1 || editor.lineAtRow(rows - 1).first >= editor.lineCount()) { ++failures; return; }
        if (i % 7 == 0) {
            Editor fresh;
            fresh.setText(now, "A.kt");
            const int line = static_cast<int>(random() % static_cast<unsigned>(editor.lineCount()));
            const auto& left = editor.spans(line);
            const auto& right = fresh.spans(line);
            bool same = left.size() == right.size();
            for (size_t k = 0; same && k < left.size(); ++k) same = left[k].start == right[k].start && left[k].end == right[k].end && left[k].kind == right[k].kind;
            if (!same) { std::printf("realce incremental diferente (semente %u passo %d linha %d)\n", seed, i, line); ++failures; return; }
        }
        if (now.size() > 6000) { editor.selectAll(); editor.backspace(); }
    }
    while (editor.undo()) {}
    if (steps < 4000 && editor.text() != start) { std::printf("anular tudo não repôs o início (semente %u)\n", seed); ++failures; }
}

static void speed() {
    std::u16string text;
    for (int i = 0; i < 100'000; ++i) text += u"    val valorNumero" + std::u16string(1, static_cast<char16_t>(u'a' + i % 26)) + u" = calcular(\"texto $i\", 42) // nota\n";
    const auto time = [](const char* label, auto action) {
        const auto start = std::chrono::steady_clock::now();
        action();
        std::printf("%-28s %8.3f ms\n", label, std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - start).count());
    };
    Editor editor;
    time("abrir 100 mil linhas", [&] { editor.setText(text, "A.kt"); });
    time("realçar tudo", [&] { editor.spans(editor.lineCount() - 1); });
    editor.select({50'000, 0}, {50'000, 0});
    time("escrever uma letra + ecrã", [&] { editor.type(u"x"); for (int i = 0; i < 60; ++i) editor.spans(49'980 + i); });
    time("nova linha + ecrã", [&] { editor.newline(); for (int i = 0; i < 60; ++i) editor.spans(49'980 + i); editor.rowCount(); });
    editor.type(u"v"); editor.type(u"a"); editor.type(u"l");
    time("autocompletar", [&] { editor.complete(20); });
    time("offset do cursor", [&] { editor.offset(editor.cursor()); });
}

int main(int argc, char** argv) {
    editing();
    lines();
    highlighting();
    view();
    completion();
    const int seeds = argc > 1 ? std::atoi(argv[1]) : 40;
    for (int seed = 1; seed <= seeds && failures < 5; ++seed) fuzz(static_cast<unsigned>(seed), 1500);
    speed();
    if (failures) { std::printf("%d falha(s)\n", failures); return 1; }
    std::puts("editor_core: tudo certo");
}
