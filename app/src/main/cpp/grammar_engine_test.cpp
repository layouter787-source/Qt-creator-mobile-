#include "syntax_core.h"

#include <cstdio>
#include <string_view>

using amatch::syntax::SyntaxEngine;
using amatch::syntax::Token;
using amatch::syntax::TokenKind;

namespace {
int failures = 0;

#define CHECK(condition) do { \
    if (!(condition)) { \
        std::fprintf(stderr, "FALHOU %s:%d: %s\n", __FILE__, __LINE__, #condition); \
        ++failures; \
    } \
} while (false)

bool hasTextAndScope(std::u16string_view source, const std::vector<Token>& tokens,
                     std::u16string_view text, std::string_view scopePart) {
    for (const auto& token : tokens) {
        if (token.end <= source.size() && source.substr(token.start, token.end - token.start) == text &&
            token.scope.find(scopePart) != std::string::npos) return true;
    }
    return false;
}

bool hasContainedTextAndScope(std::u16string_view source, const std::vector<Token>& tokens,
                              std::u16string_view text, std::string_view scopePart) {
    for (const auto& token : tokens) {
        if (token.start > token.end || token.end > source.size()) continue;
        const auto tokenText = source.substr(token.start, token.end - token.start);
        if (tokenText.find(text) != std::u16string_view::npos &&
            token.scope.find(scopePart) != std::string::npos) return true;
    }
    return false;
}

void testRepositoryCapturesAndCaptureOffsets() {
    constexpr std::string_view grammar = R"JSON({
      "scopeName":"source.test","fileTypes":["scope-test"],
      "patterns":[{"include":"#comments"},{"include":"#prefix"},{"include":"#words"}],
      "repository":{
        "comments":{"patterns":[{"include":"#line"},{"include":"#block"}]},
        "line":{"begin":"//","end":"$","name":"comment.line.test","patterns":[{"include":"#todo"}]},
        "block":{"begin":"/\\*","end":"\\*/","name":"comment.block.test","patterns":[{"include":"#todo"}]},
        "todo":{"match":"\\b(TODO|FIXME)\\b","name":"keyword.other.todo.test"},
        "prefix":{"match":"x","name":"punctuation.test"},
        "words":{"match":"\\b([A-Z]{2})\\b","captures":{"1":{"name":"entity.name.function.test"}}}
      }
    })JSON";
    std::string error;
    CHECK(SyntaxEngine::registerGrammar(grammar, &error));
    CHECK(error.empty());

    const std::u16string source = u"AB CD /* TODO: work\ncontinued\nend */ EF";
    auto tokens = SyntaxEngine::tokenizeDocument(501, source, "sample.scope-test");
    CHECK(hasTextAndScope(source, tokens, u"AB", "entity.name.function.test"));
    CHECK(hasTextAndScope(source, tokens, u"CD", "entity.name.function.test"));
    CHECK(hasTextAndScope(source, tokens, u"TODO", "keyword.other.todo.test"));
    CHECK(hasTextAndScope(source, tokens, u"continued", "comment.block.test"));
    CHECK(hasTextAndScope(source, tokens, u"EF", "entity.name.function.test"));

    const std::u16string wordBoundary = u"xAB";
    tokens = SyntaxEngine::tokenizeDocument(503, wordBoundary, "sample.scope-test");
    CHECK(!hasTextAndScope(wordBoundary, tokens, u"AB", "entity.name.function.test"));
    SyntaxEngine::closeDocument(503);

    const std::u16string lineComment = u"// TODO: fix\nAB";
    tokens = SyntaxEngine::tokenizeDocument(504, lineComment, "sample.scope-test");
    CHECK(hasTextAndScope(lineComment, tokens, u"TODO", "keyword.other.todo.test"));
    CHECK(hasTextAndScope(lineComment, tokens, u"AB", "entity.name.function.test"));
    SyntaxEngine::closeDocument(504);

    const std::u16string edited = u"AB CD /* TODO: work\ncontinued\nend EF";
    tokens = SyntaxEngine::tokenizeDocument(501, edited, "sample.scope-test");
    CHECK(hasContainedTextAndScope(edited, tokens, u"EF", "comment.block.test"));
    CHECK(!hasTextAndScope(edited, tokens, u"EF", "entity.name.function.test"));
    SyntaxEngine::closeDocument(501);
}

void testRejectsInvalidRegexAndUnsupportedExternalIncludeGracefully() {
    constexpr std::string_view bad = R"JSON({"scopeName":"source.bad","fileTypes":["bad"],"patterns":[{"match":"("}]})JSON";
    std::string error;
    CHECK(!SyntaxEngine::registerGrammar(bad, &error));
    CHECK(!error.empty());

    constexpr std::string_view external = R"JSON({"scopeName":"source.external-wrapper","fileTypes":["external-test"],"patterns":[{"include":"source.external"}]})JSON";
    error.clear();
    CHECK(SyntaxEngine::registerGrammar(external, &error));
    const auto tokens = SyntaxEngine::tokenizeDocument(502, u"plain text", "sample.external-test");
    CHECK(tokens.empty());
    SyntaxEngine::closeDocument(502);
}
}  // namespace

int main() {
    testRepositoryCapturesAndCaptureOffsets();
    testRejectsInvalidRegexAndUnsupportedExternalIncludeGracefully();
    if (failures != 0) return 1;
    std::puts("Testes do motor de gramáticas nativo concluídos.");
    return 0;
}
