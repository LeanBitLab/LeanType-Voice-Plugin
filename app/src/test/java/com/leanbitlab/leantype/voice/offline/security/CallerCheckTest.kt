// SPDX-License-Identifier: GPL-3.0-only
package com.leanbitlab.leantype.voice.offline.security

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallerCheckTest {
    private val release = setOf(CallerCheck.RELEASE_CERT)
    private val other = setOf("00")

    @Test fun releaseSignedLeanTypeIsTrusted() {
        assertTrue(CallerCheck.isTrusted(listOf("com.leanbitlab.leantype"), false) { release })
        assertTrue(CallerCheck.isTrusted(listOf("com.leanbitlab.leantype.offline"), false) { release })
    }

    @Test fun otherPackagesAreRejected() {
        assertFalse(CallerCheck.isTrusted(listOf("com.example.app"), false) { release })
        assertFalse(CallerCheck.isTrusted(listOf("com.example.app"), true) { release })
        assertFalse(CallerCheck.isTrusted(emptyList(), true) { release })
    }

    @Test fun releasePluginRejectsOtherCertificates() {
        assertFalse(CallerCheck.isTrusted(listOf("com.leanbitlab.leantype"), false) { other })
        assertFalse(CallerCheck.isTrusted(listOf("com.leanbitlab.leantype"), false) { emptySet() })
    }

    @Test fun debugPluginAcceptsOwnBuilds() {
        assertTrue(CallerCheck.isTrusted(listOf("com.leanbitlab.leantype.debug"), true) { other })
    }
}
