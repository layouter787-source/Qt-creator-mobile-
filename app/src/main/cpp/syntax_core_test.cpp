#include "syntax_core.h"

#include <cstdio>
#include <string_view>

using amatch::syntax::Language;
using amatch::syntax::SyntaxEngine;
using amatch::syntax::TokenKind;

namespace {
int failures = 0;

#define CHECK(condition) do { \
    if (!(condition)) { \
        std::fprintf(stderr, "FALHOU %s:%d: %s\n", __FILE__, __LINE__, #condition); \
        ++failures; \
    } \
} while (false)

bool hasToken(std::u16string_view source, const std::vector<amatch::syntax::Token>& tokens,
              std::u16string_view value, TokenKind kind) {
    for (const auto& token : tokens) {
        if (token.kind == kind && source.substr(token.start, token.end - token.start) == value) return true;
    }
    return false;
}

void testDetectsCommonBuildAndSourceNames() {
    CHECK(SyntaxEngine::detectLanguage("CMakeLists.txt") == Language::CMake);
    CHECK(SyntaxEngine::detectLanguage("build.gradle.kts") == Language::GradleKts);
    CHECK(SyntaxEngine::detectLanguage("Thing.kt") == Language::Kotlin);
    CHECK(SyntaxEngine::detectLanguage("Main.java") == Language::Java);
    CHECK(SyntaxEngine::detectLanguage("Makefile") == Language::Makefile);
    CHECK(SyntaxEngine::detectLanguage("tool", u"#!/usr/bin/env python3\n") == Language::Python);
}

void testTokenizesCppCommentsStringsRawStringsAndDeclarations() {
    const std::u16string source = u"#include <x>\nclass Widget {\n  /// doc\n  auto run(int value) { return R\"tag(raw)tag\"; }\n  /* block */\n}";
    const auto tokens = SyntaxEngine::tokenize(source, "main.cpp");
    CHECK(hasToken(source, tokens, u"#include <x>", TokenKind::Preprocessor));
    CHECK(hasToken(source, tokens, u"class", TokenKind::Keyword));
    CHECK(hasToken(source, tokens, u"Widget", TokenKind::Type));
    CHECK(hasToken(source, tokens, u"run", TokenKind::Function));
    CHECK(hasToken(source, tokens, u"int", TokenKind::Keyword));
    CHECK(hasToken(source, tokens, u"R\"tag(raw)tag\"", TokenKind::String));
    CHECK(hasToken(source, tokens, u"/// doc", TokenKind::DocComment));
    CHECK(hasToken(source, tokens, u"/* block */", TokenKind::Comment));
}

void testTokenizesXmlNamesAndJsonLiterals() {
    const std::u16string xml = u"<manifest package=\"demo\"><application enabled=\"true\" /></manifest>";
    const auto xmlTokens = SyntaxEngine::tokenize(xml, "AndroidManifest.xml");
    CHECK(hasToken(xml, xmlTokens, u"manifest", TokenKind::Tag));
    CHECK(hasToken(xml, xmlTokens, u"package", TokenKind::Attribute));
    CHECK(hasToken(xml, xmlTokens, u"\"demo\"", TokenKind::String));

    const std::u16string json = u"{\"count\": 42, \"active\": true}";
    const auto jsonTokens = SyntaxEngine::tokenize(json, "config.json");
    CHECK(hasToken(json, jsonTokens, u"\"count\"", TokenKind::String));
    CHECK(hasToken(json, jsonTokens, u"42", TokenKind::Number));
    CHECK(hasToken(json, jsonTokens, u"true", TokenKind::Constant));
}

void testHighlightsTaskMarkersAndDocumentationTagsInsideComments() {
    const std::u16string source = u"/** @param item value; @return result; TODO: implement */\n// FIXME: repair\n";
    const auto tokens = SyntaxEngine::tokenize(source, "Example.kt");
    CHECK(hasToken(source, tokens, u"@param", TokenKind::DocTag));
    CHECK(hasToken(source, tokens, u"@return", TokenKind::DocTag));
    CHECK(hasToken(source, tokens, u"TODO", TokenKind::Todo));
    CHECK(hasToken(source, tokens, u"FIXME", TokenKind::Todo));
    CHECK(hasToken(source, tokens, u": implement */", TokenKind::DocComment));
}
}  // namespace

int main() {
    testDetectsCommonBuildAndSourceNames();
    testTokenizesCppCommentsStringsRawStringsAndDeclarations();
    testTokenizesXmlNamesAndJsonLiterals();
    testHighlightsTaskMarkersAndDocumentationTagsInsideComments();
    if (failures != 0) return 1;
    std::puts("Testes do tokenizador nativo concluídos.");
    return 0;
}
