package io.mixread.app.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import io.mixread.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.net.URI
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit

enum class UpdateChannel(val id: String, val displayLabel: String) {
    OFFICIAL("official", "正式版"),
    BETA("beta", "内测版"),
    ALL("all", "全部版本"),
}

@Serializable
data class UpdateManifest(
    val schemaVersion: Int = 1,
    val channel: String = "official",
    val tagName: String = "",
    val versionName: String = "",
    val versionCode: Long = 0L,
    val publishedAt: String = "",
    val minAndroidSdk: Int = 26,
    val signingCertSha256: List<String> = emptyList(),
    val notes: String = "",
    val assets: List<UpdateManifestAsset> = emptyList(),
)

@Serializable
data class UpdateManifestAsset(
    val abi: String = "",
    val fileName: String = "",
    val downloadUrl: String = "",
    val sizeBytes: Long = 0L,
    val sha256: String = "",
)

@Serializable
private data class GithubReleaseDto(
    @SerialName("tag_name") val tagName: String = "",
    val name: String? = null,
    val body: String? = null,
    val prerelease: Boolean = false,
    @SerialName("created_at") val createdAt: String? = null,
    val assets: List<GithubAssetDto> = emptyList(),
)

@Serializable
private data class GithubAssetDto(
    val name: String = "",
    @SerialName("browser_download_url") val browserDownloadUrl: String = "",
    @SerialName("content_type") val contentType: String = "",
    val state: String = "uploaded",
    val size: Long = 0L,
)

data class AvailableUpdate(
    val channel: UpdateChannel,
    val tagName: String,
    val versionName: String,
    val versionCode: Long,
    val releaseNotes: String,
    val abi: String,
    val fileName: String,
    val downloadUrl: String,
    val sizeBytes: Long,
    val expectedSha256: String?,
    val checksumFileUrl: String?,
    val manifestCertSha256s: List<String>,
    val publishedAt: String = "",
)

sealed interface UpdateCheckResult {
    data class UpdateAvailable(val update: AvailableUpdate) : UpdateCheckResult
    data class UpToDate(val latestManifest: UpdateManifest? = null) : UpdateCheckResult
    data class Failed(val message: String) : UpdateCheckResult
}

sealed interface UpdateDownloadVerifyResult {
    data class ReadyToInstall(val apkFile: File, val versionName: String, val versionCode: Long) :
        UpdateDownloadVerifyResult

    data class SignatureMismatch(
        val apkFile: File,
        val installedSha256s: Set<String>,
        val apkSha256s: Set<String>,
    ) : UpdateDownloadVerifyResult

    data class Failed(val reason: String) : UpdateDownloadVerifyResult
}

/**
 * Clean 3-step in-place MixRead updater targeting `lexingtonhibiki/MixRead`:
 * 1. Check via `main/docs/update/official.json` (primary, zero extra branches; `beta.json` for beta channel)
 *    or GitHub Releases API (fallback: `/releases/latest` for official, `/releases` for beta/all), using `versionCode` as authority.
 * 2. Stream APK into app-private `cacheDir/updates/` with Range resume & progress callback.
 * 3. Triple-verify `sizeBytes`, `SHA-256`, and `GET_SIGNING_CERTIFICATES` before launching `FileProvider` install.
 *    Same-key updates NEVER prompt users to export a backup ZIP.
 */
class MixReadUpdater(
    private val context: Context,
    baseClient: OkHttpClient = OkHttpClient(),
) {
    private val client: OkHttpClient = baseClient.newBuilder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val json = Json { ignoreUnknownKeys = true }

    private val updatesDir: File
        get() = File(context.cacheDir, "updates").apply { mkdirs() }

    private val githubRepo: String = BuildConfig.GITHUB_REPO
    private val apiBaseUrl: String = "https://api.github.com/repos/$githubRepo/releases"
    internal val manifestBaseUrl: String = "https://raw.githubusercontent.com/$githubRepo/$DEFAULT_MANIFEST_BASE_PATH"

    fun cleanupStaleApks(maxAgeMillis: Long = TimeUnit.DAYS.toMillis(7)) {
        val dir = File(context.cacheDir, "updates")
        if (!dir.isDirectory) return
        val cutoff = System.currentTimeMillis() - maxAgeMillis
        dir.listFiles()?.forEach { file ->
            if (file.isFile && file.lastModified() < cutoff) {
                runCatching { file.delete() }
            }
        }
    }

    suspend fun checkForUpdate(
        channel: UpdateChannel = UpdateChannel.OFFICIAL,
        mirrorPrefix: String? = null,
        currentVersionCode: Long = BuildConfig.VERSION_CODE.toLong(),
        supportedAbis: List<String> = Build.SUPPORTED_ABIS.toList(),
    ): UpdateCheckResult = withContext(Dispatchers.IO) {
        cleanupStaleApks()
        val safeMirror = normalizeHttpsMirror(mirrorPrefix)
        val candidates = mutableListOf<AvailableUpdate>()
        var latestManifest: UpdateManifest? = null

        val manifestTargets = when (channel) {
            UpdateChannel.OFFICIAL -> listOf(UpdateChannel.OFFICIAL)
            UpdateChannel.BETA -> listOf(UpdateChannel.BETA)
            UpdateChannel.ALL -> listOf(UpdateChannel.OFFICIAL, UpdateChannel.BETA)
        }
        for (ch in manifestTargets) {
            fetchManifestWithCandidate(ch, safeMirror, supportedAbis)?.let { (candidate, manifest) ->
                val prev = latestManifest
                if (prev == null || manifest.versionCode > prev.versionCode) {
                    latestManifest = manifest
                }
                candidate?.let(candidates::add)
            }
        }

        if (candidates.isEmpty()) {
            try {
                candidates += fetchGithubReleaseCandidates(channel, safeMirror, supportedAbis)
            } catch (e: Exception) {
                return@withContext UpdateCheckResult.Failed(e.message ?: "检查更新失败，请稍后重试")
            }
        }

        val best = candidates
            .filter { isNewerRelease(it, currentVersionCode, BuildConfig.VERSION_NAME) }
            .maxWithOrNull(compareBy<AvailableUpdate> { it.versionCode }.thenBy { it.tagName })

        if (best != null) {
            UpdateCheckResult.UpdateAvailable(best)
        } else {
            val resolvedManifest = latestManifest ?: candidates
                .maxWithOrNull(compareBy<AvailableUpdate> { it.versionCode }.thenBy { it.tagName })
                ?.let { latest ->
                    UpdateManifest(
                        channel = latest.channel.id,
                        tagName = latest.tagName,
                        versionName = latest.versionName,
                        versionCode = latest.versionCode,
                        publishedAt = latest.publishedAt,
                        notes = latest.releaseNotes,
                    )
                }
            UpdateCheckResult.UpToDate(resolvedManifest)
        }
    }

    suspend fun downloadAndVerify(
        update: AvailableUpdate,
        onProgress: (downloaded: Long, total: Long) -> Unit = { _, _ -> },
    ): UpdateDownloadVerifyResult = withContext(Dispatchers.IO) {
        val safeName = update.fileName.replace(Regex("""[^a-zA-Z0-9._-]"""), "_")
            .ifBlank { "mixread-update.apk" }
        val partFile = File(updatesDir, "$safeName.part")
        val finalApk = File(updatesDir, safeName)

        try {
            // If a verified APK is already cached, reuse it without redownloading.
            if (finalApk.isFile && finalApk.length() > 0L) {
                val cachedCheck = verifyApk(finalApk, update)
                if (cachedCheck is UpdateDownloadVerifyResult.ReadyToInstall ||
                    cachedCheck is UpdateDownloadVerifyResult.SignatureMismatch
                ) {
                    return@withContext cachedCheck
                }
                finalApk.delete()
            }

            val existingLen = if (partFile.isFile) partFile.length() else 0L
            val reqBuilder = Request.Builder().url(update.downloadUrl)
            if (existingLen > 0L) {
                reqBuilder.header("Range", "bytes=$existingLen-")
            }

            client.newCall(reqBuilder.build()).execute().use { response ->
                if (response.code == 416 && existingLen > 0L) {
                    partFile.delete()
                    return@withContext UpdateDownloadVerifyResult.Failed("断点缓存已失效，请重新点击下载")
                }
                if (!response.isSuccessful && response.code != 206) {
                    return@withContext UpdateDownloadVerifyResult.Failed("下载失败（HTTP ${response.code}）")
                }
                val isResume = response.code == 206 && existingLen > 0L
                val body = response.body
                val contentLen = body.contentLength()
                val totalBytes = when {
                    update.sizeBytes > 0L -> update.sizeBytes
                    contentLen > 0L -> if (isResume) existingLen + contentLen else contentLen
                    else -> -1L
                }
                var downloaded = if (isResume) existingLen else 0L
                FileOutputStream(partFile, isResume).use { output ->
                    body.byteStream().use { input ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            onProgress(downloaded, totalBytes)
                        }
                    }
                }
            }

            if (finalApk.exists()) finalApk.delete()
            if (!partFile.renameTo(finalApk)) {
                partFile.copyTo(finalApk, overwrite = true)
                partFile.delete()
            }

            val result = verifyApk(finalApk, update)
            if (result is UpdateDownloadVerifyResult.Failed) {
                finalApk.delete()
            }
            result
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            UpdateDownloadVerifyResult.Failed("下载出错：${e.message ?: "网络中断"}")
        }
    }

    fun canRequestPackageInstalls(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }

    fun createUnknownSourcesSettingsIntent(): Intent =
        Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun createInstallIntent(apkFile: File): Intent {
        val uri = FileProvider.getUriForFile(
            context,
            "${BuildConfig.APPLICATION_ID}.fileProvider",
            apkFile,
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private suspend fun verifyApk(
        apkFile: File,
        update: AvailableUpdate,
    ): UpdateDownloadVerifyResult {
        if (!apkFile.isFile || apkFile.length() <= 0L) {
            return UpdateDownloadVerifyResult.Failed("安装包文件为空或不存在")
        }
        if (update.sizeBytes > 0L && apkFile.length() != update.sizeBytes) {
            return UpdateDownloadVerifyResult.Failed("安装包大小不匹配（期望 ${update.sizeBytes} B，实际 ${apkFile.length()} B）")
        }

        val expectedHash = update.expectedSha256?.lowercase()?.trim()?.takeIf { it.length == 64 }
            ?: update.checksumFileUrl?.let { fetchExpectedSha256FromChecksumFile(it, update.fileName) }
        if (expectedHash != null) {
            val actualHash = fileSha256Hex(apkFile)
            if (!actualHash.equals(expectedHash, ignoreCase = true)) {
                return UpdateDownloadVerifyResult.Failed("SHA-256 校验失败，已自动拦截并删除安装包")
            }
        }

        val pkgInfo = AppSigningInspector.archivePackageInfo(context, apkFile.absolutePath)
            ?: return UpdateDownloadVerifyResult.Failed("无法解析安装包，文件可能已损坏")
        if (pkgInfo.packageName != BuildConfig.APPLICATION_ID) {
            return UpdateDownloadVerifyResult.Failed("包名不一致（${pkgInfo.packageName}），已拒绝安装")
        }

        val apkVersionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pkgInfo.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            pkgInfo.versionCode.toLong()
        }
        if (apkVersionCode <= BuildConfig.VERSION_CODE.toLong()) {
            return UpdateDownloadVerifyResult.Failed("安装包版本（$apkVersionCode）不高于当前版本，已阻止降级覆盖")
        }

        val installedCerts = AppSigningInspector.installedCertSha256s(context)
        val apkCerts = AppSigningInspector.archiveCertSha256s(context, apkFile.absolutePath)
        val manifestCerts = update.manifestCertSha256s
            .map { it.lowercase().replace(":", "").trim() }
            .filter { it.length == 64 }
            .toSet()
        if (manifestCerts.isNotEmpty() && apkCerts.intersect(manifestCerts).isEmpty()) {
            return UpdateDownloadVerifyResult.Failed("安装包签名指纹与更新清单不符，已自动拦截并删除")
        }
        if (!AppSigningInspector.isCompatibleSignature(installedCerts, apkCerts)) {
            return UpdateDownloadVerifyResult.SignatureMismatch(
                apkFile = apkFile,
                installedSha256s = installedCerts,
                apkSha256s = apkCerts,
            )
        }

        return UpdateDownloadVerifyResult.ReadyToInstall(
            apkFile = apkFile,
            versionName = pkgInfo.versionName ?: update.versionName,
            versionCode = apkVersionCode,
        )
    }

    private fun fetchManifestWithCandidate(
        channel: UpdateChannel,
        mirrorPrefix: String?,
        supportedAbis: List<String>,
    ): Pair<AvailableUpdate?, UpdateManifest>? = runCatching {
        val rawUrl = "$manifestBaseUrl/${channel.id}.json"
        val url = applyMirror(rawUrl, mirrorPrefix)
        val request = Request.Builder().url(url).build()
        client.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) return@runCatching null
            val body = resp.body.string()
            val manifest = json.decodeFromString<UpdateManifest>(body)
            val asset = pickAssetForAbi(manifest.assets, supportedAbis)
            val candidate = asset?.let {
                AvailableUpdate(
                    channel = channel,
                    tagName = manifest.tagName,
                    versionName = manifest.versionName.ifBlank { manifest.tagName },
                    versionCode = manifest.versionCode,
                    releaseNotes = manifest.notes,
                    abi = it.abi,
                    fileName = it.fileName,
                    downloadUrl = applyMirror(it.downloadUrl, mirrorPrefix),
                    sizeBytes = it.sizeBytes,
                    expectedSha256 = it.sha256.takeIf { s -> s.isNotBlank() },
                    checksumFileUrl = null,
                    manifestCertSha256s = manifest.signingCertSha256,
                    publishedAt = manifest.publishedAt,
                )
            }
            candidate to manifest
        }
    }.getOrNull()

    private fun fetchGithubReleaseCandidates(
        channel: UpdateChannel,
        mirrorPrefix: String?,
        supportedAbis: List<String>,
    ): List<AvailableUpdate> {
        val apiUrl = if (channel == UpdateChannel.OFFICIAL) "$apiBaseUrl/latest" else apiBaseUrl
        val request = Request.Builder()
            .url(apiUrl)
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .build()
        client.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("GitHub API 请求失败（HTTP ${resp.code}）")
            }
            val body = resp.body.string()
            val releases = if (channel == UpdateChannel.OFFICIAL) {
                listOf(json.decodeFromString<GithubReleaseDto>(body))
            } else {
                json.decodeFromString<List<GithubReleaseDto>>(body)
                    .filter { channel == UpdateChannel.ALL || it.prerelease }
            }
            return releases.mapNotNull { rel ->
                val apkAssets = rel.assets.filter {
                    it.state == "uploaded" && (
                        it.contentType == "application/vnd.android.package-archive" ||
                            it.contentType == "application/octet-stream" ||
                            it.name.endsWith(".apk", ignoreCase = true)
                        )
                }
                val chosen = pickGithubAssetForAbi(apkAssets, supportedAbis) ?: return@mapNotNull null
                val checksumAsset = rel.assets.firstOrNull {
                    it.name.equals("sha256.txt", ignoreCase = true) ||
                        it.name.endsWith("-sha256.txt", ignoreCase = true)
                }
                val abi = KNOWN_ABIS.firstOrNull { chosen.name.contains(it, ignoreCase = true) } ?: "universal"
                val parsedCode = parseVersionCodeHint(rel.tagName, rel.body.orEmpty())
                AvailableUpdate(
                    channel = if (rel.prerelease) UpdateChannel.BETA else UpdateChannel.OFFICIAL,
                    tagName = rel.tagName,
                    versionName = rel.name?.takeIf { it.isNotBlank() } ?: rel.tagName,
                    versionCode = parsedCode,
                    releaseNotes = rel.body.orEmpty(),
                    abi = abi,
                    fileName = chosen.name,
                    downloadUrl = applyMirror(chosen.browserDownloadUrl, mirrorPrefix),
                    sizeBytes = chosen.size,
                    expectedSha256 = null,
                    checksumFileUrl = checksumAsset?.browserDownloadUrl?.let { applyMirror(it, mirrorPrefix) },
                    manifestCertSha256s = emptyList(),
                    publishedAt = rel.createdAt.orEmpty(),
                )
            }
        }
    }

    private fun fetchExpectedSha256FromChecksumFile(url: String, fileName: String): String? =
        runCatching {
            val req = Request.Builder().url(url).build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@runCatching null
                parseSha256FromText(resp.body.string(), fileName)
            }
        }.getOrNull()

    private fun fileSha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        internal const val DEFAULT_MANIFEST_BASE_PATH = "main/docs/update"
        private val KNOWN_ABIS = listOf("arm64-v8a", "armeabi-v7a")
        private val VERSION_CODE_REGEX = Regex("""versionCode\s*[=:]\s*(\d+)""", RegexOption.IGNORE_CASE)

        fun formatApkSize(sizeBytes: Long): String = when {
            sizeBytes <= 0L -> ""
            sizeBytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", sizeBytes / (1024.0 * 1024.0))
            sizeBytes >= 1024L -> String.format(Locale.US, "%.0f KB", sizeBytes / 1024.0)
            else -> "$sizeBytes B"
        }

        internal fun normalizeHttpsMirror(raw: String?): String? {
            val cleaned = raw?.trim()?.trimEnd('/').orEmpty()
            if (cleaned.isEmpty()) return null
            val uri = runCatching { URI(cleaned) }.getOrNull() ?: return null
            return cleaned.takeIf {
                uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank()
            }
        }

        internal fun applyMirror(originalUrl: String, mirrorPrefix: String?): String {
            if (mirrorPrefix.isNullOrBlank()) return originalUrl
            if (originalUrl.startsWith(mirrorPrefix, ignoreCase = true)) return originalUrl
            return "$mirrorPrefix/$originalUrl"
        }

        internal fun pickAssetForAbi(
            assets: List<UpdateManifestAsset>,
            supportedAbis: List<String>,
        ): UpdateManifestAsset? {
            for (abi in supportedAbis) {
                assets.firstOrNull {
                    it.abi.equals(abi, ignoreCase = true) ||
                        it.fileName.contains(abi, ignoreCase = true)
                }?.let { return it }
            }
            return assets.firstOrNull { it.abi.isBlank() || it.abi.equals("universal", ignoreCase = true) }
        }

        private fun pickGithubAssetForAbi(
            assets: List<GithubAssetDto>,
            supportedAbis: List<String>,
        ): GithubAssetDto? {
            for (abi in supportedAbis) {
                assets.firstOrNull { it.name.contains(abi, ignoreCase = true) }?.let { return it }
            }
            return assets.firstOrNull { name -> KNOWN_ABIS.none { abi -> name.name.contains(abi, ignoreCase = true) } }
        }

        internal fun parseSha256FromText(content: String, fileName: String): String? {
            val hexRegex = Regex("""^([0-9a-fA-F]{64})\s+\*?(.+)$""")
            for (rawLine in content.lineSequence()) {
                val match = hexRegex.matchEntire(rawLine.trim()) ?: continue
                val hash = match.groupValues[1].lowercase()
                val name = match.groupValues[2].substringAfterLast('/').trim()
                if (name.equals(fileName, ignoreCase = true)) return hash
            }
            return null
        }

        internal fun parseVersionCodeHint(tagName: String, body: String): Long {
            VERSION_CODE_REGEX.find(body)?.groupValues?.get(1)?.toLongOrNull()?.let { return it }
            return 0L
        }

        internal fun isNewerRelease(
            candidate: AvailableUpdate,
            currentVersionCode: Long,
            currentVersionName: String,
        ): Boolean {
            if (candidate.versionCode > 0L) {
                return candidate.versionCode > currentVersionCode
            }
            return compareReleaseTagsNumeric(candidate.tagName, currentVersionName) > 0
        }

        internal fun compareReleaseTagsNumeric(remote: String, local: String): Int {
            val rNums = Regex("""\d+""").findAll(remote).map { it.value.toIntOrNull() ?: 0 }.toList()
            val lNums = Regex("""\d+""").findAll(local).map { it.value.toIntOrNull() ?: 0 }.toList()
            val maxLen = maxOf(rNums.size, lNums.size)
            for (i in 0 until maxLen) {
                val diff = (rNums.getOrElse(i) { 0 }).compareTo(lNums.getOrElse(i) { 0 })
                if (diff != 0) return diff
            }
            return 0
        }
    }
}
