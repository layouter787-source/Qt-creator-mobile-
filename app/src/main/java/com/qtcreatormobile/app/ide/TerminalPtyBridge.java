package com.qtcreatormobile.app.ide;

public final class TerminalPtyBridge {
    static {
        System.loadLibrary("qtcm_pty");
    }

    private TerminalPtyBridge() {}

    public static native long spawn(String workingDirectory, String[] environment, int rows, int columns);
    public static native int read(long handle, byte[] buffer, int timeoutMillis);
    public static native int write(long handle, byte[] buffer, int offset, int length);
    public static native int resize(long handle, int rows, int columns);
    public static native int sendSignal(long handle, int signal);
    public static native int waitForExit(long handle, int timeoutMillis);
    public static native void close(long handle);
}
