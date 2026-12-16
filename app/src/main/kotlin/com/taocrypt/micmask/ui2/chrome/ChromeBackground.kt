// MicMask OS3 动态背景（「设置 → 外观 → 背景 → 动态背景」）：仿 HyperOS 3 的流动彩色渐变，画在主页顶部。
// 着色器 OS3_BG_FRAG、四组预设（手机 / 平板 × 浅色 / 深色）与「点位随时间做正余弦漂移、颜色在三组之间弹簧过渡」的驱动方式
// 改编自 katiusu/MiuixExample（Unlicense）的 ui/component/effect/（OS3BgFrag.kt / BgEffectConfig.kt / BgEffectPainter.kt /
// BgEffectModifier.kt / BgEffectBackground.kt）；这些文件头部标注 Copyright 2026, compose-miuix-ui contributors，
// SPDX-License-Identifier: Apache-2.0（源自 compose-miuix-ui/miuix 示例工程），故按 Apache-2.0 保留署名（全文见 notices/Apache-2.0.txt）。
// 与原实现的差异（MicMask 自写，GPL-3.0）：直接用 android.graphics.RuntimeShader（Android 13+），不依赖 miuix-material；
// Android 13 以下改为静态的同色系渐变；只画屏幕上部（下部本来就透明），不播放时不请求新帧；
// 动画在 App 退到后台 / 进入二级页 / 省电模式 / 系统移除动画时停止（由调用方传入 playing）。
package com.taocrypt.micmask.ui2.chrome

import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/** 动态背景占屏幕高度的比例（OS3 预设的点位都在 bound 内，bound 取这部分） */
private const val BG_HEIGHT_RATIO = 0.5f
/** 实际绘制的高度比例（bound 之外颜色透明度已为 0，多画一点留给软边） */
private const val BG_DRAW_RATIO = 0.62f

private const val OS3_BG_FRAG = """
    uniform vec2 uResolution;
    uniform float uAnimTime;
    uniform vec4 uBound;
    uniform float uTranslateY;
    uniform vec3 uPoints[4];
    uniform vec2 uPointsAnim[4];
    uniform vec4 uColors[4];
    uniform float uAlphaMulti;
    uniform float uNoiseScale;
    uniform float uPointRadiusMulti;
    uniform float uSaturateOffset;
    uniform float uLightOffset;

    vec3 rgb2hsv(vec3 c) {
        vec4 K = vec4(0.0, -1.0 / 3.0, 2.0 / 3.0, -1.0);
        vec4 p = mix(vec4(c.bg, K.wz), vec4(c.gb, K.xy), step(c.b, c.g));
        vec4 q = mix(vec4(p.xyw, c.r), vec4(c.r, p.yzx), step(p.x, c.r));
        float d = q.x - min(q.w, q.y);
        float e = 1.0e-10;
        return vec3(abs(q.z + (q.w - q.y) / (6.0 * d + e)), d / (q.x + e), q.x);
    }

    vec3 hsv2rgb(vec3 c) {
        vec4 K = vec4(1.0, 2.0 / 3.0, 1.0 / 3.0, 3.0);
        vec3 p = abs(fract(c.xxx + K.xyz) * 6.0 - K.www);
        return c.z * mix(K.xxx, clamp(p - K.xxx, 0.0, 1.0), c.y);
    }

    float hash(vec2 p) {
        vec3 p3 = fract(vec3(p.xyx) * 0.13);
        p3 += dot(p3, p3.yzx + 3.333);
        return fract((p3.x + p3.y) * p3.z);
    }

    float perlin(vec2 x) {
        vec2 i = floor(x); vec2 f = fract(x);

        float a = hash(i); float b = hash(i + vec2(1.0, 0.0));
        float c = hash(i + vec2(0.0, 1.0)); float d = hash(i + vec2(1.0, 1.0));

        vec2 u = f * f * (3.0 - 2.0 * f);
        return mix(a, b, u.x) + (c - a) * u.y * (1.0 - u.x) + (d - b) * u.x * u.y;
    }

    float gradientNoise(in vec2 uv) {
        return fract(52.9829189 * fract(dot(uv, vec2(0.06711056, 0.00583715))));
    }

    vec4 main(vec2 fragCoord){
        vec2 vUv = fragCoord/uResolution;
        vUv.y = 1.0-vUv.y;
        vec2 uv = vUv;
        uv -= vec2(0., uTranslateY);
        uv.xy -= uBound.xy;
        uv.xy /= uBound.zw;

        vec4 color = vec4(0.0);
        float noiseValue = perlin(vUv * uNoiseScale + vec2(-uAnimTime, -uAnimTime));

        for (int i = 0; i < 4; i++){
            vec4 pointColor = uColors[i];
            pointColor.rgb *= pointColor.a;
            vec2 point = uPointsAnim[i];
            float rad = uPoints[i].z * uPointRadiusMulti;

            float d = distance(uv, point);
            float pct = smoothstep(rad, 0., d);
            color.rgb = mix(color.rgb, pointColor.rgb, pct);
            color.a = mix(color.a, pointColor.a, pct);
        }

        float oppositeNoise = smoothstep(0., 1., noiseValue);
        color.rgb /= color.a;
        vec3 hsv = rgb2hsv(color.rgb);
        hsv.y = mix(hsv.y, 0.0, oppositeNoise * uSaturateOffset);
        color.rgb = hsv2rgb(hsv);
        color.rgb += oppositeNoise * uLightOffset;

        color.a = clamp(color.a, 0., 1.);
        color.a *= uAlphaMulti;

        color += (10.0 / 255.0) * gradientNoise(fragCoord.xy) - (5.0 / 255.0);
        return vec4(color.rgb * color.a, color.a);
    }
"""

internal object Os3BgConfig {
    class Config(
        val points: FloatArray,
        val colors1: FloatArray,
        val colors2: FloatArray,
        val colors3: FloatArray,
        val colorInterpPeriod: Float,
        val lightOffset: Float,
        val saturateOffset: Float,
        val pointOffset: Float,
    )

    private val OS3_PHONE_LIGHT = Config(
        points = floatArrayOf(0.8f, 0.2f, 1.0f, 0.8f, 0.9f, 1.0f, 0.2f, 0.9f, 1.0f, 0.2f, 0.2f, 1.0f),
        colors1 = floatArrayOf(1.0f, 0.9f, 0.94f, 1.0f, 1.0f, 0.84f, 0.89f, 1.0f, 0.97f, 0.73f, 0.82f, 1.0f, 0.64f, 0.65f, 0.98f, 1.0f),
        colors2 = floatArrayOf(0.58f, 0.74f, 1.0f, 1.0f, 1.0f, 0.9f, 0.93f, 1.0f, 0.74f, 0.76f, 1.0f, 1.0f, 0.97f, 0.77f, 0.84f, 1.0f),
        colors3 = floatArrayOf(0.98f, 0.86f, 0.9f, 1.0f, 0.6f, 0.73f, 0.98f, 1.0f, 0.92f, 0.93f, 1.0f, 1.0f, 0.56f, 0.69f, 1.0f, 1.0f),
        colorInterpPeriod = 5.0f,
        lightOffset = 0.1f,
        saturateOffset = 0.2f,
        pointOffset = 0.2f,
    )

    private val OS3_PHONE_DARK = Config(
        points = floatArrayOf(0.8f, 0.2f, 1.0f, 0.8f, 0.9f, 1.0f, 0.2f, 0.9f, 1.0f, 0.2f, 0.2f, 1.0f),
        colors1 = floatArrayOf(0.2f, 0.06f, 0.88f, 0.4f, 0.3f, 0.14f, 0.55f, 0.5f, 0.0f, 0.64f, 0.96f, 0.5f, 0.11f, 0.16f, 0.83f, 0.4f),
        colors2 = floatArrayOf(0.07f, 0.15f, 0.79f, 0.5f, 0.62f, 0.21f, 0.67f, 0.5f, 0.06f, 0.25f, 0.84f, 0.5f, 0.0f, 0.2f, 0.78f, 0.5f),
        colors3 = floatArrayOf(0.58f, 0.3f, 0.74f, 0.4f, 0.27f, 0.18f, 0.6f, 0.5f, 0.66f, 0.26f, 0.62f, 0.5f, 0.12f, 0.16f, 0.7f, 0.6f),
        colorInterpPeriod = 8.0f,
        lightOffset = 0.0f,
        saturateOffset = 0.17f,
        pointOffset = 0.4f,
    )

    private val OS3_PAD_LIGHT = Config(
        points = floatArrayOf(0.8f, 0.2f, 1.0f, 0.8f, 0.9f, 1.0f, 0.2f, 0.9f, 1.0f, 0.2f, 0.2f, 1.0f),
        colors1 = floatArrayOf(0.99f, 0.77f, 0.86f, 1.0f, 0.74f, 0.76f, 1.0f, 1.0f, 0.72f, 0.74f, 1.0f, 1.0f, 0.98f, 0.76f, 0.8f, 1.0f),
        colors2 = floatArrayOf(0.66f, 0.75f, 1.0f, 1.0f, 1.0f, 0.86f, 0.91f, 1.0f, 0.74f, 0.76f, 1.0f, 1.0f, 0.97f, 0.77f, 0.84f, 1.0f),
        colors3 = floatArrayOf(0.97f, 0.79f, 0.85f, 1.0f, 0.65f, 0.68f, 0.98f, 1.0f, 0.66f, 0.77f, 1.0f, 1.0f, 0.72f, 0.73f, 0.98f, 1.0f),
        colorInterpPeriod = 7.0f,
        lightOffset = 0.1f,
        saturateOffset = 0.2f,
        pointOffset = 0.2f,
    )

    private val OS3_PAD_DARK = Config(
        points = floatArrayOf(0.8f, 0.2f, 1.0f, 0.8f, 0.9f, 1.0f, 0.2f, 0.9f, 1.0f, 0.2f, 0.2f, 1.0f),
        colors1 = floatArrayOf(0.66f, 0.26f, 0.62f, 0.4f, 0.06f, 0.25f, 0.84f, 0.5f, 0.0f, 0.64f, 0.96f, 0.5f, 0.14f, 0.18f, 0.55f, 0.5f),
        colors2 = floatArrayOf(0.07f, 0.15f, 0.79f, 0.5f, 0.11f, 0.16f, 0.83f, 0.5f, 0.06f, 0.25f, 0.84f, 0.5f, 0.66f, 0.26f, 0.62f, 0.5f),
        colors3 = floatArrayOf(0.58f, 0.3f, 0.74f, 0.5f, 0.11f, 0.16f, 0.83f, 0.5f, 0.66f, 0.26f, 0.62f, 0.5f, 0.27f, 0.18f, 0.6f, 0.6f),
        colorInterpPeriod = 7.0f,
        lightOffset = 0.0f,
        saturateOffset = 0.0f,
        pointOffset = 0.2f,
    )

    fun get(pad: Boolean, dark: Boolean): Config = if (pad) (if (dark) OS3_PAD_DARK else OS3_PAD_LIGHT) else (if (dark) OS3_PHONE_DARK else OS3_PHONE_LIGHT)
}

/** 着色器与 uniform 缓存（只在 Android 13+ 创建） */
@RequiresApi(33)
private class Os3Painter {
    val shader = android.graphics.RuntimeShader(OS3_BG_FRAG).apply {
        setFloatUniform("uTranslateY", 0f)
        setFloatUniform("uNoiseScale", 1.5f)
        setFloatUniform("uPointRadiusMulti", 1f)
        setFloatUniform("uAlphaMulti", 1f)
    }
    val brush: Brush = ShaderBrush(shader)
    private val res = FloatArray(2)
    private val bound = FloatArray(4)
    private val colors = FloatArray(16)
    private val pts = FloatArray(8)
    private var preset: Os3BgConfig.Config? = null

    fun update(w: Float, h: Float, cfg: Os3BgConfig.Config, stage: Float, t: Float) {
        if (res[0] != w || res[1] != h) {
            res[0] = w; res[1] = h
            shader.setFloatUniform("uResolution", res)
            // 竖屏：bound 为上部 BG_HEIGHT_RATIO；横屏按宽高比放大，保持点位比例（同原实现 updateBound）
            val hr = BG_HEIGHT_RATIO
            if (w <= h) { bound[0] = 0f; bound[1] = 1f - hr; bound[2] = 1f; bound[3] = hr }
            else { val ar = w / h; val cy = 1f - hr / 2f; bound[0] = 0f; bound[1] = cy - ar / 2f; bound[2] = 1f; bound[3] = ar }
            shader.setFloatUniform("uBound", bound)
        }
        if (preset !== cfg) {
            preset = cfg
            shader.setFloatUniform("uPoints", cfg.points)
            shader.setFloatUniform("uLightOffset", cfg.lightOffset)
            shader.setFloatUniform("uSaturateOffset", cfg.saturateOffset)
        }
        val base = floor(stage).toInt()
        val f = stage - base
        val a = cycle(cfg, base); val b = cycle(cfg, base + 1)
        for (i in 0 until 16) colors[i] = a[i] + (b[i] - a[i]) * f
        shader.setFloatUniform("uColors", colors)
        shader.setFloatUniform("uAnimTime", t)
        for (i in 0 until 4) {
            val sx = cfg.points[i * 3]; val sy = cfg.points[i * 3 + 1]
            val ax = sx + sin(t + sy) * cfg.pointOffset
            val ay = sy + cos(t + ax) * cfg.pointOffset
            pts[i * 2] = ax; pts[i * 2 + 1] = ay
        }
        shader.setFloatUniform("uPointsAnim", pts)
    }

    private fun cycle(cfg: Os3BgConfig.Config, i: Int): FloatArray = when (i.mod(4)) { 1 -> cfg.colors1; 3 -> cfg.colors3; else -> cfg.colors2 }
}

/**
 * 主页顶部的 OS3 动态背景（铺满父容器，自己先画 [base] 底色）。
 * @param playing 是否播放动画；false 时停在当前一帧（不再请求新帧）
 * @param alpha 背景透明度（随内容上滑淡出），lambda 读取，不引起重组
 */
@Composable
fun Os3Background(modifier: Modifier, playing: Boolean, dark: Boolean, pad: Boolean, base: Color = MiuixTheme.colorScheme.surface, alpha: () -> Float = { 1f }) {
    val cfg = remember(dark, pad) { Os3BgConfig.get(pad, dark) }
    val stage = remember { Animatable(0f) }
    LaunchedEffect(playing, cfg) {
        if (!playing) return@LaunchedEffect
        var target = floor(stage.value) + 1f
        while (isActive) {
            delay((cfg.colorInterpPeriod * 500).toLong())
            stage.animateTo(target, spring(dampingRatio = 0.9f, stiffness = 35f))
            target += 1f
        }
    }
    Spacer(modifier.then(Os3BgElement(cfg, dark, base, playing, { stage.value }, alpha)))
}

private data class Os3BgElement(
    val cfg: Os3BgConfig.Config,
    val dark: Boolean,
    val base: Color,
    val playing: Boolean,
    val stage: () -> Float,
    val alpha: () -> Float,
) : ModifierNodeElement<Os3BgNode>() {
    override fun create() = Os3BgNode(cfg, dark, base, playing, stage, alpha)
    override fun update(node: Os3BgNode) = node.update(cfg, dark, base, playing, stage, alpha)
}

private class Os3BgNode(
    var cfg: Os3BgConfig.Config,
    var dark: Boolean,
    var base: Color,
    var playing: Boolean,
    var stage: () -> Float,
    var alpha: () -> Float,
) : Modifier.Node(), DrawModifierNode {
    private var job: Job? = null
    private var t = 0f
    private val painter: Any? = if (Build.VERSION.SDK_INT >= 33) runCatching { Os3Painter() }.getOrNull() else null

    override fun onAttach() { if (playing) start() }
    override fun onDetach() { job?.cancel(); job = null }

    fun update(cfg: Os3BgConfig.Config, dark: Boolean, base: Color, playing: Boolean, stage: () -> Float, alpha: () -> Float) {
        this.cfg = cfg; this.dark = dark; this.base = base; this.stage = stage; this.alpha = alpha
        if (this.playing != playing) {
            this.playing = playing
            if (playing && isAttached) start() else { job?.cancel(); job = null }
        }
        invalidateDraw()
    }

    private fun start() {
        job?.cancel()
        if (painter == null) return   // 静态渐变不需要逐帧
        val from = t
        job = coroutineScope.launch {
            val minDelta = 1_000_000_000L / 60L   // 最多 60 帧，高刷屏也不多画
            val origin = withFrameNanos { it }
            var last = origin
            while (isActive) {
                val now = withFrameNanos { it }
                if (now - last < minDelta) continue
                last = now
                t = from + (now - origin) / 1_000_000_000f
                invalidateDraw()
            }
        }
    }

    override fun ContentDrawScope.draw() {
        drawRect(base)
        val a = alpha().coerceIn(0f, 1f)
        if (a > 0.01f) {
            val h = size.height * BG_DRAW_RATIO
            val p = painter
            if (Build.VERSION.SDK_INT >= 33 && p is Os3Painter) {
                p.update(size.width, size.height, cfg, stage(), t)
                drawRect(p.brush, size = Size(size.width, h), alpha = a)
            } else {
                // Android 13 以下：用预设的第一组颜色画两团静态柔光渐变
                val c = cfg.colors1
                fun col(i: Int) = Color(c[i * 4], c[i * 4 + 1], c[i * 4 + 2], c[i * 4 + 3] * (if (dark) 0.8f else 0.9f))
                val r = maxOf(size.width, h) * 0.75f
                drawRect(Brush.radialGradient(listOf(col(0), Color.Transparent), center = Offset(size.width * 0.85f, h * 0.15f), radius = r),
                    size = Size(size.width, h), alpha = a)
                drawRect(Brush.radialGradient(listOf(col(3), Color.Transparent), center = Offset(size.width * 0.1f, h * 0.35f), radius = r),
                    size = Size(size.width, h), alpha = a)
                drawRect(Brush.verticalGradient(listOf(Color.Transparent, base), startY = h * 0.55f, endY = h), size = Size(size.width, h), alpha = a)
            }
        }
        drawContent()
    }
}
