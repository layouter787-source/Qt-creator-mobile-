package com.amatchstudio.code.voice

/**
 * Divide o som do microfone em frases. Uma frase começa um pouco antes de se ouvir voz, para não comer a
 * primeira sílaba, e acaba numa pausa. Frases longas aceitam pausas cada vez mais curtas, porque
 * transcrever de novo um bloco muito grande atrasaria o texto.
 */
class PhraseTracker(private val sampleRate: Int = 16_000) {
    private var samples = FloatArray(sampleRate * 8)
    private var size = 0
    private var silence = 0
    private var voiced = 0

    var speaking = false
        private set

    /** Quantas amostras tem a frase atual. */
    val length: Int get() = if (speaking) size else 0

    /** Junta um bloco. Devolve a frase completa se este bloco a terminou. */
    fun feed(block: FloatArray, voice: Boolean): FloatArray? {
        append(block)
        if (!speaking) {
            voiced = if (voice) voiced + block.size else 0
            if (voiced >= sampleRate / 16) { speaking = true; silence = 0 } else keepLast(sampleRate * 2 / 5)
            return null
        }
        silence = if (voice) 0 else silence + block.size
        val seconds = size.toFloat() / sampleRate
        val pause = when {
            seconds < 10 -> 0.8f
            seconds < 18 -> 0.4f
            else -> 0.15f
        }
        return if (silence >= pause * sampleRate || seconds >= 28) finish() else null
    }

    /** O que há até agora da frase, para a mostrar enquanto se fala. */
    fun snapshot(): FloatArray = if (speaking) samples.copyOf(size) else FloatArray(0)

    /** Fecha a frase que estiver a meio. */
    fun finish(): FloatArray? {
        val phrase = if (speaking) samples.copyOf(size) else null
        size = 0; silence = 0; voiced = 0; speaking = false
        return phrase
    }

    private fun append(block: FloatArray) {
        if (size + block.size > samples.size) samples = samples.copyOf(maxOf(samples.size * 2, size + block.size))
        block.copyInto(samples, size)
        size += block.size
    }

    private fun keepLast(count: Int) {
        if (size <= count) return
        samples.copyInto(samples, 0, size - count, size)
        size = count
    }
}

/** O texto de um ditado: o que já está certo e a frase que ainda pode mudar. */
data class Transcript(val confirmed: String = "", val tentative: String = "") {
    val full: String get() = join(confirmed, tentative)

    fun commit(phrase: String) = Transcript(join(confirmed, phrase.trim()))

    companion object {
        /** O chinês, o japonês e o tailandês escrevem-se sem espaços entre frases. */
        fun join(first: String, second: String): String = when {
            first.isEmpty() -> second
            second.isEmpty() -> first
            first.last().isWhitespace() || (first.last().code >= 0x0E00 && isUnspaced(first.last()) && isUnspaced(second.first())) -> first + second
            else -> "$first $second"
        }

        private fun isUnspaced(c: Char) = c.code in 0x0E00..0x0E7F || c.code in 0x3000..0x30FF || c.code in 0x4E00..0x9FFF || c.code in 0xFF00..0xFFEF
    }
}
