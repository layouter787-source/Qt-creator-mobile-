#include "document_core.h"

#include <cstdio>
#include <atomic>
#include <string>
#include <thread>

using amatch::document::Document;

namespace {
int failures = 0;

#define CHECK(condition)                                                               \
    do {                                                                               \
        if (!(condition)) {                                                            \
            std::fprintf(stderr, "FALHOU %s:%d: %s\n", __FILE__, __LINE__, #condition); \
            ++failures;                                                               \
        }                                                                              \
    } while (false)

void testRangeEditUndoRedoPreservesDocument() {
    Document document;
    CHECK(document.reset(u"abc"));
    CHECK(document.beginTransaction());
    CHECK(document.replace(1, 2, u"XY"));
    CHECK(document.endTransaction());
    CHECK(document.snapshot() == u"aXYc");
    CHECK(document.undo());
    CHECK(document.snapshot() == u"abc");
    CHECK(document.redo());
    CHECK(document.snapshot() == u"aXYc");
}

void testOneTransactionGroupsMultipleTypingAssistEdits() {
    Document document;
    CHECK(document.reset(u""));
    CHECK(document.beginTransaction());
    CHECK(document.replace(0, 0, u"("));
    CHECK(document.replace(1, 1, u")"));
    CHECK(document.endTransaction());
    CHECK(document.snapshot() == u"()");
    CHECK(document.undo());
    CHECK(document.snapshot().empty());
    CHECK(!document.canUndo());
}

void testFailedRangeAndOversizeEditDoNotChangeDocument() {
    Document document;
    CHECK(document.reset(u"safe"));
    const auto revision = document.revision();
    CHECK(document.beginTransaction());
    CHECK(!document.replace(3, 2, u"bad"));
    CHECK(!document.replace(0, 5, u"bad"));
    CHECK(document.endTransaction());
    CHECK(document.snapshot() == u"safe");
    CHECK(document.revision() == revision);
    CHECK(!document.canUndo());
}

void testSearchOffsetsUseAndroidUtf16Indices() {
    Document document;
    CHECK(document.reset(u"A\U0001F600needle needle"));
    const auto matches = document.findAll(u"needle");
    CHECK(matches.size() == 2);
    CHECK(matches[0] == 3);
    CHECK(matches[1] == 10);
}

void testPieceTablePreservesBothBuffersAcrossSplitAndUndo() {
    Document document;
    CHECK(document.reset(u"0123456789"));
    CHECK(document.beginTransaction());
    CHECK(document.replace(3, 7, u"ABCDE"));
    CHECK(document.replace(1, 2, u"xy"));
    CHECK(document.endTransaction());
    CHECK(document.snapshot() == u"0xy2ABCDE789");
    CHECK(document.undo());
    CHECK(document.snapshot() == u"0123456789");
    CHECK(document.redo());
    CHECK(document.snapshot() == u"0xy2ABCDE789");
}

void testDefaultHistoryHasBoundedTransactionCount() {
    Document document;
    CHECK(document.reset(u""));
    constexpr size_t kDefaultTransactionLimit = Document::kDefaultMaxHistoryTransactions;
    for (size_t index = 0; index < kDefaultTransactionLimit + 1; ++index) {
        CHECK(document.beginTransaction());
        const size_t end = document.size();
        CHECK(document.replace(end, end, u"x"));
        CHECK(document.endTransaction());
    }
    for (size_t index = 0; index < kDefaultTransactionLimit; ++index) CHECK(document.undo());
    CHECK(document.snapshot() == u"x");
    CHECK(!document.canUndo());
}

void testHistoryLimitsTrimUndoAndRedoAndNewEditInvalidatesRedo() {
    Document undoDocument;
    CHECK(undoDocument.reset(u""));
    undoDocument.setHistoryLimits(2, 2);
    for (char16_t character : std::u16string_view(u"abcd")) {
        CHECK(undoDocument.beginTransaction());
        const size_t end = undoDocument.size();
        CHECK(undoDocument.replace(end, end, std::u16string(1, character)));
        CHECK(undoDocument.endTransaction());
    }
    CHECK(undoDocument.snapshot() == u"abcd");
    CHECK(undoDocument.undo());
    CHECK(undoDocument.undo());
    CHECK(undoDocument.snapshot() == u"ab");
    CHECK(!undoDocument.canUndo());
    CHECK(undoDocument.redo());
    CHECK(undoDocument.redo());
    CHECK(undoDocument.snapshot() == u"abcd");
    CHECK(!undoDocument.canRedo());

    CHECK(undoDocument.undo());
    CHECK(undoDocument.beginTransaction());
    const size_t end = undoDocument.size();
    CHECK(undoDocument.replace(end, end, u"z"));
    CHECK(undoDocument.endTransaction());
    CHECK(!undoDocument.canRedo());

    Document redoDocument;
    CHECK(redoDocument.reset(u""));
    for (char16_t character : std::u16string_view(u"abcd")) {
        CHECK(redoDocument.beginTransaction());
        const size_t redoEnd = redoDocument.size();
        CHECK(redoDocument.replace(redoEnd, redoEnd, std::u16string(1, character)));
        CHECK(redoDocument.endTransaction());
    }
    for (size_t index = 0; index < 4; ++index) CHECK(redoDocument.undo());
    redoDocument.setHistoryLimits(2, 2);
    CHECK(redoDocument.redo());
    CHECK(redoDocument.redo());
    CHECK(redoDocument.snapshot() == u"ab");
    CHECK(!redoDocument.canRedo());
}

void testAdjacentTypingTransactionsCoalesceForUndo() {
    Document document;
    CHECK(document.reset(u""));
    for (char16_t character : std::u16string_view(u"hello")) {
        CHECK(document.beginTransaction(true));
        const size_t end = document.size();
        CHECK(document.replace(end, end, std::u16string(1, character)));
        CHECK(document.endTransaction());
    }
    CHECK(document.snapshot() == u"hello");
    CHECK(document.undo());
    CHECK(document.snapshot().empty());
    CHECK(!document.canUndo());
}

void testTypingUndoStopsAtWhitespaceBoundaries() {
    Document document;
    CHECK(document.reset(u""));
    for (char16_t character : std::u16string_view(u"hi there")) {
        CHECK(document.beginTransaction(true));
        const size_t end = document.size();
        CHECK(document.replace(end, end, std::u16string(1, character)));
        CHECK(document.endTransaction());
    }
    CHECK(document.snapshot() == u"hi there");
    CHECK(document.undo());
    CHECK(document.snapshot() == u"hi ");
    CHECK(document.undo());
    CHECK(document.snapshot() == u"hi");
    CHECK(document.undo());
    CHECK(document.snapshot().empty());
}

void testLineCountHandlesCrLfAndBareCr() {
    Document document;
    CHECK(document.reset(u"a\r\nb\rc\n"));
    CHECK(document.lineCount() == 4);
}

void testCancelledTransactionRestoresOriginalText() {
    Document document;
    CHECK(document.reset(u"first\nlast"));
    CHECK(document.beginTransaction());
    CHECK(document.replace(0, 5, u"one"));
    CHECK(document.replace(4, 4, u"\nsecond"));
    CHECK(document.cancelTransaction());
    CHECK(document.snapshot() == u"first\nlast");
    CHECK(!document.canUndo());
}

void testConcurrentSnapshotsDuringEditsRemainConsistent() {
    Document document;
    CHECK(document.reset(u""));
    std::atomic<bool> done{false};
    std::atomic<int> badSnapshots{0};
    std::thread reader([&]() {
        while (!done.load(std::memory_order_acquire)) {
            const auto snapshot = document.snapshot();
            if (snapshot.size() > 1000) ++badSnapshots;
            (void)document.findAll(u"x");
            (void)document.canUndo();
        }
    });

    for (size_t index = 0; index < 1000; ++index) {
        CHECK(document.beginTransaction());
        const size_t end = document.snapshot().size();
        CHECK(document.replace(end, end, u"x"));
        CHECK(document.endTransaction());
    }
    done.store(true, std::memory_order_release);
    reader.join();
    CHECK(badSnapshots.load() == 0);
    CHECK(document.snapshot().size() == 1000);
    CHECK(document.revision() == 1001);
    CHECK(document.undo());
    CHECK(document.snapshot().size() == 999);
    CHECK(document.redo());
    CHECK(document.snapshot().size() == 1000);
}
}  // namespace

int main() {
    testRangeEditUndoRedoPreservesDocument();
    testOneTransactionGroupsMultipleTypingAssistEdits();
    testFailedRangeAndOversizeEditDoNotChangeDocument();
    testSearchOffsetsUseAndroidUtf16Indices();
    testPieceTablePreservesBothBuffersAcrossSplitAndUndo();
    testDefaultHistoryHasBoundedTransactionCount();
    testHistoryLimitsTrimUndoAndRedoAndNewEditInvalidatesRedo();
    testAdjacentTypingTransactionsCoalesceForUndo();
    testTypingUndoStopsAtWhitespaceBoundaries();
    testLineCountHandlesCrLfAndBareCr();
    testCancelledTransactionRestoresOriginalText();
    testConcurrentSnapshotsDuringEditsRemainConsistent();
    if (failures != 0) {
        std::fprintf(stderr, "%d teste(s) de documento falharam.\n", failures);
        return 1;
    }
    std::puts("Todos os testes do núcleo documental passaram.");
    return 0;
}
