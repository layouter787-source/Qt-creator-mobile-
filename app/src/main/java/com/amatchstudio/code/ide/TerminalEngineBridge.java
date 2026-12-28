package com.amatchstudio.code.ide;

/** JNI do motor do terminal (app/src/main/cpp/terminal_core.cpp). Handles inválidos são ignorados. */
final class TerminalEngineBridge {
    static {
        System.loadLibrary("amatch_pty");
    }

    private TerminalEngineBridge() {}

    static native long create(int rows, int cols, int history);
    static native void destroy(long handle);
    static native void setPalette(long handle, int[] colors);
    static native byte[] feed(long handle, byte[] data, int count);
    static native byte[][] takeEvents(long handle);
    static native void resize(long handle, int rows, int cols);
    static native void clearHistory(long handle);
    static native boolean state(long handle, long[] output);
    static native int snapshot(long handle, long top, int rows, int[] output);
    static native byte[] grapheme(long handle, int text);
    static native byte[] link(long handle, int id);
    static native byte[] text(long handle, long startLine, int startCol, long endLine, int endCol);
    static native byte[] encodeKey(long handle, int key, int modifiers);
    static native byte[] encodeChar(long handle, int codePoint, int modifiers);
    static native byte[] encodePaste(long handle, byte[] text);
    static native byte[] encodeMouse(long handle, int action, int button, int row, int col, int modifiers);
    static native byte[] encodeFocus(long handle, boolean focused);
}
