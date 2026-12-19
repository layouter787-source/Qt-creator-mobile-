#include "syntax_core.h"
#include "grammar_engine.h"

#include <algorithm>
#include <cctype>
#include <mutex>
#include <string>
#include <unordered_set>
#include <utility>

namespace amatch::syntax {
namespace {

std::mutex definitionsMutex;
std::vector<std::shared_ptr<const LanguageDefinition>> definitions;

std::string lower(std::string_view input) {
    std::string value(input);
    std::transform(value.begin(), value.end(), value.begin(), [](unsigned char ch) {
        return static_cast<char>(std::tolower(ch));
    });
    return value;
}

std::string extension(std::string_view fileName) {
    const size_t slash = fileName.find_last_of("/\\");
    const std::string_view base = slash == std::string_view::npos ? fileName : fileName.substr(slash + 1);
    const size_t dot = base.find_last_of('.');
    if (dot == std::string_view::npos) return lower(base);
    return lower(base.substr(dot + 1));
}

bool isWordStart(char16_t ch) {
    return ch == u'_' || ch == u'$' || ch >= 0x80 || (ch >= u'a' && ch <= u'z') || (ch >= u'A' && ch <= u'Z');
}

bool isWord(char16_t ch) { return isWordStart(ch) || (ch >= u'0' && ch <= u'9'); }

bool isDigit(char16_t ch) { return ch >= u'0' && ch <= u'9'; }

std::string ascii(std::u16string_view text) {
    std::string result;
    result.reserve(text.size());
    for (char16_t ch : text) result.push_back(ch <= 0x7f ? static_cast<char>(ch) : '?');
    return result;
}

using Words = std::unordered_set<std::string_view>;

const Words& keywords(Language language) {
    static const Words c = {"auto", "break", "case", "char", "const", "continue", "default", "do", "double", "else", "enum", "extern", "float", "for", "goto", "if", "inline", "int", "long", "register", "restrict", "return", "short", "signed", "sizeof", "static", "struct", "switch", "typedef", "union", "unsigned", "void", "volatile", "while", "_Bool"};
    static const Words cpp = {"alignas", "alignof", "and", "asm", "auto", "bool", "break", "case", "catch", "char", "class", "const", "constexpr", "continue", "decltype", "default", "delete", "do", "double", "else", "enum", "explicit", "export", "extern", "false", "final", "float", "for", "friend", "goto", "if", "inline", "int", "long", "mutable", "namespace", "new", "noexcept", "not", "nullptr", "operator", "override", "private", "protected", "public", "register", "reinterpret_cast", "return", "short", "signed", "sizeof", "static", "static_assert", "static_cast", "struct", "switch", "template", "this", "thread_local", "throw", "true", "try", "typedef", "typename", "union", "unsigned", "using", "virtual", "void", "volatile", "wchar_t", "while"};
    static const Words kotlin = {"abstract", "actual", "annotation", "as", "break", "by", "catch", "class", "companion", "const", "constructor", "continue", "data", "do", "else", "enum", "expect", "false", "final", "finally", "for", "fun", "if", "import", "in", "infix", "init", "inline", "inner", "interface", "internal", "is", "lateinit", "noinline", "object", "open", "operator", "out", "override", "package", "private", "protected", "public", "reified", "return", "sealed", "suspend", "tailrec", "this", "throw", "try", "typealias", "val", "var", "vararg", "when", "while"};
    static const Words java = {"abstract", "assert", "boolean", "break", "byte", "case", "catch", "char", "class", "const", "continue", "default", "do", "double", "else", "enum", "extends", "final", "finally", "float", "for", "if", "implements", "import", "instanceof", "int", "interface", "long", "native", "new", "package", "private", "protected", "public", "return", "short", "static", "strictfp", "super", "switch", "synchronized", "this", "throw", "throws", "transient", "try", "void", "volatile", "while"};
    static const Words scripting = {"async", "await", "break", "case", "catch", "class", "const", "continue", "debugger", "default", "delete", "do", "else", "export", "extends", "false", "finally", "for", "from", "function", "if", "import", "in", "instanceof", "let", "new", "null", "of", "return", "static", "super", "switch", "this", "throw", "true", "try", "typeof", "undefined", "var", "void", "while", "with", "yield"};
    static const Words python = {"and", "as", "assert", "async", "await", "break", "class", "continue", "def", "del", "elif", "else", "except", "False", "finally", "for", "from", "global", "if", "import", "in", "is", "lambda", "None", "nonlocal", "not", "or", "pass", "raise", "return", "True", "try", "while", "with", "yield", "match", "case"};
    static const Words sql = {"add", "all", "alter", "and", "as", "asc", "begin", "between", "by", "case", "check", "column", "constraint", "create", "cross", "database", "default", "delete", "desc", "distinct", "drop", "else", "end", "exists", "foreign", "from", "full", "group", "having", "in", "index", "inner", "insert", "into", "is", "join", "key", "left", "like", "limit", "not", "null", "offset", "on", "or", "order", "outer", "primary", "references", "right", "select", "set", "table", "then", "union", "unique", "update", "values", "when", "where"};
    static const Words shell = {"alias", "bg", "break", "case", "cd", "continue", "do", "done", "elif", "else", "esac", "eval", "exec", "exit", "export", "fi", "for", "function", "if", "in", "local", "readonly", "return", "set", "shift", "source", "then", "trap", "typeset", "unset", "until", "wait", "while"};
    static const Words cmake = {"add_compile_definitions", "add_compile_options", "add_custom_command", "add_custom_target", "add_definitions", "add_dependencies", "add_executable", "add_library", "add_subdirectory", "add_test", "cmake_minimum_required", "configure_file", "else", "elseif", "enable_language", "enable_testing", "endforeach", "endfunction", "endif", "endwhile", "execute_process", "file", "find_package", "foreach", "function", "get_property", "if", "include", "install", "list", "macro", "message", "option", "project", "return", "set", "set_property", "set_target_properties", "string", "target_compile_definitions", "target_compile_features", "target_compile_options", "target_include_directories", "target_link_libraries", "target_sources", "unset", "while"};
    static const Words yaml = {"false", "no", "null", "off", "on", "true", "yes"};
    static const Words groovy = {"as", "assert", "break", "case", "catch", "class", "continue", "def", "default", "do", "else", "enum", "extends", "false", "finally", "for", "if", "implements", "import", "in", "instanceof", "interface", "new", "null", "package", "return", "super", "switch", "this", "throw", "throws", "trait", "true", "try", "while"};
    static const Words make = {"define", "else", "endif", "endef", "export", "if", "ifdef", "ifndef", "ifeq", "ifneq", "include", "override", "private", "sinclude", "undefine", "unexport", "vpath"};
    static const Words empty = {};
    switch (language) {
        case Language::C: return c;
        case Language::Cpp: return cpp;
        case Language::Kotlin: return kotlin;
        case Language::Java: return java;
        case Language::GradleGroovy:
        case Language::GradleKts: return groovy;
        case Language::JavaScript:
        case Language::TypeScript: return scripting;
        case Language::Python: return python;
        case Language::Shell: return shell;
        case Language::CMake: return cmake;
        case Language::Sql: return sql;
        case Language::Yaml: return yaml;
        case Language::Makefile: return make;
        default: return empty;
    }
}

bool hasLineComments(Language language) {
    return language == Language::C || language == Language::Cpp || language == Language::Kotlin ||
           language == Language::Java || language == Language::GradleGroovy || language == Language::GradleKts ||
           language == Language::JavaScript || language == Language::TypeScript || language == Language::Css ||
           language == Language::Sql || language == Language::Json;
}

bool hasBlockComments(Language language) {
    return language == Language::C || language == Language::Cpp || language == Language::Kotlin ||
           language == Language::Java || language == Language::GradleGroovy || language == Language::GradleKts ||
           language == Language::JavaScript || language == Language::TypeScript || language == Language::Css ||
           language == Language::Sql;
}

bool isUpperConstant(std::string_view word) {
    bool hasLetter = false;
    for (unsigned char ch : word) {
        if (std::isalpha(ch)) {
            hasLetter = true;
            if (std::islower(ch)) return false;
        }
    }
    return hasLetter;
}

void add(std::vector<Token>& tokens, size_t start, size_t end, TokenKind kind) {
    if (start < end) tokens.push_back(Token{start, end, kind, {}});
}

std::string scopeRoot(Language language) {
    switch (language) {
        case Language::C: return "source.c";
        case Language::Cpp: return "source.cpp";
        case Language::Kotlin: return "source.kotlin";
        case Language::Java: return "source.java";
        case Language::Xml: return "text.xml";
        case Language::Html: return "text.html";
        case Language::Json: return "source.json";
        case Language::Python: return "source.python";
        case Language::JavaScript: return "source.js";
        case Language::TypeScript: return "source.ts";
        case Language::Css: return "source.css";
        case Language::Sql: return "source.sql";
        case Language::Markdown: return "text.md";
        case Language::CMake: return "source.cmake";
        case Language::GradleGroovy: return "source.groovy";
        case Language::GradleKts: return "source.kotlin";
        case Language::Yaml: return "source.yaml";
        case Language::Toml: return "source.toml";
        case Language::Properties: return "source.ini";
        case Language::Shell: return "source.shell";
        case Language::Makefile: return "source.makefile";
        default: return "text.plain";
    }
}

std::string lexicalScope(TokenKind kind, std::u16string_view tokenText) {
    switch (kind) {
        case TokenKind::Keyword: return "keyword.control";
        case TokenKind::Type: return "entity.name.type";
        case TokenKind::Function: return "entity.name.function";
        case TokenKind::Variable: return "variable.other";
        case TokenKind::Constant: return "constant.language";
        case TokenKind::Number: return "constant.numeric";
        case TokenKind::String: return "string.quoted";
        case TokenKind::Character: return "string.quoted.single";
        case TokenKind::Comment:
            if (tokenText.starts_with(u"/*") || tokenText.starts_with(u"<!--")) return "comment.block";
            return "comment.line";
        case TokenKind::DocComment: return "comment.block.documentation";
        case TokenKind::Annotation: return "storage.annotation";
        case TokenKind::Operator: return "keyword.operator";
        case TokenKind::Punctuation: return "punctuation";
        case TokenKind::Preprocessor: return "meta.preprocessor";
        case TokenKind::Tag: return "entity.name.tag";
        case TokenKind::Attribute: return "entity.other.attribute-name";
        case TokenKind::Error: return "invalid.illegal";
        case TokenKind::Todo: return "keyword.other.todo";
        case TokenKind::DocTag: return "keyword.other.documentation";
    }
    return "text";
}

void assignLexicalScopes(std::vector<Token>& tokens, std::u16string_view text, Language language) {
    const std::string root = scopeRoot(language);
    for (auto& token : tokens) {
        if (token.start >= token.end || token.end > text.size()) continue;
        const std::string leaf = lexicalScope(token.kind, text.substr(token.start, token.end - token.start));
        token.scope = root + " " + leaf + ".";
        switch (language) {
            case Language::Cpp: token.scope += "cpp"; break;
            case Language::Kotlin: token.scope += "kotlin"; break;
            case Language::Java: token.scope += "java"; break;
            case Language::Xml:
            case Language::Html: token.scope += "xml"; break;
            case Language::Json: token.scope += "json"; break;
            case Language::Python: token.scope += "python"; break;
            case Language::JavaScript: token.scope += "js"; break;
            case Language::TypeScript: token.scope += "ts"; break;
            case Language::Css: token.scope += "css"; break;
            case Language::Sql: token.scope += "sql"; break;
            case Language::CMake: token.scope += "cmake"; break;
            case Language::GradleGroovy: token.scope += "groovy"; break;
            case Language::GradleKts: token.scope += "kotlin"; break;
            case Language::Yaml: token.scope += "yaml"; break;
            case Language::Toml: token.scope += "toml"; break;
            case Language::Properties: token.scope += "ini"; break;
            case Language::Shell: token.scope += "shell"; break;
            case Language::Makefile: token.scope += "makefile"; break;
            case Language::C: token.scope += "c"; break;
            case Language::Markdown: token.scope += "markdown"; break;
            default: token.scope += "plain"; break;
        }
    }
}

bool asciiWord(char16_t ch) {
    return (ch >= u'a' && ch <= u'z') || (ch >= u'A' && ch <= u'Z') ||
           (ch >= u'0' && ch <= u'9') || ch == u'_';
}

void addComment(std::vector<Token>& tokens, std::u16string_view text, size_t start, size_t end, TokenKind kind) {
    static constexpr std::u16string_view taskMarkers[] = {u"TODO", u"FIXME", u"XXX", u"NOTE"};
    static constexpr std::u16string_view docTags[] = {u"@param", u"@return", u"@throws", u"@exception", u"@see", u"@author", u"@since", u"@deprecated"};
    size_t segmentStart = start;
    size_t cursor = start;
    while (cursor < end) {
        std::u16string_view marker;
        TokenKind markerKind = kind;
        for (const auto candidate : taskMarkers) {
            if (cursor + candidate.size() <= end &&
                std::equal(candidate.begin(), candidate.end(), text.begin() + static_cast<std::ptrdiff_t>(cursor),
                    [](char16_t left, char16_t right) {
                        if (right >= u'a' && right <= u'z') right = static_cast<char16_t>(right - (u'a' - u'A'));
                        return left == right;
                    }) &&
                (cursor == start || !asciiWord(text[cursor - 1])) &&
                (cursor + candidate.size() == end || !asciiWord(text[cursor + candidate.size()]))) {
                marker = candidate;
                markerKind = TokenKind::Todo;
                break;
            }
        }
        if (marker.empty() && kind == TokenKind::DocComment) {
            for (const auto candidate : docTags) {
                if (cursor + candidate.size() <= end && text.substr(cursor, candidate.size()) == candidate &&
                    (cursor + candidate.size() == end || !asciiWord(text[cursor + candidate.size()]))) {
                    marker = candidate;
                    markerKind = TokenKind::DocTag;
                    break;
                }
            }
        }
        if (marker.empty()) {
            ++cursor;
            continue;
        }
        add(tokens, segmentStart, cursor, kind);
        add(tokens, cursor, cursor + marker.size(), markerKind);
        cursor += marker.size();
        segmentStart = cursor;
    }
    add(tokens, segmentStart, end, kind);
}

std::vector<Token> tokenizeBuiltin(std::u16string_view text, Language language) {
    std::vector<Token> tokens;
    tokens.reserve(text.size() / 10U);
    bool inXmlTag = false;
    size_t i = 0;
    while (i < text.size()) {
        const char16_t ch = text[i];
        if ((language == Language::C || language == Language::Cpp) && ch == u'#') {
            const size_t lineStart = text.find_last_of(u"\r\n", i == 0 ? 0 : i - 1);
            const size_t first = lineStart == std::u16string_view::npos ? 0 : lineStart + 1;
            size_t firstNonSpace = first;
            while (firstNonSpace < text.size() && (text[firstNonSpace] == u' ' || text[firstNonSpace] == u'\t')) ++firstNonSpace;
            if (i == firstNonSpace) {
                const size_t close = text.find_first_of(u"\r\n", i);
                const size_t end = close == std::u16string_view::npos ? text.size() : close;
                add(tokens, i, end, TokenKind::Preprocessor);
                i = end;
                continue;
            }
        }
        if ((language == Language::Xml || language == Language::Html) && text.substr(i, 4) == u"<!--") {
            const size_t close = text.find(u"-->", i + 4);
            const size_t end = close == std::u16string_view::npos ? text.size() : close + 3;
            addComment(tokens, text, i, end, TokenKind::Comment);
            i = end;
            continue;
        }
        if (hasLineComments(language) && i + 1 < text.size() && text.substr(i, 2) == u"//") {
            const size_t close = text.find_first_of(u"\r\n", i + 2);
            const size_t end = close == std::u16string_view::npos ? text.size() : close;
            const bool doc = i + 2 < text.size() && (text[i + 2] == u'/' || text[i + 2] == u'!');
            addComment(tokens, text, i, end, doc ? TokenKind::DocComment : TokenKind::Comment);
            i = end;
            continue;
        }
        if ((language == Language::CMake || language == Language::Yaml || language == Language::Toml ||
             language == Language::Properties || language == Language::Shell || language == Language::Makefile ||
             language == Language::Python) && ch == u'#') {
            const size_t lineStart = text.find_last_of(u"\r\n", i == 0 ? 0 : i - 1);
            const size_t first = lineStart == std::u16string_view::npos ? 0 : lineStart + 1;
            size_t firstNonSpace = first;
            while (firstNonSpace < text.size() && (text[firstNonSpace] == u' ' || text[firstNonSpace] == u'\t')) ++firstNonSpace;
            if (language == Language::Python && i == 0 && text.substr(i, 2) == u"#!") {
                const size_t close = text.find_first_of(u"\r\n", i);
                const size_t end = close == std::u16string_view::npos ? text.size() : close;
                add(tokens, i, end, TokenKind::Preprocessor);
                i = end;
                continue;
            }
            if (language == Language::Makefile || language == Language::CMake || language == Language::Yaml ||
                language == Language::Toml || language == Language::Properties || language == Language::Shell ||
                (language == Language::Python && i != firstNonSpace)) {
                const size_t close = text.find_first_of(u"\r\n", i);
                const size_t end = close == std::u16string_view::npos ? text.size() : close;
                const bool doc = text.substr(i, 5) == u"#TODO" || text.substr(i, 6) == u"# FIXME";
                addComment(tokens, text, i, end, doc ? TokenKind::DocComment : TokenKind::Comment);
                i = end;
                continue;
            }
            if (language == Language::Python) {
                // A line-leading # is also a Python comment.
                const size_t close = text.find_first_of(u"\r\n", i);
                const size_t end = close == std::u16string_view::npos ? text.size() : close;
                addComment(tokens, text, i, end, TokenKind::Comment);
                i = end;
                continue;
            }
        }
        if (hasBlockComments(language) && i + 1 < text.size() && text.substr(i, 2) == u"/*") {
            const size_t close = text.find(u"*/", i + 2);
            const size_t end = close == std::u16string_view::npos ? text.size() : close + 2;
            const bool doc = i + 2 < text.size() && (text[i + 2] == u'*' || text[i + 2] == u'!');
            addComment(tokens, text, i, end, doc ? TokenKind::DocComment : TokenKind::Comment);
            i = end;
            continue;
        }
        if ((language == Language::Cpp) && ch == u'R' && i + 1 < text.size() && text[i + 1] == u'"') {
            const size_t open = text.find(u'(', i + 2);
            if (open != std::u16string_view::npos && open - (i + 2) <= 16) {
                const auto delimiter = text.substr(i + 2, open - (i + 2));
                std::u16string terminator = u")";
                terminator.append(delimiter);
                terminator.push_back(u'"');
                const size_t close = text.find(terminator, open + 1);
                const size_t end = close == std::u16string_view::npos ? text.size() : close + terminator.size();
                add(tokens, i, end, TokenKind::String);
                i = end;
                continue;
            }
        }
        if ((language == Language::Xml || language == Language::Html) && ch == u'<') {
            size_t cursor = i + 1;
            if (cursor < text.size() && text[cursor] == u'/') ++cursor;
            if (cursor < text.size() && (isWordStart(text[cursor]) || text[cursor] == u'!')) {
                const size_t start = cursor;
                while (cursor < text.size() && (isWord(text[cursor]) || text[cursor] == u':' || text[cursor] == u'-' || text[cursor] == u'.')) ++cursor;
                add(tokens, start, cursor, TokenKind::Tag);
                inXmlTag = true;
                i = cursor;
                continue;
            }
        }
        if ((language == Language::Xml || language == Language::Html) && ch == u'>') {
            inXmlTag = false;
            ++i;
            continue;
        }
        if (inXmlTag && isWordStart(ch)) {
            size_t end = i + 1;
            while (end < text.size() && (isWord(text[end]) || text[end] == u':' || text[end] == u'-' || text[end] == u'.')) ++end;
            add(tokens, i, end, TokenKind::Attribute);
            i = end;
            continue;
        }
        if (ch == u'"' || ch == u'\'' || (ch == u'`' && (language == Language::JavaScript || language == Language::TypeScript))) {
            const size_t start = i;
            const bool triple = (language == Language::Kotlin || language == Language::Python) && ch == u'"' && text.substr(i, 3) == u"\"\"\"";
            const char16_t quote = ch;
            i += triple ? 3 : 1;
            bool escaped = false;
            while (i < text.size()) {
                if (triple && text.substr(i, 3) == u"\"\"\"") { i += 3; break; }
                if (!triple && text[i] == quote && !escaped) { ++i; break; }
                if (!triple && (text[i] == u'\r' || text[i] == u'\n') && quote != u'`') break;
                if (text[i] == u'\\' && !escaped) escaped = true;
                else escaped = false;
                ++i;
            }
            add(tokens, start, i, quote == u'\'' && language != Language::Python ? TokenKind::Character : TokenKind::String);
            continue;
        }
        if (ch == u'@' && (language == Language::Kotlin || language == Language::Java)) {
            size_t end = i + 1;
            while (end < text.size() && (isWord(text[end]) || text[end] == u'.')) ++end;
            add(tokens, i, end, TokenKind::Annotation);
            i = end;
            continue;
        }
        if (isDigit(ch)) {
            size_t end = i + 1;
            while (end < text.size() && (isWord(text[end]) || text[end] == u'.' || text[end] == u'_' || text[end] == u'+' || text[end] == u'-')) {
                if ((text[end] == u'+' || text[end] == u'-') && text[end - 1] != u'e' && text[end - 1] != u'E' && text[end - 1] != u'p' && text[end - 1] != u'P') break;
                ++end;
            }
            add(tokens, i, end, TokenKind::Number);
            i = end;
            continue;
        }
        if (isWordStart(ch)) {
            size_t end = i + 1;
            while (end < text.size() && (isWord(text[end]) || ((language == Language::CMake || language == Language::GradleGroovy || language == Language::GradleKts) && text[end] == u'-'))) ++end;
            const std::string word = ascii(text.substr(i, end - i));
            TokenKind kind;
            const std::string keyword = language == Language::CMake ? lower(word) : word;
            if (word == "true" || word == "false" || word == "null" || word == "nullptr" || word == "None" || word == "NULL") {
                kind = TokenKind::Constant;
            } else if (keywords(language).contains(std::string_view(keyword))) {
                kind = TokenKind::Keyword;
            } else if (language == Language::CMake && word.starts_with("CMAKE_")) {
                kind = TokenKind::Constant;
            } else if (isUpperConstant(word)) {
                kind = TokenKind::Constant;
            } else {
                size_t next = end;
                while (next < text.size() && (text[next] == u' ' || text[next] == u'\t')) ++next;
                if (next < text.size() && text[next] == u'(') kind = TokenKind::Function;
                else if (!word.empty() && std::isupper(static_cast<unsigned char>(word.front()))) kind = TokenKind::Type;
                else kind = TokenKind::Variable;
            }
            add(tokens, i, end, kind);
            i = end;
            continue;
        }
        if (ch == u'{' || ch == u'}' || ch == u'(' || ch == u')' || ch == u'[' || ch == u']' || ch == u',' || ch == u';' || ch == u'.' || ch == u':') {
            add(tokens, i, i + 1, TokenKind::Punctuation);
        } else if (ch == u'+' || ch == u'-' || ch == u'*' || ch == u'/' || ch == u'=' || ch == u'!' || ch == u'<' || ch == u'>' || ch == u'&' || ch == u'|' || ch == u'%' || ch == u'^' || ch == u'~' || ch == u'?') {
            add(tokens, i, i + 1, TokenKind::Operator);
        }
        ++i;
    }
    return tokens;
}

Language byExtension(std::string_view name) {
    const std::string file = lower(name);
    const std::string ext = extension(name);
    if (file == "cmakelists.txt" || ext == "cmake") return Language::CMake;
    if (file.ends_with(".gradle.kts")) return Language::GradleKts;
    if (file.ends_with(".gradle")) return Language::GradleGroovy;
    if (file == "makefile" || file == "gnumakefile" || ext == "mk") return Language::Makefile;
    if (ext == "c") return Language::C;
    if (ext == "h" || ext == "cc" || ext == "cpp" || ext == "cxx" || ext == "hpp" || ext == "hh" || ext == "hxx") return Language::Cpp;
    if (ext == "kt" || ext == "kts") return Language::Kotlin;
    if (ext == "java") return Language::Java;
    if (ext == "xml") return Language::Xml;
    if (ext == "html" || ext == "htm" || ext == "svg") return Language::Html;
    if (ext == "json" || ext == "jsonc") return Language::Json;
    if (ext == "yaml" || ext == "yml") return Language::Yaml;
    if (ext == "toml") return Language::Toml;
    if (ext == "md" || ext == "markdown") return Language::Markdown;
    if (ext == "properties" || ext == "ini" || ext == "conf") return Language::Properties;
    if (ext == "sh" || ext == "bash" || ext == "zsh" || ext == "fish") return Language::Shell;
    if (ext == "py" || ext == "pyi") return Language::Python;
    if (ext == "js" || ext == "jsx" || ext == "mjs" || ext == "cjs") return Language::JavaScript;
    if (ext == "ts" || ext == "tsx" || ext == "mts" || ext == "cts") return Language::TypeScript;
    if (ext == "css" || ext == "scss" || ext == "sass" || ext == "less") return Language::Css;
    if (ext == "sql") return Language::Sql;
    return Language::PlainText;
}

}  // namespace

Language SyntaxEngine::detectLanguage(std::string_view fileName, std::u16string_view prefix) {
    Language detected = byExtension(fileName);
    if (detected != Language::PlainText) return detected;
    const std::string lowered = lower(ascii(prefix.substr(0, std::min<size_t>(prefix.size(), 128))));
    if (lowered.starts_with("#!/") && (lowered.find("python") != std::string::npos)) return Language::Python;
    if (lowered.starts_with("#!/") && (lowered.find("sh") != std::string::npos || lowered.find("bash") != std::string::npos)) return Language::Shell;
    if (lowered.find("<manifest") != std::string::npos || lowered.find("<?xml") != std::string::npos) return Language::Xml;
    if (lowered.starts_with("{\n") || lowered.starts_with("{\r") || lowered.starts_with("[\n") || lowered.starts_with("[\r")) return Language::Json;
    std::vector<std::shared_ptr<const LanguageDefinition>> registered;
    {
        std::lock_guard<std::mutex> lock(definitionsMutex);
        registered = definitions;
    }
    for (const auto& definition : registered) if (definition->matchesFilename(fileName)) return Language::Custom;
    return Language::PlainText;
}

std::vector<Token> SyntaxEngine::tokenize(std::u16string_view text, std::string_view fileName) {
    if (auto grammarTokens = grammar::tokenize(0, text, fileName)) return std::move(*grammarTokens);
    std::vector<std::shared_ptr<const LanguageDefinition>> registered;
    {
        std::lock_guard<std::mutex> lock(definitionsMutex);
        registered = definitions;
    }
    for (const auto& definition : registered) {
        if (definition->matchesFilename(fileName)) {
            auto tokens = definition->tokenize(text);
            assignLexicalScopes(tokens, text, detectLanguage(fileName, text));
            return tokens;
        }
    }
    const Language language = detectLanguage(fileName, text);
    auto tokens = tokenizeBuiltin(text, language);
    assignLexicalScopes(tokens, text, language);
    return tokens;
}

std::vector<Token> SyntaxEngine::tokenizeDocument(uint64_t documentId, std::u16string_view text,
                                                  std::string_view fileName) {
    if (auto grammarTokens = grammar::tokenize(documentId, text, fileName)) return std::move(*grammarTokens);
    return tokenize(text, fileName);
}

bool SyntaxEngine::registerGrammar(std::string_view json, std::string* error) {
    return grammar::registerGrammar(json, error);
}

void SyntaxEngine::closeDocument(uint64_t documentId) { grammar::closeDocument(documentId); }

std::vector<std::string> SyntaxEngine::keywordCompletions(std::string_view fileName) {
    const Words& words = keywords(detectLanguage(fileName));
    std::vector<std::string> result;
    result.reserve(words.size());
    for (std::string_view word : words) result.emplace_back(word);
    return result;
}

void SyntaxEngine::registerLanguage(std::shared_ptr<const LanguageDefinition> definition) {
    if (!definition || definition->id().empty()) return;
    std::lock_guard<std::mutex> lock(definitionsMutex);
    const auto existing = std::find_if(definitions.begin(), definitions.end(), [&](const auto& item) {
        return item->id() == definition->id();
    });
    if (existing == definitions.end()) definitions.push_back(std::move(definition));
    else *existing = std::move(definition);
}

}  // namespace amatch::syntax
