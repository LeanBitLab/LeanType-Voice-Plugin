package com.leanbitlab.leantype.voice.offline.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioWindowTest {
    private fun frames(seconds: Double, language: String? = "en") =
        AudioWindow.framesFor((seconds * 16000).toInt(), 16000, language)

    @Test fun windowFitsTheRecording() {
        assertEquals(512, frames(0.2))
        assertEquals(512, frames(8.9))
        assertEquals(576, frames(9.0))
        assertEquals(1088, frames(20.0))
        for (tenths in 1..285) { // always room for the whole recording
            val frames = frames(tenths / 10.0)
            assertTrue("$tenths", frames == AudioWindow.FULL || frames >= tenths * 5 + 64)
        }
    }

    @Test fun fullWindowWhenItCannotBeShorter() {
        assertEquals(AudioWindow.FULL, frames(28.8))
        assertEquals(AudioWindow.FULL, frames(30.0))
        assertEquals(AudioWindow.FULL, frames(1800.0))
        for (language in listOf(null, "auto", "zh", "ja", "th")) assertEquals(AudioWindow.FULL, frames(3.0, language))
    }

    @Test fun findsRepetitions() {
        assertTrue(AudioWindow.isRepeating("Concorde returned to its place. Concorde returned to its place."))
        assertTrue(AudioWindow.isRepeating("we go home, We go home!"))
        assertTrue(AudioWindow.isRepeating("I saw the old man there yesterday, and then I saw the old man again"))
        assertTrue(AudioWindow.isRepeating("вот так вот, вот так вот"))
        assertTrue(AudioWindow.isRepeating("मैं घर जा मैं घर जा"))
        for (text in listOf("", "yes", "no no", "very very good", "Freut mich, freut mich, eine Hoehle",
                "I think so and I think it is good", "the cat and the dog and the bird"))
            assertFalse(text, AudioWindow.isRepeating(text))
    }

    @Test fun repeatedTextIsRecognizedAgainWithTheFullWindow() {
        val looping = "we go home we go home we go home"
        fun run(frames: Int, cancelled: Boolean = false, full: String = "we go home", short: String = looping): Pair<String, List<Int>> {
            val calls = mutableListOf<Int>()
            val text = AudioWindow.recognize(frames, { cancelled }) { calls += it; if (it == AudioWindow.FULL) full else short }
            return text to calls
        }
        assertEquals("we go home" to listOf(512, 0), run(512))
        assertEquals("fine text" to listOf(512), run(512, short = "fine text"))
        assertEquals(looping to listOf(0), run(AudioWindow.FULL, full = looping)) // really said, or no better result
        assertEquals(looping to listOf(512), run(512, cancelled = true))
        assertEquals(looping to listOf(512, 0), run(512, full = ""))
    }
}
