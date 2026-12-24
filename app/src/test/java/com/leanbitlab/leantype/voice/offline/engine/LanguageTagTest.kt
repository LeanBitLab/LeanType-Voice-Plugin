// SPDX-License-Identifier: GPL-3.0-only
package com.leanbitlab.leantype.voice.offline.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class LanguageTagTest {
    @Test fun onlyCodesWhisperKnowsAreUsed() {
        val expected = mapOf(
            "de-DE" to "de", "zh-Hant" to "zh", "yue" to "yue", " EN " to "en", "haw" to "haw",
            "nb-NO" to "no", "fil" to "tl", "jv" to "jw", "iw" to "he", "in" to "id", "ji" to "yi",
            null to "auto", "" to "auto", " " to "auto", "auto" to "auto", "zz" to "auto", "mul" to "auto",
        )
        for ((tag, code) in expected) assertEquals(tag, code, WhisperEngine.normalizeLanguageTag(tag))
    }
}
