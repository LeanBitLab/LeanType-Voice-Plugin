// SPDX-License-Identifier: GPL-3.0-only
package com.leanbitlab.leantype.voice.offline.security

import android.content.pm.PackageManager
import android.os.Binder
import android.os.Build
import android.os.Process
import com.leanbitlab.leantype.voice.offline.BuildConfig
import java.security.MessageDigest

/** Only LeanType may use the engine: the service has to be exported, so every call checks who is calling. */
object CallerCheck {
    private val HOST_PACKAGES = setOf(
        "com.leanbitlab.leantype",
        "com.leanbitlab.leantype.offline",
        "com.leanbitlab.leantype.debug",
        "com.leanbitlab.leantype.offline.debug"
    )

    /** LeanType release certificate (GitHub and F-Droid APKs) */
    internal const val RELEASE_CERT = "ac7360ae311a36f2cc1caf1dad4848e18e191c55aaf128838fc34c92c6838016"

    /** Must be called on the binder thread of the incoming call. */
    fun enforceHost(pm: PackageManager) {
        val uid = Binder.getCallingUid()
        if (uid == Process.myUid()) return
        val packages = pm.getPackagesForUid(uid)?.toList().orEmpty()
        if (!isTrusted(packages, BuildConfig.DEBUG) { certDigests(pm, it) }) {
            throw SecurityException("Caller is not an authorized LeanType app")
        }
    }

    /** A debug plugin accepts LeanType builds signed with any key, so that contributors can test with their own. */
    internal fun isTrusted(packages: List<String>, debugBuild: Boolean, certsOf: (String) -> Set<String>): Boolean =
        packages.any { it in HOST_PACKAGES && (debugBuild || RELEASE_CERT in certsOf(it)) }

    @Suppress("DEPRECATION")
    private fun certDigests(pm: PackageManager, packageName: String): Set<String> = try {
        val signatures = if (Build.VERSION.SDK_INT >= 28) {
            pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo?.let {
                if (it.hasMultipleSigners()) it.apkContentsSigners else it.signingCertificateHistory
            }
        } else {
            pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES)?.signatures
        }
        signatures?.map { signature ->
            MessageDigest.getInstance("SHA-256").digest(signature.toByteArray()).joinToString("") { "%02x".format(it) }
        }?.toSet().orEmpty()
    } catch (_: PackageManager.NameNotFoundException) {
        emptySet()
    }
}
