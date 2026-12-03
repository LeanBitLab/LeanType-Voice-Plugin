package com.leanbitlab.leantype.voice.offline.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Test

class PcmConversionTest {
    @Test fun readsLittleEndianSamples() {
        val bytes = byteArrayOf(0x01, 0x00, 0xff.toByte(), 0xff.toByte(), 0x00, 0x80.toByte())
        assertArrayEquals(shortArrayOf(1, -1, Short.MIN_VALUE), WhisperEngine.toSamples(bytes))
    }

    @Test fun dropsTrailingHalfSample() {
        assertArrayEquals(shortArrayOf(0x0201), WhisperEngine.toSamples(byteArrayOf(1, 2, 3)))
        assertArrayEquals(shortArrayOf(), WhisperEngine.toSamples(byteArrayOf()))
    }
}
