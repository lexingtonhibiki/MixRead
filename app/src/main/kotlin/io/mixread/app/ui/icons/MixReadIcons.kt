package io.mixread.app.ui.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Hand-crafted minimalist ImageVector set (~29 icons) replacing material-icons-extended
 * to save several megabytes in APK size.
 */
object MixReadIcons {

    private fun strokedIcon(
        name: String,
        strokeWidth: Float = 1.85f,
        block: PathBuilder.() -> Unit,
    ): ImageVector = ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).path(
        fill = null,
        stroke = SolidColor(Color.Black),
        strokeLineWidth = strokeWidth,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
        pathBuilder = block,
    ).build()

    private fun filledIcon(
        name: String,
        block: PathBuilder.() -> Unit,
    ): ImageVector = ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).path(
        fill = SolidColor(Color.Black),
        pathFillType = PathFillType.NonZero,
        pathBuilder = block,
    ).build()

    val Bookshelf: ImageVector by lazy {
        strokedIcon("Bookshelf") {
            // Open book silhouette
            moveTo(3f, 6.5f)
            curveTo(3f, 5.4f, 4f, 4.7f, 5.2f, 4.9f)
            curveTo(7.8f, 5.2f, 10.2f, 5.9f, 12f, 7.2f)
            curveTo(13.8f, 5.9f, 16.2f, 5.2f, 18.8f, 4.9f)
            curveTo(20f, 4.7f, 21f, 5.4f, 21f, 6.5f)
            verticalLineTo(17.5f)
            curveTo(21f, 18.3f, 20.3f, 19f, 19.4f, 19f)
            curveTo(16.5f, 19f, 14f, 19.5f, 12f, 20.6f)
            curveTo(10f, 19.5f, 7.5f, 19f, 4.6f, 19f)
            curveTo(3.7f, 19f, 3f, 18.3f, 3f, 17.5f)
            close()
            moveTo(12f, 7.2f)
            verticalLineTo(20.6f)
        }
    }

    val Learning: ImageVector by lazy {
        strokedIcon("Learning") {
            // Graduation / spark card motif
            moveTo(4f, 19f)
            lineTo(12f, 19f)
            curveTo(16.4f, 19f, 20f, 15.4f, 20f, 11f)
            verticalLineTo(5f)
            lineTo(14f, 5f)
            curveTo(9.6f, 5f, 6f, 8.6f, 6f, 13f)
            verticalLineTo(19f)
            moveTo(4f, 19f)
            lineTo(13.5f, 9.5f)
            moveTo(9.5f, 13.5f)
            lineTo(14f, 13.5f)
        }
    }

    val Profile: ImageVector by lazy {
        strokedIcon("Profile") {
            moveTo(12f, 12f)
            curveTo(14.2f, 12f, 16f, 10.2f, 16f, 8f)
            curveTo(16f, 5.8f, 14.2f, 4f, 12f, 4f)
            curveTo(9.8f, 4f, 8f, 5.8f, 8f, 8f)
            curveTo(8f, 10.2f, 9.8f, 12f, 12f, 12f)
            close()
            moveTo(5f, 20f)
            curveTo(5f, 16.7f, 8.1f, 14.5f, 12f, 14.5f)
            curveTo(15.9f, 14.5f, 19f, 16.7f, 19f, 20f)
        }
    }

    val Search: ImageVector by lazy {
        strokedIcon("Search") {
            moveTo(11f, 18f)
            curveTo(14.87f, 18f, 18f, 14.87f, 18f, 11f)
            curveTo(18f, 7.13f, 14.87f, 4f, 11f, 4f)
            curveTo(7.13f, 4f, 4f, 7.13f, 4f, 11f)
            curveTo(4f, 14.87f, 7.13f, 18f, 11f, 18f)
            close()
            moveTo(20f, 20f)
            lineTo(16.1f, 16.1f)
        }
    }

    val Import: ImageVector by lazy {
        strokedIcon("Import") {
            moveTo(12f, 4f)
            verticalLineTo(14.5f)
            moveTo(7.8f, 10.3f)
            lineTo(12f, 14.5f)
            lineTo(16.2f, 10.3f)
            moveTo(5f, 16.5f)
            verticalLineTo(18.5f)
            curveTo(5f, 19.3f, 5.7f, 20f, 6.5f, 20f)
            horizontalLineTo(17.5f)
            curveTo(18.3f, 20f, 19f, 19.3f, 19f, 18.5f)
            verticalLineTo(16.5f)
        }
    }

    val Add: ImageVector by lazy {
        strokedIcon("Add") {
            moveTo(12f, 5f)
            verticalLineTo(19f)
            moveTo(5f, 12f)
            horizontalLineTo(19f)
        }
    }

    val Back: ImageVector by lazy {
        strokedIcon("Back") {
            moveTo(15f, 5f)
            lineTo(8f, 12f)
            lineTo(15f, 19f)
        }
    }

    val ChevronRight: ImageVector by lazy {
        strokedIcon("ChevronRight") {
            moveTo(9.5f, 6f)
            lineTo(15.5f, 12f)
            lineTo(9.5f, 18f)
        }
    }

    val Close: ImageVector by lazy {
        strokedIcon("Close") {
            moveTo(6f, 6f)
            lineTo(18f, 18f)
            moveTo(18f, 6f)
            lineTo(6f, 18f)
        }
    }

    val Check: ImageVector by lazy {
        strokedIcon("Check", strokeWidth = 2.1f) {
            moveTo(5f, 12.5f)
            lineTo(10f, 17.5f)
            lineTo(19f, 7f)
        }
    }

    val MoreVert: ImageVector by lazy {
        filledIcon("MoreVert") {
            moveTo(12f, 5.2f)
            curveTo(12.9f, 5.2f, 13.6f, 5.9f, 13.6f, 6.8f)
            curveTo(13.6f, 7.7f, 12.9f, 8.4f, 12f, 8.4f)
            curveTo(11.1f, 8.4f, 10.4f, 7.7f, 10.4f, 6.8f)
            curveTo(10.4f, 5.9f, 11.1f, 5.2f, 12f, 5.2f)
            close()
            moveTo(12f, 10.4f)
            curveTo(12.9f, 10.4f, 13.6f, 11.1f, 13.6f, 12f)
            curveTo(13.6f, 12.9f, 12.9f, 13.6f, 12f, 13.6f)
            curveTo(11.1f, 13.6f, 10.4f, 12.9f, 10.4f, 12f)
            curveTo(10.4f, 11.1f, 11.1f, 10.4f, 12f, 10.4f)
            close()
            moveTo(12f, 15.6f)
            curveTo(12.9f, 15.6f, 13.6f, 16.3f, 13.6f, 17.2f)
            curveTo(13.6f, 18.1f, 12.9f, 18.8f, 12f, 18.8f)
            curveTo(11.1f, 18.8f, 10.4f, 18.1f, 10.4f, 17.2f)
            curveTo(10.4f, 16.3f, 11.1f, 15.6f, 12f, 15.6f)
            close()
        }
    }

    val Pin: ImageVector by lazy {
        strokedIcon("Pin") {
            moveTo(14.5f, 4f)
            lineTo(20f, 9.5f)
            lineTo(18f, 11.5f)
            lineTo(16.5f, 10.8f)
            lineTo(13.2f, 14.1f)
            lineTo(13.9f, 15.6f)
            lineTo(12.1f, 17.4f)
            lineTo(9.3f, 14.6f)
            lineTo(5f, 19f)
            moveTo(9.3f, 14.6f)
            lineTo(6.6f, 11.9f)
            lineTo(8.4f, 10.1f)
            lineTo(9.9f, 10.8f)
            lineTo(13.2f, 7.5f)
            lineTo(12.5f, 6f)
            close()
        }
    }

    val Delete: ImageVector by lazy {
        strokedIcon("Delete") {
            moveTo(5f, 7f)
            horizontalLineTo(19f)
            moveTo(9.5f, 7f)
            verticalLineTo(5f)
            horizontalLineTo(14.5f)
            verticalLineTo(7f)
            moveTo(7f, 7f)
            lineTo(8f, 19f)
            curveTo(8.1f, 19.6f, 8.6f, 20f, 9.2f, 20f)
            horizontalLineTo(14.8f)
            curveTo(15.4f, 20f, 15.9f, 19.6f, 16f, 19f)
            lineTo(17f, 7f)
            moveTo(10.5f, 11f)
            verticalLineTo(16.5f)
            moveTo(13.5f, 11f)
            verticalLineTo(16.5f)
        }
    }

    val CleanCache: ImageVector by lazy {
        strokedIcon("CleanCache") {
            moveTo(4f, 19.5f)
            horizontalLineTo(20f)
            moveTo(8f, 15.5f)
            lineTo(16.5f, 7f)
            lineTo(14f, 4.5f)
            lineTo(5.5f, 13f)
            close()
            moveTo(12.5f, 6f)
            lineTo(15f, 8.5f)
            moveTo(7f, 14.5f)
            lineTo(6f, 19.5f)
        }
    }

    val Book: ImageVector by lazy {
        strokedIcon("Book") {
            moveTo(6f, 4f)
            horizontalLineTo(17.5f)
            curveTo(18.3f, 4f, 19f, 4.7f, 19f, 5.5f)
            verticalLineTo(19.5f)
            horizontalLineTo(6.5f)
            curveTo(5.7f, 19.5f, 5f, 18.8f, 5f, 18f)
            verticalLineTo(5.5f)
            curveTo(5f, 4.7f, 5.5f, 4f, 6f, 4f)
            close()
            moveTo(5f, 16.5f)
            horizontalLineTo(19f)
            moveTo(9f, 8.5f)
            horizontalLineTo(15f)
        }
    }

    val ClassicsLibrary: ImageVector by lazy {
        strokedIcon("ClassicsLibrary") {
            moveTo(4f, 19f)
            horizontalLineTo(20f)
            moveTo(6f, 19f)
            verticalLineTo(8f)
            horizontalLineTo(9.5f)
            verticalLineTo(19f)
            moveTo(11f, 19f)
            verticalLineTo(6f)
            horizontalLineTo(14.5f)
            verticalLineTo(19f)
            moveTo(16f, 19f)
            lineTo(15.2f, 9f)
            lineTo(18.5f, 8.4f)
            lineTo(19.5f, 19f)
        }
    }

    val GridView: ImageVector by lazy {
        strokedIcon("GridView") {
            moveTo(4.5f, 4.5f)
            horizontalLineTo(10f)
            verticalLineTo(10f)
            horizontalLineTo(4.5f)
            close()
            moveTo(14f, 4.5f)
            horizontalLineTo(19.5f)
            verticalLineTo(10f)
            horizontalLineTo(14f)
            close()
            moveTo(4.5f, 14f)
            horizontalLineTo(10f)
            verticalLineTo(19.5f)
            horizontalLineTo(4.5f)
            close()
            moveTo(14f, 14f)
            horizontalLineTo(19.5f)
            verticalLineTo(19.5f)
            horizontalLineTo(14f)
            close()
        }
    }

    val ListView: ImageVector by lazy {
        strokedIcon("ListView") {
            moveTo(8f, 6.5f)
            horizontalLineTo(20f)
            moveTo(8f, 12f)
            horizontalLineTo(20f)
            moveTo(8f, 17.5f)
            horizontalLineTo(20f)
            moveTo(4.2f, 6.5f)
            horizontalLineTo(4.6f)
            moveTo(4.2f, 12f)
            horizontalLineTo(4.6f)
            moveTo(4.2f, 17.5f)
            horizontalLineTo(4.6f)
        }
    }

    val EyeCare: ImageVector by lazy {
        strokedIcon("EyeCare") {
            moveTo(2.8f, 12f)
            curveTo(5f, 7.8f, 8.2f, 6f, 12f, 6f)
            curveTo(15.8f, 6f, 19f, 7.8f, 21.2f, 12f)
            curveTo(19f, 16.2f, 15.8f, 18f, 12f, 18f)
            curveTo(8.2f, 18f, 5f, 16.2f, 2.8f, 12f)
            close()
            moveTo(12f, 14.8f)
            curveTo(13.55f, 14.8f, 14.8f, 13.55f, 14.8f, 12f)
            curveTo(14.8f, 10.45f, 13.55f, 9.2f, 12f, 9.2f)
            curveTo(10.45f, 9.2f, 9.2f, 10.45f, 9.2f, 12f)
            curveTo(9.2f, 13.55f, 10.45f, 14.8f, 12f, 14.8f)
            close()
        }
    }

    val Sun: ImageVector by lazy {
        strokedIcon("Sun") {
            moveTo(12f, 15.5f)
            curveTo(13.93f, 15.5f, 15.5f, 13.93f, 15.5f, 12f)
            curveTo(15.5f, 10.07f, 13.93f, 8.5f, 12f, 8.5f)
            curveTo(10.07f, 8.5f, 8.5f, 10.07f, 8.5f, 12f)
            curveTo(8.5f, 13.93f, 10.07f, 15.5f, 12f, 15.5f)
            close()
            moveTo(12f, 3.5f)
            verticalLineTo(5.5f)
            moveTo(12f, 18.5f)
            verticalLineTo(20.5f)
            moveTo(3.5f, 12f)
            horizontalLineTo(5.5f)
            moveTo(18.5f, 12f)
            horizontalLineTo(20.5f)
            moveTo(6f, 6f)
            lineTo(7.4f, 7.4f)
            moveTo(16.6f, 16.6f)
            lineTo(18f, 18f)
            moveTo(18f, 6f)
            lineTo(16.6f, 7.4f)
            moveTo(7.4f, 16.6f)
            lineTo(6f, 18f)
        }
    }

    val Moon: ImageVector by lazy {
        strokedIcon("Moon") {
            moveTo(19.5f, 14.5f)
            curveTo(18.4f, 15.1f, 17.1f, 15.4f, 15.7f, 15.4f)
            curveTo(11.3f, 15.4f, 7.8f, 11.9f, 7.8f, 7.5f)
            curveTo(7.8f, 6.2f, 8.1f, 5f, 8.7f, 3.9f)
            curveTo(5.6f, 5.1f, 3.5f, 8.1f, 3.5f, 11.6f)
            curveTo(3.5f, 16.2f, 7.3f, 20f, 11.9f, 20f)
            curveTo(15.4f, 20f, 18.4f, 17.7f, 19.5f, 14.5f)
            close()
        }
    }

    val Play: ImageVector by lazy {
        filledIcon("Play") {
            moveTo(7.5f, 5.5f)
            lineTo(18.5f, 12f)
            lineTo(7.5f, 18.5f)
            close()
        }
    }

    val VolumeUp: ImageVector by lazy {
        strokedIcon("VolumeUp") {
            moveTo(5f, 9.5f)
            horizontalLineTo(8.5f)
            lineTo(13f, 5.8f)
            verticalLineTo(18.2f)
            lineTo(8.5f, 14.5f)
            horizontalLineTo(5f)
            close()
            moveTo(16f, 9.2f)
            curveTo(17.1f, 10.6f, 17.1f, 13.4f, 16f, 14.8f)
            moveTo(18.5f, 7f)
            curveTo(20.6f, 9.7f, 20.6f, 14.3f, 18.5f, 17f)
        }
    }

    val Refresh: ImageVector by lazy {
        strokedIcon("Refresh") {
            moveTo(19.5f, 12f)
            curveTo(19.5f, 16.14f, 16.14f, 19.5f, 12f, 19.5f)
            curveTo(8.6f, 19.5f, 5.73f, 17.24f, 4.8f, 14.1f)
            moveTo(4.5f, 12f)
            curveTo(4.5f, 7.86f, 7.86f, 4.5f, 12f, 4.5f)
            curveTo(15.2f, 4.5f, 17.9f, 6.5f, 19f, 9.4f)
            moveTo(19.5f, 5.5f)
            verticalLineTo(9.4f)
            horizontalLineTo(15.6f)
        }
    }

    val Bookmark: ImageVector by lazy {
        strokedIcon("Bookmark") {
            moveTo(7f, 4.5f)
            horizontalLineTo(17f)
            curveTo(17.6f, 4.5f, 18f, 4.9f, 18f, 5.5f)
            verticalLineTo(20f)
            lineTo(12f, 15.8f)
            lineTo(6f, 20f)
            verticalLineTo(5.5f)
            curveTo(6f, 4.9f, 6.4f, 4.5f, 7f, 4.5f)
            close()
        }
    }

    val Tune: ImageVector by lazy {
        strokedIcon("Tune") {
            moveTo(4f, 7f)
            horizontalLineTo(10f)
            moveTo(14f, 7f)
            horizontalLineTo(20f)
            moveTo(12f, 9f)
            curveTo(13.1f, 9f, 14f, 8.1f, 14f, 7f)
            curveTo(14f, 5.9f, 13.1f, 5f, 12f, 5f)
            curveTo(10.9f, 5f, 10f, 5.9f, 10f, 7f)
            curveTo(10f, 8.1f, 10.9f, 9f, 12f, 9f)
            close()
            moveTo(4f, 17f)
            horizontalLineTo(13f)
            moveTo(17f, 17f)
            horizontalLineTo(20f)
            moveTo(15f, 19f)
            curveTo(16.1f, 19f, 17f, 18.1f, 17f, 17f)
            curveTo(17f, 15.9f, 16.1f, 15f, 15f, 15f)
            curveTo(13.9f, 15f, 13f, 15.9f, 13f, 17f)
            curveTo(13f, 18.1f, 13.9f, 19f, 15f, 19f)
            close()
        }
    }

    val Sparkle: ImageVector by lazy {
        strokedIcon("Sparkle") {
            moveTo(12f, 3.5f)
            lineTo(13.9f, 9.4f)
            lineTo(19.8f, 11.3f)
            lineTo(13.9f, 13.2f)
            lineTo(12f, 19.1f)
            lineTo(10.1f, 13.2f)
            lineTo(4.2f, 11.3f)
            lineTo(10.1f, 9.4f)
            close()
        }
    }

    val Settings: ImageVector by lazy {
        strokedIcon("Settings") {
            moveTo(12f, 15.2f)
            curveTo(13.77f, 15.2f, 15.2f, 13.77f, 15.2f, 12f)
            curveTo(15.2f, 10.23f, 13.77f, 8.8f, 12f, 8.8f)
            curveTo(10.23f, 8.8f, 8.8f, 10.23f, 8.8f, 12f)
            curveTo(8.8f, 13.77f, 10.23f, 15.2f, 12f, 15.2f)
            close()
            moveTo(12f, 3.5f)
            verticalLineTo(5.6f)
            moveTo(12f, 18.4f)
            verticalLineTo(20.5f)
            moveTo(4.6f, 7.8f)
            lineTo(6.4f, 8.8f)
            moveTo(17.6f, 15.2f)
            lineTo(19.4f, 16.2f)
            moveTo(19.4f, 7.8f)
            lineTo(17.6f, 8.8f)
            moveTo(6.4f, 15.2f)
            lineTo(4.6f, 16.2f)
        }
    }

    val Folder: ImageVector by lazy {
        strokedIcon("Folder") {
            moveTo(3.5f, 7.5f)
            curveTo(3.5f, 6.4f, 4.4f, 5.5f, 5.5f, 5.5f)
            horizontalLineTo(9.5f)
            lineTo(11.5f, 7.8f)
            horizontalLineTo(18.5f)
            curveTo(19.6f, 7.8f, 20.5f, 8.7f, 20.5f, 9.8f)
            verticalLineTo(17.5f)
            curveTo(20.5f, 18.6f, 19.6f, 19.5f, 18.5f, 19.5f)
            horizontalLineTo(5.5f)
            curveTo(4.4f, 19.5f, 3.5f, 18.6f, 3.5f, 17.5f)
            close()
        }
    }
}
