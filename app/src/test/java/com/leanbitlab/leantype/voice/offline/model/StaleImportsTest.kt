// SPDX-License-Identifier: GPL-3.0-only
package com.leanbitlab.leantype.voice.offline.model

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StaleImportsTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun onlyLeftoverImportsAreDeleted() {
        for (name in listOf("whisper", "whisper_1.tmp", "whisper_22.tmp", "tinyasr-bn", "tinyasr-bn_3_unpacked.tmp", "other.tmp")) folder.newFile(name)
        ModelManager.deleteStaleImports(folder.root)
        assertEquals(setOf("whisper", "tinyasr-bn", "other.tmp"), folder.root.list()!!.toSet())
    }
}
