// MicMask 界面外壳（顶栏 / 底栏 / 侧栏 / 下拉弹窗）共用的弹簧动画与按压反馈。
// 弹簧参数（阻尼 + 响应时间 → 刚度的换算，以及各场景的取值）与按压缩放公式改编自
// compose-miuix-ui/miuix 0.9.5 的 miuix-glass（GlassMotion.kt / GlassPress.kt）与 miuix-ui（MiuixEasing.kt），
// Copyright 2026 compose-miuix-ui contributors，Apache License 2.0（全文见 notices/Apache-2.0.txt）。
// 设计参考 katiusu/NetPilot（Apache-2.0）。MicMask 以 GPL-3.0 发布。
package com.taocrypt.micmask.ui2.chrome

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.requireDensity
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min

/** 界面外壳用到的弹簧（damping 阻尼比，response 响应时间秒；刚度 = (2π / response)²） */
object ChromeMotion {
    fun <T> springOf(damping: Float, response: Float, visibilityThreshold: T? = null): SpringSpec<T> {
        val k = (2.0 * PI / response).let { it * it }.toFloat()
        return spring(dampingRatio = damping, stiffness = k, visibilityThreshold = visibilityThreshold)
    }

    /** 底栏 / 侧栏指示器：前沿快、后沿慢，移动时胶囊被拉长再收回 */
    fun <T> indicatorLead(): SpringSpec<T> = springOf(0.7f, 0.4f)
    fun <T> indicatorTrail(): SpringSpec<T> = springOf(0.75f, 0.5f)
    fun <T> edge(leading: Boolean): SpringSpec<T> = if (leading) indicatorLead() else indicatorTrail()

    /** 按下 / 松开 */
    fun <T> pressDown(): SpringSpec<T> = springOf(0.99f, 0.15f)
    fun <T> pressUp(): SpringSpec<T> = springOf(0.99f, 0.3f)

    /** 下拉弹窗：尺寸与中心点走两条快慢不同的弹簧，展开轨迹是一段弧 */
    fun arcBounds(entering: Boolean): SpringSpec<Float> = if (entering) springOf(0.8f, 0.35f) else springOf(0.8f, 0.22f)
    fun arcPosition(entering: Boolean): SpringSpec<Float> = if (entering) springOf(0.8f, 0.22f) else springOf(0.8f, 0.35f)

    /** 顶栏底带出现 / 消失 */
    const val BAND_FADE_MS = 120

    /** 按压缩放：固定内缩 [PRESS_INSET_DP]，小控件缩得多，但不小于 [PRESS_SCALE_MIN]；大面积（卡片）不小于 [PRESS_SCALE_MIN_LARGE] */
    const val PRESS_INSET_DP = 10f
    const val PRESS_SCALE_MIN = 0.9f
    const val PRESS_SCALE_MIN_LARGE = 0.975f
    const val LARGE_SIDE_DP = 96f

    fun pressScale(shorterSidePx: Float, density: Float): Float {
        if (shorterSidePx <= 0f) return 1f
        val floor = if (shorterSidePx / density >= LARGE_SIDE_DP) PRESS_SCALE_MIN_LARGE else PRESS_SCALE_MIN
        return max((shorterSidePx - PRESS_INSET_DP * density) / shorterSidePx, floor)
    }
}

/**
 * 按钮的按压反馈：按下时按弹簧缩小、松开回弹，并叠一层轻微的深色遮罩（替代 Miuix 默认只变色的反馈）。
 * 作为 LocalIndication 提供给整棵界面：Miuix 的 Button / TextButton / 可点 Card / Surface 默认都读 LocalIndication。
 * 只改绘制（不改布局），所以不影响点击区域和排版。
 */
class SpringPressIndication(private val overlay: Color) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = Instance(interactionSource, overlay)
    override fun hashCode(): Int = overlay.hashCode()
    override fun equals(other: Any?): Boolean = other is SpringPressIndication && other.overlay == overlay

    private class Instance(private val source: InteractionSource, private val overlay: Color) : Modifier.Node(), DrawModifierNode {
        private val scale = Animatable(1f)
        private val alpha = Animatable(0f)
        private var target = 1f
        private var job: Job? = null
        private var lastShorter = 0f

        override fun onAttach() {
            coroutineScope.launch {
                val presses = mutableListOf<PressInteraction.Press>()
                source.interactions.collect { i ->
                    when (i) {
                        is PressInteraction.Press -> presses.add(i)
                        is PressInteraction.Release -> presses.remove(i.press)
                        is PressInteraction.Cancel -> presses.remove(i.press)
                    }
                    animate(presses.isNotEmpty())
                }
            }
        }

        private fun animate(pressed: Boolean) {
            val t = if (pressed) ChromeMotion.pressScale(lastShorter, requireDensity().density) else 1f
            if (t == target && pressed == (alpha.targetValue > 0f)) return
            target = t
            job?.cancel()
            job = coroutineScope.launch {
                launch { alpha.animateTo(if (pressed) 1f else 0f, if (pressed) ChromeMotion.pressDown() else ChromeMotion.pressUp()) }
                scale.animateTo(t, if (pressed) ChromeMotion.pressDown() else ChromeMotion.pressUp())
            }
            invalidateDraw()
        }

        override fun ContentDrawScope.draw() {
            lastShorter = min(size.width, size.height)
            val s = scale.value
            val a = alpha.value
            if (s == 1f && a == 0f) { drawContent(); return }
            scale(s) {
                this@draw.drawContent()
                if (a > 0f) drawRect(overlay.copy(alpha = overlay.alpha * a))
            }
        }
    }
}

/**
 * 给自己画的可点元素（返回按钮、底栏 / 侧栏项、弹窗选项）加弹簧按压缩放。
 * 只观察手势、不消费，所以和 clickable 并存时点击照常触发。
 */
fun Modifier.springPress(enabled: Boolean = true, minScale: Float = 0.9f): Modifier = if (!enabled) this else composed {
    var pressed by remember { mutableStateOf(false) }
    val s by animateFloatAsState(if (pressed) minScale else 1f,
        if (pressed) ChromeMotion.pressDown() else ChromeMotion.pressUp(), label = "springPress")
    this
        .pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                pressed = true
                waitForUpOrCancellation(pass = PointerEventPass.Initial)
                pressed = false
            }
        }
        .graphicsLayer { scaleX = s; scaleY = s }
}

@Composable
internal fun rememberSpringPressIndication(overlay: Color): SpringPressIndication = remember(overlay) { SpringPressIndication(overlay) }
