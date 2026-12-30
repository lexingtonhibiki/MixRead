package io.mixread.app.ui.sources

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.mixread.app.data.db.BookSourceEntity
import io.mixread.app.data.db.PurifyRuleEntity
import io.mixread.app.ui.icons.MixReadIcons
import io.mixread.app.ui.mixread.SelectablePillButton
import io.mixread.app.ui.theme.MixReadTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * Book source management supporting 1-tap import of Legado 2,380-source JSON,
 * search/group filtering, enable/disable, delete, and restoring the 4 built-in public classics.
 */
@Composable
fun SourceManageScreen(
    sources: List<BookSourceEntity>,
    onBack: () -> Unit,
    onImportJsonText: suspend (String) -> Result<String>,
    onToggleEnabled: (url: String, enabled: Boolean) -> Unit,
    onDeleteSource: (url: String) -> Unit,
    onRestoreBuiltInClassics: suspend () -> String,
    onAutoDetectFromUrl: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()

    var query by remember { mutableStateOf("") }
    var selectedGroup by remember { mutableStateOf("全部") }
    var statusText by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var showDetectUrlDialog by remember { mutableStateOf(false) }

    val groups = remember(sources) {
        val set = linkedSetOf("全部")
        sources.mapNotNull { it.bookSourceGroup?.trim()?.takeIf(String::isNotEmpty) }.sorted().forEach(set::add)
        set.take(12)
    }

    val filtered = remember(sources, query, selectedGroup) {
        val q = query.trim().lowercase(Locale.ROOT)
        sources.filter { src ->
            val groupOk = selectedGroup == "全部" || src.bookSourceGroup?.contains(selectedGroup) == true
            val qOk = q.isEmpty() ||
                src.bookSourceName.lowercase(Locale.ROOT).contains(q) ||
                src.bookSourceUrl.lowercase(Locale.ROOT).contains(q)
            groupOk && qOk
        }
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            statusText = "正在解析并导入书源 JSON…"
            try {
                val jsonText = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { it.bufferedReader(Charsets.UTF_8).readText() }
                        ?: error("无法读取所选文件")
                }
                onImportJsonText(jsonText)
                    .onSuccess { statusText = it }
                    .onFailure { statusText = "导入失败：${it.message.orEmpty()}" }
            } catch (e: Exception) {
                statusText = "读取失败：${e.message.orEmpty()}"
            } finally {
                busy = false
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
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) { Icon(MixReadIcons.Back, contentDescription = "返回") }
            Text(
                text = "书源管理 (${sources.size})",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                enabled = !busy,
                onClick = { importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
            ) {
                Text("导入 JSON")
            }
        }

        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = { Text("搜索书源名称或域名") },
                leadingIcon = { Icon(MixReadIcons.Search, contentDescription = null) },
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        scope.launch {
                            busy = true
                            statusText = onRestoreBuiltInClassics()
                            busy = false
                        }
                    },
                ) {
                    Text("恢复 4 本内置名著", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                OutlinedButton(
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                    onClick = { showDetectUrlDialog = true },
                ) {
                    Text("从网址探测书源", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (groups.size > 1) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    groups.forEach { g ->
                        SelectablePillButton(
                            text = g,
                            selected = selectedGroup == g,
                            onClick = { selectedGroup = g },
                        )
                    }
                }
            }
            statusText?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(filtered, key = { it.bookSourceUrl }) { src ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MixReadTheme.colors.cardBorder),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = src.bookSourceName,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = buildString {
                                    src.bookSourceGroup?.takeIf { it.isNotBlank() }?.let { append(it).append(" · ") }
                                    append(src.bookSourceUrl)
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Switch(
                            checked = src.enabled,
                            onCheckedChange = { onToggleEnabled(src.bookSourceUrl, it) },
                        )
                        IconButton(onClick = { onDeleteSource(src.bookSourceUrl) }) {
                            Icon(MixReadIcons.Delete, contentDescription = "删除书源")
                        }
                    }
                }
            }
            item { Spacer(Modifier.height(64.dp)) }
        }
    }

    if (showDetectUrlDialog) {
        var urlInput by remember { mutableStateOf("") }
        val normalized = remember(urlInput) {
            val trimmed = urlInput.trim()
            val match = Regex("""https?://[^\s<>"'\]）)]+""", RegexOption.IGNORE_CASE).find(trimmed)?.value
            when {
                match != null -> match
                trimmed.isNotEmpty() && !trimmed.contains(' ') && trimmed.contains('.') -> "https://$trimmed"
                else -> trimmed
            }
        }
        val valid = normalized.startsWith("http://", ignoreCase = true) ||
            normalized.startsWith("https://", ignoreCase = true)

        AlertDialog(
            onDismissRequest = { showDetectUrlDialog = false },
            title = { Text("从网址探测书源") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = urlInput,
                        onValueChange = { urlInput = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = false,
                        maxLines = 3,
                        label = { Text("小说目录页或任意章节页网址") },
                        placeholder = { Text("https://...") },
                        supportingText = {
                            Text("粘贴小说目录页或任意章节页，将自动识别书源、导入全部章节并直接打开阅读")
                        },
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(
                            onClick = {
                                scope.launch {
                                    val clip = clipboard.getClipEntry()?.clipData
                                        ?.takeIf { it.itemCount > 0 }
                                        ?.getItemAt(0)
                                        ?.coerceToText(context)
                                        ?.toString()
                                        .orEmpty()
                                        .trim()
                                    if (clip.isNotEmpty()) {
                                        urlInput = clip
                                    }
                                }
                            },
                        ) {
                            Text("粘贴剪贴板")
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = valid,
                    onClick = {
                        showDetectUrlDialog = false
                        statusText = "正在探测书源：$normalized"
                        onAutoDetectFromUrl?.invoke(normalized)
                    },
                ) {
                    Text("开始探测")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDetectUrlDialog = false }) { Text("取消") }
            },
        )
    }
}

/**
 * Simple content purification / replacement rules screen (advertisements, watermarks, typos).
 */
@Composable
fun PurifyRuleManageScreen(
    rules: List<PurifyRuleEntity>,
    onBack: () -> Unit,
    onAddRule: (name: String, pattern: String, replacement: String, isRegex: Boolean) -> Unit,
    onToggleEnabled: (id: Long, enabled: Boolean) -> Unit,
    onDeleteRule: (id: Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    var showAddDialog by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) { Icon(MixReadIcons.Back, contentDescription = "返回") }
            Text(
                text = "正文净化规则 (${rules.size})",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = { showAddDialog = true }) {
                Icon(MixReadIcons.Add, contentDescription = "新增规则")
            }
        }

        if (rules.isEmpty()) {
            Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("暂无净化规则", style = MaterialTheme.typography.titleMedium)
                Text(
                    "可添加字面或正则替换规则，自动清理章节中的广告、网址或水印。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(onClick = { showAddDialog = true }) { Text("新增第一条规则") }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(rules, key = { it.id }) { rule ->
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MixReadTheme.colors.cardBorder),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(rule.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                                Text(
                                    text = "${if (rule.isRegex) "[正则] " else ""}${rule.pattern} → ${rule.replacement.ifEmpty { "（删除）" }}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Switch(
                                checked = rule.enabled,
                                onCheckedChange = { onToggleEnabled(rule.id, it) },
                            )
                            IconButton(onClick = { onDeleteRule(rule.id) }) {
                                Icon(MixReadIcons.Delete, contentDescription = "删除")
                            }
                        }
                    }
                }
                item { Spacer(Modifier.height(64.dp)) }
            }
        }
    }

    if (showAddDialog) {
        var name by remember { mutableStateOf("") }
        var pattern by remember { mutableStateOf("") }
        var replacement by remember { mutableStateOf("") }
        var isRegex by remember { mutableStateOf(false) }

        val regexInvalid = isRegex && pattern.isNotEmpty() && runCatching { Regex(pattern) }.isFailure

        AlertDialog(
            onDismissRequest = { showAddDialog = false },
            title = { Text("新增净化规则") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        singleLine = true,
                        label = { Text("规则名称") },
                    )
                    OutlinedTextField(
                        value = pattern,
                        onValueChange = { pattern = it },
                        singleLine = true,
                        isError = regexInvalid,
                        label = { Text("匹配文本或正则") },
                        supportingText = if (regexInvalid) {
                            { Text("正则表达式语法无效") }
                        } else {
                            null
                        },
                    )
                    OutlinedTextField(
                        value = replacement,
                        onValueChange = { replacement = it },
                        singleLine = true,
                        label = { Text("替换为（留空即删除）") },
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("使用正则表达式", style = MaterialTheme.typography.bodyMedium)
                        Switch(checked = isRegex, onCheckedChange = { isRegex = it })
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = name.isNotBlank() && pattern.isNotBlank() && !regexInvalid,
                    onClick = {
                        onAddRule(name.trim(), pattern, replacement, isRegex)
                        showAddDialog = false
                    },
                ) {
                    Text("保存")
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddDialog = false }) { Text("取消") }
            },
        )
    }
}
