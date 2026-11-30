package com.example.myapplication.frontEnd.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Icons the app needs that aren't in Compose's built-in icon set.
 *
 * Drawn here as simple shapes so no extra icon library is needed. Like built-in
 * icons, they take the colour of whatever button or text they sit in.
 *
 * Citation: drawn with help from Claude (Anthropic), November 2026.
 */
object AppIcons {

    /** A simple QR code: three corner squares and a few small squares. */
    val QrCode: ImageVector by lazy {
        ImageVector.Builder(
            name = "QrCode",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            // Even-odd filling turns nested squares into rings
            path(fill = SolidColor(Color.Black), pathFillType = PathFillType.EvenOdd) {
                cornerSquare(3f, 3f)
                cornerSquare(14f, 3f)
                cornerSquare(3f, 14f)

                square(14f, 14f, 2f)
                square(19f, 14f, 2f)
                square(16.5f, 16.5f, 2f)
                square(14f, 19f, 2f)
                square(19f, 19f, 2f)
            }
        }.build()
    }

    /** A QR "finder" square: a 7×7 ring with a 3×3 square in the middle. */
    private fun PathBuilder.cornerSquare(x: Float, y: Float) {
        square(x, y, 7f)
        square(x + 1f, y + 1f, 5f)
        square(x + 2f, y + 2f, 3f)
    }

    private fun PathBuilder.square(x: Float, y: Float, size: Float) {
        moveTo(x, y)
        horizontalLineToRelative(size)
        verticalLineToRelative(size)
        horizontalLineToRelative(-size)
        close()
    }
}