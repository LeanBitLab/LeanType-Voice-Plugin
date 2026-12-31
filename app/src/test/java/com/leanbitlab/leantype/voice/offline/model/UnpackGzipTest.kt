// SPDX-License-Identifier: GPL-3.0-only
package com.leanbitlab.leantype.voice.offline.model

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.util.zip.GZIPOutputStream

class UnpackGzipTest {
    @get:Rule val folder = TemporaryFolder()
    private val content = ByteArray(100_000) { (it * 7).toByte() }

    @Test fun packedFileIsReplacedByItsContent() {
        val file = folder.newFile("whisper_1.tmp")
        GZIPOutputStream(file.outputStream()).use { it.write(content) }
        ModelManager.unpackIfGzip(file)
        assertArrayEquals(content, file.readBytes())
        assertEquals(listOf(file), folder.root.listFiles()?.toList())
    }

    @Test fun otherFilesStayAsTheyAre() {
        val file = folder.newFile("whisper_1.tmp")
        for (bytes in listOf(content, ByteArray(0), byteArrayOf(0x1f))) {
            file.writeBytes(bytes)
            ModelManager.unpackIfGzip(file)
            assertArrayEquals(bytes, file.readBytes())
        }
    }

    @Test fun cutOffFileFailsAndLeavesNoCopy() {
        val file = folder.newFile("whisper_1.tmp")
        GZIPOutputStream(file.outputStream()).use { it.write(content) }
        file.writeBytes(file.readBytes().copyOf(200))
        assertThrows(IOException::class.java) { ModelManager.unpackIfGzip(file) }
        assertEquals(listOf(file), folder.root.listFiles()?.toList())
    }
}
