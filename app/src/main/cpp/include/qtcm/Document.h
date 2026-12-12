#pragma once

#include <cstddef>
#include <string>

namespace qtcm {

class Document final {
public:
    Document() = default;
    explicit Document(std::string initialText);

    void setText(std::string value);
    const std::string& text() const noexcept;
    std::size_t lineCount() const noexcept;
    bool isModified() const noexcept;
    void markSaved() noexcept;

private:
    std::string text_;
    bool modified_ = false;
};

} // namespace qtcm
