// Teste do nucleo PTY no host (Linux): g++ -std=c++20 -pthread pty_core.cpp pty_core_test.cpp
// Nao faz parte do build Android; roda na CI.
#include "pty_core.h"

#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <filesystem>
#include <string>
#include <sys/wait.h>
#include <thread>
#include <unistd.h>
#include <vector>

using namespace amatch::pty;

static int gFailures = 0;
static std::string gStallChildPath;

#define CHECK(condition)                                                              \
    do {                                                                              \
        if (!(condition)) {                                                           \
            std::fprintf(stderr, "FALHOU %s:%d: %s\n", __FILE__, __LINE__, #condition); \
            ++gFailures;                                                              \
        }                                                                             \
    } while (0)

static int64_t nowMs() {
    using namespace std::chrono;
    return duration_cast<milliseconds>(steady_clock::now().time_since_epoch()).count();
}

static std::vector<std::string> baseEnvironment() {
    return {"PATH=/usr/bin:/bin", "TERM=xterm-256color", "HOME=/tmp", "PS1=$ "};
}

static int64_t openShell() {
    SpawnFailure failure;
    const int64_t handle = spawn("/tmp", baseEnvironment(), "/bin/sh", 24, 80, &failure);
    if (handle == kInvalidHandle) std::fprintf(stderr, "spawn falhou: %s\n", failure.describe().c_str());
    return handle;
}

static int64_t openStallChild() {
    SpawnFailure failure;
    const int64_t handle = spawn("/tmp", baseEnvironment(), gStallChildPath, 24, 80, &failure);
    if (handle == kInvalidHandle) std::fprintf(stderr, "spawn falhou: %s\n", failure.describe().c_str());
    return handle;
}

static bool writeAll(int64_t handle, const std::string& text) {
    int offset = 0;
    const int64_t deadline = nowMs() + 10000;
    while (offset < static_cast<int>(text.size()) && nowMs() < deadline) {
        const int written = write(handle, reinterpret_cast<const uint8_t*>(text.data()) + offset,
                                  static_cast<int>(text.size()) - offset, 250);
        if (written < 0) return false;
        offset += written;
    }
    return offset == static_cast<int>(text.size());
}

/** Le ate [needle] aparecer ou estourar [timeoutMs]; acumula tudo em [output]. */
static bool readUntil(int64_t handle, const std::string& needle, std::string& output, int timeoutMs) {
    const int64_t deadline = nowMs() + timeoutMs;
    uint8_t buffer[4096];
    while (nowMs() < deadline) {
        const int count = read(handle, buffer, sizeof(buffer), 100);
        if (count > 0) output.append(reinterpret_cast<char*>(buffer), static_cast<size_t>(count));
        if (output.find(needle) != std::string::npos) return true;
        if (count < 0) return false;
    }
    return false;
}

static void testEchoRoundTrip() {
    const int64_t handle = openShell();
    CHECK(handle != kInvalidHandle);
    if (handle == kInvalidHandle) return;
    CHECK(writeAll(handle, "echo amatch_$((40+2))\n"));
    std::string output;
    CHECK(readUntil(handle, "amatch_42", output, 8000));
    close(handle);
}

static void testExitCode() {
    const int64_t handle = openShell();
    CHECK(handle != kInvalidHandle);
    if (handle == kInvalidHandle) return;
    CHECK(writeAll(handle, "exit 7\n"));
    int code = -1;
    const int64_t deadline = nowMs() + 8000;
    while (nowMs() < deadline && code < 0) code = waitForExit(handle, 100);
    CHECK(code == 7);
    close(handle);
}

static void testExecFailureIsReported() {
    SpawnFailure failure;
    const int64_t handle = spawn("/tmp", baseEnvironment(), "/nao/existe/shell", 24, 80, &failure);
    CHECK(handle == kInvalidHandle);
    CHECK(failure.step == 5);  // execve
    CHECK(failure.error != 0);

    SpawnFailure cwdFailure;
    const int64_t second = spawn("/nao/existe/dir", baseEnvironment(), "/bin/sh", 24, 80, &cwdFailure);
    CHECK(second == kInvalidHandle);
    CHECK(cwdFailure.step == 4);  // chdir
}

static void testCloseIsFastAndIdempotent() {
    const int64_t handle = openShell();
    CHECK(handle != kInvalidHandle);
    if (handle == kInvalidHandle) return;
    CHECK(writeAll(handle, "sleep 60\n"));
    std::this_thread::sleep_for(std::chrono::milliseconds(300));

    const int64_t start = nowMs();
    close(handle);
    close(handle);  // segunda chamada: nao faz nada
    const int64_t elapsed = nowMs() - start;
    CHECK(elapsed < 200);  // o encerramento roda em segundo plano

    uint8_t byte;
    CHECK(read(handle, &byte, 1, 50) == -1);
    CHECK(write(handle, &byte, 1, 50) == -1);
    CHECK(resize(handle, 10, 10) == -1);
    CHECK(waitForExit(handle, 10) == 127);
    CHECK(liveSessionCount() == 0);
}

// Regressao deterministica: o filho configura raw, sinaliza pronto, fica sem ler e depois
// consome exatamente 1 MiB para provar que a escrita parcial pode ser retomada sem perda.
static void testWriteBackpressureIsPartialAndLossless() {
    const int64_t handle = openStallChild();
    CHECK(handle != kInvalidHandle);
    if (handle == kInvalidHandle) return;

    std::string ready;
    const bool childIsReady = readUntil(handle, "PTY_RAW_READY", ready, 8000);
    CHECK(childIsReady);
    if (!childIsReady) {
        close(handle);
        return;
    }

    constexpr int kPayloadSize = 1024 * 1024;
    const std::string payload(kPayloadSize, 'x');
    const int64_t start = nowMs();
    const int written = write(handle, reinterpret_cast<const uint8_t*>(payload.data()),
                              static_cast<int>(payload.size()), 300);
    const int64_t elapsed = nowMs() - start;
    CHECK(written >= 0);
    CHECK(written > 0);
    CHECK(written < kPayloadSize);
    CHECK(elapsed < 1500);  // timeout total de 300 ms, com tolerancia para o escalonador

    bool payloadRetried = false;
    if (written >= 0) {
        payloadRetried = writeAll(handle, payload.substr(static_cast<std::size_t>(written)));
        CHECK(payloadRetried);
    }
    if (payloadRetried) {
        std::string consumedCount;
        const bool allBytesConsumed = readUntil(handle, "PTY_READ_BYTES=1048576", consumedCount, 15000);
        CHECK(allBytesConsumed);
    }
    close(handle);
}

// Leitura e escrita em threads diferentes, ao mesmo tempo, com saida volumosa do filho.
static void testConcurrentReadWriteDoesNotDeadlock() {
    const int64_t handle = openShell();
    CHECK(handle != kInvalidHandle);
    if (handle == kInvalidHandle) return;

    std::string output;
    std::thread reader([&] { readUntil(handle, "amatch_done_77", output, 20000); });
    CHECK(writeAll(handle, "i=0; while [ $i -lt 2000 ]; do echo linha_$i; i=$((i+1)); done; echo amatch_done_$((70+7))\n"));
    reader.join();
    CHECK(output.find("amatch_done_77") != std::string::npos);
    CHECK(output.find("linha_1999") != std::string::npos);
    close(handle);
}

static void testCurrentDirectoryTracksShellCd() {
    const int64_t handle = openShell();
    CHECK(handle != kInvalidHandle);
    if (handle == kInvalidHandle) return;

    CHECK(currentDirectory(handle) == "/tmp");
    CHECK(writeAll(handle, "cd /\n"));
    const int64_t deadline = nowMs() + 8000;
    while (nowMs() < deadline && currentDirectory(handle) != "/") {
        std::this_thread::sleep_for(std::chrono::milliseconds(10));
    }
    CHECK(currentDirectory(handle) == "/");
    close(handle);
}

static void testResizeAndInvalidHandles() {
    const int64_t handle = openShell();
    CHECK(handle != kInvalidHandle);
    if (handle == kInvalidHandle) return;
    CHECK(resize(handle, 40, 120) == 0);
    CHECK(resize(handle, 0, 120) == -1);
    CHECK(writeAll(handle, "stty size\n"));
    std::string output;
    CHECK(readUntil(handle, "40 120", output, 8000));
    close(handle);

    uint8_t byte = 0;
    CHECK(read(kInvalidHandle, &byte, 1, 10) == -1);
    CHECK(read(987654321, &byte, 1, 10) == -1);
    close(kInvalidHandle);
    close(987654321);
}

static void testShellDoesNotInheritBlockedSignals() {
    const int64_t handle = openShell();
    CHECK(handle != kInvalidHandle);
    if (handle == kInvalidHandle) return;
    // SIGPIPE precisa estar com a disposicao padrao: 'yes | head -1' deve terminar sem travar.
    CHECK(writeAll(handle, "yes | head -n 1; echo amatch_pipe_ok\n"));
    std::string output;
    CHECK(readUntil(handle, "amatch_pipe_ok", output, 8000));
    close(handle);
}

int main(int, char** argv) {
    gStallChildPath = (std::filesystem::absolute(argv[0]).parent_path() / "pty_stall_child").string();
    testEchoRoundTrip();
    testExitCode();
    testExecFailureIsReported();
    testCloseIsFastAndIdempotent();
    testWriteBackpressureIsPartialAndLossless();
    testConcurrentReadWriteDoesNotDeadlock();
    testCurrentDirectoryTracksShellCd();
    testResizeAndInvalidHandles();
    testShellDoesNotInheritBlockedSignals();

    // Da tempo as threads de encerramento colherem os filhos.
    std::this_thread::sleep_for(std::chrono::milliseconds(1500));
    CHECK(liveSessionCount() == 0);

    if (gFailures == 0) {
        std::puts("pty_core: todos os testes passaram");
        return 0;
    }
    std::fprintf(stderr, "pty_core: %d falha(s)\n", gFailures);
    return 1;
}
