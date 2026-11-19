package xyz.her3.enco.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EncoContentPage(
    horizontalPadding: Dp = 18.dp,
    footer: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val ime = WindowInsets.ime
    val imeTarget = WindowInsets.imeAnimationTarget
    val systemInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    val safeDrawing = WindowInsets.safeDrawing
    // 列表只按键盘的最终高度调整，底部输入栏再跟随实际动画位置。
    val pageInsets =
        if (footer == null) {
            safeDrawing
        } else {
            systemInsets
                .only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
                .union(imeTarget.only(WindowInsetsSides.Bottom))
        }
    Box(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .align(Alignment.TopCenter)
                .windowInsetsPadding(pageInsets)
                .widthIn(max = 560.dp)
                .fillMaxSize()
                .padding(horizontal = horizontalPadding, vertical = 10.dp),
        ) {
            content()
            if (footer != null) {
                Box(
                    Modifier.offset {
                        val bottom = systemInsets.getBottom(this)
                        val target = maxOf(imeTarget.getBottom(this), bottom)
                        val current = maxOf(ime.getBottom(this), bottom)
                        IntOffset(0, target - current)
                    },
                ) {
                    footer()
                }
            }
        }
    }
}
