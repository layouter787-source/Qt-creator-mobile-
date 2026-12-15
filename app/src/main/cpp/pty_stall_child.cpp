// Helper deterministic for the host PTY backpressure test.
#include <algorithm>
#include <cerrno>
#include <chrono>
#include <cstddef>
#include <cstdio>
#include <termios.h>
#include <thread>
#include <unistd.h>

namespace {

constexpr std::size_t kPayloadSize = 1024 * 1024;

bool writeAll(int fd, const char* data, std::size_t size) {
    std::size_t offset = 0;
    while (offset < size) {
        const ssize_t count = ::write(fd, data + offset, size - offset);
        if (count > 0) {
            offset += static_cast<std::size_t>(count);
        } else if (count < 0 && errno == EINTR) {
            continue;
        } else {
            return false;
        }
    }
    return true;
}

bool configureRawTerminal() {
    struct termios attributes {};
    if (tcgetattr(STDIN_FILENO, &attributes) != 0) return false;
    attributes.c_iflag &= static_cast<tcflag_t>(~(IGNBRK | BRKINT | PARMRK | ISTRIP | INLCR | IGNCR | ICRNL | IXON));
    attributes.c_oflag &= static_cast<tcflag_t>(~OPOST);
    attributes.c_cflag &= static_cast<tcflag_t>(~(CSIZE | PARENB));
    attributes.c_cflag |= CS8;
    attributes.c_lflag &= static_cast<tcflag_t>(~(ECHO | ECHONL | ICANON | ISIG | IEXTEN));
    attributes.c_cc[VMIN] = 1;
    attributes.c_cc[VTIME] = 0;
    return tcsetattr(STDIN_FILENO, TCSANOW, &attributes) == 0;
}

}  // namespace

int main() {
    if (!configureRawTerminal()) return 10;
    constexpr char ready[] = "PTY_RAW_READY\n";
    if (!writeAll(STDOUT_FILENO, ready, sizeof(ready) - 1)) return 11;

    // Keep the slave open and deliberately do not consume input during the first write timeout.
    std::this_thread::sleep_for(std::chrono::seconds(2));

    std::size_t total = 0;
    char buffer[4096];
    while (total < kPayloadSize) {
        const std::size_t remaining = kPayloadSize - total;
        const ssize_t count = ::read(STDIN_FILENO, buffer, std::min(remaining, sizeof(buffer)));
        if (count > 0) {
            total += static_cast<std::size_t>(count);
        } else if (count < 0 && errno == EINTR) {
            continue;
        } else {
            break;
        }
    }

    char result[64];
    const int resultSize = std::snprintf(result, sizeof(result), "PTY_READ_BYTES=%zu\n", total);
    if (resultSize <= 0 || static_cast<std::size_t>(resultSize) >= sizeof(result)) return 12;
    if (!writeAll(STDOUT_FILENO, result, static_cast<std::size_t>(resultSize))) return 13;
    return total == kPayloadSize ? 0 : 1;
}
