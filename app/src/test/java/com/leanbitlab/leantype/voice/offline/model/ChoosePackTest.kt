// SPDX-License-Identifier: GPL-3.0-only
package com.leanbitlab.leantype.voice.offline.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChoosePackTest {
    private fun choose(tag: String?, vararg packs: String) = ModelManager.choosePack(tag, packs.associateWith(ModelManager::packLanguages))

    @Test fun picksTheModelOfTheLanguage() {
        assertEquals("tinyasr-bn", choose("bn-BD", "tinyasr-en-es-it-pt", "tinyasr-bn"))
        assertEquals("tinyasr-en-es-it-pt", choose("en-US", "tinyasr-en-es-it-pt", "tinyasr-bn"))
        assertEquals("tinyasr-nl-sv-no-da-is-af", choose("nb", "tinyasr-bn", "tinyasr-nl-sv-no-da-is-af"))
        assertEquals("tinyasr-ku", choose("ckb", "tinyasr-ku"))
    }

    @Test fun prefersTheModelWithFewerLanguages() {
        assertEquals("tinyasr-bn", choose("bn", "tinyasr-gu-bn-pa-si-or-as", "tinyasr-bn"))
    }

    @Test fun leavesTheRestToTheMainModel() {
        assertNull(choose("de", "tinyasr-bn"))
        for (tag in listOf("auto", "", null)) assertNull(choose(tag, "tinyasr-bn"))
        assertNull(choose("bn"))
    }
}
