package io.mixread.app.ui.packs

import android.content.ClipData
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.mixread.app.ui.icons.MixReadIcons
import io.mixread.app.ui.mixread.MixReadPackPreviewSheet
import io.mixread.app.ui.mixread.SelectablePillButton
import io.mixread.app.ui.theme.MixReadTheme
import io.mixread.core.lexicon.MixReadGzipUtils
import io.mixread.core.lexicon.MixReadLocaleMapper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Immutable
data class CustomPackCardUi(
    val id: String,
    val displayName: String,
    val description: String,
    val languagePair: String,
    val entryCount: Int,
    val ruleCount: Int,
    val enabled: Boolean,
)

@Immutable
data class CustomPackPreviewErrorUi(
    val line: Int,
    val reason: String,
)

@Immutable
data class CustomPackPreviewUi(
    val detectedFormatLabel: String,
    val packId: String,
    val packName: String,
    val sourceLanguage: String,
    val targetLanguage: String,
    val entryCount: Int,
    val ruleCount: Int,
    val skippedLines: Int,
    val errors: List<CustomPackPreviewErrorUi>,
    val warnings: List<String>,
    val sampleLines: List<String>,
    val packIdConflict: Boolean,
    val payloadTag: Any? = null,
)

private enum class PackPageTab(val label: String) {
    INSTALLED("已导入"),
    IMPORT("导入"),
}

/**
 * MixRead v2 Custom Wordpack & Multilingual Replacement Rules Manager:
 * - SAF import (`.json`, `.csv`, `.tsv`, `.txt`, `.gz`)
 * - Clipboard paste & inline editor
 * - 1-based line-by-line error preview before commit
 * - 1-tap built-in original Japanese (`ja`) starter template
 * - Enable / disable / export / delete installed packs
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CustomPackManagerScreen(
    packs: List<CustomPackCardUi>,
    japaneseTemplateJson: String,
    onBack: () -> Unit,
    onParsePreview: suspend (rawBytes: ByteArray, fileName: String?, packName: String?, targetLang: String) -> CustomPackPreviewUi,
    onCommitImport: suspend (preview: CustomPackPreviewUi, overwriteExisting: Boolean, switchLanguage: Boolean) -> Result<String>,
    onTogglePackEnabled: (packId: String, enabled: Boolean) -> Unit,
    onDeletePack: suspend (packId: String) -> Boolean,
    onExportPackJson: suspend (packId: String) -> String?,
    englishAccent: String = "en-US",
    mutedWordIds: Set<String> = emptySet(),
    onSpeakWord: ((wordId: String, text: String) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboard.current

    var activeTab by remember { mutableStateOf(PackPageTab.INSTALLED) }
    var statusBanner by remember { mutableStateOf<String?>(null) }
    var isErrorBanner by remember { mutableStateOf(false) }

    var packNameInput by remember { mutableStateOf("") }
    var targetLangInput by remember { mutableStateOf("ja") }
    var rawTextInput by remember { mutableStateOf("") }
    var fileNameHint by remember { mutableStateOf<String?>(null) }
    var pendingPreview by remember { mutableStateOf<CustomPackPreviewUi?>(null) }
    var overwriteExisting by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }

    var pendingDelete by remember { mutableStateOf<CustomPackCardUi?>(null) }
    var pendingExportId by remember { mutableStateOf<String?>(null) }
    var previewInstalledPack by remember { mutableStateOf<CustomPackCardUi?>(null) }

    fun notify(msg: String?, error: Boolean = false) {
        statusBanner = msg
        isErrorBanner = error
    }

    val openDoc = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            try {
                val (bytes, name) = withContext(Dispatchers.IO) {
                    val fileName = resolveFileName(context, uri)
                    val stream = context.contentResolver.openInputStream(uri) ?: error("无法打开文件")
                    val data = stream.use {
                        MixReadGzipUtils.readBoundedStream(it, MixReadGzipUtils.DEFAULT_MAX_DECOMPRESSED_BYTES)
                    }
                    data to fileName
                }
                fileNameHint = name
                val preview = onParsePreview(
                    bytes,
                    name,
                    packNameInput.trim().takeIf { it.isNotEmpty() },
                    targetLangInput.trim().ifEmpty { "ja" },
                )
                if (packNameInput.isBlank()) packNameInput = preview.packName
                targetLangInput = preview.targetLanguage
                pendingPreview = preview
                activeTab = PackPageTab.IMPORT
                notify(null)
            } catch (e: Exception) {
                notify("读取失败：${e.message.orEmpty()}", error = true)
            } finally {
                busy = false
            }
        }
    }

    val exportDoc = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        val packId = pendingExportId
        pendingExportId = null
        if (uri == null || packId == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                val json = onExportPackJson(packId) ?: error("词包不存在")
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use {
                        it.write(json.toByteArray(Charsets.UTF_8))
                    } ?: error("无法写入目标文件")
                }
                notify("词包已导出")
            } catch (e: Exception) {
                notify("导出失败：${e.message.orEmpty()}", error = true)
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        // Top bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(MixReadIcons.Back, contentDescription = "返回")
            }
            Text(
                text = "自定义词库与替换规则",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SelectablePillButton(
                text = "已导入 (${packs.size})",
                selected = activeTab == PackPageTab.INSTALLED,
                enabled = !busy,
                modifier = Modifier.weight(1f),
                onClick = {
                    activeTab = PackPageTab.INSTALLED
                    pendingPreview = null
                },
            )
            SelectablePillButton(
                text = "导入",
                selected = activeTab == PackPageTab.IMPORT,
                enabled = !busy,
                modifier = Modifier.weight(1f),
                onClick = { activeTab = PackPageTab.IMPORT },
            )
        }

        statusBanner?.let { msg ->
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                shape = RoundedCornerShape(10.dp),
                color = if (isErrorBanner) MaterialTheme.colorScheme.errorContainer
                else MaterialTheme.colorScheme.primaryContainer,
            ) {
                Text(
                    text = msg,
                    modifier = Modifier.padding(12.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isErrorBanner) MaterialTheme.colorScheme.onErrorContainer
                    else MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (activeTab) {
                PackPageTab.INSTALLED -> {
                    if (packs.isEmpty()) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(1.dp, MixReadTheme.colors.cardBorder),
                        ) {
                            Column(
                                modifier = Modifier.padding(18.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    "尚未导入自定义词包",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Medium,
                                )
                                Text(
                                    "支持 .json / .csv / .tsv / .txt / .gz，或一键导入原创日语入门词库（含假名与安全替换规则）并自动切换。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Button(
                                    enabled = !busy,
                                    modifier = Modifier.fillMaxWidth(),
                                    onClick = {
                                        scope.launch {
                                            busy = true
                                            try {
                                                val preview = onParsePreview(
                                                    japaneseTemplateJson.toByteArray(Charsets.UTF_8),
                                                    "starter-ja.json",
                                                    "日语小说入门",
                                                    "ja",
                                                )
                                                onCommitImport(preview, true, true)
                                                    .onSuccess { msg -> notify(msg) }
                                                    .onFailure { notify(it.message ?: "导入失败", error = true) }
                                            } catch (e: Exception) {
                                                notify("模板导入失败：${e.message.orEmpty()}", error = true)
                                            } finally {
                                                busy = false
                                            }
                                        }
                                    },
                                ) {
                                    Text("一键导入日语（ja）模板")
                                }
                            }
                        }
                    } else {
                        for (pack in packs) {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(1.dp, MixReadTheme.colors.cardBorder),
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text(
                                                text = pack.displayName,
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold,
                                            )
                                            Text(
                                                text = "${pack.languagePair} · ${pack.entryCount} 词条 · ${pack.ruleCount} 规则",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        Switch(
                                            checked = pack.enabled,
                                            onCheckedChange = { onTogglePackEnabled(pack.id, it) },
                                        )
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        TextButton(onClick = { previewInstalledPack = pack }) {
                                            Text("看词")
                                        }
                                        TextButton(onClick = {
                                            pendingExportId = pack.id
                                            exportDoc.launch("${pack.id}.json")
                                        }) {
                                            Text("导出 JSON")
                                        }
                                        TextButton(onClick = {
                                            scope.launch {
                                                val json = onExportPackJson(pack.id) ?: return@launch
                                                clipboard.setClipEntry(
                                                    ClipEntry(ClipData.newPlainText(pack.displayName, json)),
                                                )
                                                notify("已复制「${pack.displayName}」JSON")
                                            }
                                        }) {
                                            Text("复制")
                                        }
                                        TextButton(onClick = { pendingDelete = pack }) {
                                            Text("删除", color = MaterialTheme.colorScheme.error)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                PackPageTab.IMPORT -> {
                    val preview = pendingPreview
                    if (preview != null) {
                        PreviewPanel(
                            preview = preview,
                            overwriteExisting = overwriteExisting,
                            busy = busy,
                            onOverwriteChange = { overwriteExisting = it },
                            onBackEdit = { pendingPreview = null },
                            onConfirm = {
                                scope.launch {
                                    busy = true
                                    try {
                                        onCommitImport(preview, overwriteExisting, true)
                                            .onSuccess { msg ->
                                                notify(msg)
                                                pendingPreview = null
                                                rawTextInput = ""
                                                packNameInput = ""
                                                fileNameHint = null
                                                activeTab = PackPageTab.INSTALLED
                                            }
                                            .onFailure { notify(it.message ?: "导入失败", error = true) }
                                    } finally {
                                        busy = false
                                    }
                                }
                            },
                        )
                    } else {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                modifier = Modifier.weight(1f),
                                enabled = !busy,
                                onClick = {
                                    openDoc.launch(
                                        arrayOf(
                                            "application/json",
                                            "text/csv",
                                            "text/tab-separated-values",
                                            "text/plain",
                                            "application/gzip",
                                            "application/x-gzip",
                                            "*/*",
                                        ),
                                    )
                                },
                            ) {
                                Text("选择文件")
                            }
                            OutlinedButton(
                                modifier = Modifier.weight(1f),
                                enabled = !busy,
                                onClick = {
                                    scope.launch {
                                        val clip = clipboard.getClipEntry()?.clipData
                                            ?.takeIf { it.itemCount > 0 }
                                            ?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                                        if (clip.isBlank()) notify("剪贴板为空", error = true)
                                        else {
                                            rawTextInput = clip
                                            fileNameHint = null
                                            notify("已填入 ${clip.length} 字符")
                                        }
                                    }
                                },
                            ) {
                                Text("粘贴剪贴板")
                            }
                        }

                        OutlinedButton(
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !busy,
                            onClick = {
                                packNameInput = "日语小说入门"
                                targetLangInput = "ja"
                                fileNameHint = "starter-ja.json"
                                rawTextInput = japaneseTemplateJson
                                notify("已填入日语（ja）示例模板，点「解析预览」确认")
                            },
                        ) {
                            Text("填入原创日语（ja）示例模板")
                        }

                        OutlinedTextField(
                            value = packNameInput,
                            onValueChange = { packNameInput = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("词包名称") },
                        )

                        Text("目标语言（BCP-47）", style = MaterialTheme.typography.titleSmall)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            for ((code, label) in MixReadLocaleMapper.presetTargetLanguages) {
                                SelectablePillButton(
                                    text = label,
                                    selected = targetLangInput.equals(code, ignoreCase = true),
                                    onClick = { targetLangInput = code },
                                )
                            }
                        }

                        OutlinedTextField(
                            value = rawTextInput,
                            onValueChange = { rawTextInput = it },
                            modifier = Modifier.fillMaxWidth(),
                            minLines = 6,
                            maxLines = 12,
                            label = { Text("粘贴 JSON v2、CSV/TSV 或纯文本规则") },
                            supportingText = { Text("支持 中文=替换词、中文->替换词、CSV 2/3/4 列，# 开头为注释") },
                        )

                        Button(
                            modifier = Modifier.fillMaxWidth(),
                            enabled = !busy && rawTextInput.isNotBlank(),
                            onClick = {
                                scope.launch {
                                    busy = true
                                    try {
                                        pendingPreview = onParsePreview(
                                            rawTextInput.toByteArray(Charsets.UTF_8),
                                            fileNameHint,
                                            packNameInput.trim().takeIf { it.isNotEmpty() },
                                            targetLangInput.trim().ifEmpty { "ja" },
                                        )
                                        notify(null)
                                    } catch (e: Exception) {
                                        notify("解析失败：${e.message.orEmpty()}", error = true)
                                    } finally {
                                        busy = false
                                    }
                                }
                            },
                        ) {
                            Text("解析预览")
                        }
                    }
                }
            }
            Spacer(Modifier.height(48.dp))
        }
    }

    previewInstalledPack?.let { pack ->
        MixReadPackPreviewSheet(
            packId = pack.id,
            displayName = pack.displayName,
            isBuiltIn = false,
            vocabFloorTier = 1,
            vocabCeilingTier = 6,
            englishAccent = englishAccent,
            mutedWordIds = mutedWordIds,
            onSpeakWord = { wordId, text -> onSpeakWord?.invoke(wordId, text) },
            onDismiss = { previewInstalledPack = null },
        )
    }

    pendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("删除词包") },
            text = { Text("确定删除「${target.displayName}」？已有学习记录会继续保留。") },
            confirmButton = {
                TextButton(onClick = {
                    pendingDelete = null
                    scope.launch {
                        onDeletePack(target.id)
                        notify("已删除「${target.displayName}」")
                    }
                }) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("取消") }
            },
        )
    }
}

@Composable
private fun PreviewPanel(
    preview: CustomPackPreviewUi,
    overwriteExisting: Boolean,
    busy: Boolean,
    onOverwriteChange: (Boolean) -> Unit,
    onBackEdit: () -> Unit,
    onConfirm: () -> Unit,
) {
    var errorsExpanded by remember(preview) { mutableStateOf(preview.errors.isNotEmpty()) }
    val validTotal = preview.entryCount + preview.ruleCount

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MixReadTheme.colors.cardBorder),
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = "识别格式：${preview.detectedFormatLabel} · ${preview.sourceLanguage} → ${preview.targetLanguage}",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = "词包：${preview.packName}（ID: ${preview.packId}）",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = "有效词条 ${preview.entryCount} · 规则 ${preview.ruleCount} · 跳过 ${preview.skippedLines} 行",
                style = MaterialTheme.typography.bodyMedium,
            )
            preview.warnings.forEach { warn ->
                Text("提示：$warn", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
        }
    }

    if (preview.packIdConflict) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SelectablePillButton(
                text = "覆盖更新旧包",
                selected = overwriteExisting,
                modifier = Modifier.weight(1f),
                onClick = { onOverwriteChange(true) },
            )
            SelectablePillButton(
                text = "另存为新包",
                selected = !overwriteExisting,
                modifier = Modifier.weight(1f),
                onClick = { onOverwriteChange(false) },
            )
        }
    }

    if (preview.errors.isNotEmpty()) {
        Row(
            modifier = Modifier.fillMaxWidth().clickable { errorsExpanded = !errorsExpanded },
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "跳过 ${preview.errors.size} 行错误数据",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.error,
            )
            Text(if (errorsExpanded) "收起" else "展开", style = MaterialTheme.typography.labelMedium)
        }
        AnimatedVisibility(errorsExpanded) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                preview.errors.take(30).forEach { err ->
                    Text(
                        text = if (err.line > 0) "第 ${err.line} 行：${err.reason}" else err.reason,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (preview.errors.size > 30) {
                    Text(
                        text = "…其余 ${preview.errors.size - 30} 条已折叠",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }

    if (preview.sampleLines.isNotEmpty()) {
        Text("预览前 ${preview.sampleLines.size} 条", style = MaterialTheme.typography.titleSmall)
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MixReadTheme.colors.cardBorder),
        ) {
            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                preview.sampleLines.forEachIndexed { idx, line ->
                    Text(line, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (idx < preview.sampleLines.lastIndex) {
                        HorizontalDivider(color = MixReadTheme.colors.subtleDivider)
                    }
                }
            }
        }
    }

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(modifier = Modifier.weight(1f), enabled = !busy, onClick = onBackEdit) {
            Text("返回修改")
        }
        Button(modifier = Modifier.weight(1f), enabled = !busy && validTotal > 0, onClick = onConfirm) {
            Text("确认导入")
        }
    }
}

private fun resolveFileName(context: Context, uri: Uri): String? =
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
    }.getOrNull() ?: uri.lastPathSegment
