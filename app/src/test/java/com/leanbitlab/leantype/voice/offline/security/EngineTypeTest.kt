// SPDX-License-Identifier: GPL-3.0-only
package com.leanbitlab.leantype.voice.offline.security

import com.leanbitlab.leantype.voice.offline.model.ModelManager
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineTypeTest {
    @Test fun onlyKnownNamesAreModelFiles() {
        for (name in listOf("whisper", "tinyasr-bn", "tinyasr-en-es-it-pt")) assertTrue(name, ModelManager.isKnownEngine(name))
        for (name in listOf("", ".", "..", "../..", "whisper/..", "vosk", "tinyasr", "tinyasr-", "tinyasr-../x", "tinyasr-bn/..", "tinyasr-bn\n")) {
            assertFalse(name, ModelManager.isKnownEngine(name))
        }
    }
}
