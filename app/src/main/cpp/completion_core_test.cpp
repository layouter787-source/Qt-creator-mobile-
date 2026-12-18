#include "completion_core.h"

#include <algorithm>
#include <cstdio>

using amatch::completion::CompletionEngine;

int main() {
    const std::u16string source = u"private fun processValue() { val projectRoot = 1; println(projectRoot) }";
    const auto results = CompletionEngine::complete(source, 15, "pr", "Main.kt", 24);
    const auto exactPrefix = std::find_if(results.begin(), results.end(), [](const auto& item) {
        return item.label == "private";
    });
    const auto camel = std::find_if(results.begin(), results.end(), [](const auto& item) {
        return item.label == "processValue";
    });
    const auto symbol = std::find_if(results.begin(), results.end(), [](const auto& item) {
        return item.label == "projectRoot";
    });
    if (exactPrefix == results.end() || camel == results.end() || symbol == results.end() ||
        camel->matchedCharacters.size() != 2 || symbol->matchedCharacters.size() != 2) {
        std::fprintf(stderr, "Sugestões fuzzy nativas incompletas.\n");
        return 1;
    }
    CompletionEngine::noteAccepted("projectRoot");
    const auto repeated = CompletionEngine::complete(source, 15, "pr", "Main.kt", 24);
    const auto repeatedSymbol = std::find_if(repeated.begin(), repeated.end(), [](const auto& item) {
        return item.label == "projectRoot";
    });
    if (repeatedSymbol == repeated.end() || repeatedSymbol->score <= symbol->score) {
        std::fprintf(stderr, "A frequência não elevou o item aceito.\n");
        return 1;
    }
    std::puts("Testes do autocomplete nativo concluídos.");
    return 0;
}
