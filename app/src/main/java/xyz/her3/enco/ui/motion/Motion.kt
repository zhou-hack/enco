package xyz.her3.enco.ui.motion

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer

/**
 * 界面动效共用的时长和弹簧参数。这些值只影响运动的手感，不改变任何控件的颜色、形状和尺寸。
 */
internal object Motion {
    /** 选中项从一个位置移动到另一个位置：略带回弹，但不 overshoot 得太多。 */
    fun <T> selection(): AnimationSpec<T> = spring(dampingRatio = .78f, stiffness = Spring.StiffnessMediumLow)

    /** 按下与松开的反馈：快速、紧凑。 */
    fun <T> press(): AnimationSpec<T> = spring(dampingRatio = .7f, stiffness = Spring.StiffnessMedium)

    /** 浮层（菜单、弹窗、抽屉）的出现与消失。 */
    fun <T> appear(): FiniteAnimationSpec<T> = tween(180)

    fun <T> disappear(): FiniteAnimationSpec<T> = tween(130)

    /** 按住时缩小到的比例。 */
    const val PRESSED_SCALE: Float = .94f
}

/**
 * 按压反馈：按住时缩到 [scale]，松手后由弹簧弹回。只改变缩放，不改变控件的颜色、形状和尺寸。
 *
 * 传入 [interaction] 时与使用同一数据源的 clickable 共享按压状态；不传则自己创建一个。
 */
internal fun Modifier.pressScale(
    scale: Float = Motion.PRESSED_SCALE,
    enabled: Boolean = true,
    interaction: MutableInteractionSource? = null,
): Modifier =
    composed {
        val source = interaction ?: remember { MutableInteractionSource() }
        val pressed by source.collectIsPressedAsState()
        val progress by
            animateFloatAsState(if (pressed && enabled) 1f else 0f, Motion.press(), label = "pressScale")
        graphicsLayer {
            val factor = 1f - (1f - scale) * progress
            scaleX = factor
            scaleY = factor
        }
    }

/**
 * 浮层出现时的入场动画：从略小、透明过渡到原尺寸、不透明。
 * 不改变浮层的颜色、形状和最终尺寸。
 */
internal fun Modifier.appearScale(): Modifier =
    composed {
        // 首次组合时目标值是 0，下一帧才变成 1，动画才会真正播放。
        var shown by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { shown = true }
        val progress by animateFloatAsState(if (shown) 1f else 0f, Motion.appear(), label = "appearScale")
        graphicsLayer {
            alpha = progress
            val factor = .96f + .04f * progress
            scaleX = factor
            scaleY = factor
        }
    }
