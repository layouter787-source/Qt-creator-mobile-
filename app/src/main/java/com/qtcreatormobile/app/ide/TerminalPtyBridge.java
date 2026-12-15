package com.qtcreatormobile.app.ide;

public final class TerminalPtyBridge {
    static {
        System.loadLibrary("qtcm_pty");
    }

    private TerminalPtyBridge() {}

    /** Retorna um handle opaco (nunca um ponteiro) ou 0 em falha; veja {@link #lastSpawnError()}. */
    public static native long spawn(String workingDirectory, String[] environment, int rows, int columns);
    /** Descricao (etapa + errno) da ultima falha de {@link #spawn}; vazia se nao houve falha. */
    public static native String lastSpawnError();
    /** &gt;0 bytes lidos; 0 sem dados (timeout); -1 fim da sessao. Nunca espera mais que timeoutMillis. */
    public static native int read(long handle, byte[] buffer, int timeoutMillis);
    /** Bytes escritos (pode ser menos que length; repita o restante); -1 sessao fechada ou erro. Espera no maximo ~250 ms. */
    public static native int write(long handle, byte[] buffer, int offset, int length);
    /** Shell working directory, or an empty string if the process has exited. */
    public static native String currentDirectory(long handle);
    public static native int resize(long handle, int rows, int columns);
    public static native int sendSignal(long handle, int signal);
    public static native int waitForExit(long handle, int timeoutMillis);
    /** Idempotente e nao bloqueante. */
    public static native void close(long handle);
}
