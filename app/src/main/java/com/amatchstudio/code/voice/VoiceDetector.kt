package com.amatchstudio.code.voice

import kotlin.math.sqrt

/**
 * Diz se um bloco de som tem voz, comparando-o com o ruído da sala, que vai aprendendo. Só serve para
 * encontrar as pausas entre frases; quem reconhece as palavras é o transcritor.
 */
class VoiceDetector {
    /** Os últimos 3 segundos: mesmo a falar depressa há instantes calados, e o mais baixo é o ruído da sala. */
    private val recent = FloatArray(94)
    private var count = 0
    private var active = false

    fun isVoice(level: Float): Boolean {
        recent[count++ % recent.size] = level
        var noise = Float.MAX_VALUE
        for (index in 0 until minOf(count, recent.size)) noise = minOf(noise, recent[index])
        // Quem começa logo a falar ainda não deixou ouvir a sala: não se toma a voz por ruído.
        noise = noise.coerceIn(0.0005f, if (count < 31) 0.012f else 0.05f)
        // Para começar é preciso mais som do que para continuar: as pontas das palavras são fracas.
        active = level > maxOf(noise * if (active) 2f else 3.2f, if (active) 0.003f else 0.006f)
        return active
    }

    companion object {
        fun level(block: FloatArray): Float = sqrt(block.fold(0f) { sum, value -> sum + value * value } / block.size)
    }
}
