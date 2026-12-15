#include "pty_core.h"

#include <algorithm>
#include <atomic>
#include <cerrno>
#include <chrono>
#include <csignal>
#include <cstdlib>
#include <cstring>
#include <fcntl.h>
#include <memory>
#include <mutex>
#include <poll.h>
#include <pthread.h>
#include <sys/ioctl.h>
#include <sys/types.h>
#include <sys/wait.h>
#include <termios.h>
#include <thread>
#include <time.h>
#include <unistd.h>
#include <unordered_map>

namespace amatch::pty {
namespace {

void closeFd(int& fd) {
    if (fd >= 0) {
        ::close(fd);
        fd = -1;
    }
}

void sleepMillis(int millis) {
    struct timespec request {};
    request.tv_sec = millis / 1000;
    request.tv_nsec = static_cast<long>(millis % 1000) * 1000000L;
    while (nanosleep(&request, &request) != 0 && errno == EINTR) {
    }
}

int64_t nowMillis() {
    using namespace std::chrono;
    return duration_cast<milliseconds>(steady_clock::now().time_since_epoch()).count();
}

int normalizedExitCode(int status) {
    if (WIFEXITED(status)) return WEXITSTATUS(status);
    if (WIFSIGNALED(status)) return 128 + WTERMSIG(status);
    return 1;
}

struct Session {
    int master = -1;
    int wakeRead = -1;   // pipe de despertar: fica legivel quando a sessao e fechada
    int wakeWrite = -1;
    pid_t pid = -1;
    std::atomic<bool> closing{false};

    std::mutex stateMutex;  // protege somente reaped/status (nunca segurado durante E/S)
    bool reaped = false;
    int status = 0;

    ~Session() {
        closeFd(master);
        closeFd(wakeRead);
        closeFd(wakeWrite);
    }
};

std::mutex gRegistryMutex;
std::unordered_map<int64_t, std::shared_ptr<Session>> gSessions;
std::atomic<int64_t> gNextHandle{1};

std::shared_ptr<Session> findSession(int64_t handle) {
    std::lock_guard<std::mutex> lock(gRegistryMutex);
    auto it = gSessions.find(handle);
    return it == gSessions.end() ? nullptr : it->second;
}

/** Colhe o filho se ele ja terminou. Retorna o codigo de saida, ou -1 se ainda roda. */
int collectExit(Session& session) {
    std::lock_guard<std::mutex> lock(session.stateMutex);
    if (!session.reaped && session.pid > 0) {
        int status = 0;
        pid_t result;
        do {
            result = waitpid(session.pid, &status, WNOHANG);
        } while (result < 0 && errno == EINTR);
        if (result == session.pid) {
            session.status = status;
            session.reaped = true;
        } else if (result < 0 && errno == ECHILD) {
            // Alguem ja colheu o filho (ex.: SIGCHLD ignorado): trata como saida 1 em vez de esperar para sempre.
            session.status = 1 << 8;
            session.reaped = true;
        }
    }
    return session.reaped ? normalizedExitCode(session.status) : -1;
}

bool isReaped(Session& session) {
    std::lock_guard<std::mutex> lock(session.stateMutex);
    return session.reaped;
}

pid_t foregroundGroup(const Session& session) {
    if (session.master < 0) return -1;
    pid_t group = -1;
    if (ioctl(session.master, TIOCGPGRP, &group) != 0) return -1;
    return group > 0 ? group : -1;
}

void killGroup(pid_t group, int signalNumber) {
    if (group > 0) ::kill(-group, signalNumber);
}

/** Sinaliza o grupo do shell (so se o filho ainda nao foi colhido, para nao atingir um pid reutilizado). */
void signalShellGroup(Session& session, int signalNumber) {
    if (session.pid <= 0 || isReaped(session)) return;
    if (::kill(-session.pid, signalNumber) != 0 && errno == ESRCH) {
        ::kill(session.pid, signalNumber);
    }
}

bool waitUntilExited(Session& session, int timeoutMillis) {
    const int64_t deadline = nowMillis() + std::max(timeoutMillis, 0);
    while (true) {
        if (collectExit(session) >= 0) return true;
        if (nowMillis() >= deadline) return false;
        sleepMillis(10);
    }
}

const char* stepName(int step) {
    switch (step) {
        case 1: return "setsid";
        case 2: return "TIOCSCTTY";
        case 3: return "dup2";
        case 4: return "chdir";
        case 5: return "execve";
        case 10: return "posix_openpt";
        case 11: return "grantpt/unlockpt";
        case 12: return "ptsname_r";
        case 13: return "open do escravo";
        case 14: return "pipe";
        case 15: return "fork";
        case 16: return "argumentos invalidos";
        default: return "desconhecida";
    }
}

void setFailure(SpawnFailure* failure, int step, int error) {
    if (failure != nullptr) {
        failure->step = step;
        failure->error = error;
    }
}

}  // namespace

std::string SpawnFailure::describe() const {
    if (step == 0) return "sem falha";
    return std::string("etapa '") + stepName(step) + "' falhou: errno " + std::to_string(error) + " (" +
           std::strerror(error) + ")";
}

int64_t spawn(const std::string& cwd,
              const std::vector<std::string>& environment,
              const std::string& shell,
              int rows,
              int columns,
              SpawnFailure* failure) {
    setFailure(failure, 0, 0);
    if (cwd.empty() || shell.empty() || rows <= 0 || columns <= 0) {
        setFailure(failure, 16, EINVAL);
        return kInvalidHandle;
    }

    // Tudo que o filho precisa e preparado ANTES do fork: entre fork e exec so se chamam funcoes
    // async-signal-safe (num processo com varias threads, malloc no filho pode travar para sempre).
    std::vector<std::string> envCopy = environment;
    std::vector<char*> envp;
    envp.reserve(envCopy.size() + 1);
    for (auto& item : envCopy) envp.push_back(item.data());
    envp.push_back(nullptr);

    std::string shellPath = shell;
    std::string shellName = "sh";
    std::string interactiveFlag = "-i";
    char* argv[] = {shellName.data(), interactiveFlag.data(), nullptr};

    long maxFd = sysconf(_SC_OPEN_MAX);
    if (maxFd < 64 || maxFd > 4096) maxFd = 1024;

    int master = posix_openpt(O_RDWR | O_NOCTTY | O_CLOEXEC);
    if (master < 0) {
        setFailure(failure, 10, errno);
        return kInvalidHandle;
    }
    if (grantpt(master) != 0 || unlockpt(master) != 0) {
        const int error = errno;
        ::close(master);
        setFailure(failure, 11, error);
        return kInvalidHandle;
    }
    char slaveName[256] = {};
    if (ptsname_r(master, slaveName, sizeof(slaveName)) != 0) {
        const int error = errno;
        ::close(master);
        setFailure(failure, 12, error);
        return kInvalidHandle;
    }
    int slave = open(slaveName, O_RDWR | O_NOCTTY | O_CLOEXEC);
    if (slave < 0) {
        const int error = errno;
        ::close(master);
        setFailure(failure, 13, error);
        return kInvalidHandle;
    }

    // UTF-8 no line discipline: o backspace apaga um caractere, nao um byte.
    struct termios attributes {};
    if (tcgetattr(slave, &attributes) == 0) {
#ifdef IUTF8
        attributes.c_iflag |= IUTF8;
#endif
        tcsetattr(slave, TCSANOW, &attributes);
    }
    struct winsize windowSize {};
    windowSize.ws_row = static_cast<unsigned short>(rows);
    windowSize.ws_col = static_cast<unsigned short>(columns);
    ioctl(master, TIOCSWINSZ, &windowSize);

    int wake[2] = {-1, -1};
    int errorPipe[2] = {-1, -1};
    if (pipe2(wake, O_CLOEXEC | O_NONBLOCK) != 0 || pipe2(errorPipe, O_CLOEXEC) != 0) {
        const int error = errno;
        ::close(slave);
        ::close(master);
        closeFd(wake[0]);
        closeFd(wake[1]);
        closeFd(errorPipe[0]);
        closeFd(errorPipe[1]);
        setFailure(failure, 14, error);
        return kInvalidHandle;
    }

    const pid_t child = fork();
    if (child < 0) {
        const int error = errno;
        ::close(slave);
        ::close(master);
        closeFd(wake[0]);
        closeFd(wake[1]);
        closeFd(errorPipe[0]);
        closeFd(errorPipe[1]);
        setFailure(failure, 15, error);
        return kInvalidHandle;
    }

    if (child == 0) {
        // ----- filho: somente chamadas async-signal-safe daqui ate o execve -----
        auto fail = [&](int step) {
            int record[2] = {step, errno};
            ssize_t ignored = ::write(errorPipe[1], record, sizeof(record));
            (void)ignored;
            _exit(127);
        };

        // O JVM/ART bloqueia sinais e ignora SIGPIPE; o shell NAO pode herdar isso.
        sigset_t none;
        sigemptyset(&none);
        pthread_sigmask(SIG_SETMASK, &none, nullptr);
        struct sigaction defaults;
        memset(&defaults, 0, sizeof(defaults));
        defaults.sa_handler = SIG_DFL;
        sigemptyset(&defaults.sa_mask);
        const int resetSignals[] = {SIGHUP, SIGINT, SIGQUIT, SIGPIPE, SIGTERM, SIGCHLD, SIGTSTP,
                                    SIGTTIN, SIGTTOU, SIGWINCH, SIGALRM, SIGUSR1, SIGUSR2};
        for (int signalNumber : resetSignals) sigaction(signalNumber, &defaults, nullptr);

        if (setsid() < 0) fail(1);
        if (ioctl(slave, TIOCSCTTY, 0) < 0) fail(2);
        if (dup2(slave, STDIN_FILENO) < 0) fail(3);
        if (dup2(slave, STDOUT_FILENO) < 0) fail(3);
        if (dup2(slave, STDERR_FILENO) < 0) fail(3);
        // Nenhum descritor do app (master, pipes, sockets) pode vazar para o shell.
        for (int fd = 3; fd < maxFd; ++fd) {
            if (fd != errorPipe[1]) ::close(fd);
        }
        if (chdir(cwd.c_str()) != 0) fail(4);
        execve(shellPath.c_str(), argv, envp.data());
        fail(5);
    }

    // ----- pai -----
    ::close(slave);
    closeFd(errorPipe[1]);

    int record[2] = {0, 0};
    ssize_t got;
    do {
        got = ::read(errorPipe[0], record, sizeof(record));
    } while (got < 0 && errno == EINTR);
    closeFd(errorPipe[0]);

    if (got == static_cast<ssize_t>(sizeof(record))) {
        // O exec falhou: colhe o filho e reporta a etapa exata.
        int status = 0;
        while (waitpid(child, &status, 0) < 0 && errno == EINTR) {
        }
        ::close(master);
        closeFd(wake[0]);
        closeFd(wake[1]);
        setFailure(failure, record[0], record[1]);
        return kInvalidHandle;
    }

    // Master nao-bloqueante: e isso que permite que write/read nunca fiquem presos.
    const int flags = fcntl(master, F_GETFL, 0);
    if (flags >= 0) fcntl(master, F_SETFL, flags | O_NONBLOCK);

    auto session = std::make_shared<Session>();
    session->master = master;
    session->wakeRead = wake[0];
    session->wakeWrite = wake[1];
    session->pid = child;

    const int64_t handle = gNextHandle.fetch_add(1);
    {
        std::lock_guard<std::mutex> lock(gRegistryMutex);
        gSessions.emplace(handle, std::move(session));
    }
    return handle;
}

int read(int64_t handle, uint8_t* buffer, int capacity, int timeoutMillis) {
    auto session = findSession(handle);
    if (!session || buffer == nullptr || session->closing.load()) return -1;
    if (capacity <= 0) return 0;

    struct pollfd descriptors[2];
    descriptors[0] = {session->master, POLLIN, 0};
    descriptors[1] = {session->wakeRead, POLLIN, 0};

    int ready;
    do {
        ready = poll(descriptors, 2, timeoutMillis < 0 ? -1 : timeoutMillis);
    } while (ready < 0 && errno == EINTR);

    if (ready < 0) return -1;
    if (session->closing.load() || (descriptors[1].revents & POLLIN)) return -1;
    if (ready == 0) {
        // Sem dados: se o shell ja saiu, nao ha mais nada a esperar.
        return collectExit(*session) >= 0 ? -1 : 0;
    }

    if (descriptors[0].revents & POLLIN) {
        ssize_t count;
        do {
            count = ::read(session->master, buffer, static_cast<size_t>(capacity));
        } while (count < 0 && errno == EINTR);
        if (count > 0) return static_cast<int>(count);
        if (count == 0) return -1;
        if (errno == EAGAIN || errno == EWOULDBLOCK) return 0;
        return -1;  // EIO: o lado escravo fechou
    }
    // POLLHUP/POLLERR/POLLNVAL sem dados pendentes
    return -1;
}

int write(int64_t handle, const uint8_t* data, int length, int timeoutMillis) {
    auto session = findSession(handle);
    if (!session || data == nullptr || session->closing.load()) return -1;
    if (length <= 0) return 0;

    const int64_t deadline = nowMillis() + std::max(timeoutMillis, 0);
    int total = 0;
    while (total < length) {
        if (session->closing.load()) break;
        const ssize_t written = ::write(session->master, data + total, static_cast<size_t>(length - total));
        if (written > 0) {
            total += static_cast<int>(written);
            continue;
        }
        if (written < 0 && errno == EINTR) continue;
        if (written < 0 && (errno == EAGAIN || errno == EWOULDBLOCK)) {
            const int64_t remaining = deadline - nowMillis();
            if (remaining <= 0) break;
            struct pollfd descriptors[2];
            descriptors[0] = {session->master, POLLOUT, 0};
            descriptors[1] = {session->wakeRead, POLLIN, 0};
            const int slice = static_cast<int>(std::min<int64_t>(remaining, 100));
            poll(descriptors, 2, slice);
            if (descriptors[1].revents & POLLIN) break;
            continue;
        }
        // Erro definitivo (EIO/EPIPE/EBADF...).
        return total > 0 ? total : -1;
    }
    return total;
}

std::string currentDirectory(int64_t handle) {
    auto session = findSession(handle);
    if (!session || session->pid <= 0 || collectExit(*session) >= 0) return {};

    const std::string link = "/proc/" + std::to_string(session->pid) + "/cwd";
    for (size_t capacity = 256; capacity <= 65536; capacity *= 2) {
        std::vector<char> path(capacity);
        const ssize_t length = ::readlink(link.c_str(), path.data(), path.size());
        if (length < 0) return {};
        if (static_cast<size_t>(length) < path.size()) {
            return std::string(path.data(), static_cast<size_t>(length));
        }
    }
    return {};
}

int resize(int64_t handle, int rows, int columns) {
    auto session = findSession(handle);
    if (!session || session->closing.load() || rows <= 0 || columns <= 0) return -1;
    struct winsize windowSize {};
    windowSize.ws_row = static_cast<unsigned short>(rows);
    windowSize.ws_col = static_cast<unsigned short>(columns);
    // TIOCSWINSZ ja envia SIGWINCH ao grupo em primeiro plano.
    return ioctl(session->master, TIOCSWINSZ, &windowSize) == 0 ? 0 : -1;
}

int sendSignal(int64_t handle, int signalNumber) {
    auto session = findSession(handle);
    if (!session || session->closing.load()) return -1;
    const pid_t foreground = foregroundGroup(*session);
    if (foreground > 0 && ::kill(-foreground, signalNumber) == 0) return 0;
    signalShellGroup(*session, signalNumber);
    return 0;
}

int waitForExit(int64_t handle, int timeoutMillis) {
    auto session = findSession(handle);
    if (!session) return 127;
    return waitUntilExited(*session, timeoutMillis) ? collectExit(*session) : -1;
}

void close(int64_t handle) {
    std::shared_ptr<Session> session;
    {
        std::lock_guard<std::mutex> lock(gRegistryMutex);
        auto it = gSessions.find(handle);
        if (it == gSessions.end()) return;
        session = it->second;
        gSessions.erase(it);
    }

    bool expected = false;
    if (!session->closing.compare_exchange_strong(expected, true)) return;

    // Acorda quem estiver em poll() (read/write em outras threads).
    const char wakeByte = 'x';
    ssize_t ignored = ::write(session->wakeWrite, &wakeByte, 1);
    (void)ignored;

    const pid_t foreground = foregroundGroup(*session);
    killGroup(foreground, SIGHUP);
    signalShellGroup(*session, SIGHUP);

    // O resto (escalada e colheita do zumbi) nao pode bloquear quem chamou close().
    // A thread segura o shared_ptr: os descritores so fecham quando ela termina.
    try {
        std::thread([session, foreground]() {
            if (!waitUntilExited(*session, 300)) {
                killGroup(foreground, SIGTERM);
                signalShellGroup(*session, SIGTERM);
                if (!waitUntilExited(*session, 300)) {
                    killGroup(foreground, SIGKILL);
                    signalShellGroup(*session, SIGKILL);
                    waitUntilExited(*session, 5000);
                }
            } else {
                // O shell saiu, mas um filho dele pode ter ficado vivo no grupo em primeiro plano.
                killGroup(foreground, SIGKILL);
            }
        }).detach();
    } catch (...) {
        // Sem thread disponivel: faz a escalada aqui mesmo, ainda com limite de tempo.
        killGroup(foreground, SIGKILL);
        signalShellGroup(*session, SIGKILL);
        waitUntilExited(*session, 1000);
    }
}

size_t liveSessionCount() {
    std::lock_guard<std::mutex> lock(gRegistryMutex);
    return gSessions.size();
}

}  // namespace amatch::pty
