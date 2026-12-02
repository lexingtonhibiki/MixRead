package io.legado.app.feature.reader

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.legado.app.R
import io.legado.app.ui.theme.LegadoTheme
import io.legado.app.ui.widget.components.text.AppText
import kotlinx.coroutines.flow.StateFlow

internal val ReaderBatteryStripHeight = 20.dp

@Composable
internal fun ReaderBatteryIndicator(
    batteryLevel: StateFlow<Int?>,
    background: Color,
    modifier: Modifier = Modifier,
) {
    val observedLevel by batteryLevel.collectAsStateWithLifecycle()
    val level = observedLevel ?: return
    val ink = if (background.luminance() < 0.18f) Color(0xFFE4EAE4) else Color(0xFF303731)
    val description = stringResource(R.string.mixread_battery_level, level)
    Row(
        modifier = modifier.clearAndSetSemantics { contentDescription = description },
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(Modifier.size(17.dp, 9.dp)) {
            val border = 1.dp.toPx()
            val bodyWidth = size.width - 2.dp.toPx()
            val radius = CornerRadius(2.dp.toPx())
            drawRoundRect(
                color = ink,
                topLeft = Offset(border / 2, border / 2),
                size = Size(bodyWidth - border, size.height - border),
                cornerRadius = radius,
                style = Stroke(width = border),
            )
            val fillWidth = (bodyWidth - 4 * border) * (level / 100f)
            if (fillWidth > 0) {
                drawRoundRect(
                    color = ink,
                    topLeft = Offset(2 * border, 2 * border),
                    size = Size(fillWidth, size.height - 4 * border),
                    cornerRadius = CornerRadius(border),
                )
            }
            drawRoundRect(
                color = ink,
                topLeft = Offset(bodyWidth + border / 2, size.height * 0.33f),
                size = Size(size.width - bodyWidth - border / 2, size.height * 0.34f),
                cornerRadius = CornerRadius(border / 2),
            )
        }
        AppText(
            text = stringResource(R.string.mixread_battery_percent, level),
            color = ink,
            maxLines = 1,
            style = LegadoTheme.typography.labelSmall,
        )
    }
}
