#include "qtcm/Document.h"

#include <utility>

namespace qtcm {

Document::Document(std::string initialText)
    : text_(std::move(initialText)) {}

void Document::setText(std::string value) {
    if (text_ == value) {
        return;
    }

    text_ = std::move(value);
    modified_ = true;
}

const std::string& Document::text() const noexcept {
    return text_;
}

std::size_t Document::lineCount() const noexcept {
    if (text_.empty()) {
        return 1;
    }

    std::size_t lines = 1;
    for (const char character : text_) {
        if (character == '\n') {
            ++lines;
        }
    }

    return lines;
}

bool Document::isModified() const noexcept {
    return modified_;
}

void Document::markSaved() noexcept {
    modified_ = false;
}

} // namespace qtcm
