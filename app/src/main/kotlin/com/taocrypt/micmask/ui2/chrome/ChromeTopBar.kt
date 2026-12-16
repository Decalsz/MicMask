// MicMask 顶栏（「设置 → 外观 → 顶栏 → 模糊顶栏」）：透明顶栏 + 内容滚到栏下时淡入的渐进模糊底带 + 左上角圆形玻璃返回按钮。
// 设计参考 katiusu/NetPilot（Apache-2.0）的子页顶栏（AppTopAppBar / 快捷操作页），其效果来自 miuix-glass 的 GlassTopAppBar。
// 底带渐变曲线（TopAppBarBandBrush 的 smootherstep 透明度、BandOverhang 10dp）、渐进模糊上方的遮罩色阶、
// 「前景先测量、底带按前景高度 + 外延铺开」的布局方式改编自 compose-miuix-ui/miuix 0.9.5 miuix-glass 的 GlassTopAppBar.kt，
// Copyright 2026 compose-miuix-ui contributors，Apache License 2.0（全文见 notices/Apache-2.0.txt）。
// 模糊由 chrisbanes/haze（Apache-2.0）实现：Android 12+ 真模糊，更低版本退化为半透明渐变遮罩。MicMask 以 GPL-3.0 发布。
package com.taocrypt.micmask.ui2.chrome

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import com.taocrypt.micmask.tr
import dev.chrisbanes.haze.HazeProgressive
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.ChevronBackward
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.max

private val BandOverhang = 10.dp
private val BandBlurRadius = 28.dp
private val BackButtonSize = 44.dp

/** 底带外延部分的透明度曲线：0.9 × (1 − smootherstep(t))，17 段 */
private val BandStops = List(17) { it / 16f }
private val BandOpacities = BandStops.map { t -> 0.90f * (1f - t * t * t * (t * (t * 6f - 15f) + 10f)) }

private fun bandFadeBrush(color: Color): Brush =
    Brush.verticalGradient(*BandStops.zip(BandOpacities).map { (s, a) -> s to color.copy(alpha = color.alpha * a) }.toTypedArray())

private fun bandScrimBrush(color: Color): Brush = Brush.verticalGradient(
    0f to color.copy(alpha = 0.56f), 0.25f to color.copy(alpha = 0.48f), 0.5f to color.copy(alpha = 0.34f),
    0.75f to color.copy(alpha = 0.16f), 0.9f to color.copy(alpha = 0.05f), 1f to Color.Transparent,
)

/**
 * 模糊顶栏。
 * @param hazeState 页面内容的 hazeSource 状态（null = 不模糊，只画渐变遮罩）
 * @param large true 用 Miuix 大标题（主页四栏），false 用小标题（二级页）
 * @param contentScrolled 内容是否已滚到栏下；大标题时底带还跟随折叠进度
 * @param onBack 非 null 时左上角显示圆形玻璃返回按钮
 */
@Composable
fun ChromeTopBar(
    title: String,
    hazeState: HazeState?,
    scrollBehavior: ScrollBehavior?,
    large: Boolean,
    contentScrolled: () -> Boolean,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    val surface = MiuixTheme.colorScheme.surface
    val scrolled by remember(contentScrolled) { derivedStateOf { contentScrolled() } }
    val fade by animateFloatAsState(if (scrolled) 1f else 0f, tween(ChromeMotion.BAND_FADE_MS, easing = LinearEasing), label = "topBand")
    val band: () -> Float = if (large && scrollBehavior != null) {
        { max(scrollBehavior.state.collapsedFraction.coerceIn(0f, 1f), fade) }
    } else {
        { fade }
    }
    val fadeBrush = remember(surface) { bandFadeBrush(surface) }
    val scrimBrush = remember(surface) { bandScrimBrush(surface) }
    val nav: @Composable () -> Unit = {
        if (onBack != null) ChromeBackButton(onBack, hazeState, Modifier.padding(start = 12.dp))
    }
    Layout(
        modifier = modifier,
        content = {
            Box(
                Modifier
                    .graphicsLayer { alpha = band() }
                    .then(
                        if (hazeState != null) Modifier.hazeEffect(hazeState) {
                            backgroundColor = surface
                            blurRadius = BandBlurRadius
                            noiseFactor = 0f
                            progressive = HazeProgressive.verticalGradient(startIntensity = 1f, endIntensity = 0f)
                            fallbackTint = HazeTint(fadeBrush)
                        } else Modifier.background(fadeBrush)
                    )
                    .drawWithContent {
                        drawContent()
                        if (hazeState != null) drawRect(scrimBrush)
                    },
            )
            Box {
                if (large) TopAppBar(title = title, color = Color.Transparent, scrollBehavior = scrollBehavior, navigationIcon = nav)
                else SmallTopAppBar(title = title, color = Color.Transparent, scrollBehavior = scrollBehavior, navigationIcon = nav)
            }
        },
    ) { measurables, constraints ->
        val fg = measurables[1].measure(constraints.copy(minWidth = 0, minHeight = 0))
        val w = constraints.constrainWidth(fg.width)
        val h = constraints.constrainHeight(fg.height)
        val bandH = h + BandOverhang.roundToPx()
        val bg = measurables[0].measure(Constraints.fixed(w, bandH))
        layout(w, h) {
            bg.placeRelative(0, 0)
            fg.placeRelative(0, 0)
        }
    }
}

/** 软玻璃面的配色（底栏、侧栏、返回按钮、下拉弹窗共用） */
internal object SoftGlass {
    @Composable fun isDark(): Boolean = MiuixTheme.colorScheme.background.luminance() < 0.5f

    /** 模糊上叠的半透明底色 */
    @Composable fun tint(): Color = MiuixTheme.colorScheme.surfaceContainer.copy(alpha = if (isDark()) 0.58f else 0.66f)

    /** 没有真模糊（Android 12 以下）时的实心底色 */
    @Composable fun fallback(): Color = MiuixTheme.colorScheme.surfaceContainer.copy(alpha = 0.97f)

    /** 边缘一圈「柔光」描边：上亮下暗 */
    @Composable fun stroke(): Brush = if (isDark())
        Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.20f), Color.White.copy(alpha = 0.05f)))
    else Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.95f), Color.White.copy(alpha = 0.40f)))

    val ShadowAmbient = Color.Black.copy(alpha = 0.10f)
    val ShadowSpot = Color.Black.copy(alpha = 0.16f)
}

/** 圆形玻璃返回按钮（44dp 胶囊 + 柔光描边 + 弹簧按压），参考 NetPilot 子页左上角 */
@Composable
fun ChromeBackButton(onClick: () -> Unit, hazeState: HazeState?, modifier: Modifier = Modifier) {
    val surface = MiuixTheme.colorScheme.surface
    val tint = SoftGlass.tint()
    val fallback = SoftGlass.fallback()
    val stroke = SoftGlass.stroke()
    val src = remember { MutableInteractionSource() }
    Box(
        modifier
            .springPress()
            .size(BackButtonSize)
            .shadow(6.dp, CircleShape, clip = false, ambientColor = SoftGlass.ShadowAmbient, spotColor = SoftGlass.ShadowSpot)
            .clip(CircleShape)
            .then(
                if (hazeState != null) Modifier.hazeEffect(hazeState) {
                    backgroundColor = surface
                    blurRadius = 16.dp
                    tints = listOf(HazeTint(tint))
                    fallbackTint = HazeTint(fallback)
                } else Modifier.background(fallback)
            )
            .border(0.8.dp, stroke, CircleShape)
            .clickable(src, indication = null, role = Role.Button, onClickLabel = tr("返回"), onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(MiuixIcons.ChevronBackward, tr("返回"), tint = MiuixTheme.colorScheme.onSurface,
            modifier = Modifier.size(26.dp).graphicsLayer { translationX = -1.dp.toPx() })
    }
}


/**
 * 二级页内容延伸到模糊顶栏下方时，顶栏占去的高度（0 = 内容从顶栏下方开始，旧布局）。
 * 支持「内容滚到顶栏下」的页面在滚动列首放一个 [ChromeTopSpacer]。
 */
val LocalChromeTopInset = compositionLocalOf { 0.dp }

@Composable
fun ChromeTopSpacer() {
    val h = LocalChromeTopInset.current
    if (h > 0.dp) Spacer(Modifier.height(h))
}
