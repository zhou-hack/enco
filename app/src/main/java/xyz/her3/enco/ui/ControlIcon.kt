package xyz.her3.enco.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import xyz.her3.enco.ui.theme.LocalEncoColors

internal enum class ControlSymbol {
    PHONE,
    LINK,
    LAYERS,
    CAPTURE,
    BACK,
    HOME,
    CLOSE,
    CHECK,
    NEXT,
    CHAT,
    MENU,
    EDIT,
    PLUS,
    DOWN,
    UP,
    PLAN,
    SEND,
    STOP,
    MIC,
    SETTINGS,
    CALENDAR,
    TRASH,
    FILE,
}

@Composable
internal fun ControlIcon(
    symbol: ControlSymbol,
    modifier: Modifier = Modifier,
    color: Color = LocalEncoColors.current.text,
) {
    Canvas(modifier.size(24.dp)) {
        val unit = size.minDimension / 24f
        val stroke = 1.7f * unit

        fun point(
            x: Int,
            y: Int,
        ) = Offset(x * unit, y * unit)

        fun line(
            x: Int,
            y: Int,
            toX: Int,
            toY: Int,
        ) {
            drawLine(color, point(x, y), point(toX, toY), stroke, StrokeCap.Round)
        }

        fun rectangle(
            x: Int,
            y: Int,
            width: Int,
            height: Int,
            radius: Int,
        ) {
            drawRoundRect(
                color,
                topLeft = point(x, y),
                size = Size(width * unit, height * unit),
                cornerRadius = CornerRadius(radius * unit),
                style = Stroke(stroke),
            )
        }
        when (symbol) {
            ControlSymbol.PHONE -> {
                rectangle(6, 2, 12, 20, 3)
                line(10, 18, 14, 18)
                drawCircle(color, 1.4f * unit, point(12, 10))
            }

            ControlSymbol.LINK -> {
                rectangle(2, 8, 10, 8, 4)
                rectangle(12, 8, 10, 8, 4)
                line(8, 12, 16, 12)
            }

            ControlSymbol.LAYERS -> {
                rectangle(8, 4, 12, 12, 2)
                line(4, 8, 4, 20)
                line(4, 20, 16, 20)
            }

            ControlSymbol.CAPTURE -> {
                line(3, 8, 3, 3)
                line(3, 3, 8, 3)
                line(16, 3, 21, 3)
                line(21, 3, 21, 8)
                line(21, 16, 21, 21)
                line(21, 21, 16, 21)
                line(8, 21, 3, 21)
                line(3, 21, 3, 16)
                rectangle(8, 8, 8, 8, 1)
            }

            ControlSymbol.BACK -> {
                line(20, 12, 4, 12)
                line(4, 12, 10, 6)
                line(4, 12, 10, 18)
            }

            ControlSymbol.HOME -> {
                line(3, 11, 12, 3)
                line(12, 3, 21, 11)
                line(6, 10, 6, 20)
                line(6, 20, 18, 20)
                line(18, 20, 18, 10)
            }

            ControlSymbol.CLOSE -> {
                line(6, 6, 18, 18)
                line(6, 18, 18, 6)
            }

            ControlSymbol.CHECK -> {
                line(5, 12, 10, 17)
                line(10, 17, 19, 7)
            }

            ControlSymbol.NEXT -> {
                line(9, 5, 16, 12)
                line(16, 12, 9, 19)
            }

            ControlSymbol.CHAT -> {
                rectangle(3, 4, 18, 13, 4)
                line(7, 17, 7, 21)
                line(7, 21, 12, 17)
                line(8, 10, 16, 10)
            }

            ControlSymbol.MIC -> {
                rectangle(9, 3, 6, 11, 3)
                drawArc(color, 0f, 180f, false, point(6, 6), Size(12 * unit, 12 * unit), style = Stroke(stroke))
                line(12, 18, 12, 21)
                line(9, 21, 15, 21)
            }

            ControlSymbol.SETTINGS -> {
                line(4, 6, 20, 6)
                line(4, 12, 20, 12)
                line(4, 18, 20, 18)
                line(9, 4, 9, 8)
                line(15, 10, 15, 14)
                line(10, 16, 10, 20)
            }

            ControlSymbol.CALENDAR -> {
                rectangle(3, 5, 18, 16, 4)
                line(7, 3, 7, 7)
                line(17, 3, 17, 7)
                line(4, 10, 20, 10)
                line(8, 15, 10, 15)
                line(14, 15, 16, 15)
            }

            ControlSymbol.MENU -> {
                line(4, 6, 20, 6)
                line(4, 12, 20, 12)
                line(4, 18, 20, 18)
            }

            ControlSymbol.EDIT -> {
                line(11, 4, 4, 4)
                line(4, 4, 4, 20)
                line(4, 20, 20, 20)
                line(20, 20, 20, 13)
                line(10, 15, 14, 14)
                line(14, 14, 21, 7)
                line(21, 7, 18, 4)
                line(18, 4, 11, 11)
                line(11, 11, 10, 15)
            }

            ControlSymbol.PLUS -> {
                line(5, 12, 19, 12)
                line(12, 5, 12, 19)
            }

            ControlSymbol.DOWN -> {
                line(6, 9, 12, 15)
                line(12, 15, 18, 9)
            }

            ControlSymbol.UP -> {
                line(6, 15, 12, 9)
                line(12, 9, 18, 15)
            }

            ControlSymbol.PLAN -> {
                rectangle(5, 3, 14, 18, 2)
                line(9, 8, 15, 8)
                line(9, 12, 15, 12)
                line(9, 16, 13, 16)
            }

            ControlSymbol.SEND -> {
                line(12, 20, 12, 4)
                line(6, 10, 12, 4)
                line(12, 4, 18, 10)
            }

            ControlSymbol.STOP -> {
                rectangle(6, 6, 12, 12, 2)
            }

            ControlSymbol.TRASH -> {
                rectangle(6, 7, 12, 14, 2)
                line(4, 7, 20, 7)
                line(9, 4, 15, 4)
                line(10, 10, 10, 17)
                line(14, 10, 14, 17)
            }

            ControlSymbol.FILE -> {
                line(6, 3, 14, 3)
                line(14, 3, 19, 8)
                line(19, 8, 19, 21)
                line(19, 21, 6, 21)
                line(6, 21, 6, 3)
                line(14, 3, 14, 8)
                line(14, 8, 19, 8)
                line(9, 12, 16, 12)
                line(9, 16, 16, 16)
            }
        }
    }
}
