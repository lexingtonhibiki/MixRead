package io.mixread.app.ui.settings

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import io.mixread.app.BuildConfig
import io.mixread.app.data.ai.MixReadAiGateway
import io.mixread.app.data.prefs.MixReadPrefs
import io.mixread.app.data.prefs.MixReadPrefsState
import io.mixread.app.ui.icons.MixReadIcons
import io.mixread.app.ui.mixread.SelectablePillButton
import io.mixread.app.ui.mixread.SettingSwitchRow
import io.mixread.app.ui.theme.MixReadTheme
import io.mixread.app.ui.theme.MixReadThemeMode
import io.mixread.app.update.AppSigningInspector
import io.mixread.app.update.AvailableUpdate
import io.mixread.app.update.MixReadUpdater
import io.mixread.app.update.UpdateChannel
import io.mixread.app.update.UpdateCheckResult
import io.mixread.app.update.UpdateDownloadVerifyResult
import io.mixread.core.lexicon.MixReadLocaleMapper
import kotlinx.coroutines.launch

/**
 * Minimal MixRead v2 Settings ("我的") screen with 5 calm entries:
 * 1. 阅读与护眼
 * 2. MixRead 学词（含起点、30 分钟复习；中→英模式显示英/美式口音）
 * 3. 主题与外观
 * 4. 书源与本地书
 * 5. 更新与隐私说明（1 屏人话说明 + 极简 3 步无感更新，零私密锁开关）
 */
@Composable
fun SettingsHubScreen(
    prefs: MixReadPrefsState,
    sourceCount: Int,
    updater: MixReadUpdater,
    onUpdatePrefs: ((MixReadPrefsState) -> MixReadPrefsState) -> Unit,
    onOpenMixReadSettings: () -> Unit,
    onOpenManagePacks: () -> Unit,
    onOpenSourceManage: () -> Unit,
    onOpenPurifyRules: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var showPrivacySheet by remember { mutableStateOf(false) }
    var showUpdateDialog by remember { mutableStateOf(false) }
    var updateStatus by remember { mutableStateOf<String?>(null) }
    var checkingUpdate by remember { mutableStateOf(false) }
    var availableUpdate by remember { mutableStateOf<AvailableUpdate?>(null) }
    var downloadProgress by remember { mutableFloatStateOf(-1f) }
    var signatureMismatch by remember { mutableStateOf<UpdateDownloadVerifyResult.SignatureMismatch?>(null) }
    var selectedChannel by remember { mutableStateOf(UpdateChannel.OFFICIAL) }
    var mirrorInput by remember(prefs.updateMirrorUrl) { mutableStateOf(prefs.updateMirrorUrl) }
    var aiExpanded by remember { mutableStateOf(false) }
    var aiBaseUrlInput by remember { mutableStateOf(prefs.aiBaseUrl) }
    var aiApiKeyInput by remember { mutableStateOf(prefs.aiApiKey) }
    var aiModelInput by remember { mutableStateOf(prefs.aiModel) }
    var showAiApiKey by remember { mutableStateOf(false) }

    LaunchedEffect(prefs.aiBaseUrl) {
        if (prefs.aiBaseUrl != aiBaseUrlInput.trim().trimEnd('/')) {
            aiBaseUrlInput = prefs.aiBaseUrl
        }
    }
    LaunchedEffect(prefs.aiApiKey) {
        if (prefs.aiApiKey != aiApiKeyInput.trim()) {
            aiApiKeyInput = prefs.aiApiKey
        }
    }
    LaunchedEffect(prefs.aiModel) {
        if (prefs.aiModel != aiModelInput.trim()) {
            aiModelInput = prefs.aiModel
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = "我的",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 4.dp),
        )

        // Core 6 setting groups
        SettingsCard {
            // 1. 阅读与护眼
            SettingsRow(
                title = "阅读与护眼",
                subtitle = if (prefs.eyeCareEnabled) "护眼色温已开 · ${prefs.eyeCareKelvin}K" else "护眼色温关闭 · 标准 6500K",
                onClick = {
                    onUpdatePrefs {
                        val next = !it.eyeCareEnabled
                        it.copy(eyeCareEnabled = next, eyeCareKelvin = if (next && it.eyeCareKelvin >= 6500) 4000 else it.eyeCareKelvin)
                    }
                },
            )
            HorizontalDivider(color = MixReadTheme.colors.subtleDivider)

            // 2. MixRead 学词
            val langSummary = if (MixReadLocaleMapper.isChineseToEnglishPair(prefs.languagePair)) {
                if (prefs.englishAccent == "en-GB") "英式 (UK)" else "美式 (US)"
            } else {
                MixReadLocaleMapper.displayLabelForPair(prefs.languagePair)
            }
            SettingsRow(
                title = "MixRead 学词",
                subtitle = "${if (prefs.mixreadEnabled) "已开启" else "已关闭"} · $langSummary · 每 ${prefs.reviewMinutes} 分钟轻回顾",
                onClick = onOpenMixReadSettings,
            )
            HorizontalDivider(color = MixReadTheme.colors.subtleDivider)

            // 3. 主题与外观
            Column(
                modifier = Modifier.fillMaxWidth().padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("主题与外观", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (mode in MixReadThemeMode.entries) {
                        val selected = (mode == MixReadThemeMode.OLED_BLACK && prefs.isDark) ||
                            (!prefs.isDark && prefs.themeId == mode.id)
                        SelectablePillButton(
                            text = mode.label,
                            selected = selected,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                onUpdatePrefs {
                                    if (mode == MixReadThemeMode.OLED_BLACK) {
                                        it.copy(themeId = mode.id, isDark = true)
                                    } else {
                                        it.copy(themeId = mode.id, isDark = false)
                                    }
                                }
                            },
                        )
                    }
                }
            }
            HorizontalDivider(color = MixReadTheme.colors.subtleDivider)

            // 4. 书源与本地书
            SettingsRow(
                title = "书源与净化规则",
                subtitle = "已保存 $sourceCount 条书源 · 支持导入旧版书源 JSON",
                onClick = onOpenSourceManage,
            )
            HorizontalDivider(color = MixReadTheme.colors.subtleDivider)
            SettingsRow(
                title = "自定义词库与替换规则",
                subtitle = "导入 JSON / CSV / TSV / TXT / 日语示例模板",
                onClick = onOpenManagePacks,
            )
            HorizontalDivider(color = MixReadTheme.colors.subtleDivider)
            SettingsRow(
                title = "正文净化规则",
                subtitle = "移除广告、水印或错别字",
                onClick = onOpenPurifyRules,
            )
            HorizontalDivider(color = MixReadTheme.colors.subtleDivider)

            // 5. 更新与隐私说明
            SettingsRow(
                title = "检查应用更新",
                subtitle = "当前版本 ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) · 原地校验直装",
                onClick = {
                    showUpdateDialog = true
                    updateStatus = null
                    availableUpdate = null
                    signatureMismatch = null
                    downloadProgress = -1f
                },
            )
            HorizontalDivider(color = MixReadTheme.colors.subtleDivider)
            SettingsRow(
                title = "隐私说明与权限",
                subtitle = "本地离线优先，零统计、零广告、零云端上传",
                onClick = { showPrivacySheet = true },
            )
        }

        // Optional collapsible BYOK AI assistant card
        val providerLabel = when (prefs.aiProvider) {
            MixReadPrefs.AI_PROVIDER_DEEPSEEK -> "DeepSeek"
            MixReadPrefs.AI_PROVIDER_GEMINI -> "Gemini"
            MixReadPrefs.AI_PROVIDER_OLLAMA -> "本地 Ollama"
            else -> "OpenAI"
        }
        val aiSummary = when {
            !prefs.aiEnabled -> "默认关闭 · 完全离线运行"
            MixReadAiGateway.isConfigured(prefs) -> "已开启 · $providerLabel · 已就绪"
            else -> "已开启 · $providerLabel · 待填写密钥"
        }
        SettingsCard {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { aiExpanded = !aiExpanded }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "AI 语境助手（可选 BYOK）",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = aiSummary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = if (aiExpanded) "收起" else "展开",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            AnimatedVisibility(visible = aiExpanded) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    HorizontalDivider(color = MixReadTheme.colors.subtleDivider)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        SettingSwitchRow(
                            title = "启用 AI 语境精讲",
                            subtitle = "仅在查词卡主动点击时触发，日常阅读零后台请求",
                            checked = prefs.aiEnabled,
                            onCheckedChange = { enabled ->
                                onUpdatePrefs { it.copy(aiEnabled = enabled) }
                            },
                        )

                        Text(
                            text = "模型提供方",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        val providerRows = listOf(
                            listOf(
                                MixReadPrefs.AI_PROVIDER_OPENAI to "OpenAI",
                                MixReadPrefs.AI_PROVIDER_DEEPSEEK to "DeepSeek",
                            ),
                            listOf(
                                MixReadPrefs.AI_PROVIDER_GEMINI to "Gemini",
                                MixReadPrefs.AI_PROVIDER_OLLAMA to "本地 Ollama",
                            ),
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            for (row in providerRows) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    for ((id, label) in row) {
                                        SelectablePillButton(
                                            text = label,
                                            selected = prefs.aiProvider == id,
                                            modifier = Modifier.weight(1f),
                                            onClick = {
                                                onUpdatePrefs { it.copy(aiProvider = id) }
                                            },
                                        )
                                    }
                                }
                            }
                        }

                        OutlinedTextField(
                            value = aiBaseUrlInput,
                            onValueChange = { next ->
                                aiBaseUrlInput = next
                                onUpdatePrefs { it.copy(aiBaseUrl = next) }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("接口地址 Base URL（可选）") },
                            placeholder = { Text("默认 ${MixReadAiGateway.defaultBaseUrl(prefs.aiProvider)}") },
                        )

                        OutlinedTextField(
                            value = aiApiKeyInput,
                            onValueChange = { next ->
                                aiApiKeyInput = next
                                onUpdatePrefs { it.copy(aiApiKey = next) }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = {
                                Text(
                                    if (prefs.aiProvider == MixReadPrefs.AI_PROVIDER_OLLAMA) {
                                        "API Key（本地 Ollama 通常留空）"
                                    } else {
                                        "API Key（仅存本机）"
                                    },
                                )
                            },
                            placeholder = { Text("sk-...") },
                            visualTransformation = if (showAiApiKey) {
                                VisualTransformation.None
                            } else {
                                PasswordVisualTransformation()
                            },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            trailingIcon = {
                                TextButton(onClick = { showAiApiKey = !showAiApiKey }) {
                                    Text(if (showAiApiKey) "隐藏" else "显示")
                                }
                            },
                        )

                        OutlinedTextField(
                            value = aiModelInput,
                            onValueChange = { next ->
                                aiModelInput = next
                                onUpdatePrefs { it.copy(aiModel = next) }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("模型名称（可选）") },
                            placeholder = { Text("默认 ${MixReadAiGateway.defaultModel(prefs.aiProvider)}") },
                        )

                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surface,
                        ) {
                            Text(
                                text = "默认完全离线；远程请求自动先经本地 PII 脱敏，密钥仅存本机",
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = MixReadTheme.colors.hintText,
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(80.dp))
    }

    // 1-screen plain-language privacy notice (no private-lock toggles)
    if (showPrivacySheet) {
        AlertDialog(
            onDismissRequest = { showPrivacySheet = false },
            title = { Text("隐私说明") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "MixRead 是完全本地优先的阅读器：",
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text("• 不收集、不上传任何阅读记录、书架、书源或词汇学习数据。", style = MaterialTheme.typography.bodySmall)
                    Text("• 无统计 SDK、无广告、无账号体系。", style = MaterialTheme.typography.bodySmall)
                    Text("• 联网仅在你主动搜索书源、拉取章节或检查更新时发生。", style = MaterialTheme.typography.bodySmall)
                    Text("• 应用内更新强制校验 SHA-256 与签名证书，防止被篡改。", style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = {
                        val intent = Intent(
                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:${context.packageName}"),
                        )
                        runCatching { context.startActivity(intent) }
                    }) {
                        Text("查看系统权限设置")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showPrivacySheet = false }) { Text("知道了") }
            },
        )
    }

    // Clean 3-step in-place update dialog targeting lexingtonhibiki/MixRead
    if (showUpdateDialog) {
        AlertDialog(
            onDismissRequest = { if (downloadProgress < 0f) showUpdateDialog = false },
            title = { Text("应用内更新") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (ch in listOf(UpdateChannel.OFFICIAL, UpdateChannel.BETA)) {
                            SelectablePillButton(
                                text = ch.displayLabel,
                                selected = selectedChannel == ch,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    if (selectedChannel != ch) {
                                        selectedChannel = ch
                                        availableUpdate = null
                                        signatureMismatch = null
                                        updateStatus = null
                                    }
                                },
                            )
                        }
                    }
                    val mirrorInvalid = mirrorInput.isNotBlank() &&
                        !mirrorInput.trim().startsWith("https://", ignoreCase = true)
                    OutlinedTextField(
                        value = mirrorInput,
                        onValueChange = { mirrorInput = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        isError = mirrorInvalid,
                        label = { Text("可选 HTTPS 镜像前缀") },
                        placeholder = { Text("留空直连 GitHub") },
                        supportingText = if (mirrorInvalid) {
                            { Text("仅支持 https:// 前缀，无效值检查时将自动忽略") }
                        } else {
                            null
                        },
                    )

                    val mismatch = signatureMismatch
                    if (mismatch != null) {
                        val curFp = mismatch.installedSha256s.firstOrNull()
                            ?.let(AppSigningInspector::shortFingerprint) ?: "未知"
                        val newFp = mismatch.apkSha256s.firstOrNull()
                            ?.let(AppSigningInspector::shortFingerprint) ?: "未知"
                        Text(
                            text = "检测到签名证书变更（当前 $curFp → 新包 $newFp），系统禁止跨签名覆盖，请先卸载旧版后再重新安装。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    } else if (availableUpdate != null) {
                        val u = availableUpdate!!
                        Text(
                            text = "发现新版本：${u.versionName} (${u.abi})",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (u.releaseNotes.isNotBlank()) {
                            Text(
                                text = u.releaseNotes.take(400),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    if (downloadProgress >= 0f) {
                        LinearProgressIndicator(
                            progress = { downloadProgress.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    updateStatus?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            },
            confirmButton = {
                val u = availableUpdate
                if (u != null && signatureMismatch == null) {
                    Button(
                        enabled = downloadProgress < 0f,
                        onClick = {
                            scope.launch {
                                downloadProgress = 0f
                                updateStatus = "正在下载并校验安装包…"
                                when (
                                    val res = updater.downloadAndVerify(u) { done, total ->
                                        downloadProgress = if (total > 0L) done.toFloat() / total else 0.5f
                                    }
                                ) {
                                    is UpdateDownloadVerifyResult.ReadyToInstall -> {
                                        downloadProgress = -1f
                                        if (!updater.canRequestPackageInstalls()) {
                                            updateStatus = "请先允许「安装未知应用」权限，然后再次点击安装"
                                            runCatching { context.startActivity(updater.createUnknownSourcesSettingsIntent()) }
                                        } else {
                                            updateStatus = "校验通过，正在调起系统安装…"
                                            runCatching { context.startActivity(updater.createInstallIntent(res.apkFile)) }
                                                .onFailure { updateStatus = "调起安装失败：${it.message.orEmpty()}" }
                                        }
                                    }
                                    is UpdateDownloadVerifyResult.SignatureMismatch -> {
                                        downloadProgress = -1f
                                        signatureMismatch = res
                                        updateStatus = null
                                    }
                                    is UpdateDownloadVerifyResult.Failed -> {
                                        downloadProgress = -1f
                                        updateStatus = res.reason
                                    }
                                }
                            }
                        },
                    ) {
                        Text("下载并更新")
                    }
                } else {
                    Button(
                        enabled = !checkingUpdate,
                        onClick = {
                            onUpdatePrefs { it.copy(updateMirrorUrl = mirrorInput.trim()) }
                            scope.launch {
                                checkingUpdate = true
                                updateStatus = "正在检查 lexingtonhibiki/MixRead …"
                                when (val res = updater.checkForUpdate(selectedChannel, mirrorInput)) {
                                    is UpdateCheckResult.UpdateAvailable -> {
                                        availableUpdate = res.update
                                        updateStatus = null
                                    }
                                    UpdateCheckResult.UpToDate -> {
                                        availableUpdate = null
                                        updateStatus = "已是最新版本"
                                    }
                                    is UpdateCheckResult.Failed -> {
                                        availableUpdate = null
                                        updateStatus = res.message
                                    }
                                }
                                checkingUpdate = false
                            }
                        },
                    ) {
                        Text(if (checkingUpdate) "检查中…" else "检查更新")
                    }
                }
            },
            dismissButton = {
                TextButton(
                    enabled = downloadProgress < 0f,
                    onClick = { showUpdateDialog = false },
                ) {
                    Text("关闭")
                }
            },
        )
    }
}

@Composable
private fun SettingsCard(content: @Composable () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MixReadTheme.colors.cardBorder),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) { content() }
    }
}

@Composable
private fun SettingsRow(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(2.dp))
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(
            imageVector = MixReadIcons.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
