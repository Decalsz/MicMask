// MicMask 下拉选择（如「设置 → 外观 → 深浅色」右侧展开的选择器）：柔光玻璃面板从行尾「长出」，尺寸与位置各走一条弹簧，
// 收起时带轻微模糊淡出。可直接替换 Miuix 的 WindowDropdownPreference（同名参数）。
// 设计参考 katiusu/NetPilot（Apache-2.0）设置页的下拉选择（miuix-glass 的 GlassDropdownPreference / GlassDropdownPopup）；
// 动画参数（arcBounds / arcPosition 弹簧、进 50ms / 出 200ms 淡入淡出、收起模糊、面板圆角 24dp）改编自
// compose-miuix-ui/miuix 0.9.5 miuix-glass 的 GlassMotion.kt / GlassDropdownPopup.kt，Copyright 2026 compose-miuix-ui contributors，
// Apache License 2.0（全文见 notices/Apache-2.0.txt）。面板背景模糊用 chrisbanes/haze（Apache-2.0）。其余为 MicMask 自写，GPL-3.0。
package com.taocrypt.micmask.ui2.chrome

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import dev.chrisbanes.haze.HazeState
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.DropdownArrowEndAction
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Ok
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 当前页面内容的 haze 状态：下拉面板用它模糊背后的页面（null = 不模糊，用实色面板） */
val LocalChromeHaze: ProvidableCompositionLocal<HazeState?> = staticCompositionLocalOf { null }

private val PanelMargin = 12.dp
private val PanelShadowPad = 16.dp
private val PanelCorner = 24.dp
private const val START_SCALE_X = 0.69f
private const val START_SCALE_Y = 0.2f
private const val EXIT_BLUR_DP = 30f

/**
 * 与 Miuix WindowDropdownPreference 同名参数的下拉选择行。点击后在行尾弹出柔光玻璃面板。
 */
@Composable
fun GlassDropdownPreference(
    items: List<String>,
    selectedIndex: Int,
    title: String,
    modifier: Modifier = Modifier,
    summary: String? = null,
    enabled: Boolean = true,
    itemEnabled: ((Int) -> Boolean)? = null,
    onSelectedIndexChange: ((Int) -> Unit)? = null,
) {
    var expanded by remember { mutableStateOf(false) }
    val view = LocalView.current
    val on = enabled && items.isNotEmpty()
    val actionColor = if (on) MiuixTheme.colorScheme.onSurfaceVariantActions else MiuixTheme.colorScheme.disabledOnSecondaryVariant
    Box(modifier) {
        BasicComponent(
            title = title,
            summary = summary,
            endActions = {
                items.getOrNull(selectedIndex)?.let { v ->
                    Text(v, Modifier.padding(end = 8.dp).align(Alignment.CenterVertically).weight(1f, fill = false),
                        fontSize = MiuixTheme.textStyles.body2.fontSize, color = actionColor, textAlign = TextAlign.End)
                }
                DropdownArrowEndAction(actionColor = actionColor)
            },
            onClick = { if (on) { expanded = true; dropdownHaptic(view, open = true) } },
            holdDownState = expanded,
            enabled = on,
        )
        GlassDropdownPopup(
            show = expanded && on,
            items = items,
            selectedIndex = selectedIndex,
            itemEnabled = itemEnabled,
            onDismiss = { expanded = false },
            onSelect = { i ->
                dropdownHaptic(view, open = false)
                expanded = false
                if (i != selectedIndex) onSelectedIndexChange?.invoke(i)
            },
        )
    }
}

/**
 * 下拉的触感反馈（uiround2）：点开下拉 = CONTEXT_CLICK，点选项 = VIRTUAL_KEY（各版本都有、普遍有手感）。
 * 走 View.performHapticFeedback 且不带 FLAG_IGNORE_GLOBAL_SETTING，系统「触摸反馈」关闭时不震。
 */
private fun dropdownHaptic(view: View, open: Boolean) {
    runCatching { view.performHapticFeedback(if (open) HapticFeedbackConstants.CONTEXT_CLICK else HapticFeedbackConstants.VIRTUAL_KEY) }
}

/** 面板贴着锚点（所在行）的右上角弹出；放不下时上移，太高时可滚动 */
private class EndAnchoredProvider(private val margin: Int, private val pad: Int, private val topLimit: Int, private val bottomLimit: Int) : PopupPositionProvider {
    override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
        val w = popupContentSize.width
        val h = popupContentSize.height
        val rtl = layoutDirection == LayoutDirection.Rtl
        // 面板（不含阴影留白）右边对齐行尾留白处
        var x = if (rtl) anchorBounds.left + margin - pad else anchorBounds.right - margin - w + pad
        x = x.coerceIn(margin - pad, (windowSize.width - margin + pad - w).coerceAtLeast(margin - pad))
        var y = anchorBounds.top - pad
        val maxY = windowSize.height - bottomLimit - h + pad
        if (y > maxY) y = maxY
        if (y < topLimit - pad) y = topLimit - pad
        return IntOffset(x, y)
    }
}

@Composable
private fun GlassDropdownPopup(show: Boolean, items: List<String>, selectedIndex: Int, itemEnabled: ((Int) -> Boolean)?, onDismiss: () -> Unit, onSelect: (Int) -> Unit) {
    val state = remember { MutableTransitionState(false) }
    LaunchedEffect(show) { state.targetState = show }
    if (!show && !state.currentState && !state.targetState && state.isIdle) return
    val transition = rememberTransition(state, label = "glassDropdown")
    val grow by transition.animateFloat({ ChromeMotion.arcBounds(targetState) }, label = "dropSize") { if (it) 1f else 0f }
    val pos by transition.animateFloat({ ChromeMotion.arcPosition(targetState) }, label = "dropPos") { if (it) 1f else 0f }
    val fade by transition.animateFloat({ tween(if (targetState) 50 else 200, easing = LinearEasing) }, label = "dropFade") { if (it) 1f else 0f }
    val sharp by transition.animateFloat({ if (targetState) tween(0) else tween(200, easing = LinearEasing) }, label = "dropBlur") { if (it) 1f else 0f }

    val density = LocalDensity.current
    val conf = LocalConfiguration.current
    val margin = with(density) { PanelMargin.roundToPx() }
    val pad = with(density) { PanelShadowPad.roundToPx() }
    val topLimit = WindowInsets.statusBars.getTop(density) + margin
    val bottomLimit = WindowInsets.navigationBars.getBottom(density) + margin
    val provider = remember(margin, pad, topLimit, bottomLimit) { EndAnchoredProvider(margin, pad, topLimit, bottomLimit) }
    val maxW = (conf.screenWidthDp.dp - PanelMargin * 2).coerceAtLeast(180.dp)
    val maxH = with(density) { (conf.screenHeightDp.dp.roundToPx() - topLimit - bottomLimit).coerceAtLeast(160).toDp() }
    val haze = LocalChromeHaze.current
    val shape = chromeShape(PanelCorner)
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == LayoutDirection.Rtl

    Popup(popupPositionProvider = provider, onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true, dismissOnBackPress = true, dismissOnClickOutside = true, clippingEnabled = false)) {
        Box(Modifier.padding(PanelShadowPad)) {
            Column(
                Modifier
                    .graphicsLayer {
                        transformOrigin = TransformOrigin(if (rtl) 0f else 1f, 0f)
                        scaleX = START_SCALE_X + (1f - START_SCALE_X) * grow
                        scaleY = START_SCALE_Y + (1f - START_SCALE_Y) * grow
                        translationY = (1f - pos) * -8.dp.toPx()
                        alpha = fade.coerceIn(0f, 1f)
                        val blur = (1f - sharp) * EXIT_BLUR_DP.dp.toPx()
                        renderEffect = if (Build.VERSION.SDK_INT >= 31 && blur > 0.5f) BlurEffect(blur, blur, TileMode.Decal) else null
                    }
                    .softGlassSurface(haze, shape, elevation = 18.dp, blur = 30.dp,
                        tint = MiuixTheme.colorScheme.surfaceContainer.copy(alpha = if (SoftGlass.isDark()) 0.80f else 0.84f))
                    .widthIn(min = 180.dp, max = maxW)
                    .width(IntrinsicSize.Max)
                    .heightIn(max = maxH)
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = 8.dp),
            ) {
                items.forEachIndexed { i, label ->
                    val en = itemEnabled?.invoke(i) ?: true
                    DropdownRow(label, i == selectedIndex, en) { if (show && en) onSelect(i) }
                }
            }
        }
    }
}

/**
 * 一行选项：文字 + 间距 + 勾选图标。用自定义 Layout 而不是 Row + weight：
 * Row 的固有宽度会把带权重的子项按「最宽子项 × 总权重」放大（uiround2 修：声纹模式等下拉面板被撑到和卡片一样宽）。
 * 这里固有宽度 = 文字单行宽 + 16dp 间距 + 20dp 图标（外加左右 20dp 内边距），面板再限制在 180dp～屏宽减边距；
 * 超长文字才在面板最大宽度内换行。
 */
@Composable
private fun DropdownRow(label: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val base = if (selected) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurface
    val c = if (enabled) base else MiuixTheme.colorScheme.disabledOnSecondaryVariant
    Layout(
        content = {
            Text(label, color = c, fontSize = 16.sp, fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal)
            Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                if (selected) Icon(MiuixIcons.Ok, null, tint = c, modifier = Modifier.size(20.dp))
            }
        },
        modifier = Modifier.fillMaxWidth()
            .heightIn(min = 52.dp)
            .background(if (pressed && enabled) MiuixTheme.colorScheme.onSurface.copy(alpha = 0.08f) else androidx.compose.ui.graphics.Color.Transparent)
            .clickable(src, indication = null, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .semantics { this.selected = selected }
            .padding(horizontal = 20.dp),
    ) { ms, cs ->
        val gap = 16.dp.roundToPx()
        val icon = ms[1].measure(Constraints())
        val textMax = if (cs.hasBoundedWidth) (cs.maxWidth - icon.width - gap).coerceAtLeast(0) else Constraints.Infinity
        val text = ms[0].measure(Constraints(maxWidth = textMax))
        val w = cs.constrainWidth(text.width + gap + icon.width)
        val h = cs.constrainHeight(maxOf(text.height, icon.height))
        layout(w, h) {
            text.placeRelative(0, (h - text.height) / 2)
            icon.placeRelative(w - icon.width, (h - icon.height) / 2)
        }
    }
}
