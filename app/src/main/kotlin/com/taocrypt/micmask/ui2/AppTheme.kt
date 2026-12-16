package com.taocrypt.micmask.ui2

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.taocrypt.micmask.tr
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController
import top.yukonga.miuix.kmp.theme.ThemePaletteStyle

// ------------------------------------------------------------------ App 主题（外观设置存 prefs "ui"），App 本体与悬浮窗共用

/** 主色候选（设置 → 外观 → 主色）；第 0 项「壁纸取色」= 不指定主色，用系统动态取色 */
internal val KeyColors get() = listOf(tr("壁纸取色") to null, tr("蓝") to Color(0xFF3482FF), tr("绿") to Color(0xFF36D167),
    tr("紫") to Color(0xFF7C4DFF), tr("橙") to Color(0xFFFF5722), tr("粉") to Color(0xFFE91E63), tr("青") to Color(0xFF00BCD4))

/** 由外观设置决定 Miuix 主题：[mode] 0 跟随系统 1 浅色 2 深色；[monet] 动态取色；[key] 主色下标（见 [KeyColors]） */
internal fun micMaskThemeController(mode: Int, monet: Boolean, key: Int): ThemeController {
    val m = when (mode) {
        1 -> if (monet) ColorSchemeMode.MonetLight else ColorSchemeMode.Light
        2 -> if (monet) ColorSchemeMode.MonetDark else ColorSchemeMode.Dark
        else -> if (monet) ColorSchemeMode.MonetSystem else ColorSchemeMode.System
    }
    return if (monet) ThemeController(m, keyColor = KeyColors.getOrNull(key)?.second, paletteStyle = ThemePaletteStyle.TonalSpot)
    else ThemeController(m)
}

/** 深色 + 纯黑开启时，把背景/表面换成 #000，卡片用极深灰保持层次（OLED 省电） */
@Composable
internal fun OledTheme(controller: ThemeController, oled: Boolean, content: @Composable () -> Unit) {
    MiuixTheme(controller = controller) {
        val base = MiuixTheme.colorScheme
        // uiround3：原来「纯黑且深色」时把 content 包进内层 MiuixTheme、否则直接 content()——两个分支是不同的调用位置，
        // 深浅色 / 纯黑一切换，整个界面子树被销毁重建，rememberSaveable（当前二级页、tab、滚动位置）全部丢失而退回主页。
        // 改为始终套同一个内层 MiuixTheme，只换颜色（colors 版 MiuixTheme 只覆盖颜色 / 字体 / 按压 / 回弹，与外层取值相同），组合结构不变。
        val black = Color.Black
        val colors = if (oled && base.background.luminance() < 0.5f) base.copy(background = black, surface = black, surfaceVariant = black,
            surfaceContainer = Color(0xFF121212), surfaceContainerHigh = Color(0xFF1A1A1A),
            surfaceContainerHighest = Color(0xFF222222)) else base
        MiuixTheme(colors = colors, content = content)
    }
}

/**
 * 不在 [V2App] 里的界面（如 Service 里的悬浮窗）用：读取同一份外观设置，套与 App 一致的 Miuix 主题（深浅色、动态取色、主色、纯黑）。
 * 设置在悬浮窗打开时读一次；悬浮窗开着时改外观，下次打开生效。
 */
@Composable
fun MicMaskTheme(ctx: Context, content: @Composable () -> Unit) {
    val sp = remember { ctx.getSharedPreferences("ui", 0) }
    val mode = sp.getInt("mode", 0); val monet = sp.getBoolean("monet", true); val key = sp.getInt("key", 0); val oled = sp.getBoolean("oled", false)
    val controller = remember(mode, monet, key) { micMaskThemeController(mode, monet, key) }
    OledTheme(controller, oled, content)
}
