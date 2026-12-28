package com.amatchstudio.code.ide;

/** Métodos nativos do motor do editor (editor_jni.cpp). Usar através de {@link EditorEngine}. */
final class EditorEngineBridge {
    static { System.loadLibrary("amatch_pty"); }
    private EditorEngineBridge() {}

    static native long create();
    static native void destroy(long handle);
    static native void setText(long handle, String text, String fileName);
    static native String getText(long handle);
    static native String selectedText(long handle);
    static native String textRange(long handle, int from, int to);
    static native String languageName(long handle);
    static native void configure(long handle, int tabSize, int wrapColumns);
    static native void state(long handle, int[] out);
    static native int[] frame(long handle, int firstRow, int count, int firstColumn, int columns, boolean colors);
    static native String frameText(long handle);
    static native long locate(long handle, int line, int col);
    static native long positionAt(long handle, int row, int column);
    static native long positionOf(long handle, int offset);
    static native int[] positionsOf(long handle, int[] offsets);
    static native void select(long handle, int anchorLine, int anchorCol, int line, int col);
    static native void selectWordAt(long handle, int line, int col);
    static native void type(long handle, String text);
    static native void insert(long handle, String text);
    static native void replaceRange(long handle, int from, int to, String text, boolean typing);
    static native void command(long handle, int command, int argument, boolean extend);
    static native String completionPrefix(long handle);
    static native String[] complete(long handle, int limit);
    static native void accept(long handle, int kind, String label);

    static native void indexFile(String path, String text);
    static native void clearIndex();
    static native int[] highlight(String text, String fileName);
}
