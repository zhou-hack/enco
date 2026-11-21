package xyz.her3.enco.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal data class EncoNavigationColors(
    val surface: Color,
    val selectedContent: Color,
    val mutedContent: Color,
    val disabledContent: Color,
    val selected: Color,
    val pressed: Color,
)

internal data class EncoColors(
    val backdrop: Color,
    val glow: Color,
    val background: Color,
    val panel: Color,
    val inset: Color,
    val line: Color,
    val text: Color,
    val muted: Color,
    val accent: Color,
    val onAccent: Color,
    val accentTint: Color,
    val positive: Color,
    val positiveTint: Color,
    val warning: Color,
    val error: Color,
    val navigation: EncoNavigationColors,
)

private val Light =
    EncoColors(
        backdrop = Color(0xFFF0EEE6),
        glow = Color(0xFFFAF9F5),
        background = Color(0xFFFAF9F5),
        panel = Color(0xFFFFFDF8),
        inset = Color(0xFFF0EEE6),
        line = Color(0xFFE1DCD2),
        text = Color(0xFF25231F),
        muted = Color(0xFF645F54),
        accent = Color(0xFF435BA9),
        onAccent = Color.White,
        accentTint = Color(0xFFD9E4FA),
        positive = Color(0xFF29644F),
        positiveTint = Color(0xFFE0F1E9),
        warning = Color(0xFF8A5A16),
        error = Color(0xFFA23542),
        navigation =
            EncoNavigationColors(
                surface = Color(0xFFF0EEE6),
                selectedContent = Color(0xFF25231F),
                mutedContent = Color(0xFF645F54),
                disabledContent = Color(0xFF858075),
                selected = Color(0xFFE6E2D8),
                pressed = Color(0xFFDBD6CB),
            ),
    )

private val Dark =
    EncoColors(
        backdrop = Color(0xFF222E46),
        glow = Color(0xFF2A3B56),
        background = Color(0xFF1C1D26),
        panel = Color(0xFF2A2E39),
        inset = Color(0xFF353945),
        line = Color(0xFF3E4453),
        text = Color(0xFFEDF0F8),
        muted = Color(0xFFB3BED2),
        accent = Color(0xFFB5C5FF),
        onAccent = Color(0xFF172855),
        accentTint = Color(0xFF313F64),
        positive = Color(0xFFA7DCC7),
        positiveTint = Color(0xFF253E38),
        warning = Color(0xFFFFD08A),
        error = Color(0xFFFFACB3),
        navigation =
            EncoNavigationColors(
                surface = Color(0xFF2A2E39),
                selectedContent = Color(0xFFEDF0F8),
                mutedContent = Color(0xFFB0B8C8),
                disabledContent = Color(0xFF777F90),
                selected = Color(0xFF363C4B),
                pressed = Color(0xFF414756),
            ),
    )

internal val LocalEncoColors = staticCompositionLocalOf { Light }

@Composable
internal fun EncoTheme(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalEncoColors provides if (isSystemInDarkTheme()) Dark else Light, content = content)
}

@Composable
internal fun EncoBackdrop(content: @Composable BoxScope.() -> Unit) {
    val colors = LocalEncoColors.current
    Box(
        Modifier.fillMaxSize().drawWithCache {
            val background = Brush.verticalGradient(listOf(colors.backdrop, colors.background), endY = size.height)
            val glow =
                Brush.radialGradient(
                    colors = listOf(colors.glow, colors.glow.copy(alpha = 0f)),
                    center = Offset(size.width * .82f, size.height * .08f),
                    radius = size.width * 1.08f,
                )
            onDrawBehind {
                drawRect(background)
                drawRect(glow)
            }
        },
        content = content,
    )
}

@Composable
internal fun Modifier.floatingSurface(shape: Shape = CircleShape): Modifier {
    val colors = LocalEncoColors.current
    return shadow(4.dp, shape, ambientColor = Color.Black.copy(alpha = .22f), spotColor = Color.Black.copy(alpha = .45f))
        .clip(shape)
        .background(colors.panel.copy(alpha = .88f))
        .border(1.dp, colors.panel.copy(alpha = .66f), shape)
}

@Composable
internal fun EncoText(
    text: String,
    modifier: Modifier = Modifier,
    size: TextUnit = 14.sp,
    color: Color = LocalEncoColors.current.text,
    weight: FontWeight = FontWeight.Normal,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    BasicText(
        text,
        modifier,
        style = TextStyle(color = color, fontSize = size, lineHeight = size * 1.4f, fontWeight = weight),
        maxLines = maxLines,
        overflow = overflow,
    )
}
