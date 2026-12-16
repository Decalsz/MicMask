// MicMask 连续曲率圆角（「设置 → 外观 → 形状 → 连续曲率圆角」）。
// 思路参考 katiusu/MiuixExample（Unlicense）的 ui/theme/SquircleShape.kt；路径用 Miuix 0.9.4 自带的 miuix-squircle
// （compose-miuix-ui/miuix，Apache-2.0，Copyright 2026 compose-miuix-ui contributors）的 Path.addSquircleRect（G2 连续曲率角，
// 角区为 1.1 倍半径的三次贝塞尔过渡），纯路径实现，所有 Android 版本可用。MicMask 部分以 GPL-3.0 发布。
package com.taocrypt.micmask.ui2.chrome

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import top.yukonga.miuix.kmp.squircle.addSquircleRect

/** 外观里「连续曲率圆角」是否开启（Miuix 组件另由 LocalSquircleEnabled 控制，二者在 V2App 一起提供） */
val LocalChromeSquircle = staticCompositionLocalOf { true }

/** 四角同半径的圆角矩形：[smooth] = true 为连续曲率（超椭圆 / G2），false 为普通圆弧角 */
class ChromeSquircleShape(private val radius: Dp, private val smooth: Boolean = true) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        if (size.width <= 0f || size.height <= 0f) return Outline.Rectangle(androidx.compose.ui.geometry.Rect(0f, 0f, size.width, size.height))
        val r = with(density) { radius.toPx() }.coerceIn(0f, size.minDimension / 2f)
        if (!smooth || r <= 0f) return Outline.Rounded(RoundRect(0f, 0f, size.width, size.height, CornerRadius(r, r)))
        val p = Path()
        p.addSquircleRect(size.width, size.height, r)
        return Outline.Generic(p)
    }

    override fun equals(other: Any?): Boolean = other is ChromeSquircleShape && other.radius == radius && other.smooth == smooth
    override fun hashCode(): Int = radius.hashCode() * 31 + smooth.hashCode()
}

/** 按外观设置取形状：开了连续曲率圆角用超椭圆，否则普通圆角 */
@Composable
fun chromeShape(radius: Dp): Shape {
    val smooth = LocalChromeSquircle.current
    return remember(radius, smooth) { ChromeSquircleShape(radius, smooth) }
}
