package com.taocrypt.micmask.ui2.chrome

import android.os.Build
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * 外观设置里与「界面外壳」有关的几项（存 prefs "ui"，在 V2App 的 UiPrefs 里读写）。
 * @param topBar 模糊顶栏（默认开）
 * @param navStyle 底栏样式：[NAV_SOFT] 柔光玻璃 / [NAV_LIQUID] 液态玻璃（uiround2：原「柔光玻璃」「液态玻璃」两个开关与「高斯模糊」合并为一个下拉；
 *   默认液态玻璃可用时选液态玻璃，不可用时只能柔光玻璃）
 * @param rail 宽屏时用左侧侧栏代替底栏（默认开）
 * @param blurOff 当前是否因省电模式关闭模糊（外观「省电模式时关闭模糊」开着且系统处于省电模式）：顶栏 / 底栏 / 侧栏 / 下拉面板退回半透明纯色，液态玻璃退回柔光样式的纯色底栏
 * @param squircle 连续曲率圆角（默认开）
 * @param predictiveBack 预测性返回动画（默认开）
 */
@Immutable
data class ChromeStyle(
    val topBar: Boolean = true,
    val navStyle: Int = NAV_LIQUID,
    val rail: Boolean = true,
    val blurOff: Boolean = false,
    val squircle: Boolean = true,
    val predictiveBack: Boolean = true,
) {
    /** 实际是否用柔光玻璃底栏（液态玻璃不可用或省电关模糊时自动回退） */
    val useSoftGlass: Boolean get() = navStyle != NAV_LIQUID || !ChromeCaps.liquidGlass || blurOff

    companion object {
        const val NAV_SOFT = 0
        const val NAV_LIQUID = 1
        /** 没选过时的默认底栏：液态玻璃可用（Android 13+）就用液态玻璃，否则柔光玻璃 */
        val defaultNav: Int get() = if (ChromeCaps.liquidGlass) NAV_LIQUID else NAV_SOFT
    }
}

object ChromeCaps {
    /** 液态玻璃底栏（miuix-blur 的 RuntimeShader 背景采样）需要 Android 13（API 33）及以上 */
    val liquidGlass: Boolean get() = Build.VERSION.SDK_INT >= 33

    /** 柔光玻璃与模糊顶栏的实时模糊（haze 走 RenderEffect）需要 Android 12（API 31）及以上；更低版本是半透明底色 */
    val realBlur: Boolean get() = Build.VERSION.SDK_INT >= 31

    /** OS3 动态背景的流动着色器（AGSL RuntimeShader）需要 Android 13 及以上；更低版本是静态渐变 */
    val dynamicBg: Boolean get() = Build.VERSION.SDK_INT >= 33
}

val LocalChrome = staticCompositionLocalOf { ChromeStyle() }
