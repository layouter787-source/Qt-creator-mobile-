#pragma once

#include <cstddef>
#include <cstdint>
#include <memory>
#include <string>
#include <string_view>
#include <vector>

namespace amatch::syntax {

enum class Language : uint8_t {
    PlainText, C, Cpp, Kotlin, Java, CMake, GradleGroovy, GradleKts, Xml, Json,
    Yaml, Toml, Markdown, Properties, Shell, Makefile, Python, JavaScript,
    TypeScript, Html, Css, Sql, Custom
};

enum class TokenKind : uint8_t {
    Keyword, Type, Function, Variable, Constant, Number, String, Character,
    Comment, DocComment, Annotation, Operator, Punctuation, Preprocessor,
    Tag, Attribute, Error, Todo, DocTag
};

struct Token {
    size_t start;
    size_t end;
    TokenKind kind;
    /** Hierarchical TextMate-style scope path, empty for unscoped fallback tokens. */
    std::string scope;
};

// New languages can be added by registering a definition; the document and JNI APIs stay stable.
class LanguageDefinition {
public:
    virtual ~LanguageDefinition() = default;
    virtual std::string_view id() const noexcept = 0;
    virtual bool matchesFilename(std::string_view fileName) const = 0;
    virtual std::vector<Token> tokenize(std::u16string_view text) const = 0;
};

class SyntaxEngine final {
public:
    static Language detectLanguage(std::string_view fileName, std::u16string_view prefix = {});
    static std::vector<Token> tokenize(std::u16string_view text, std::string_view fileName);
    static std::vector<Token> tokenizeDocument(uint64_t documentId, std::u16string_view text, std::string_view fileName);
    static bool registerGrammar(std::string_view json, std::string* error = nullptr);
    static void closeDocument(uint64_t documentId);
    static std::vector<std::string> keywordCompletions(std::string_view fileName);
    static void registerLanguage(std::shared_ptr<const LanguageDefinition> definition);
};

}  // namespace amatch::syntax
