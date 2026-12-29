package it.rfmariano.stet.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Minimal Apache-2.0 Material Rounded icon set (18 icons) replacing the ~20 MB
 * `material-icons-extended` dependency for faster DEX/R8 builds and smaller APKs.
 */
object StetIcons {

    private fun icon(
        name: String,
        autoMirror: Boolean = false,
        block: PathBuilder.() -> Unit,
    ): ImageVector = ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
        autoMirror = autoMirror,
    ).apply {
        path(fill = SolidColor(Color.Black), pathBuilder = block)
    }.build()

    val Add: ImageVector by lazy {
        icon("Add") {
            moveTo(18.0f, 13.0f)
            horizontalLineToRelative(-5.0f)
            verticalLineToRelative(5.0f)
            curveToRelative(0.0f, 0.55f, -0.45f, 1.0f, -1.0f, 1.0f)
            reflectiveCurveToRelative(-1.0f, -0.45f, -1.0f, -1.0f)
            verticalLineToRelative(-5.0f)
            horizontalLineTo(6.0f)
            curveToRelative(-0.55f, 0.0f, -1.0f, -0.45f, -1.0f, -1.0f)
            reflectiveCurveToRelative(0.45f, -1.0f, 1.0f, -1.0f)
            horizontalLineToRelative(5.0f)
            verticalLineTo(6.0f)
            curveToRelative(0.0f, -0.55f, 0.45f, -1.0f, 1.0f, -1.0f)
            reflectiveCurveToRelative(1.0f, 0.45f, 1.0f, 1.0f)
            verticalLineToRelative(5.0f)
            horizontalLineToRelative(5.0f)
            curveToRelative(0.55f, 0.0f, 1.0f, 0.45f, 1.0f, 1.0f)
            reflectiveCurveToRelative(-0.45f, 1.0f, -1.0f, 1.0f)
            close()
        }
    }

    val ArrowBack: ImageVector by lazy {
        icon("ArrowBack", autoMirror = true) {
            moveTo(19.0f, 11.0f)
            horizontalLineTo(7.83f)
            lineToRelative(4.88f, -4.88f)
            curveToRelative(0.39f, -0.39f, 0.39f, -1.03f, 0.0f, -1.42f)
            curveToRelative(-0.39f, -0.39f, -1.02f, -0.39f, -1.41f, 0.0f)
            lineToRelative(-6.59f, 6.59f)
            curveToRelative(-0.39f, 0.39f, -0.39f, 1.02f, 0.0f, 1.41f)
            lineToRelative(6.59f, 6.59f)
            curveToRelative(0.39f, 0.39f, 1.02f, 0.39f, 1.41f, 0.0f)
            curveToRelative(0.39f, -0.39f, 0.39f, -1.02f, 0.0f, -1.41f)
            lineTo(7.83f, 13.0f)
            horizontalLineTo(19.0f)
            curveToRelative(0.55f, 0.0f, 1.0f, -0.45f, 1.0f, -1.0f)
            reflectiveCurveToRelative(-0.45f, -1.0f, -1.0f, -1.0f)
            close()
        }
    }

    val AutoAwesome: ImageVector by lazy {
        icon("AutoAwesome") {
            moveTo(19.46f, 8.0f)
            lineToRelative(0.79f, -1.75f)
            lineTo(22.0f, 5.46f)
            curveToRelative(0.39f, -0.18f, 0.39f, -0.73f, 0.0f, -0.91f)
            lineToRelative(-1.75f, -0.79f)
            lineTo(19.46f, 2.0f)
            curveToRelative(-0.18f, -0.39f, -0.73f, -0.39f, -0.91f, 0.0f)
            lineToRelative(-0.79f, 1.75f)
            lineTo(16.0f, 4.54f)
            curveToRelative(-0.39f, 0.18f, -0.39f, 0.73f, 0.0f, 0.91f)
            lineToRelative(1.75f, 0.79f)
            lineTo(18.54f, 8.0f)
            curveTo(18.72f, 8.39f, 19.28f, 8.39f, 19.46f, 8.0f)
            close()
            moveTo(11.5f, 9.5f)
            lineTo(9.91f, 6.0f)
            curveTo(9.56f, 5.22f, 8.44f, 5.22f, 8.09f, 6.0f)
            lineTo(6.5f, 9.5f)
            lineTo(3.0f, 11.09f)
            curveToRelative(-0.78f, 0.36f, -0.78f, 1.47f, 0.0f, 1.82f)
            lineToRelative(3.5f, 1.59f)
            lineTo(8.09f, 18.0f)
            curveToRelative(0.36f, 0.78f, 1.47f, 0.78f, 1.82f, 0.0f)
            lineToRelative(1.59f, -3.5f)
            lineToRelative(3.5f, -1.59f)
            curveToRelative(0.78f, -0.36f, 0.78f, -1.47f, 0.0f, -1.82f)
            lineTo(11.5f, 9.5f)
            close()
            moveTo(18.54f, 16.0f)
            lineToRelative(-0.79f, 1.75f)
            lineTo(16.0f, 18.54f)
            curveToRelative(-0.39f, 0.18f, -0.39f, 0.73f, 0.0f, 0.91f)
            lineToRelative(1.75f, 0.79f)
            lineTo(18.54f, 22.0f)
            curveToRelative(0.18f, 0.39f, 0.73f, 0.39f, 0.91f, 0.0f)
            lineToRelative(0.79f, -1.75f)
            lineTo(22.0f, 19.46f)
            curveToRelative(0.39f, -0.18f, 0.39f, -0.73f, 0.0f, -0.91f)
            lineToRelative(-1.75f, -0.79f)
            lineTo(19.46f, 16.0f)
            curveTo(19.28f, 15.61f, 18.72f, 15.61f, 18.54f, 16.0f)
            close()
        }
    }

    val AutoStories: ImageVector by lazy {
        icon("AutoStories") {
            moveTo(18.15f, 1.35f)
            lineToRelative(-4.0f, 4.0f)
            curveTo(14.05f, 5.45f, 14.0f, 5.57f, 14.0f, 5.71f)
            verticalLineToRelative(8.17f)
            curveToRelative(0.0f, 0.43f, 0.51f, 0.66f, 0.83f, 0.37f)
            lineToRelative(4.0f, -3.6f)
            curveToRelative(0.11f, -0.09f, 0.17f, -0.23f, 0.17f, -0.37f)
            verticalLineTo(1.71f)
            curveTo(19.0f, 1.26f, 18.46f, 1.04f, 18.15f, 1.35f)
            close()
            moveTo(22.47f, 5.2f)
            curveTo(22.0f, 4.96f, 21.51f, 4.76f, 21.0f, 4.59f)
            verticalLineToRelative(12.03f)
            curveTo(19.86f, 16.21f, 18.69f, 16.0f, 17.5f, 16.0f)
            curveToRelative(-1.9f, 0.0f, -3.78f, 0.54f, -5.5f, 1.58f)
            verticalLineTo(5.48f)
            curveTo(10.38f, 4.55f, 8.51f, 4.0f, 6.5f, 4.0f)
            curveTo(4.71f, 4.0f, 3.02f, 4.44f, 1.53f, 5.2f)
            curveTo(1.2f, 5.36f, 1.0f, 5.71f, 1.0f, 6.08f)
            verticalLineToRelative(12.08f)
            curveToRelative(0.0f, 0.76f, 0.81f, 1.23f, 1.48f, 0.87f)
            curveTo(3.69f, 18.4f, 5.05f, 18.0f, 6.5f, 18.0f)
            curveToRelative(2.07f, 0.0f, 3.98f, 0.82f, 5.5f, 2.0f)
            curveToRelative(1.52f, -1.18f, 3.43f, -2.0f, 5.5f, -2.0f)
            curveToRelative(1.45f, 0.0f, 2.81f, 0.4f, 4.02f, 1.04f)
            curveTo(22.19f, 19.4f, 23.0f, 18.93f, 23.0f, 18.17f)
            verticalLineTo(6.08f)
            curveTo(23.0f, 5.71f, 22.8f, 5.36f, 22.47f, 5.2f)
            close()
        }
    }

    val Balance: ImageVector by lazy {
        icon("Balance") {
            moveTo(13.0f, 19.0f)
            verticalLineTo(7.83f)
            curveToRelative(0.85f, -0.3f, 1.53f, -0.98f, 1.83f, -1.83f)
            horizontalLineTo(18.0f)
            lineToRelative(-2.78f, 6.49f)
            curveToRelative(-0.17f, 0.39f, -0.23f, 0.84f, -0.11f, 1.25f)
            curveToRelative(0.39f, 1.3f, 1.76f, 2.26f, 3.39f, 2.26f)
            reflectiveCurveToRelative(3.01f, -0.96f, 3.39f, -2.26f)
            curveToRelative(0.12f, -0.41f, 0.06f, -0.86f, -0.11f, -1.25f)
            lineTo(19.0f, 6.0f)
            horizontalLineToRelative(1.0f)
            curveToRelative(0.55f, 0.0f, 1.0f, -0.45f, 1.0f, -1.0f)
            reflectiveCurveToRelative(-0.45f, -1.0f, -1.0f, -1.0f)
            horizontalLineToRelative(-5.17f)
            curveTo(14.42f, 2.83f, 13.31f, 2.0f, 12.0f, 2.0f)
            reflectiveCurveTo(9.58f, 2.83f, 9.17f, 4.0f)
            lineTo(4.0f, 4.0f)
            curveTo(3.45f, 4.0f, 3.0f, 4.45f, 3.0f, 5.0f)
            curveToRelative(0.0f, 0.55f, 0.45f, 1.0f, 1.0f, 1.0f)
            horizontalLineToRelative(1.0f)
            lineToRelative(-2.78f, 6.49f)
            curveToRelative(-0.17f, 0.39f, -0.23f, 0.84f, -0.11f, 1.25f)
            curveTo(2.49f, 15.04f, 3.87f, 16.0f, 5.5f, 16.0f)
            reflectiveCurveToRelative(3.01f, -0.96f, 3.39f, -2.26f)
            curveToRelative(0.12f, -0.41f, 0.06f, -0.86f, -0.11f, -1.25f)
            lineTo(6.0f, 6.0f)
            horizontalLineToRelative(3.17f)
            curveToRelative(0.3f, 0.85f, 0.98f, 1.53f, 1.83f, 1.83f)
            verticalLineTo(19.0f)
            moveTo(11.0f, 19.0f)
            horizontalLineTo(3.0f)
            curveToRelative(-0.55f, 0.0f, -1.0f, 0.45f, -1.0f, 1.0f)
            reflectiveCurveToRelative(0.45f, 1.0f, 1.0f, 1.0f)
            horizontalLineToRelative(18.0f)
            curveToRelative(0.55f, 0.0f, 1.0f, -0.45f, 1.0f, -1.0f)
            reflectiveCurveToRelative(-0.45f, -1.0f, -1.0f, -1.0f)
            horizontalLineToRelative(-8.0f)
            moveTo(20.37f, 13.0f)
            horizontalLineToRelative(-3.74f)
            lineToRelative(1.87f, -4.36f)
            lineTo(20.37f, 13.0f)
            close()
            moveTo(7.37f, 13.0f)
            horizontalLineTo(3.63f)
            lineTo(5.5f, 8.64f)
            lineTo(7.37f, 13.0f)
            close()
            moveTo(12.0f, 6.0f)
            curveToRelative(-0.55f, 0.0f, -1.0f, -0.45f, -1.0f, -1.0f)
            curveToRelative(0.0f, -0.55f, 0.45f, -1.0f, 1.0f, -1.0f)
            reflectiveCurveToRelative(1.0f, 0.45f, 1.0f, 1.0f)
            curveTo(13.0f, 5.55f, 12.55f, 6.0f, 12.0f, 6.0f)
            close()
        }
    }

    val BookmarkAdd: ImageVector by lazy {
        icon("BookmarkAdd") {
            moveTo(21.0f, 6.0f)
            curveToRelative(0.0f, 0.55f, -0.45f, 1.0f, -1.0f, 1.0f)
            horizontalLineToRelative(-1.0f)
            verticalLineToRelative(1.0f)
            curveToRelative(0.0f, 0.55f, -0.45f, 1.0f, -1.0f, 1.0f)
            reflectiveCurveToRelative(-1.0f, -0.45f, -1.0f, -1.0f)
            verticalLineTo(7.0f)
            horizontalLineToRelative(-1.0f)
            curveToRelative(-0.55f, 0.0f, -1.0f, -0.45f, -1.0f, -1.0f)
            reflectiveCurveToRelative(0.45f, -1.0f, 1.0f, -1.0f)
            horizontalLineToRelative(1.0f)
            verticalLineTo(4.0f)
            curveToRelative(0.0f, -0.55f, 0.45f, -1.0f, 1.0f, -1.0f)
            reflectiveCurveToRelative(1.0f, 0.45f, 1.0f, 1.0f)
            verticalLineToRelative(1.0f)
            horizontalLineToRelative(1.0f)
            curveTo(20.55f, 5.0f, 21.0f, 5.45f, 21.0f, 6.0f)
            close()
            moveTo(19.0f, 19.48f)
            curveToRelative(0.0f, 0.72f, -0.73f, 1.2f, -1.39f, 0.92f)
            lineTo(12.0f, 18.0f)
            lineToRelative(-5.61f, 2.4f)
            curveTo(5.73f, 20.69f, 5.0f, 20.2f, 5.0f, 19.48f)
            verticalLineTo(5.0f)
            curveToRelative(0.0f, -1.1f, 0.9f, -2.0f, 2.0f, -2.0f)
            lineToRelative(7.0f, 0.0f)
            curveToRelative(-0.63f, 0.84f, -1.0f, 1.87f, -1.0f, 3.0f)
            curveToRelative(0.0f, 2.76f, 2.24f, 5.0f, 5.0f, 5.0f)
            curveToRelative(0.34f, 0.0f, 0.68f, -0.03f, 1.0f, -0.1f)
            verticalLineTo(19.48f)
            close()
        }
    }

    val Close: ImageVector by lazy {
        icon("Close") {
            moveTo(18.3f, 5.71f)
            curveToRelative(-0.39f, -0.39f, -1.02f, -0.39f, -1.41f, 0.0f)
            lineTo(12.0f, 10.59f)
            lineTo(7.11f, 5.7f)
            curveToRelative(-0.39f, -0.39f, -1.02f, -0.39f, -1.41f, 0.0f)
            curveToRelative(-0.39f, 0.39f, -0.39f, 1.02f, 0.0f, 1.41f)
            lineTo(10.59f, 12.0f)
            lineTo(5.7f, 16.89f)
            curveToRelative(-0.39f, 0.39f, -0.39f, 1.02f, 0.0f, 1.41f)
            curveToRelative(0.39f, 0.39f, 1.02f, 0.39f, 1.41f, 0.0f)
            lineTo(12.0f, 13.41f)
            lineToRelative(4.89f, 4.89f)
            curveToRelative(0.39f, 0.39f, 1.02f, 0.39f, 1.41f, 0.0f)
            curveToRelative(0.39f, -0.39f, 0.39f, -1.02f, 0.0f, -1.41f)
            lineTo(13.41f, 12.0f)
            lineToRelative(4.89f, -4.89f)
            curveToRelative(0.38f, -0.38f, 0.38f, -1.02f, 0.0f, -1.4f)
            close()
        }
    }

    val CollectionsBookmark: ImageVector by lazy {
        icon("CollectionsBookmark") {
            moveTo(17.0f, 20.0f)
            lineTo(5.0f, 20.0f)
            curveToRelative(-0.55f, 0.0f, -1.0f, -0.45f, -1.0f, -1.0f)
            lineTo(4.0f, 7.0f)
            curveToRelative(0.0f, -0.55f, -0.45f, -1.0f, -1.0f, -1.0f)
            reflectiveCurveToRelative(-1.0f, 0.45f, -1.0f, 1.0f)
            verticalLineToRelative(13.0f)
            curveToRelative(0.0f, 1.1f, 0.9f, 2.0f, 2.0f, 2.0f)
            horizontalLineToRelative(13.0f)
            curveToRelative(0.55f, 0.0f, 1.0f, -0.45f, 1.0f, -1.0f)
            reflectiveCurveToRelative(-0.45f, -1.0f, -1.0f, -1.0f)
            close()
            moveTo(20.0f, 2.0f)
            lineTo(8.0f, 2.0f)
            curveToRelative(-1.1f, 0.0f, -2.0f, 0.9f, -2.0f, 2.0f)
            verticalLineToRelative(12.0f)
            curveToRelative(0.0f, 1.1f, 0.9f, 2.0f, 2.0f, 2.0f)
            horizontalLineToRelative(12.0f)
            curveToRelative(1.1f, 0.0f, 2.0f, -0.9f, 2.0f, -2.0f)
            lineTo(22.0f, 4.0f)
            curveToRelative(0.0f, -1.1f, -0.9f, -2.0f, -2.0f, -2.0f)
            close()
            moveTo(20.0f, 12.0f)
            lineToRelative(-2.5f, -1.5f)
            lineTo(15.0f, 12.0f)
            lineTo(15.0f, 4.0f)
            horizontalLineToRelative(5.0f)
            verticalLineToRelative(8.0f)
            close()
        }
    }

    val CompareArrows: ImageVector by lazy {
        icon("CompareArrows", autoMirror = true) {
            moveTo(9.01f, 14.0f)
            lineTo(3.0f, 14.0f)
            curveToRelative(-0.55f, 0.0f, -1.0f, 0.45f, -1.0f, 1.0f)
            reflectiveCurveToRelative(0.45f, 1.0f, 1.0f, 1.0f)
            horizontalLineToRelative(6.01f)
            verticalLineToRelative(1.79f)
            curveToRelative(0.0f, 0.45f, 0.54f, 0.67f, 0.85f, 0.35f)
            lineToRelative(2.78f, -2.79f)
            curveToRelative(0.19f, -0.2f, 0.19f, -0.51f, 0.0f, -0.71f)
            lineToRelative(-2.78f, -2.79f)
            curveToRelative(-0.31f, -0.32f, -0.85f, -0.09f, -0.85f, 0.35f)
            lineTo(9.01f, 14.0f)
            close()
            moveTo(14.99f, 11.79f)
            lineTo(14.99f, 10.0f)
            lineTo(21.0f, 10.0f)
            curveToRelative(0.55f, 0.0f, 1.0f, -0.45f, 1.0f, -1.0f)
            reflectiveCurveToRelative(-0.45f, -1.0f, -1.0f, -1.0f)
            horizontalLineToRelative(-6.01f)
            lineTo(14.99f, 6.21f)
            curveToRelative(0.0f, -0.45f, -0.54f, -0.67f, -0.85f, -0.35f)
            lineToRelative(-2.78f, 2.79f)
            curveToRelative(-0.19f, 0.2f, -0.19f, 0.51f, 0.0f, 0.71f)
            lineToRelative(2.78f, 2.79f)
            curveToRelative(0.31f, 0.31f, 0.85f, 0.09f, 0.85f, -0.36f)
            close()
        }
    }

    val Delete: ImageVector by lazy {
        icon("Delete") {
            moveTo(6.0f, 19.0f)
            curveToRelative(0.0f, 1.1f, 0.9f, 2.0f, 2.0f, 2.0f)
            horizontalLineToRelative(8.0f)
            curveToRelative(1.1f, 0.0f, 2.0f, -0.9f, 2.0f, -2.0f)
            verticalLineTo(9.0f)
            curveToRelative(0.0f, -1.1f, -0.9f, -2.0f, -2.0f, -2.0f)
            horizontalLineTo(8.0f)
            curveToRelative(-1.1f, 0.0f, -2.0f, 0.9f, -2.0f, 2.0f)
            verticalLineToRelative(10.0f)
            close()
            moveTo(18.0f, 4.0f)
            horizontalLineToRelative(-2.5f)
            lineToRelative(-0.71f, -0.71f)
            curveToRelative(-0.18f, -0.18f, -0.44f, -0.29f, -0.7f, -0.29f)
            horizontalLineTo(9.91f)
            curveToRelative(-0.26f, 0.0f, -0.52f, 0.11f, -0.7f, 0.29f)
            lineTo(8.5f, 4.0f)
            horizontalLineTo(6.0f)
            curveToRelative(-0.55f, 0.0f, -1.0f, 0.45f, -1.0f, 1.0f)
            reflectiveCurveToRelative(0.45f, 1.0f, 1.0f, 1.0f)
            horizontalLineToRelative(12.0f)
            curveToRelative(0.55f, 0.0f, 1.0f, -0.45f, 1.0f, -1.0f)
            reflectiveCurveToRelative(-0.45f, -1.0f, -1.0f, -1.0f)
            close()
        }
    }

    val FlashOn: ImageVector by lazy {
        icon("FlashOn") {
            moveTo(7.0f, 3.0f)
            verticalLineToRelative(9.0f)
            curveToRelative(0.0f, 0.55f, 0.45f, 1.0f, 1.0f, 1.0f)
            horizontalLineToRelative(2.0f)
            verticalLineToRelative(7.15f)
            curveToRelative(0.0f, 0.51f, 0.67f, 0.69f, 0.93f, 0.25f)
            lineToRelative(5.19f, -8.9f)
            curveToRelative(0.39f, -0.67f, -0.09f, -1.5f, -0.86f, -1.5f)
            horizontalLineTo(13.0f)
            lineToRelative(2.49f, -6.65f)
            curveToRelative(0.25f, -0.65f, -0.23f, -1.35f, -0.93f, -1.35f)
            horizontalLineTo(8.0f)
            curveToRelative(-0.55f, 0.0f, -1.0f, 0.45f, -1.0f, 1.0f)
            close()
        }
    }

    val OpenInNew: ImageVector by lazy {
        icon("OpenInNew", autoMirror = true) {
            moveTo(18.0f, 19.0f)
            horizontalLineTo(6.0f)
            curveToRelative(-0.55f, 0.0f, -1.0f, -0.45f, -1.0f, -1.0f)
            verticalLineTo(6.0f)
            curveToRelative(0.0f, -0.55f, 0.45f, -1.0f, 1.0f, -1.0f)
            horizontalLineToRelative(5.0f)
            curveToRelative(0.55f, 0.0f, 1.0f, -0.45f, 1.0f, -1.0f)
            reflectiveCurveToRelative(-0.45f, -1.0f, -1.0f, -1.0f)
            horizontalLineTo(5.0f)
            curveToRelative(-1.11f, 0.0f, -2.0f, 0.9f, -2.0f, 2.0f)
            verticalLineToRelative(14.0f)
            curveToRelative(0.0f, 1.1f, 0.9f, 2.0f, 2.0f, 2.0f)
            horizontalLineToRelative(14.0f)
            curveToRelative(1.1f, 0.0f, 2.0f, -0.9f, 2.0f, -2.0f)
            verticalLineToRelative(-6.0f)
            curveToRelative(0.0f, -0.55f, -0.45f, -1.0f, -1.0f, -1.0f)
            reflectiveCurveToRelative(-1.0f, 0.45f, -1.0f, 1.0f)
            verticalLineToRelative(5.0f)
            curveToRelative(0.0f, 0.55f, -0.45f, 1.0f, -1.0f, 1.0f)
            close()
            moveTo(14.0f, 4.0f)
            curveToRelative(0.0f, 0.55f, 0.45f, 1.0f, 1.0f, 1.0f)
            horizontalLineToRelative(2.59f)
            lineToRelative(-9.13f, 9.13f)
            curveToRelative(-0.39f, 0.39f, -0.39f, 1.02f, 0.0f, 1.41f)
            curveToRelative(0.39f, 0.39f, 1.02f, 0.39f, 1.41f, 0.0f)
            lineTo(19.0f, 6.41f)
            verticalLineTo(9.0f)
            curveToRelative(0.0f, 0.55f, 0.45f, 1.0f, 1.0f, 1.0f)
            reflectiveCurveToRelative(1.0f, -0.45f, 1.0f, -1.0f)
            verticalLineTo(4.0f)
            curveToRelative(0.0f, -0.55f, -0.45f, -1.0f, -1.0f, -1.0f)
            horizontalLineToRelative(-5.0f)
            curveToRelative(-0.55f, 0.0f, -1.0f, 0.45f, -1.0f, 1.0f)
            close()
        }
    }

    val Refresh: ImageVector by lazy {
        icon("Refresh") {
            moveTo(17.65f, 6.35f)
            curveToRelative(-1.63f, -1.63f, -3.94f, -2.57f, -6.48f, -2.31f)
            curveToRelative(-3.67f, 0.37f, -6.69f, 3.35f, -7.1f, 7.02f)
            curveTo(3.52f, 15.91f, 7.27f, 20.0f, 12.0f, 20.0f)
            curveToRelative(3.19f, 0.0f, 5.93f, -1.87f, 7.21f, -4.56f)
            curveToRelative(0.32f, -0.67f, -0.16f, -1.44f, -0.9f, -1.44f)
            curveToRelative(-0.37f, 0.0f, -0.72f, 0.2f, -0.88f, 0.53f)
            curveToRelative(-1.13f, 2.43f, -3.84f, 3.97f, -6.8f, 3.31f)
            curveToRelative(-2.22f, -0.49f, -4.01f, -2.3f, -4.48f, -4.52f)
            curveTo(5.31f, 9.44f, 8.26f, 6.0f, 12.0f, 6.0f)
            curveToRelative(1.66f, 0.0f, 3.14f, 0.69f, 4.22f, 1.78f)
            lineToRelative(-1.51f, 1.51f)
            curveToRelative(-0.63f, 0.63f, -0.19f, 1.71f, 0.7f, 1.71f)
            horizontalLineTo(19.0f)
            curveToRelative(0.55f, 0.0f, 1.0f, -0.45f, 1.0f, -1.0f)
            verticalLineTo(6.41f)
            curveToRelative(0.0f, -0.89f, -1.08f, -1.34f, -1.71f, -0.71f)
            lineToRelative(-0.64f, 0.65f)
            close()
        }
    }

    val Search: ImageVector by lazy {
        icon("Search") {
            moveTo(15.5f, 14.0f)
            horizontalLineToRelative(-0.79f)
            lineToRelative(-0.28f, -0.27f)
            curveToRelative(1.2f, -1.4f, 1.82f, -3.31f, 1.48f, -5.34f)
            curveToRelative(-0.47f, -2.78f, -2.79f, -5.0f, -5.59f, -5.34f)
            curveToRelative(-4.23f, -0.52f, -7.79f, 3.04f, -7.27f, 7.27f)
            curveToRelative(0.34f, 2.8f, 2.56f, 5.12f, 5.34f, 5.59f)
            curveToRelative(2.03f, 0.34f, 3.94f, -0.28f, 5.34f, -1.48f)
            lineToRelative(0.27f, 0.28f)
            verticalLineToRelative(0.79f)
            lineToRelative(4.25f, 4.25f)
            curveToRelative(0.41f, 0.41f, 1.08f, 0.41f, 1.49f, 0.0f)
            curveToRelative(0.41f, -0.41f, 0.41f, -1.08f, 0.0f, -1.49f)
            lineTo(15.5f, 14.0f)
            close()
            moveTo(9.5f, 14.0f)
            curveTo(7.01f, 14.0f, 5.0f, 11.99f, 5.0f, 9.5f)
            reflectiveCurveTo(7.01f, 5.0f, 9.5f, 5.0f)
            reflectiveCurveTo(14.0f, 7.01f, 14.0f, 9.5f)
            reflectiveCurveTo(11.99f, 14.0f, 9.5f, 14.0f)
            close()
        }
    }

    val Settings: ImageVector by lazy {
        icon("Settings") {
            moveTo(19.5f, 12.0f)
            curveToRelative(0.0f, -0.23f, -0.01f, -0.45f, -0.03f, -0.68f)
            lineToRelative(1.86f, -1.41f)
            curveToRelative(0.4f, -0.3f, 0.51f, -0.86f, 0.26f, -1.3f)
            lineToRelative(-1.87f, -3.23f)
            curveToRelative(-0.25f, -0.44f, -0.79f, -0.62f, -1.25f, -0.42f)
            lineToRelative(-2.15f, 0.91f)
            curveToRelative(-0.37f, -0.26f, -0.76f, -0.49f, -1.17f, -0.68f)
            lineToRelative(-0.29f, -2.31f)
            curveTo(14.8f, 2.38f, 14.37f, 2.0f, 13.87f, 2.0f)
            horizontalLineToRelative(-3.73f)
            curveTo(9.63f, 2.0f, 9.2f, 2.38f, 9.14f, 2.88f)
            lineTo(8.85f, 5.19f)
            curveToRelative(-0.41f, 0.19f, -0.8f, 0.42f, -1.17f, 0.68f)
            lineTo(5.53f, 4.96f)
            curveToRelative(-0.46f, -0.2f, -1.0f, -0.02f, -1.25f, 0.42f)
            lineTo(2.41f, 8.62f)
            curveToRelative(-0.25f, 0.44f, -0.14f, 0.99f, 0.26f, 1.3f)
            lineToRelative(1.86f, 1.41f)
            curveTo(4.51f, 11.55f, 4.5f, 11.77f, 4.5f, 12.0f)
            reflectiveCurveToRelative(0.01f, 0.45f, 0.03f, 0.68f)
            lineToRelative(-1.86f, 1.41f)
            curveToRelative(-0.4f, 0.3f, -0.51f, 0.86f, -0.26f, 1.3f)
            lineToRelative(1.87f, 3.23f)
            curveToRelative(0.25f, 0.44f, 0.79f, 0.62f, 1.25f, 0.42f)
            lineToRelative(2.15f, -0.91f)
            curveToRelative(0.37f, 0.26f, 0.76f, 0.49f, 1.17f, 0.68f)
            lineToRelative(0.29f, 2.31f)
            curveTo(9.2f, 21.62f, 9.63f, 22.0f, 10.13f, 22.0f)
            horizontalLineToRelative(3.73f)
            curveToRelative(0.5f, 0.0f, 0.93f, -0.38f, 0.99f, -0.88f)
            lineToRelative(0.29f, -2.31f)
            curveToRelative(0.41f, -0.19f, 0.8f, -0.42f, 1.17f, -0.68f)
            lineToRelative(2.15f, 0.91f)
            curveToRelative(0.46f, 0.2f, 1.0f, 0.02f, 1.25f, -0.42f)
            lineToRelative(1.87f, -3.23f)
            curveToRelative(0.25f, -0.44f, 0.14f, -0.99f, -0.26f, -1.3f)
            lineToRelative(-1.86f, -1.41f)
            curveTo(19.49f, 12.45f, 19.5f, 12.23f, 19.5f, 12.0f)
            close()
            moveTo(12.04f, 15.5f)
            curveToRelative(-1.93f, 0.0f, -3.5f, -1.57f, -3.5f, -3.5f)
            reflectiveCurveToRelative(1.57f, -3.5f, 3.5f, -3.5f)
            reflectiveCurveToRelative(3.5f, 1.57f, 3.5f, 3.5f)
            reflectiveCurveTo(13.97f, 15.5f, 12.04f, 15.5f)
            close()
        }
    }

    val SkipNext: ImageVector by lazy {
        icon("SkipNext") {
            moveTo(7.58f, 16.89f)
            lineToRelative(5.77f, -4.07f)
            curveToRelative(0.56f, -0.4f, 0.56f, -1.24f, 0.0f, -1.63f)
            lineTo(7.58f, 7.11f)
            curveTo(6.91f, 6.65f, 6.0f, 7.12f, 6.0f, 7.93f)
            verticalLineToRelative(8.14f)
            curveToRelative(0.0f, 0.81f, 0.91f, 1.28f, 1.58f, 0.82f)
            close()
            moveTo(16.0f, 7.0f)
            verticalLineToRelative(10.0f)
            curveToRelative(0.0f, 0.55f, 0.45f, 1.0f, 1.0f, 1.0f)
            reflectiveCurveToRelative(1.0f, -0.45f, 1.0f, -1.0f)
            verticalLineTo(7.0f)
            curveToRelative(0.0f, -0.55f, -0.45f, -1.0f, -1.0f, -1.0f)
            reflectiveCurveToRelative(-1.0f, 0.45f, -1.0f, 1.0f)
            close()
        }
    }

    val Sort: ImageVector by lazy {
        icon("Sort", autoMirror = true) {
            moveTo(4.0f, 18.0f)
            horizontalLineToRelative(4.0f)
            curveToRelative(0.55f, 0.0f, 1.0f, -0.45f, 1.0f, -1.0f)
            reflectiveCurveToRelative(-0.45f, -1.0f, -1.0f, -1.0f)
            lineTo(4.0f, 16.0f)
            curveToRelative(-0.55f, 0.0f, -1.0f, 0.45f, -1.0f, 1.0f)
            reflectiveCurveToRelative(0.45f, 1.0f, 1.0f, 1.0f)
            close()
            moveTo(3.0f, 7.0f)
            curveToRelative(0.0f, 0.55f, 0.45f, 1.0f, 1.0f, 1.0f)
            horizontalLineToRelative(16.0f)
            curveToRelative(0.55f, 0.0f, 1.0f, -0.45f, 1.0f, -1.0f)
            reflectiveCurveToRelative(-0.45f, -1.0f, -1.0f, -1.0f)
            lineTo(4.0f, 6.0f)
            curveToRelative(-0.55f, 0.0f, -1.0f, 0.45f, -1.0f, 1.0f)
            close()
            moveTo(4.0f, 13.0f)
            horizontalLineToRelative(10.0f)
            curveToRelative(0.55f, 0.0f, 1.0f, -0.45f, 1.0f, -1.0f)
            reflectiveCurveToRelative(-0.45f, -1.0f, -1.0f, -1.0f)
            lineTo(4.0f, 11.0f)
            curveToRelative(-0.55f, 0.0f, -1.0f, 0.45f, -1.0f, 1.0f)
            reflectiveCurveToRelative(0.45f, 1.0f, 1.0f, 1.0f)
            close()
        }
    }

    val Undo: ImageVector by lazy {
        icon("Undo", autoMirror = true) {
            moveTo(12.5f, 8.0f)
            curveToRelative(-2.65f, 0.0f, -5.05f, 0.99f, -6.9f, 2.6f)
            lineTo(3.71f, 8.71f)
            curveTo(3.08f, 8.08f, 2.0f, 8.52f, 2.0f, 9.41f)
            verticalLineTo(15.0f)
            curveToRelative(0.0f, 0.55f, 0.45f, 1.0f, 1.0f, 1.0f)
            horizontalLineToRelative(5.59f)
            curveToRelative(0.89f, 0.0f, 1.34f, -1.08f, 0.71f, -1.71f)
            lineToRelative(-1.91f, -1.91f)
            curveToRelative(1.39f, -1.16f, 3.16f, -1.88f, 5.12f, -1.88f)
            curveToRelative(3.16f, 0.0f, 5.89f, 1.84f, 7.19f, 4.5f)
            curveToRelative(0.27f, 0.56f, 0.91f, 0.84f, 1.5f, 0.64f)
            curveToRelative(0.71f, -0.23f, 1.07f, -1.04f, 0.75f, -1.72f)
            curveTo(20.23f, 10.42f, 16.65f, 8.0f, 12.5f, 8.0f)
            close()
        }
    }

}
