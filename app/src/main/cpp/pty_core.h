// Nucleo POSIX do terminal (PTY) - SEM dependencia de JNI, para poder ser testado no host.
//
// Garantias de projeto (cada uma corrige um modo de travamento do terminal anterior):
//  - nenhuma chamada bloqueia sem limite: read/write usam poll com timeout e o master e nao-bloqueante;
//  - nao existe lock global segurado durante E/S: leitura e escrita rodam em paralelo (sem o deadlock
//    "o filho bloqueia escrevendo e a gente bloqueia escrevendo para ele");
//  - handles sao ids opacos num registro com shared_ptr: um handle velho/duplicado nunca vira
//    use-after-free, apenas retorna erro;
//  - close() retorna na hora: o encerramento (SIGHUP -> SIGTERM -> SIGKILL) e a colheita do zumbi
//    acontecem numa thread separada;
//  - falha de fork/exec e reportada com a etapa e o errno exatos.
#pragma once

#include <cstddef>
#include <cstdint>
#include <string>
#include <vector>

namespace amatch::pty {

constexpr int64_t kInvalidHandle = 0;

struct SpawnFailure {
    int step = 0;   // 0 = sem falha; 1 setsid, 2 TIOCSCTTY, 3 dup2, 4 chdir, 5 execve, 10+ = antes do fork
    int error = 0;  // errno
    std::string describe() const;
};

/** Cria um PTY e inicia [shell] (com `-i`) em [cwd]. Retorna kInvalidHandle e preenche [failure] se falhar. */
int64_t spawn(const std::string& cwd,
              const std::vector<std::string>& environment,
              const std::string& shell,
              int rows,
              int columns,
              SpawnFailure* failure);

/**
 * Le ate [capacity] bytes, esperando no maximo [timeoutMillis].
 * Retorna: >0 bytes lidos; 0 = nada ainda (timeout); -1 = fim (EOF, sessao fechada ou handle invalido).
 */
int read(int64_t handle, uint8_t* buffer, int capacity, int timeoutMillis);

/**
 * Escreve ate [length] bytes, esperando no maximo [timeoutMillis] no total se o PTY estiver cheio.
 * Retorna os bytes escritos (pode ser menor que [length], ate 0, se o filho nao esta lendo);
 * -1 = sessao fechada, handle invalido ou erro definitivo sem nenhum byte escrito.
 */
int write(int64_t handle, const uint8_t* data, int length, int timeoutMillis);

int resize(int64_t handle, int rows, int columns);

/** Current working directory of the shell process, or an empty string if unavailable. */
std::string currentDirectory(int64_t handle);

/** Envia [signalNumber] ao grupo em primeiro plano do PTY (ou ao grupo do shell). */
int sendSignal(int64_t handle, int signalNumber);

/** Codigo de saida do shell se ele terminou dentro de [timeoutMillis]; -1 se ainda roda; 127 se o handle e invalido. */
int waitForExit(int64_t handle, int timeoutMillis);

/** Idempotente e nao bloqueante. Encerra o shell em segundo plano e libera tudo ao final. */
void close(int64_t handle);

/** Numero de sessoes ainda registradas (para testes). */
size_t liveSessionCount();

}  // namespace amatch::pty
