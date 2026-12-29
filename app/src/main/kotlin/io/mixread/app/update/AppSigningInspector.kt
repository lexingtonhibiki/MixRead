package io.mixread.app.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import java.security.MessageDigest

/**
 * Inspects installed and archived APK signing certificates using API 28+ `GET_SIGNING_CERTIFICATES`
 * (including rotation history) with API 26–27 `GET_SIGNATURES` fallback.
 */
object AppSigningInspector {

    fun installedCertSha256s(context: Context): Set<String> {
        val pkgInfo = getPackageInfoForSigning(context.packageManager, context.packageName)
            ?: return emptySet()
        return extractCertSha256s(pkgInfo)
    }

    fun archiveCertSha256s(context: Context, apkPath: String): Set<String> {
        val pkgInfo = getArchiveInfoForSigning(context.packageManager, apkPath)
            ?: return emptySet()
        return extractCertSha256s(pkgInfo)
    }

    fun archivePackageInfo(context: Context, apkPath: String): PackageInfo? =
        getArchiveInfoForSigning(context.packageManager, apkPath)

    fun isCompatibleSignature(installed: Set<String>, candidate: Set<String>): Boolean {
        if (installed.isEmpty() || candidate.isEmpty()) return false
        return installed.intersect(candidate).isNotEmpty()
    }

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it) }

    fun shortFingerprint(sha256: String): String {
        val clean = sha256.lowercase().replace(":", "").trim()
        return if (clean.length <= 16) clean else "${clean.take(8)}…${clean.takeLast(8)}"
    }

    private fun getPackageInfoForSigning(pm: PackageManager, packageName: String): PackageInfo? =
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(packageName, PackageManager.GET_SIGNATURES)
            }
        }.getOrNull()

    private fun getArchiveInfoForSigning(pm: PackageManager, apkPath: String): PackageInfo? =
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pm.getPackageArchiveInfo(apkPath, PackageManager.GET_SIGNING_CERTIFICATES)
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(apkPath, PackageManager.GET_SIGNATURES)
            }
        }.getOrNull()

    private fun extractCertSha256s(pkgInfo: PackageInfo): Set<String> = buildSet {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = pkgInfo.signingInfo
            if (signingInfo != null) {
                signingInfo.apkContentsSigners.forEach { sig ->
                    add(sha256Hex(sig.toByteArray()))
                }
                if (!signingInfo.hasMultipleSigners()) {
                    signingInfo.signingCertificateHistory?.forEach { sig ->
                        add(sha256Hex(sig.toByteArray()))
                    }
                }
            }
        } else {
            @Suppress("DEPRECATION")
            pkgInfo.signatures?.forEach { sig ->
                add(sha256Hex(sig.toByteArray()))
            }
        }
    }
}
