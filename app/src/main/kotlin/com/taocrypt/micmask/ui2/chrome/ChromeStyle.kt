package com.taocrypt.micmask.ui2.chrome

import android.os.Build
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * 外观设置里与「界面外壳」有关的几项（存 prefs "ui"，在 V2App 的 UiPrefs 里读写）。
 * @param topBar 模糊顶栏（默认开）
 * @param softGlass 底栏用柔光玻璃（默认开，同 NetPilot 的默认底栏样式）；液态玻璃不可用时无论此项都用柔光玻璃
 * @param liquidLens 液态玻璃底栏：开 = 透镜折射，关 = 高斯模糊（原「液态玻璃」开关）
 * @param rail 宽屏时用左侧侧栏代替底栏（默认开）
 */
@Immutable
data class ChromeStyle(
    val topBar: Boolean = true,
    val softGlass: Boolean = true,
    val liquidLens: Boolean = true,
    val rail: Boolean = true,
) {
    /** 实际是否用柔光玻璃底栏（液态玻璃不可用时自动回退） */
    val useSoftGlass: Boolean get() = softGlass || !ChromeCaps.liquidGlass
}

object ChromeCaps {
    /** 液态玻璃底栏（miuix-blur 的 RuntimeShader 背景采样）需要 Android 13（API 33）及以上 */
    val liquidGlass: Boolean get() = Build.VERSION.SDK_INT >= 33

    /** 柔光玻璃与模糊顶栏的实时模糊（haze 走 RenderEffect）需要 Android 12（API 31）及以上；更低版本是半透明底色 */
    val realBlur: Boolean get() = Build.VERSION.SDK_INT >= 31
}

val LocalChrome = staticCompositionLocalOf { ChromeStyle() }
