// Ponte JNI do editor. Cada Editor é usado só pela thread da interface; o índice de símbolos é partilhado.
#include <jni.h>

#include <string>
#include <vector>

#include "editor_core.h"
#include "terminal_core.h"

using namespace amatch::editor;

namespace {

std::shared_ptr<SymbolIndex> symbols() {
    static const auto index = std::make_shared<SymbolIndex>();
    return index;
}

struct Handle {
    Editor editor{symbols()};
    std::u16string frameText;
};

Handle* get(jlong handle) { return reinterpret_cast<Handle*>(handle); }

std::u16string text(JNIEnv* env, jstring value) {
    if (!value) return {};
    std::u16string out(static_cast<size_t>(env->GetStringLength(value)), u'\0');
    env->GetStringRegion(value, 0, static_cast<jsize>(out.size()), reinterpret_cast<jchar*>(out.data()));
    return out;
}

/** Nomes de ficheiros e etiquetas: UTF-8 modificado chega, porque só são comparados entre si. */
std::string narrow(JNIEnv* env, jstring value) {
    if (!value) return {};
    const char* chars = env->GetStringUTFChars(value, nullptr);
    std::string out = chars ? chars : "";
    if (chars) env->ReleaseStringUTFChars(value, chars);
    return out;
}

jstring javaString(JNIEnv* env, const std::u16string& value) {
    return env->NewString(reinterpret_cast<const jchar*>(value.data()), static_cast<jsize>(value.size()));
}

jintArray javaInts(JNIEnv* env, const std::vector<jint>& values) {
    jintArray out = env->NewIntArray(static_cast<jsize>(values.size()));
    if (out) env->SetIntArrayRegion(out, 0, static_cast<jsize>(values.size()), values.data());
    return out;
}

jlong pack(int high, int low) { return static_cast<jlong>(static_cast<uint64_t>(static_cast<uint32_t>(high)) << 32 | static_cast<uint32_t>(low)); }

constexpr int kRowInts = 7, kFoldable = 1, kFolded = 2, kFirstPart = 4;

/**
 * Tudo o que é preciso para desenhar as linhas visíveis:
 * [linhas, (linha, opções, primeiro segmento, segmentos, coluna inicial, coluna final, indentação)…, (início, tamanho, coluna visual, largura, tipo)…]
 * Um segmento é texto ASCII seguido do mesmo tipo, ou um único símbolo não ASCII.
 */
std::vector<jint> buildFrame(Handle& handle, int firstRow, int count, int firstColumn, int columns, bool colors) {
    Editor& editor = handle.editor;
    std::vector<jint> rows, segments;
    handle.frameText.clear();
    const int total = editor.rowCount();
    auto [line, part] = editor.lineAtRow(std::max(0, firstRow));
    std::vector<int> starts = editor.wrapStarts(line);
    int shown = 0;
    static const std::vector<Span> plain;
    for (int row = std::max(0, firstRow); row < total && shown < count; ++row, ++shown) {
        const std::u16string& source = editor.line(line);
        const int from = starts[static_cast<size_t>(part)];
        const bool last = part + 1 >= static_cast<int>(starts.size());
        const int to = last ? static_cast<int>(source.size()) : starts[static_cast<size_t>(part) + 1];
        const std::vector<Span>& spans = colors ? editor.spans(line) : plain;
        const int firstSegment = static_cast<int>(segments.size() / 5);
        const size_t indent = source.find_first_not_of(u" \t");
        const int indentation = part > 0 ? 0 : indent == std::u16string::npos ? -1 : editor.visualColumn(line, 0, static_cast<int>(indent));

        size_t span = 0;
        int column = 0;
        bool open = false;
        for (int at = from; at < to && column < firstColumn + columns;) {
            const char16_t ch = source[static_cast<size_t>(at)];
            if (ch == u'\t') { const int next = editor.visualColumn(line, from, at + 1); column = next; ++at; open = false; continue; }
            while (span < spans.size() && spans[span].end <= at) ++span;
            const int kind = span < spans.size() && spans[span].start <= at ? static_cast<int>(spans[span].kind) : -1;
            if (ch < 0x80) {
                if (column < firstColumn) { ++column; ++at; continue; }
                if (ch == u' ') {
                    // Espaços dentro de um segmento já aberto evitam cortes; soltos não precisam de desenho.
                    if (open && segments.back() == kind) { handle.frameText += ch; ++segments[segments.size() - 4]; ++segments[segments.size() - 2]; }
                    else open = false;
                } else if (open && segments.back() == kind) {
                    handle.frameText += ch; ++segments[segments.size() - 4]; ++segments[segments.size() - 2];
                } else {
                    segments.insert(segments.end(), {static_cast<jint>(handle.frameText.size()), 1, column, 1, kind});
                    handle.frameText += ch;
                    open = true;
                }
                ++column;
                ++at;
                continue;
            }
            // Um símbolo com os seus modificadores (acentos soltos, tons de pele, ZWJ).
            int end = at + 1;
            if (ch >= 0xd800 && ch < 0xdc00 && end < to) ++end;
            const int width = std::max(1, editor.visualColumn(line, at, end));
            while (end < to && (source[static_cast<size_t>(end)] == 0x200d || source[static_cast<size_t>(end) - 1] == 0x200d ||
                    (source[static_cast<size_t>(end)] >= 0x300 && editor.visualColumn(line, at, end + 1) == width && !(source[static_cast<size_t>(end)] >= 0xd800 && source[static_cast<size_t>(end)] < 0xdc00)))) ++end;
            const int advance = std::max(1, editor.visualColumn(line, at, end));
            if (column + advance > firstColumn) {
                segments.insert(segments.end(), {static_cast<jint>(handle.frameText.size()), end - at, column, advance, kind});
                handle.frameText.append(source, static_cast<size_t>(at), static_cast<size_t>(end - at));
            }
            open = false;
            column += advance;
            at = end;
        }
        const int flags = (part == 0 ? kFirstPart : 0) | (part == 0 && editor.foldable(line) ? kFoldable : 0) | (editor.folded(line) ? kFolded : 0);
        rows.insert(rows.end(), {line, flags, firstSegment, static_cast<jint>(segments.size() / 5) - firstSegment, from, to, indentation});
        if (!last) ++part;
        else {
            part = 0;
            const int next = editor.nextVisible(line + 1);
            if (next >= editor.lineCount()) { ++shown; break; }
            line = next;
            starts = editor.wrapStarts(line);
        }
    }
    std::vector<jint> out;
    out.reserve(1 + rows.size() + segments.size());
    out.push_back(shown);
    out.insert(out.end(), rows.begin(), rows.end());
    out.insert(out.end(), segments.begin(), segments.end());
    static_assert(kRowInts == 7);
    return out;
}

}  // namespace

#define NATIVE(type, name) extern "C" JNIEXPORT type JNICALL Java_com_amatchstudio_code_ide_EditorEngineBridge_##name

NATIVE(jlong, create)(JNIEnv*, jclass) { return reinterpret_cast<jlong>(new Handle()); }
NATIVE(void, destroy)(JNIEnv*, jclass, jlong handle) { delete get(handle); }

NATIVE(void, setText)(JNIEnv* env, jclass, jlong handle, jstring value, jstring fileName) {
    get(handle)->editor.setText(text(env, value), narrow(env, fileName));
}
NATIVE(jstring, getText)(JNIEnv* env, jclass, jlong handle) { return javaString(env, get(handle)->editor.text()); }
NATIVE(jstring, selectedText)(JNIEnv* env, jclass, jlong handle) { return javaString(env, get(handle)->editor.selectedText()); }
NATIVE(jstring, textRange)(JNIEnv* env, jclass, jlong handle, jint from, jint to) {
    Editor& editor = get(handle)->editor;
    return javaString(env, editor.textBetween(editor.position(from), editor.position(to)));
}
NATIVE(jstring, languageName)(JNIEnv* env, jclass, jlong handle) {
    return env->NewStringUTF(std::string(languageName(get(handle)->editor.language())).c_str());
}
NATIVE(void, configure)(JNIEnv*, jclass, jlong handle, jint tabSize, jint wrapColumns) {
    get(handle)->editor.setTabSize(tabSize);
    get(handle)->editor.setWrapColumns(wrapColumns);
}

/** Linhas, linhas visuais, âncora, cursor, offsets da seleção, anular, refazer, revisão e parênteses. */
NATIVE(void, state)(JNIEnv* env, jclass, jlong handle, jintArray out) {
    Editor& editor = get(handle)->editor;
    Position open{-1, -1}, close{-1, -1};
    if (!editor.hasSelection()) editor.matchingBracket(open, close);
    const jint values[] = {editor.lineCount(), editor.rowCount(), editor.anchor().line, editor.anchor().col, editor.cursor().line, editor.cursor().col,
        editor.offset(editor.selectionStart()), editor.offset(editor.selectionEnd()), editor.canUndo(), editor.canRedo(), static_cast<jint>(editor.revision()),
        open.line, open.col, close.line, close.col, editor.maxColumns()};
    if (env->GetArrayLength(out) >= static_cast<jsize>(std::size(values))) env->SetIntArrayRegion(out, 0, static_cast<jsize>(std::size(values)), values);
}

NATIVE(jintArray, frame)(JNIEnv* env, jclass, jlong handle, jint firstRow, jint count, jint firstColumn, jint columns, jboolean colors) {
    return javaInts(env, buildFrame(*get(handle), firstRow, count, firstColumn, columns, colors));
}
NATIVE(jstring, frameText)(JNIEnv* env, jclass, jlong handle) { return javaString(env, get(handle)->frameText); }

/** Linha visual (32 bits altos) e coluna visual (baixos) de uma posição. */
NATIVE(jlong, locate)(JNIEnv*, jclass, jlong handle, jint line, jint col) {
    const Editor& editor = get(handle)->editor;
    line = std::clamp(line, 0, editor.lineCount() - 1);
    const std::vector<int> starts = editor.wrapStarts(line);
    size_t part = 0;
    while (part + 1 < starts.size() && starts[part + 1] <= col) ++part;
    return pack(editor.rowOfLine(line) + static_cast<int>(part), editor.visualColumn(line, starts[part], col));
}
/** Linha e coluna do documento sob uma posição visual. */
NATIVE(jlong, positionAt)(JNIEnv*, jclass, jlong handle, jint row, jint column) {
    const Editor& editor = get(handle)->editor;
    if (row >= editor.rowCount()) return pack(editor.lineCount() - 1, static_cast<int>(editor.line(editor.lineCount() - 1).size()));
    const auto [line, part] = editor.lineAtRow(std::max(0, row));
    const std::vector<int> starts = editor.wrapStarts(line);
    const bool last = static_cast<size_t>(part) + 1 >= starts.size();
    const int end = last ? static_cast<int>(editor.line(line).size()) : starts[static_cast<size_t>(part) + 1] - 1;
    return pack(line, editor.columnAt(line, starts[static_cast<size_t>(part)], end, std::max(0, column)));
}
NATIVE(jlong, positionOf)(JNIEnv*, jclass, jlong handle, jint offset) {
    const Position position = get(handle)->editor.position(offset);
    return pack(position.line, position.col);
}
/** Converte offsets crescentes em pares (linha, coluna). */
NATIVE(jintArray, positionsOf)(JNIEnv* env, jclass, jlong handle, jintArray offsets) {
    const Editor& editor = get(handle)->editor;
    std::vector<jint> values(static_cast<size_t>(env->GetArrayLength(offsets))), out;
    env->GetIntArrayRegion(offsets, 0, static_cast<jsize>(values.size()), values.data());
    out.reserve(values.size() * 2);
    int line = 0, start = 0;
    for (const jint offset : values) {
        while (line + 1 < editor.lineCount() && offset > start + static_cast<int>(editor.line(line).size())) start += static_cast<int>(editor.line(line++).size()) + 1;
        out.push_back(line);
        out.push_back(std::clamp(offset - start, 0, static_cast<int>(editor.line(line).size())));
    }
    return javaInts(env, out);
}

NATIVE(void, select)(JNIEnv*, jclass, jlong handle, jint anchorLine, jint anchorCol, jint line, jint col) {
    get(handle)->editor.select({anchorLine, anchorCol}, {line, col});
}
NATIVE(void, selectWordAt)(JNIEnv*, jclass, jlong handle, jint line, jint col) { get(handle)->editor.selectWord({line, col}); }
NATIVE(void, type)(JNIEnv* env, jclass, jlong handle, jstring value) { get(handle)->editor.type(text(env, value)); }
NATIVE(void, insert)(JNIEnv* env, jclass, jlong handle, jstring value) { get(handle)->editor.insert(text(env, value)); }
NATIVE(void, replaceRange)(JNIEnv* env, jclass, jlong handle, jint from, jint to, jstring value, jboolean typing) {
    Editor& editor = get(handle)->editor;
    editor.replace(editor.position(from), editor.position(to), text(env, value), typing);
}

/** Ordem igual à de EditorCommand em EditorEngine.kt. */
NATIVE(void, command)(JNIEnv*, jclass, jlong handle, jint command, jint argument, jboolean extend) {
    Editor& editor = get(handle)->editor;
    switch (command) {
        case 0: editor.undo(); break;
        case 1: editor.redo(); break;
        case 2: editor.backspace(argument != 0); break;
        case 3: editor.deleteForward(argument != 0); break;
        case 4: editor.indent(argument != 0); break;
        case 5: editor.toggleLineComment(); break;
        case 6: editor.toggleBlockComment(); break;
        case 7: editor.duplicateLines(); break;
        case 8: editor.deleteLines(); break;
        case 9: editor.moveLines(argument); break;
        case 10: editor.joinLines(); break;
        case 11: editor.selectLine(); break;
        case 12: editor.selectWord(editor.cursor()); break;
        case 13: editor.selectAll(); break;
        case 14: editor.moveHorizontally(argument, false, extend); break;
        case 15: editor.moveHorizontally(argument, true, extend); break;
        case 16: editor.moveVertically(argument, extend); break;
        case 17: editor.moveToLineEdge(argument != 0, extend); break;
        case 18: editor.toggleFold(argument); break;
        default: break;
    }
}

NATIVE(jstring, completionPrefix)(JNIEnv* env, jclass, jlong handle) {
    // O prefixo só tem letras, algarismos e "_": dentro do plano básico, por isso UTF-8 modificado serve.
    return env->NewStringUTF(get(handle)->editor.completionPrefix().c_str());
}
/** Cada sugestão: tipo (um algarismo), nome e descrição, separados por tabulações. */
NATIVE(jobjectArray, complete)(JNIEnv* env, jclass, jlong handle, jint limit) {
    const std::vector<Completion> items = get(handle)->editor.complete(static_cast<size_t>(std::max(0, limit)));
    jobjectArray out = env->NewObjectArray(static_cast<jsize>(items.size()), env->FindClass("java/lang/String"), nullptr);
    for (size_t i = 0; out && i < items.size(); ++i) {
        const std::string row = std::to_string(static_cast<int>(items[i].kind)) + "\t" + items[i].label + "\t" + items[i].detail;
        jstring value = env->NewStringUTF(row.c_str());
        env->SetObjectArrayElement(out, static_cast<jsize>(i), value);
        env->DeleteLocalRef(value);
    }
    return out;
}
NATIVE(void, accept)(JNIEnv* env, jclass, jlong handle, jint kind, jstring label) {
    get(handle)->editor.accept({static_cast<Completion::Kind>(kind), narrow(env, label), {}, 0});
}

// ---- partilhado

NATIVE(void, indexFile)(JNIEnv* env, jclass, jstring path, jstring value) {
    const std::string name = narrow(env, path);
    symbols()->update(name, text(env, value), languageFor(name));
}
NATIVE(void, clearIndex)(JNIEnv*, jclass) { symbols()->clear(); }

/** Realce de um texto isolado: ternos (início, fim, tipo). */
NATIVE(jintArray, highlight)(JNIEnv* env, jclass, jstring value, jstring fileName) {
    const std::u16string source = text(env, value);
    const Language& language = languageFor(narrow(env, fileName));
    std::vector<jint> out;
    std::vector<Span> spans;
    LineState state = 0;
    for (size_t start = 0; start <= source.size();) {
        const size_t end = std::min(source.find(u'\n', start), source.size());
        state = highlight(language, std::u16string_view(source).substr(start, end - start), state, spans);
        for (const Span& span : spans) {
            out.push_back(static_cast<jint>(start) + span.start);
            out.push_back(static_cast<jint>(start) + span.end);
            out.push_back(static_cast<jint>(span.kind));
        }
        start = end + 1;
    }
    return javaInts(env, out);
}
