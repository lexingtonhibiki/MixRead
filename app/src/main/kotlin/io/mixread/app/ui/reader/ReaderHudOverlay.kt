package io.mixread.app.ui.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.mixread.app.ui.icons.MixReadIcons

/**
 * Clean, distraction-free reader HUD overlay.
 * - Single-row top bar: Back, Chapter Title, Bookmark, Learning Summary, TOC.
 * - Lightweight bottom bar: 目录, 混读, 日/夜, 排版护眼, 听书.
 * - Strictly NO persistent bottom tip banner covering the last line of text.
 */
@Composable
fun ReaderHudOverlay(
    state: ReaderHudUiState,
    onBack: () -> Unit,
    onToggleBookmark: () -> Unit,
    onOpenSummary: () -> Unit,
    onOpenToc: () -> Unit,
    onOpenMixRead: () -> Unit,
    onToggleDayNight: () -> Unit,
    onOpenStyleAndEyeCare: () -> Unit,
    onToggleSpeech: () -> Unit,
    onDismiss: () -> Unit,
    invitationBannerSlot: @Composable () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val barBg = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.96f)
    val contentColor = MaterialTheme.colorScheme.onSurface

    Box(modifier = modifier.fillMaxSize()) {
        // Loading / error feedback only when no content is ready
        if (state.loading) {
            Box(
                modifier = Modifier
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(14.dp))
                    .background(barBg)
                    .padding(horizontal = 20.dp, vertical = 14.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.2.dp)
                    Text(
                        text = "正在加载章节…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = contentColor,
                    )
                }
            }
        } else if (state.errorMessage != null) {
            Surface(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 28.dp),
                shape = RoundedCornerShape(14.dp),
                color = barBg,
                tonalElevation = 3.dp,
            ) {
                Text(
                    text = state.errorMessage,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(16.dp),
                )
            }
        }

        // Tap-outside scrim to close HUD cleanly when visible
        if (state.visible) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = null,
                        indication = null,
                        onClick = onDismiss,
                    ),
            )
        }

        // Single-row Top Bar
        AnimatedVisibility(
            visible = state.visible,
            enter = fadeIn() + slideInVertically { -it },
            exit = fadeOut() + slideOutVertically { -it },
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            Surface(
                color = barBg,
                tonalElevation = 2.dp,
                shadowElevation = 4.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    ),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(
                            WindowInsets.safeDrawing.only(
                                WindowInsetsSides.Top + WindowInsetsSides.Horizontal,
                            ),
                        )
                        .height(52.dp)
                        .padding(start = 0.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier
                            .width(56.dp)
                            .fillMaxHeight(),
                    ) {
                        Icon(
                            imageVector = MixReadIcons.Back,
                            contentDescription = "返回书架",
                            tint = contentColor,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 4.dp),
                    ) {
                        Text(
                            text = state.chapterTitle.ifBlank { state.bookTitle.ifBlank { "阅读" } },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = contentColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(onClick = onToggleBookmark) {
                        Icon(
                            imageVector = MixReadIcons.Bookmark,
                            contentDescription = if (state.isBookmarked) "取消书签" else "添加书签",
                            tint = if (state.isBookmarked) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                contentColor
                            },
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    IconButton(onClick = onOpenSummary) {
                        Icon(
                            imageVector = MixReadIcons.Sparkle,
                            contentDescription = "学习小结",
                            tint = contentColor,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    IconButton(onClick = onOpenToc) {
                        Icon(
                            imageVector = MixReadIcons.ListView,
                            contentDescription = "目录",
                            tint = contentColor,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }

        // Optional lightweight 40dp bookmark-ribbon review invitation slot (only when HUD is hidden)
        if (!state.visible) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .windowInsetsPadding(
                        WindowInsets.safeDrawing.only(
                            WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal,
                        ),
                    )
                    .padding(bottom = 26.dp, start = 16.dp, end = 16.dp),
            ) {
                invitationBannerSlot()
            }
        }

        // Lightweight Bottom Bar (5 actions)
        AnimatedVisibility(
            visible = state.visible,
            enter = fadeIn() + slideInVertically { it },
            exit = fadeOut() + slideOutVertically { it },
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            Surface(
                color = barBg,
                tonalElevation = 2.dp,
                shadowElevation = 6.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                    ),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(
                            WindowInsets.safeDrawing.only(
                                WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal,
                            ),
                        )
                        .padding(top = 6.dp, bottom = 6.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (state.totalChapters > 0) {
                                "第 ${state.chapterIndex + 1} / ${state.totalChapters} 章"
                            } else {
                                state.bookTitle
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "${state.pageIndex + 1} / ${state.totalPagesInChapter.coerceAtLeast(1)} 页",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceAround,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        BottomHudAction(
                            icon = MixReadIcons.ListView,
                            label = "目录",
                            active = false,
                            onClick = onOpenToc,
                        )
                        BottomHudAction(
                            icon = MixReadIcons.Learning,
                            label = if (state.mixReadEnabled) "混读·${state.mixReadDensityLabel}" else "混读",
                            active = state.mixReadEnabled,
                            onClick = onOpenMixRead,
                        )
                        BottomHudAction(
                            icon = if (state.isDark) MixReadIcons.Sun else MixReadIcons.Moon,
                            label = if (state.isDark) "日间" else "夜间",
                            active = state.isDark,
                            onClick = onToggleDayNight,
                        )
                        BottomHudAction(
                            icon = MixReadIcons.EyeCare,
                            label = "排版护眼",
                            active = false,
                            onClick = onOpenStyleAndEyeCare,
                        )
                        BottomHudAction(
                            icon = MixReadIcons.VolumeUp,
                            label = if (state.isSpeaking) "停止" else "听书",
                            active = state.isSpeaking,
                            onClick = onToggleSpeech,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BottomHudAction(
    icon: ImageVector,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    val tint = if (active) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(28.dp)
                .clip(CircleShape)
                .background(
                    if (active) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                    else Color.Transparent,
                ),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = tint,
                modifier = Modifier.size(19.dp),
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = tint,
            maxLines = 1,
            softWrap = false,
        )
    }
}
