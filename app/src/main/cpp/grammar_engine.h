#pragma once

#include "syntax_core.h"

#include <optional>
#include <string_view>

namespace amatch::syntax::grammar {

/** Registers a bundled grammar JSON using the documented ECMAScript regex subset. */
bool registerGrammar(std::string_view json, std::string* error = nullptr);

/** Tokenizes with the matching grammar and reuses stable line records for this document. */
std::optional<std::vector<Token>> tokenize(uint64_t documentId, std::u16string_view text,
                                          std::string_view fileName);

void closeDocument(uint64_t documentId);

}  // namespace amatch::syntax::grammar
