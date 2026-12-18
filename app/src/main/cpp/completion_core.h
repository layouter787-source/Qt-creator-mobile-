#pragma once

#include <cstddef>
#include <memory>
#include <string>
#include <string_view>
#include <vector>

namespace amatch::completion {

enum class Kind : unsigned char { Keyword, Function, Type, Variable, Snippet };

struct Item {
    std::string label;
    Kind kind;
    int score;
    std::vector<size_t> matchedCharacters;
};

class Provider {
public:
    virtual ~Provider() = default;
    virtual std::vector<Item> complete(std::u16string_view source, size_t cursor,
                                       std::string_view prefix, std::string_view fileName) const = 0;
};

class CompletionEngine final {
public:
    static std::vector<Item> complete(std::u16string_view source, size_t cursor,
                                      std::string_view prefix, std::string_view fileName,
                                      size_t limit = 24);
    static void registerProvider(std::string id, std::shared_ptr<const Provider> provider);
    static void unregisterProvider(std::string_view id);
    static void noteAccepted(std::string_view label);
};

}  // namespace amatch::completion
