// Ponte JNI do motor do terminal (terminal_core). Um mutex por terminal: a leitura do PTY alimenta-o
// numa thread de fundo enquanto a interface pede o ecrã para desenhar.
#include <jni.h>

#include <algorithm>
#include <array>
#include <atomic>
#include <memory>
#include <mutex>
#include <string>
#include <unordered_map>
#include <vector>

#include "terminal_core.h"

namespace {
using namespace amatch::term;

constexpr size_t kPaletteSize = 18;  // texto, fundo e as 16 cores ANSI
constexpr int kCellInts = 4;
constexpr int kStateLongs = 16;

struct Session {
    std::mutex mutex;
    Terminal terminal;
    std::array<uint32_t, kPaletteSize> palette{};
    std::vector<uint8_t> input;
    Session(int rows, int cols, size_t history) : terminal(rows, cols, history) {}
};

std::mutex registryMutex;
std::unordered_map<jlong, std::shared_ptr<Session>> sessions;
std::atomic<jlong> nextHandle{1};

std::shared_ptr<Session> lookup(jlong handle) {
    std::lock_guard<std::mutex> lock(registryMutex);
    const auto found = sessions.find(handle);
    return found == sessions.end() ? nullptr : found->second;
}

jbyteArray toBytes(JNIEnv* env, const std::string& value) {
    if (value.empty()) return nullptr;
    const auto size = static_cast<jsize>(value.size());
    jbyteArray result = env->NewByteArray(size);
    if (result) env->SetByteArrayRegion(result, 0, size, reinterpret_cast<const jbyte*>(value.data()));
    return result;
}

std::string fromBytes(JNIEnv* env, jbyteArray value) {
    if (!value) return {};
    std::string result(static_cast<size_t>(env->GetArrayLength(value)), '\0');
    env->GetByteArrayRegion(value, 0, static_cast<jsize>(result.size()), reinterpret_cast<jbyte*>(result.data()));
    return result;
}

uint32_t resolve(const Session& session, Color color, uint32_t fallback) {
    if (color == kDefaultColor) return fallback;
    if (color >> 24 == 2) return color & 0xffffff;
    int index = static_cast<int>(color & 0xff);
    if (index < 16) return session.palette[static_cast<size_t>(index + 2)] & 0xffffff;
    if (index >= 232) return static_cast<uint32_t>(8 + (index - 232) * 10) * 0x010101u;
    index -= 16;
    const auto level = [](int value) { return static_cast<uint32_t>(value ? 55 + value * 40 : 0); };
    return level(index / 36) << 16 | level(index / 6 % 6) << 8 | level(index % 6);
}

template <typename Block>
auto withSession(jlong handle, Block block) -> decltype(block(std::declval<Session&>())) {
    const auto session = lookup(handle);
    if (!session) return {};
    std::lock_guard<std::mutex> lock(session->mutex);
    return block(*session);
}
}  // namespace

#define TERMINAL_JNI(type, name) extern "C" JNIEXPORT type JNICALL Java_com_amatchstudio_code_ide_TerminalEngineBridge_##name

TERMINAL_JNI(jlong, create)(JNIEnv*, jclass, jint rows, jint cols, jint history) {
    auto session = std::make_shared<Session>(rows, cols, static_cast<size_t>(std::max(0, history)));
    const jlong handle = nextHandle++;
    std::lock_guard<std::mutex> lock(registryMutex);
    sessions.emplace(handle, std::move(session));
    return handle;
}

TERMINAL_JNI(void, destroy)(JNIEnv*, jclass, jlong handle) {
    std::lock_guard<std::mutex> lock(registryMutex);
    sessions.erase(handle);
}

TERMINAL_JNI(void, setPalette)(JNIEnv* env, jclass, jlong handle, jintArray colors) {
    if (!colors || env->GetArrayLength(colors) != static_cast<jsize>(kPaletteSize)) return;
    std::array<jint, kPaletteSize> values{};
    env->GetIntArrayRegion(colors, 0, static_cast<jsize>(kPaletteSize), values.data());
    withSession(handle, [&](Session& session) {
        for (size_t i = 0; i < kPaletteSize; ++i) session.palette[i] = static_cast<uint32_t>(values[i]);
        session.terminal.setDefaultColors(session.palette[0] & 0xffffff, session.palette[1] & 0xffffff);
        return 0;
    });
}

// Processa a saída do programa e devolve o que o terminal lhe deve responder (ou null).
TERMINAL_JNI(jbyteArray, feed)(JNIEnv* env, jclass, jlong handle, jbyteArray data, jint count) {
    if (!data || count <= 0 || count > env->GetArrayLength(data)) return nullptr;
    const std::string responses = withSession(handle, [&](Session& session) {
        session.input.resize(static_cast<size_t>(count));
        env->GetByteArrayRegion(data, 0, count, reinterpret_cast<jbyte*>(session.input.data()));
        session.terminal.feed(session.input.data(), session.input.size());
        return session.terminal.takeResponses();
    });
    return toBytes(env, responses);
}

// Eventos pendentes: cada elemento é um byte com o tipo seguido do texto em UTF-8. Null se não houver.
TERMINAL_JNI(jobjectArray, takeEvents)(JNIEnv* env, jclass, jlong handle) {
    const auto events = withSession(handle, [](Session& session) { return session.terminal.takeEvents(); });
    if (events.empty()) return nullptr;
    jobjectArray result = env->NewObjectArray(static_cast<jsize>(events.size()), env->FindClass("[B"), nullptr);
    for (size_t i = 0; result && i < events.size(); ++i) {
        jbyteArray item = toBytes(env, static_cast<char>(events[i].type) + events[i].text);
        env->SetObjectArrayElement(result, static_cast<jsize>(i), item);
        env->DeleteLocalRef(item);
    }
    return result;
}

TERMINAL_JNI(void, resize)(JNIEnv*, jclass, jlong handle, jint rows, jint cols) {
    withSession(handle, [&](Session& session) { session.terminal.resize(rows, cols); return 0; });
}

TERMINAL_JNI(void, clearHistory)(JNIEnv*, jclass, jlong handle) {
    withSession(handle, [](Session& session) { session.terminal.clearHistory(); return 0; });
}

// Estado do terminal; ver TerminalEngine.kt para os índices.
TERMINAL_JNI(jboolean, state)(JNIEnv* env, jclass, jlong handle, jlongArray output) {
    if (!output || env->GetArrayLength(output) < kStateLongs) return JNI_FALSE;
    std::array<jlong, kStateLongs> values{};
    const bool found = withSession(handle, [&](Session& session) {
        const Terminal& t = session.terminal;
        values = {t.rows(), t.cols(), t.cursor().row, t.cursor().col, t.cursorVisible(), t.cursorShape(), t.altScreen(),
                  t.mouseMode(), t.firstLine(), t.screenTop(), t.synchronizedOutput(), t.bracketedPaste(), t.alternateScroll()};
        return true;
    });
    if (found) env->SetLongArrayRegion(output, 0, kStateLongs, values.data());
    return found;
}

// Copia `rows` linhas a partir da linha absoluta `top`. Quatro inteiros por célula:
// texto, cor do texto (RGB), cor do fundo (0 = a do terminal, senão ARGB), atributos | link << 16.
TERMINAL_JNI(jint, snapshot)(JNIEnv* env, jclass, jlong handle, jlong top, jint rows, jintArray output) {
    if (!output || rows <= 0) return 0;
    const auto capacity = static_cast<size_t>(env->GetArrayLength(output));
    thread_local std::vector<jint> cells;
    const int cols = withSession(handle, [&](Session& session) {
        const Terminal& t = session.terminal;
        const auto width = static_cast<size_t>(t.cols());
        if (static_cast<size_t>(rows) * width * kCellInts > capacity) return 0;
        cells.assign(static_cast<size_t>(rows) * width * kCellInts, 0);
        const uint32_t foreground = session.palette[0] & 0xffffff;
        const uint32_t background = session.palette[1] & 0xffffff;
        for (int r = 0; r < rows; ++r) {
            const Row* row = t.line(top + r);
            if (!row) continue;
            jint* out = cells.data() + static_cast<size_t>(r) * width * kCellInts;
            const size_t length = std::min(width, row->cells.size());
            for (size_t c = 0; c < length; ++c, out += kCellInts) {
                const Cell& cell = row->cells[c];
                Color source = cell.fg;
                // Negrito com uma das 8 cores básicas usa a variante clara, como nos outros terminais.
                if ((cell.attr & kBold) && source >> 24 == 1 && (source & 0xff) < 8) source += 8;
                uint32_t fg = resolve(session, source, foreground);
                uint32_t bg = resolve(session, cell.bg, background);
                bool filled = cell.bg != kDefaultColor;
                if (cell.attr & kInverse) { std::swap(fg, bg); filled = true; }
                if (cell.attr & kDim) {
                    const auto mix = [&](int shift) { return (((fg >> shift) & 0xff) * 3 + ((bg >> shift) & 0xff) * 2) / 5 << shift; };
                    fg = mix(16) | mix(8) | mix(0);
                }
                if (cell.attr & kHidden) fg = bg;
                out[0] = static_cast<jint>(cell.text);
                out[1] = static_cast<jint>(0xff000000u | fg);
                out[2] = filled ? static_cast<jint>(0xff000000u | bg) : 0;
                out[3] = static_cast<jint>(static_cast<uint32_t>(cell.link) << 16 | cell.attr);
            }
        }
        return t.cols();
    });
    if (cols > 0) env->SetIntArrayRegion(output, 0, static_cast<jsize>(cells.size()), cells.data());
    return cols;
}

// Símbolo formado por vários pontos de código, em UTF-8.
TERMINAL_JNI(jbyteArray, grapheme)(JNIEnv* env, jclass, jlong handle, jint text) {
    return toBytes(env, withSession(handle, [&](Session& session) {
        Cell cell;
        cell.text = static_cast<uint32_t>(text);
        return session.terminal.cellText(cell);
    }));
}

TERMINAL_JNI(jbyteArray, link)(JNIEnv* env, jclass, jlong handle, jint id) {
    return toBytes(env, withSession(handle, [&](Session& session) {
        const std::string* url = session.terminal.link(static_cast<uint16_t>(id));
        return url ? *url : std::string();
    }));
}

TERMINAL_JNI(jbyteArray, text)(JNIEnv* env, jclass, jlong handle, jlong startLine, jint startCol, jlong endLine, jint endCol) {
    return toBytes(env, withSession(handle, [&](Session& session) {
        return session.terminal.text(startLine, startCol, endLine, endCol);
    }));
}

TERMINAL_JNI(jbyteArray, encodeKey)(JNIEnv* env, jclass, jlong handle, jint key, jint modifiers) {
    return toBytes(env, withSession(handle, [&](Session& session) {
        return session.terminal.encodeKey(static_cast<Key>(key), modifiers);
    }));
}

TERMINAL_JNI(jbyteArray, encodeChar)(JNIEnv* env, jclass, jlong handle, jint codePoint, jint modifiers) {
    return toBytes(env, withSession(handle, [&](Session& session) {
        return session.terminal.encodeChar(static_cast<char32_t>(codePoint), modifiers);
    }));
}

TERMINAL_JNI(jbyteArray, encodePaste)(JNIEnv* env, jclass, jlong handle, jbyteArray text) {
    const std::string value = fromBytes(env, text);
    return toBytes(env, withSession(handle, [&](Session& session) { return session.terminal.encodePaste(value); }));
}

TERMINAL_JNI(jbyteArray, encodeMouse)(JNIEnv* env, jclass, jlong handle, jint action, jint button, jint row, jint col, jint modifiers) {
    return toBytes(env, withSession(handle, [&](Session& session) {
        return session.terminal.encodeMouse(static_cast<MouseAction>(action), button, row, col, modifiers);
    }));
}

TERMINAL_JNI(jbyteArray, encodeFocus)(JNIEnv* env, jclass, jlong handle, jboolean focused) {
    return toBytes(env, withSession(handle, [&](Session& session) { return session.terminal.encodeFocus(focused); }));
}
