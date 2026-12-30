package io.mixread.app.update

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MixReadUpdaterTest {

    private val json = Json { ignoreUnknownKeys = true }

    private val permanentCertSha256 =
        "c7f4e0edf08ca7efae0c8d26b4f3f4123fbb7b6f07388e836d8d442032313b5a"

    private fun officialManifestFile(): File {
        val candidates = listOf(
            File("../docs/update/official.json"),
            File("docs/update/official.json"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("docs/update/official.json not found (cwd=${File(".").absolutePath})")
    }

    @Test
    fun defaultManifestBasePathPointsToMainDocsUpdate() {
        assertEquals("main/docs/update", MixReadUpdater.DEFAULT_MANIFEST_BASE_PATH)
    }

    @Test
    fun officialManifestDeserializesWithRequiredFields() {
        val raw = officialManifestFile().readText(Charsets.UTF_8)
        val manifest = json.decodeFromString<UpdateManifest>(raw)

        assertEquals(1, manifest.schemaVersion)
        assertEquals("official", manifest.channel)
        assertEquals(32675L, manifest.versionCode)
        assertTrue(manifest.signingCertSha256.contains(permanentCertSha256))
        assertTrue(manifest.assets.any { it.abi == "arm64-v8a" })
    }

    @Test
    fun pickAssetForAbiSelectsArm64V8a() {
        val armv7 = UpdateManifestAsset(
            abi = "armeabi-v7a",
            fileName = "MixRead-Android-1.0.5-v2-armeabi-v7a.apk",
            downloadUrl = "https://example.com/v7.apk",
        )
        val arm64 = UpdateManifestAsset(
            abi = "arm64-v8a",
            fileName = "MixRead-Android-1.0.5-v2-arm64-v8a.apk",
            downloadUrl = "https://example.com/v8.apk",
        )

        val picked = MixReadUpdater.pickAssetForAbi(
            assets = listOf(armv7, arm64),
            supportedAbis = listOf("arm64-v8a", "armeabi-v7a"),
        )
        assertEquals(arm64, picked)

        val universal = UpdateManifestAsset(
            abi = "universal",
            fileName = "MixRead-Android-1.0.5-v2.apk",
            downloadUrl = "https://example.com/universal.apk",
        )
        assertEquals(
            universal,
            MixReadUpdater.pickAssetForAbi(listOf(armv7, universal), listOf("x86_64")),
        )
    }

    @Test
    fun parseSha256FromTextMatchesExpectedFile() {
        val hash = "a1b2c3d4e5f60718293a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5c6d7e8f90"
        val checksums = """
            0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef  other.apk
            $hash  MixRead-Android-1.0.5-v2-arm64-v8a.apk
        """.trimIndent()

        assertEquals(
            hash,
            MixReadUpdater.parseSha256FromText(checksums, "MixRead-Android-1.0.5-v2-arm64-v8a.apk"),
        )
        assertEquals(
            hash,
            MixReadUpdater.parseSha256FromText(
                "${hash.uppercase()} *dist/MixRead-Android-1.0.5-v2-arm64-v8a.apk",
                "mixread-android-1.0.5-v2-arm64-v8a.apk",
            ),
        )
        assertNull(MixReadUpdater.parseSha256FromText(checksums, "missing.apk"))
    }

    @Test
    fun parseVersionCodeHintExtractsVersionCodeFromBody() {
        assertEquals(
            32666L,
            MixReadUpdater.parseVersionCodeHint("v1.0.5-v2", "Release notes\nversionCode = 32666\nDetails"),
        )
        assertEquals(
            32666L,
            MixReadUpdater.parseVersionCodeHint("v1.0.5-v2", "VERSIONCODE:32666"),
        )
        assertEquals(
            0L,
            MixReadUpdater.parseVersionCodeHint("v1.0.5-v2", "No version code hint here"),
        )
    }

    @Test
    fun isNewerReleasePrefersVersionCodeOverTag() {
        fun candidate(versionCode: Long, tagName: String) = AvailableUpdate(
            channel = UpdateChannel.OFFICIAL,
            tagName = tagName,
            versionName = tagName,
            versionCode = versionCode,
            releaseNotes = "",
            abi = "arm64-v8a",
            fileName = "MixRead-Android-1.0.5-v2-arm64-v8a.apk",
            downloadUrl = "https://example.com/app.apk",
            sizeBytes = 0L,
            expectedSha256 = null,
            checksumFileUrl = null,
            manifestCertSha256s = emptyList(),
        )

        assertTrue(MixReadUpdater.isNewerRelease(candidate(32666L, "v1.0.0"), 32665L, "9.9.9"))
        assertFalse(MixReadUpdater.isNewerRelease(candidate(32666L, "v9.9.9"), 32666L, "1.0.4-v2"))
        assertFalse(MixReadUpdater.isNewerRelease(candidate(32665L, "v2.0.0"), 32666L, "1.0.5-v2"))
        assertTrue(MixReadUpdater.isNewerRelease(candidate(0L, "v1.0.5-v2"), 32665L, "1.0.4-v2"))
    }

    @Test
    fun normalizeHttpsMirrorValidatesAndTrimsTrailingSlash() {
        assertEquals(
            "https://mirror.example.com",
            MixReadUpdater.normalizeHttpsMirror("  https://mirror.example.com/  "),
        )
        assertEquals(
            "https://mirror.example.com/gh",
            MixReadUpdater.normalizeHttpsMirror("https://mirror.example.com/gh///"),
        )
        assertNull(MixReadUpdater.normalizeHttpsMirror("http://mirror.example.com"))
        assertNull(MixReadUpdater.normalizeHttpsMirror(""))
        assertNull(MixReadUpdater.normalizeHttpsMirror("   "))
        assertNull(MixReadUpdater.normalizeHttpsMirror(null))
        assertNull(MixReadUpdater.normalizeHttpsMirror("not a valid uri"))
        assertNull(MixReadUpdater.normalizeHttpsMirror("https://"))
    }

    @Test
    fun upToDateResultPreservesLatestManifestReleaseNotes() {
        val manifest = UpdateManifest(
            schemaVersion = 1,
            channel = "official",
            tagName = "v1.1.4-v3",
            versionName = "1.1.4-v3",
            versionCode = 32674L,
            publishedAt = "2026-12-30T12:00:00Z",
            notes = "修复排版与护眼下滑闪烁，升级一键官方更新公告体验。",
        )

        val result = UpdateCheckResult.UpToDate(latestManifest = manifest)
        assertEquals(manifest, result.latestManifest)
        assertEquals(
            "修复排版与护眼下滑闪烁，升级一键官方更新公告体验。",
            result.latestManifest?.notes,
        )
        assertEquals("2026-12-30T12:00:00Z", result.latestManifest?.publishedAt)

        val defaultResult = UpdateCheckResult.UpToDate()
        assertNull(defaultResult.latestManifest)
    }

    @Test
    fun availableUpdatePreservesPublishedAtAndFormatsApkSize() {
        val update = AvailableUpdate(
            channel = UpdateChannel.OFFICIAL,
            tagName = "v1.1.4-v3",
            versionName = "1.1.4-v3",
            versionCode = 32674L,
            releaseNotes = "更新日志",
            abi = "arm64-v8a",
            fileName = "MixRead-Android-1.1.4-v3-arm64-v8a.apk",
            downloadUrl = "https://example.com/app.apk",
            sizeBytes = 7_130_317L,
            expectedSha256 = null,
            checksumFileUrl = null,
            manifestCertSha256s = emptyList(),
            publishedAt = "2026-12-30T12:00:00Z",
        )
        assertEquals("2026-12-30T12:00:00Z", update.publishedAt)

        assertEquals("", MixReadUpdater.formatApkSize(0L))
        assertEquals("", MixReadUpdater.formatApkSize(-10L))
        assertEquals("512 B", MixReadUpdater.formatApkSize(512L))
        assertEquals("2 KB", MixReadUpdater.formatApkSize(2048L))
        assertEquals("6.5 MB", MixReadUpdater.formatApkSize(6_823_837L))
        assertEquals("6.8 MB", MixReadUpdater.formatApkSize(7_130_317L))
    }
}
