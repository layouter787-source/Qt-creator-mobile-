package com.qtcreatormobile.app.ide

/**
 * Documento mantido pelo núcleo C++.
 *
 * A UI continua a usar o editor Sora; esta classe fornece a primeira fronteira
 * JNI para migrarmos operações de documento sem reescrever a interface de uma vez.
 */
class NativeDocument(initialText: String = "") : AutoCloseable {
    private var handle: Long = nativeCreate()

    init {
        setText(initialText)
        markSaved()
    }

    @Synchronized
    fun setText(value: String) {
        checkOpen()
        nativeSetText(handle, value)
    }

    @Synchronized
    fun text(): String {
        checkOpen()
        return nativeGetText(handle)
    }

    @Synchronized
    fun lineCount(): Int {
        checkOpen()
        return nativeLineCount(handle)
    }

    @Synchronized
    fun isModified(): Boolean {
        checkOpen()
        return nativeIsModified(handle)
    }

    @Synchronized
    fun markSaved() {
        checkOpen()
        nativeMarkSaved(handle)
    }

    @Synchronized
    override fun close() {
        if (handle != 0L) {
            nativeDestroy(handle)
            handle = 0L
        }
    }

    private fun checkOpen() {
        check(handle != 0L) { "NativeDocument já foi fechado." }
    }

    private external fun nativeCreate(): Long
    private external fun nativeDestroy(handle: Long)
    private external fun nativeSetText(handle: Long, value: String)
    private external fun nativeGetText(handle: Long): String
    private external fun nativeLineCount(handle: Long): Int
    private external fun nativeIsModified(handle: Long): Boolean
    private external fun nativeMarkSaved(handle: Long)

    companion object {
        init {
            System.loadLibrary("qtcm_engine")
        }
    }
}
