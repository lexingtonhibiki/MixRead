package io.mixread.app.ui.reader

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.mixread.app.data.prefs.MixReadPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

private const val MIN_KELVIN = 2700
private const val MAX_KELVIN = 6500
private const val KELVIN_SPAN = (MAX_KELVIN - MIN_KELVIN).toFloat()

/**
 * Pure Material 3 typography, page-turn mode, background preset, and live color-temperature sheet.
 * - Preset tiles are strictly >= 56dp wide with single-line centered labels so "MixRead" never wraps.
 * - Eye-care slider adjusts display color temperature only (never touches brightness or themes).
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ReaderStyleSheet(
    state: ReaderStyleUiState,
    onDismiss: () -> Unit,
    onFontSizeChange: (Float) -> Unit,
    onLineSpacingChange: (Float) -> Unit,
    onTurnModeChange: (ReaderTurnMode) -> Unit,
    onPresetSelected: (ReaderPaperPreset) -> Unit,
    onEyeCareEnabledChange: (Boolean) -> Unit,
    onEyeCareKelvinPreview: (Int?) -> Unit,
    onEyeCareKelvinCommit: (Int) -> Unit,
    onTokenItalicChange: (Boolean) -> Unit = {},
    onLeftHandModeChange: (Boolean) -> Unit = {},
    onSwipeUpActionChange: (ReaderSwipeAction) -> Unit = {},
    onSwipeDownActionChange: (ReaderSwipeAction) -> Unit = {},
    eyeCareSheetModifier: Modifier = Modifier,
    effectiveEyeCareKelvin: Int? = null,
    eyeRestEnabled: Boolean = true,
    eyeRestIntervalMinutes: Int = MixReadPrefs.DEFAULT_EYE_REST_INTERVAL_MINUTES,
    eyeRestVibrate: Boolean = true,
    todaySkips: Int = 0,
    onEyeRestEnabledChange: (Boolean) -> Unit = {},
    onEyeRestIntervalChange: (Int) -> Unit = {},
    onEyeRestVibrateChange: (Boolean) -> Unit = {},
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var draggingKelvin by remember { mutableStateOf(false) }
    var localKelvin by remember { mutableIntStateOf(state.eyeCareKelvin.coerceIn(MIN_KELVIN, MAX_KELVIN)) }
    var gestureExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(state.eyeCareKelvin, draggingKelvin) {
        if (!draggingKelvin) {
            localKelvin = state.eyeCareKelvin.coerceIn(MIN_KELVIN, MAX_KELVIN)
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            onEyeCareKelvinPreview(null)
        }
    }

    val displayedKelvin = if (draggingKelvin) localKelvin else state.eyeCareKelvin.coerceIn(MIN_KELVIN, MAX_KELVIN)
    val warmthSliderValue = (MAX_KELVIN - displayedKelvin).toFloat().coerceIn(0f, KELVIN_SPAN)
    val scrollState = rememberScrollState()
    val warmSheetContainerColor = MaterialTheme.colorScheme.surfaceContainerLow
        .applyEyeCareTint(effectiveEyeCareKelvin)
    val maxSheetHeight = (LocalConfiguration.current.screenHeightDp * 0.84f).dp

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = warmSheetContainerColor,
        dragHandle = null,
        contentWindowInsets = { WindowInsets(0) },
    ) {
        // Keep eyeCareSheetModifier strictly on a bounded non-scrolling node (never on the
        // verticalScroll node) so RenderEffect / Offscreen layers never reallocate or flicker
        // during scrolling, and place it before background() so the opaque surface is tinted.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = maxSheetHeight)
                .then(eyeCareSheetModifier)
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .navigationBarsPadding(),
        ) {
            // Pinned compact header (never scrolls away or jams under the status bar)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .size(width = 36.dp, height = 4.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)),
                )

                Text(
                    text = "排版与护眼",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            // Inner scrolling container — no eyeCareSheetModifier on the scrolling node, and
            // stretch overscroll disabled so downward drag hands off cleanly to ModalBottomSheet.
            CompositionLocalProvider(LocalOverscrollFactory provides null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .clipToBounds()
                        .verticalScroll(scrollState, overscrollEffect = null)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {

            // Font size & Line spacing steppers
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                StepperCard(
                    title = "字号",
                    valueLabel = "${state.fontSizeSp.roundToInt()}",
                    onDecrement = { onFontSizeChange((state.fontSizeSp - 1f).coerceAtLeast(12f)) },
                    onIncrement = { onFontSizeChange((state.fontSizeSp + 1f).coerceAtMost(32f)) },
                    modifier = Modifier.weight(1f),
                )
                StepperCard(
                    title = "行距",
                    valueLabel = String.format("%.1f", state.lineSpacingMultiplier),
                    onDecrement = {
                        onLineSpacingChange(
                            (((state.lineSpacingMultiplier - 0.1f) * 10f).roundToInt() / 10f)
                                .coerceAtLeast(1.1f),
                        )
                    },
                    onIncrement = {
                        onLineSpacingChange(
                            (((state.lineSpacingMultiplier + 0.1f) * 10f).roundToInt() / 10f)
                                .coerceAtMost(2.4f),
                        )
                    },
                    modifier = Modifier.weight(1f),
                )
            }

            // Light italic toggle for replaced foreign words
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "英文轻斜体",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "开启后外文词呈轻斜体以区分中文，关闭则直立正体",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = state.tokenItalic,
                    onCheckedChange = onTokenItalicChange,
                )
            }

            // 4 Page-turn modes
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "翻页方式",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ReaderTurnMode.entries.forEach { mode ->
                        val selected = mode == state.turnMode
                        Surface(
                            onClick = { onTurnModeChange(mode) },
                            shape = RoundedCornerShape(10.dp),
                            color = if (selected) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                            border = if (selected) {
                                BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
                            } else null,
                            modifier = Modifier.weight(1f).height(40.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = mode.label,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    },
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }
            }

            // Solid paper color and OLED pure black presets (>= 64dp single-line cards!)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = if (state.isDark) "夜间纸色" else "日间纸色",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(end = 4.dp),
                ) {
                    items(ReaderPaperPresets.defaultSolidPresets, key = { it.id }) { preset ->
                        PaperPresetCard(
                            preset = preset,
                            isDark = state.isDark,
                            selected = preset.id == state.selectedPresetId,
                            onClick = { onPresetSelected(preset) },
                        )
                    }
                    if (ReaderPaperPresets.assetBackgrounds.isNotEmpty()) {
                        items(ReaderPaperPresets.assetBackgrounds, key = { it.id }) { preset ->
                            PaperPresetCard(
                                preset = preset,
                                isDark = state.isDark,
                                selected = preset.id == state.selectedPresetId,
                                onClick = { onPresetSelected(preset) },
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            // Pure color-temperature eye-care control
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "护眼色温",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "仅调节显示色温，不修改亮度与主题配色",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        text = "${displayedKelvin}K",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = if (state.eyeCareEnabled || draggingKelvin) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                    TextButton(
                        onClick = {
                            draggingKelvin = false
                            localKelvin = MAX_KELVIN
                            onEyeCareKelvinPreview(null)
                            onEyeCareKelvinCommit(MAX_KELVIN)
                        },
                        enabled = displayedKelvin < MAX_KELVIN,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Text("重置")
                    }
                    Switch(
                        checked = state.eyeCareEnabled,
                        onCheckedChange = { checked ->
                            if (!checked) {
                                draggingKelvin = false
                                onEyeCareKelvinPreview(null)
                            }
                            onEyeCareEnabledChange(checked)
                        },
                    )
                }

                Slider(
                    value = warmthSliderValue,
                    valueRange = 0f..KELVIN_SPAN,
                    onValueChange = { warmth ->
                        val nextKelvin = (MAX_KELVIN - warmth.roundToInt()).coerceIn(MIN_KELVIN, MAX_KELVIN)
                        draggingKelvin = true
                        localKelvin = nextKelvin
                        onEyeCareKelvinPreview(nextKelvin)
                    },
                    onValueChangeFinished = {
                        val target = localKelvin
                        draggingKelvin = false
                        if (!state.eyeCareEnabled && target < MAX_KELVIN) {
                            onEyeCareEnabledChange(true)
                        }
                        onEyeCareKelvinCommit(target)
                    },
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "6500K 标准",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = "2700K 暖琥珀",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ReaderEyeCarePreset.entries.forEach { preset ->
                        val selected = (state.eyeCareEnabled || draggingKelvin) &&
                            abs(displayedKelvin - preset.kelvin) <= 25
                        FilterChip(
                            selected = selected,
                            onClick = {
                                draggingKelvin = false
                                localKelvin = preset.kelvin
                                if (!state.eyeCareEnabled && preset.kelvin < MAX_KELVIN) {
                                    onEyeCareEnabledChange(true)
                                }
                                onEyeCareKelvinCommit(preset.kelvin)
                            },
                            label = {
                                Text(
                                    text = "${preset.label} ${preset.kelvin}K",
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            },
                        )
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            // Boundary-deferred eye-rest reminder controls
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "护眼小憩提醒（翻页间歇）",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "翻页或滚动边界温和插入护眼页，绝不中途弹窗",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = eyeRestEnabled,
                        onCheckedChange = onEyeRestEnabledChange,
                    )
                }

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    MixReadPrefs.EYE_REST_INTERVAL_CHOICES.forEach { minutes ->
                        FilterChip(
                            selected = eyeRestIntervalMinutes == minutes,
                            enabled = eyeRestEnabled,
                            onClick = { onEyeRestIntervalChange(minutes) },
                            label = {
                                Text(
                                    text = "$minutes 分",
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            },
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "到期轻振动提示",
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (eyeRestEnabled) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.weight(1f),
                    )
                    Switch(
                        checked = eyeRestVibrate,
                        enabled = eyeRestEnabled,
                        onCheckedChange = onEyeRestVibrateChange,
                    )
                }

                Text(
                    text = "今日已跳过 ${todaySkips.coerceAtLeast(0)} 次",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

            // Collapsible gesture & one-hand grip customization
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { gestureExpanded = !gestureExpanded }
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "手势与握持",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        val gripLabel = if (state.leftHandMode) "左手" else "右手"
                        Text(
                            text = "$gripLabel · 上滑${state.swipeUpAction.label} · 下滑${state.swipeDownAction.label}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = if (gestureExpanded) "收起" else "设置",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                if (gestureExpanded) {
                    Text(
                        text = "单手握持点击",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val gripOptions = listOf(
                            false to "右手（左上一页 · 右下一页）",
                            true to "左手模式（左下一页 · 右上一页）",
                        )
                        for ((isLeft, label) in gripOptions) {
                            val selected = state.leftHandMode == isLeft
                            Surface(
                                onClick = { onLeftHandModeChange(isLeft) },
                                shape = RoundedCornerShape(10.dp),
                                color = if (selected) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHigh
                                },
                                border = if (selected) {
                                    BorderStroke(1.dp, MaterialTheme.colorScheme.primary)
                                } else null,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(
                                    text = label,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
                                    style = MaterialTheme.typography.labelMedium,
                                    textAlign = TextAlign.Center,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    },
                                    maxLines = 2,
                                )
                            }
                        }
                    }

                    Text(
                        text = "上滑手势",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ReaderSwipeAction.entries.forEach { action ->
                            FilterChip(
                                selected = state.swipeUpAction == action,
                                onClick = { onSwipeUpActionChange(action) },
                                label = { Text(action.label, maxLines = 1, softWrap = false) },
                            )
                        }
                    }

                    Text(
                        text = "下滑手势",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ReaderSwipeAction.entries.forEach { action ->
                            FilterChip(
                                selected = state.swipeDownAction == action,
                                onClick = { onSwipeDownActionChange(action) },
                                label = { Text(action.label, maxLines = 1, softWrap = false) },
                            )
                        }
                    }

                    if (state.turnMode == ReaderTurnMode.SCROLL) {
                        Text(
                            text = "当前为滚动模式，上下滑用于连续滚动；切覆盖/平移/仿真后生效",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }

                    Spacer(Modifier.height(8.dp))
                }
            }
        }
    }
}

@Composable
private fun StepperCard(
    title: String,
    valueLabel: String,
    onDecrement: () -> Unit,
    onIncrement: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.height(48.dp),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                SmallStepButton(label = "−", onClick = onDecrement)
                Text(
                    text = valueLabel,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
                SmallStepButton(label = "+", onClick = onIncrement)
            }
        }
    }
}

@Composable
private fun SmallStepButton(
    label: String,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.size(30.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
private fun PaperPresetCard(
    preset: ReaderPaperPreset,
    isDark: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val bgColor = Color(if (isDark) preset.bgArgbNight else preset.bgArgbDay)
    val textColor = Color(if (isDark) preset.textArgbNight else preset.textArgbDay)
    val borderColor = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
    }
    val assetThumb = rememberAssetThumbnail(preset.bgAssetPath)

    // Strictly >= 64dp wide with 4dp horizontal padding (56dp inner width) and single-line text
    // so "MixRead", "OLED 黑", and every preset label render cleanly without mid-word wrapping.
    Box(
        modifier = Modifier
            .width(64.dp)
            .height(58.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(bgColor)
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = borderColor,
                shape = RoundedCornerShape(10.dp),
            )
            .clickable(onClick = onClick),
    ) {
        if (assetThumb != null) {
            Image(
                bitmap = assetThumb.asImageBitmap(),
                contentDescription = preset.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        if (isDark) Color.Black.copy(alpha = 0.45f) else Color.White.copy(alpha = 0.25f),
                    ),
            )
        }
        Text(
            text = preset.name,
            style = MaterialTheme.typography.labelSmall,
            color = if (assetThumb != null && isDark) Color.White else textColor,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            textAlign = TextAlign.Center,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
        )
        if (selected) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 5.dp)
                    .size(width = 16.dp, height = 3.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary),
            )
        }
    }
}

@Composable
private fun rememberAssetThumbnail(assetPath: String?): Bitmap? {
    val context = LocalContext.current
    val state by produceState<Bitmap?>(initialValue = null, key1 = assetPath) {
        value = if (assetPath == null) {
            null
        } else {
            withContext(Dispatchers.IO) {
                runCatching {
                    val opts = BitmapFactory.Options().apply { inSampleSize = 8 }
                    context.assets.open(assetPath).use { input ->
                        BitmapFactory.decodeStream(input, null, opts)
                    }
                }.getOrNull()
            }
        }
    }
    return state
}
