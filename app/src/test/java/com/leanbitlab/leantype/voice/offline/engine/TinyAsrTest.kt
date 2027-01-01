// SPDX-License-Identifier: GPL-3.0-only
package com.leanbitlab.leantype.voice.offline.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TinyAsrTest {
    @get:Rule val folder = TemporaryFolder()
    private val pack = listOf("en", "es", "it", "pt")

    @Test fun liveTextReplacesOnlyTheOpenWords() {
        fun words(text: String) = text.split(' ').map { it to false }
        val live = TinyAsrNative.LiveText()
        live.show(words("Hello word"), false)
        assertEquals("Hello word", live.toString())
        live.show(words("Hello world, how..."), false)
        assertEquals("Hello world, how", live.toString())
        live.commit(words("Hello world."))
        assertEquals("Hello world.", live.toString())
        live.show(words("How are"), false)
        assertEquals("Hello world. How are", live.toString())
        live.commit(listOf("你" to false, "好" to true))
        assertEquals("Hello world. 你好", live.toString())
    }

    @Test fun endOfALiveDictationKeepsTheWordsOnScreen() {
        fun words(text: String) = text.split(' ').map { it to false }
        // the last pass found nothing: no commit, only the engine's cleared display
        val quiet = TinyAsrNative.LiveText()
        quiet.commit(words("Hello world."))
        quiet.show(words("How are"), false)
        quiet.show(emptyList(), true)
        assertEquals("Hello world. How are", quiet.toString())
        // the last pass corrected the words
        val heard = TinyAsrNative.LiveText()
        heard.show(words("How old"), false)
        heard.commit(words("How are you?"))
        heard.show(emptyList(), true)
        assertEquals("How are you?", heard.toString())
    }

    @Test fun languageTagsFindTheModelsCode() {
        assertEquals("en", TinyAsrNative.matchLanguage("en-US", pack))
        assertEquals("pt", TinyAsrNative.matchLanguage("pt-BR", pack))
        assertEquals("es", TinyAsrNative.matchLanguage(" ES ", pack))
        assertEquals("uz-Cyrl", TinyAsrNative.matchLanguage("uz-Cyrl", listOf("uz-Latn", "uz-Cyrl")))
        assertEquals("uz-Latn", TinyAsrNative.matchLanguage("uz", listOf("uz-Latn", "uz-Cyrl")))
    }

    @Test fun otherLanguagesAreRefused() {
        assertNull(TinyAsrNative.matchLanguage("ml-IN", pack))
        assertNull(TinyAsrNative.matchLanguage("e", pack))
    }

    @Test fun detectingTheLanguageNeedsAModelOfOneLanguage() {
        for (tag in listOf("auto", "", null)) {
            assertNull(TinyAsrNative.matchLanguage(tag, pack))
            assertEquals("ru", TinyAsrNative.matchLanguage(tag, listOf("ru")))
        }
    }

    @Test fun wordsAreJoinedOnlyWhereMarked() {
        assertEquals("Hello, world", TinyAsrNative.joinWords(sequenceOf("Hello," to false, "world" to false)))
        assertEquals("你好 a", TinyAsrNative.joinWords(sequenceOf("你" to false, "好" to true, "a" to false)))
        assertEquals("", TinyAsrNative.joinWords(emptySequence()))
    }

    @Test fun modelIsKnownByItsHeader() {
        val file = folder.newFile()
        for ((content, expected) in listOf("TZF5rest" to true, "lmggrest" to false, "TZ" to false, "" to false)) {
            file.writeText(content)
            assertEquals(content, expected, TinyAsrNative.isModel(file))
        }
        assertTrue(file.delete())
        assertFalse(TinyAsrNative.isModel(file))
    }

    @Test
    fun marksThatBelongToNothingAreDropped() {
        assertEquals("സൃഷ്ടിക്കുന്നു.", TinyAsrNative.cleanEnds("സൃഷ്ടിക്കുന്നു.'"))
        assertEquals("One. Two.", TinyAsrNative.cleanEnds("One.' Two.'"))
        assertEquals("います。", TinyAsrNative.cleanEnds("います。."))
        assertEquals("and then", TinyAsrNative.cleanEnds("and then..."))
        for (kept in listOf("He said 'stop.'", "the dogs' bowl. It's here.", "rock 'n' roll", "")) assertEquals(kept, TinyAsrNative.cleanEnds(kept))
    }

    // the codes that the models really have
    @Test
    fun keyboardCodesMatchTheModelsVariants() {
        val nordic = listOf("nl", "sv", "no-Bokmål", "no-Nynorsk", "da", "is", "af")
        assertEquals("no-Bokmål", TinyAsrNative.matchLanguage("nb-NO", nordic))
        assertEquals("no-Bokmål", TinyAsrNative.matchLanguage("no", nordic))
        assertEquals("no-Nynorsk", TinyAsrNative.matchLanguage("nn-NO", nordic))
        val chinese = listOf("zh-Hans", "zh-Hant")
        assertEquals("zh-Hans", TinyAsrNative.matchLanguage("zh-CN", chinese))
        assertEquals("zh-Hans", TinyAsrNative.matchLanguage("zh", chinese))
        for (tag in listOf("zh-TW", "zh-HK", "zh-Hant-TW")) assertEquals("zh-Hant", TinyAsrNative.matchLanguage(tag, chinese))
        val balkan = listOf("bg", "sr", "sr_latn", "hr")
        assertEquals("sr", TinyAsrNative.matchLanguage("sr-RS", balkan))
        assertEquals("sr_latn", TinyAsrNative.matchLanguage("sr-Latn", balkan))
        val kurdish = listOf("ku-Kurmanji", "ku-Sorani")
        assertEquals("ku-Kurmanji", TinyAsrNative.matchLanguage("ku", kurdish))
        assertEquals("ku-Sorani", TinyAsrNative.matchLanguage("ckb-IQ", kurdish))
        val arabic = listOf("ar", "ar-EG")
        assertEquals("ar-EG", TinyAsrNative.matchLanguage("ar-EG", arabic))
        assertEquals("ar", TinyAsrNative.matchLanguage("ar-LB", arabic))
    }
}
