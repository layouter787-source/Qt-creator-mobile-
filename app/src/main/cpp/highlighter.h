// Realce de sintaxe por linhas. Cada linha é analisada uma vez a partir do estado em que a anterior
// terminou; depois de uma edição só se repetem as linhas cujo estado inicial mudou.
#pragma once

#include <cstdint>
#include <string_view>
#include <vector>

namespace amatch::editor {

// Os valores coincidem com syntaxTokenColor() em SyntaxThemes.kt.
enum class Token : uint8_t {
    Keyword, Type, Function, Variable, Constant, Number, String, Character, Comment, DocComment, Annotation,
    Operator, Punctuation, Preprocessor, Tag, Attribute, Error, Todo, DocTag
};

struct Span { int start, end; Token kind; };

/** Pilha de contextos abertos no fim da linha (strings, comentários, interpolações), um por byte. */
using LineState = uint64_t;

struct Language;

const Language& languageFor(std::string_view fileName);
LineState highlight(const Language& language, std::u16string_view line, LineState state, std::vector<Span>& out);

std::string_view languageName(const Language& language);
std::string_view lineComment(const Language& language);
std::string_view blockCommentOpen(const Language& language);
std::string_view blockCommentClose(const Language& language);
/** Palavras da linguagem e nomes comuns da sua biblioteca, separados por espaços. */
std::string_view keywords(const Language& language);
std::string_view libraryTypes(const Language& language);
std::string_view libraryMembers(const Language& language);

struct Snippet { const char* label; const char* detail; const char* body; };  // $0 = posição final do cursor
const std::vector<Snippet>& snippets(const Language& language);

}  // namespace amatch::editor
