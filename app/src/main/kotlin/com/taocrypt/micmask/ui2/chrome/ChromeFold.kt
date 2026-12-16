// MicMask 展开 / 收起的公共组件：内容用 AnimatedVisibility（向下展开 + 淡入 / 向上收起 + 淡出，弹簧），箭头 0→180° 旋转，
// 高度变化的容器用 animateContentSize。系统「移除动画」（动画时长缩放 = 0）时直接显示 / 隐藏，没有过渡。省电模式不影响。
// MicMask 自写，GPL-3.0。
package com.taocrypt.micmask.ui2.chrome

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Icon

object FoldMotion {
    /** 高度：略带阻尼的弹簧（不回弹过冲），约 250–300 ms 落定 */
    val size: FiniteAnimationSpec<IntSize> = spring(dampingRatio = 0.92f, stiffness = Spring.StiffnessMediumLow, visibilityThreshold = IntSize(1, 1))
    val fadeIn: FiniteAnimationSpec<Float> = tween(220, delayMillis = 40)
    val fadeOut: FiniteAnimationSpec<Float> = tween(150)
    val rotate: FiniteAnimationSpec<Float> = spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow)
}

/** 可折叠内容：[visible] 变化时向下展开 / 向上收起 */
@Composable
fun FoldContent(visible: Boolean, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    if (rememberAnimationsOff()) {
        if (visible) Column(modifier, content = content)
        return
    }
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = expandVertically(FoldMotion.size, expandFrom = Alignment.Top) + fadeIn(FoldMotion.fadeIn),
        exit = shrinkVertically(FoldMotion.size, shrinkTowards = Alignment.Top) + fadeOut(FoldMotion.fadeOut),
    ) { Column(content = content) }
}

/** 展开箭头：收起时朝下，展开时转到朝上（0→180°） */
@Composable
fun FoldArrow(open: Boolean, tint: Color, modifier: Modifier = Modifier, size: Dp = 20.dp, contentDescription: String? = null) {
    val off = rememberAnimationsOff()
    val target = if (open) 180f else 0f
    val rot by animateFloatAsState(target, if (off) tween(0) else FoldMotion.rotate, label = "foldArrow")
    Icon(Icons.Rounded.KeyboardArrowDown, contentDescription, tint = tint,
        modifier = modifier.size(size).graphicsLayer { rotationZ = rot })
}

/** 高度会随展开内容变化的容器：平滑过渡高度（移除动画时不做） */
@Composable
fun Modifier.foldContentSize(): Modifier =
    if (rememberAnimationsOff()) this else this.animateContentSize(FoldMotion.size)
