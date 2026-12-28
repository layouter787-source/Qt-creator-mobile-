package com.amatchstudio.code.voice

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PhraseTrackerTest {
    private fun PhraseTracker.run(seconds: Double, voice: Boolean): List<FloatArray> =
        (0 until (seconds * 16_000 / 512).toInt()).mapNotNull { feed(FloatArray(512) { if (voice) 1f else 0f }, voice) }

    @Test
    fun `a phrase keeps a bit of sound before the voice and ends at a pause`() {
        val tracker = PhraseTracker()
        assertTrue(tracker.run(5.0, false).isEmpty())
        assertTrue(tracker.run(2.0, true).isEmpty())
        val phrase = tracker.run(1.5, false).single()
        assertEquals(0f, phrase.first())
        assertTrue(phrase.size / 16_000f in 2.5f..3.4f, "${phrase.size}")
        assertNull(tracker.finish())
    }

    @Test
    fun `a short hesitation does not cut the phrase`() {
        val tracker = PhraseTracker()
        tracker.run(2.0, true)
        assertTrue(tracker.run(0.5, false).isEmpty())
        tracker.run(1.0, true)
        assertTrue(tracker.finish()!!.size > 3 * 16_000)
    }

    @Test
    fun `long speech is cut at short pauses and never grows without limit`() {
        val tracker = PhraseTracker()
        tracker.run(12.0, true)
        assertEquals(1, tracker.run(0.5, false).size)
        assertEquals(2, tracker.run(60.0, true).size)
    }

    @Test
    fun `a click is not a phrase and stopping delivers what was being said`() {
        val tracker = PhraseTracker()
        tracker.feed(FloatArray(512), true)
        tracker.run(1.0, false)
        assertNull(tracker.finish())
        tracker.run(0.5, true)
        assertNotNull(tracker.finish())
    }

    @Test
    fun `text is joined with a space only where the language uses it`() {
        assertEquals("Olá. Tudo bem?", Transcript("Olá.").commit("Tudo bem?").full)
        assertEquals("你好。世界", Transcript.join("你好。", "世界"))
        assertEquals("Olá", Transcript().copy(tentative = "Olá").full)
        assertEquals("a", Transcript("a").commit(" ").full)
    }
}
