package com.amatchstudio.code.voice

import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VoiceSourceTest {
    @Test
    fun withoutAChoiceTheBestReadySourceIsUsed() {
        assertEquals(VoiceSource.ONLINE, VoiceSource.pick(null) { true })
        assertEquals(VoiceSource.ANDROID, VoiceSource.pick(null) { it == VoiceSource.ANDROID })
        assertNull(VoiceSource.pick(null) { false })
        // Quem escolheu não enviar a voz não passa a enviá-la por a sua opção não estar pronta.
        assertNull(VoiceSource.pick(VoiceSource.OFFLINE) { it != VoiceSource.OFFLINE })
    }

    /** Sílabas de 180 ms separadas por 60 ms, sobre ruído de fundo. */
    private fun phrases(noise: Float, voice: Float): List<FloatArray> {
        val random = Random(1)
        val tracker = PhraseTracker()
        val detector = VoiceDetector()
        val found = mutableListOf<FloatArray>()
        fun play(seconds: Double, speaking: Boolean) = repeat((seconds * 16_000 / 512).toInt()) { index ->
            val block = FloatArray(512) { n ->
                val t = (index * 512 + n) / 16_000.0
                val syllable = speaking && t % 0.24 < 0.18
                (random.nextFloat() * 2 - 1) * noise * 1.7f + if (syllable) (voice * 1.4 * sin(2 * PI * 180 * t)).toFloat() else 0f
            }
            tracker.feed(block, detector.isVoice(VoiceDetector.level(block)))?.let(found::add)
        }
        play(1.0, false); play(3.0, true); play(1.5, false); play(8.0, true); play(1.5, false)
        return found
    }

    @Test
    fun pausesSeparatePhrasesInAQuietAndInANoisyRoom() {
        listOf(0.001f to 0.03f, 0.004f to 0.05f, 0.02f to 0.15f).forEach { (noise, voice) ->
            val found = phrases(noise, voice).map { it.size / 16_000.0 }
            assertEquals(2, found.size, "$noise: $found")
            assertTrue(found[0] in 3.0..4.6 && found[1] in 8.0..9.6, "$noise: $found")
        }
    }

    @Test
    fun aRoomWithoutVoiceSendsNothing() {
        listOf(0.0005f, 0.005f, 0.03f).forEach { noise -> assertEquals(emptyList(), phrases(noise, 0f), "$noise") }
    }
}
