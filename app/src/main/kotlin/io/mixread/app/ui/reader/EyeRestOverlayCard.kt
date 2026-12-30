package io.mixread.app.ui.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import io.mixread.app.ui.icons.MixReadIcons
import io.mixread.app.ui.theme.MixReadTheme

@Immutable
data class EyeRestOverlayUi(
    val tipTitle: String,
    val tipGuidance: String,
    val isRestingCountdown: Boolean,
    val remainingSec: Int,
    val totalSec: Int,
    val showEncouragement: Boolean,
    val skipsToday: Int,
    val todayReadMinutes: Int,
    val appSessionMinutes: Int,
    val streakDays: Int,
    val todayEncounteredWords: Int,
)

/**
 * Calm, editorial sage-tinted interleaf card shown strictly at natural page boundaries.
 * - Never interrupts mid-page; never uses harsh modal framing.
 * - Encouragement statistics appear strictly when [EyeRestOverlayUi.showEncouragement] is `true`
 *   (i.e. countdown reached zero, matching `EyeRestFsm.encouragement_only_after_countdown_zero`).
 */
@Composable
fun EyeRestOverlayCard(
    ui: EyeRestOverlayUi?,
    onStartRest: () -> Unit,
    onSkip: () -> Unit,
    onResume: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AnimatedVisibility(
        visible = ui != null,
        enter = fadeIn(animationSpec = tween(240)),
        exit = fadeOut(animationSpec = tween(180)),
        modifier = modifier,
    ) {
        val current = ui ?: return@AnimatedVisibility
        val ext = MixReadTheme.colors
        val backdropColor = if (ext.isDark) {
            Color(0xEE070C09)
        } else {
            Color(0xF0EDF3EC)
        }
        val cardSurfaceColor = if (ext.isDark) {
            Color(0xFF101713)
        } else {
            Color(0xFFF4F8F3)
        }
        val cardBorderColor = if (ext.isDark) {
            Color(0xFF283A30)
        } else {
            Color(0xFFC8DACB)
        }
        val statsSurfaceColor = if (ext.isDark) {
            Color(0xFF16201A)
        } else {
            Color(0xFFEAF2EA)
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(backdropColor)
                .statusBarsPadding()
                .navigationBarsPadding()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .padding(horizontal = 22.dp, vertical = 20.dp),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                modifier = Modifier
                    .widthIn(max = 420.dp)
                    .fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                color = cardSurfaceColor,
                contentColor = MaterialTheme.colorScheme.onSurface,
                border = BorderStroke(1.dp, cardBorderColor),
                shadowElevation = 2.dp,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 24.dp, vertical = 26.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    if (!current.showEncouragement) {
                        EyeRestCountdownContent(
                            ui = current,
                            onStartRest = onStartRest,
                            onSkip = onSkip,
                        )
                    } else {
                        EyeRestEncouragementContent(
                            ui = current,
                            statsSurfaceColor = statsSurfaceColor,
                            statsBorderColor = cardBorderColor,
                            onResume = onResume,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EyeRestCountdownContent(
    ui: EyeRestOverlayUi,
    onStartRest: () -> Unit,
    onSkip: () -> Unit,
) {
    val ext = MixReadTheme.colors

    // Calm editorial badge
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = ext.accentSoft,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = MixReadIcons.EyeCare,
                contentDescription = null,
                tint = ext.accentText,
                modifier = Modifier.size(15.dp),
            )
            Text(
                text = "护眼小憩间页",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                color = ext.accentText,
            )
        }
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = ui.tipTitle,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = ui.tipGuidance,
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    Spacer(Modifier.height(2.dp))

    BreathingCountdownRing(
        remainingSec = ui.remainingSec.coerceAtLeast(0),
        totalSec = ui.totalSec.coerceAtLeast(1),
        isRestingCountdown = ui.isRestingCountdown,
    )

    Spacer(Modifier.height(2.dp))

    if (!ui.isRestingCountdown) {
        Button(
            onClick = onStartRest,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
        ) {
            Text(
                text = "开始 ${ui.totalSec} 秒小憩",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
        }
    } else {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = ext.accentSoft.copy(alpha = 0.72f),
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    text = "远眺放松中…",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                    color = ext.accentText,
                )
            }
        }
    }

    TextButton(
        onClick = onSkip,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            text = "跳过这一次（今日已跳过 ${ui.skipsToday.coerceAtLeast(0)} 次）",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun BreathingCountdownRing(
    remainingSec: Int,
    totalSec: Int,
    isRestingCountdown: Boolean,
) {
    val primaryColor = MaterialTheme.colorScheme.primary
    val trackColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.14f)
    val haloColor = MixReadTheme.colors.accentSoft

    val targetFraction = (remainingSec.toFloat() / totalSec.toFloat()).coerceIn(0f, 1f)
    val animatedFraction by animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing),
        label = "eyeRestCountdownFraction",
    )

    val breathScale = if (isRestingCountdown) {
        val transition = rememberInfiniteTransition(label = "eyeRestBreath")
        val scale by transition.animateFloat(
            initialValue = 0.88f,
            targetValue = 1.06f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 3600, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "eyeRestBreathScale",
        )
        scale
    } else {
        0.94f
    }

    Box(
        modifier = Modifier.size(164.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val maxRadius = size.minDimension / 2f

            // Soft concentric breathing halo while counting down
            if (isRestingCountdown) {
                drawCircle(
                    color = haloColor.copy(alpha = 0.36f),
                    radius = (maxRadius * 0.90f * breathScale).coerceAtMost(maxRadius),
                    center = center,
                )
            }
            drawCircle(
                color = haloColor.copy(alpha = if (isRestingCountdown) 0.56f else 0.32f),
                radius = maxRadius * 0.72f * (if (isRestingCountdown) (0.94f + (breathScale - 0.88f) * 0.45f) else 1f),
                center = center,
            )

            val strokePx = 6.dp.toPx()
            val ringInset = 18.dp.toPx()
            val arcSize = Size(
                width = (size.width - ringInset * 2f).coerceAtLeast(1f),
                height = (size.height - ringInset * 2f).coerceAtLeast(1f),
            )
            val arcTopLeft = Offset(ringInset, ringInset)

            drawArc(
                color = trackColor,
                startAngle = -90f,
                sweepAngle = 360f,
                useCenter = false,
                topLeft = arcTopLeft,
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round),
            )
            if (animatedFraction > 0f) {
                drawArc(
                    color = primaryColor,
                    startAngle = -90f,
                    sweepAngle = 360f * animatedFraction,
                    useCenter = false,
                    topLeft = arcTopLeft,
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round),
                )
            }
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = "${remainingSec}s",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = if (isRestingCountdown) "柔和呼吸" else "翻页间歇",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun EyeRestEncouragementContent(
    ui: EyeRestOverlayUi,
    statsSurfaceColor: Color,
    statsBorderColor: Color,
    onResume: () -> Unit,
) {
    val ext = MixReadTheme.colors

    Surface(
        shape = RoundedCornerShape(999.dp),
        color = ext.accentSoft,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = MixReadIcons.Sparkle,
                contentDescription = null,
                tint = ext.accentText,
                modifier = Modifier.size(15.dp),
            )
            Text(
                text = "小憩完成",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                color = ext.accentText,
            )
        }
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = "双眼已稍作舒缓",
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = "稳稳当当读好每一页，视野更清透。",
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = statsSurfaceColor,
        border = BorderStroke(1.dp, statsBorderColor),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            EncouragementStatRow(
                prefix = "今日累计静读 ",
                value = "${ui.todayReadMinutes.coerceAtLeast(0)}",
                suffix = " 分钟",
            )
            HorizontalDivider(color = ext.subtleDivider)
            EncouragementStatRow(
                prefix = "本次使用 ",
                value = "${ui.appSessionMinutes.coerceAtLeast(0)}",
                suffix = " 分钟",
            )
            HorizontalDivider(color = ext.subtleDivider)
            EncouragementStatRow(
                prefix = "连续阅读 ",
                value = "${ui.streakDays.coerceAtLeast(1)}",
                suffix = " 天",
            )
            HorizontalDivider(color = ext.subtleDivider)
            EncouragementStatRow(
                prefix = "今日偶遇 ",
                value = "${ui.todayEncounteredWords.coerceAtLeast(0)}",
                suffix = " 词",
            )
        }
    }

    Spacer(Modifier.height(2.dp))

    Button(
        onClick = onResume,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp),
    ) {
        Text(
            text = "继续阅读",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun EncouragementStatRow(
    prefix: String,
    value: String,
    suffix: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.72f)),
        )
        Text(
            text = buildAnnotatedString {
                append(prefix)
                withStyle(
                    SpanStyle(
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    ),
                ) {
                    append(value)
                }
                append(suffix)
            },
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}
