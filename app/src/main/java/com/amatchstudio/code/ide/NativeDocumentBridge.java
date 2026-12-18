package com.amatchstudio.code.ide;

/** JNI para o núcleo documental C++20. Handles são IDs opacos e seguros após close. */
public final class NativeDocumentBridge {
    static {
        System.loadLibrary("amatch_pty");
    }

    private NativeDocumentBridge() {}

    public static native long create();
    public static native boolean reset(long handle, String text);
    public static native boolean beginTransaction(long handle);
    public static native boolean beginTypingTransaction(long handle);
    public static native boolean replace(long handle, int start, int end, String inserted);
    public static native boolean endTransaction(long handle);
    public static native boolean cancelTransaction(long handle);
    public static native boolean undo(long handle);
    public static native boolean redo(long handle);
    public static native boolean canUndo(long handle);
    public static native boolean canRedo(long handle);
    public static native long revision(long handle);
    public static native String snapshot(long handle);
    /** Returns compact token quadruples plus a table of hierarchical TextMate-style scopes. */
    public static native NativeTokenBatch tokenize(long handle, String fileName);
    /** Registers a bundled grammar using the documented regex subset. */
    public static native boolean registerGrammar(String grammarJson);
    public static native String[] complete(long handle, String fileName, int cursor, String prefix, int limit);
    public static native void noteCompletion(String label);
    public static native int[] findAll(long handle, String query, boolean matchCase);
    public static native void close(long handle);
}
