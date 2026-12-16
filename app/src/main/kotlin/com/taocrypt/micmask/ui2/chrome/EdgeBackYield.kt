// MicMask 翻页手势让位：主页横向翻页（HorizontalPager）在屏幕左右边缘的系统返回手势区域内不抢横向拖动，
// 让系统返回手势（及预测性返回）先拿到。思路参考 katiusu/MiuixExample（Unlicense）ui/util/PagerSwipeOverride.kt 与
// miuix PagerGestureUtils 的「在 Initial 阶段先判定手势归属」，实现为 MicMask 自写（GPL-3.0）：
// 按下点落在 WindowInsets.systemGestures 的左 / 右区内时，本次手势里以横向为主的移动在 Initial 阶段被消费，
// Pager 的拖动检测看到已消费事件即放弃；纵向为主的移动（列表滚动）不受影响，点按也不受影响。
// 三键导航时系统手势区宽度为 0，本修饰符什么都不做。
package com.taocrypt.micmask.ui2.chrome

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import kotlin.math.abs

/** 加在包住 HorizontalPager 的全屏容器上（坐标与屏幕一致） */
@Composable
fun Modifier.yieldEdgeToSystemBack(enabled: Boolean = true): Modifier {
    if (!enabled) return this
    val density = LocalDensity.current
    val ld = LocalLayoutDirection.current
    val g = WindowInsets.systemGestures
    val left = g.getLeft(density, ld)
    val right = g.getRight(density, ld)
    if (left <= 0 && right <= 0) return this
    return this.pointerInput(left, right) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val x = down.position.x
            val inEdge = (left > 0 && x < left) || (right > 0 && x > size.width - right)
            if (!inEdge) return@awaitEachGesture
            val slop = viewConfiguration.touchSlop
            var acc = Offset.Zero
            while (true) {
                val ev = awaitPointerEvent(PointerEventPass.Initial)
                val c = ev.changes.firstOrNull { it.id == down.id } ?: break
                if (!c.pressed) break
                acc += c.positionChange()
                val ax = abs(acc.x)
                val ay = abs(acc.y)
                if (ay > slop && ay >= ax) break          // 纵向滚动：不再干预
                if (ax > slop * 0.5f && ax > ay) c.consume()  // 横向为主：让给系统返回手势，Pager 不翻页
            }
        }
    }
}
