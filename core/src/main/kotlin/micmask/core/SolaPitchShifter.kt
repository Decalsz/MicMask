package micmask.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * 流式实时移调（变速不变调的反面：音高变、时长不变），MeanVC2 声纹音色的「音高偏移」后处理用（feat/meanvc2 P3）。
 *
 * 算法：SOLA 延迟线移调（相关拼接）。输入写进环形延迟线，读指针按比率 r = 2^(半音/12) 前进（4 点 Hermite 插值读分数位置），
 * 等效于把波形按 r 重采样 → 音高 × r；读写指针的距离（= 延迟）随之漂移，漂出窗口时读指针整数跳回（r>1）/ 跳前（r<1）。
 * 跳到哪由归一化互相关决定：在 [SEARCH] 个候选里找和当前读位置之前 [CORR] 个样本最像的位置（≈ 对齐到整数个基音周期），
 * 新旧两个读头再用升余弦交叉淡化 [xf] 个样本，拼接处不起相位抵消、不出「嗒」声。
 * 不需要基音检测、没有 FFT 帧，额外延迟只有延迟线本身：
 *  - r<1（降调）：延迟在 [lo, lo+SEARCH+XF_DOWN] 间锯齿漂移，约 0.2–23 ms，平均约 12 ms；
 *  - r>1（升调）：读头会追上写头，需在交叉淡化期间留出余量，+12 半音约 10–33 ms（平均约 18 ms），+24 半音约 13–38 ms。
 * semis = 0 时完全旁路（输出 = 输入，逐样本相同）；在 0 与非 0 之间切换时与原声交叉淡化 [XF_MAX] 个样本，不爆音。
 *
 * 纯 Kotlin，无 Android 依赖，JVM 单测见 core/src/test/.../SolaPitchShifterTest.kt。单线程使用（推理线程里调）。
 * 注意：r>3（> +19 半音）时 48 kHz 下读快会把 8 kHz 以上内容折叠回来；MeanVC2 输出带宽只有 8 kHz（16 kHz 模型上采样），影响很小。
 */
class SolaPitchShifter(val sr: Int = 48000) {
    companion object {
        const val ALGO = "SOLA 延迟线移调（相关拼接）"
        private const val RING = 1 shl 14          // 16384 样本 ≈ 341 ms @48k，远大于最大延迟
        private const val MASK = RING - 1
        /** 半音绝对值小于它当作 0（旁路） */
        const val EPS = 0.01f
    }

    /** 候选跳转范围（样本）：12.5 ms @48k，覆盖到 80 Hz 的一个基音周期 */
    private val SEARCH = sr * 125 / 10000
    /** 互相关窗口：5 ms */
    private val CORR = sr * 5 / 1000
    /** 交叉淡化上限：10 ms */
    private val XF_MAX = sr / 100
    /** 降调时跳转前允许多漂的量 */
    private val XF_DOWN = sr / 100
    /** Hermite 插值要读 rp-1 .. rp+2，至少留 4 个样本 */
    private val GUARD = 4

    private val ring = FloatArray(RING)
    private var w = 0L                 // 已写入样本总数（下一个写位置）
    private var rp = 0.0               // 主读头（绝对位置）
    private var op = 0.0               // 交叉淡化中的旧读头
    private var xfLeft = 0; private var xfLen = 1

    var semis = 0f; private set
    var ratio = 1.0; private set
    private var active = false         // 读头在用（非旁路）
    /** 旁路 ↔ 移调切换时与原声交叉淡化：剩余样本数；>0 时 fadeToShift 指示方向 */
    private var dryFade = 0; private var fadeToShift = true

    // 当前比率下的参数
    private var xf = XF_MAX
    private var trig = 0.0              // r>1：延迟低于它就跳
    private var lo = 0                  // 跳转后的最小延迟
    private var dMax = 0.0              // r<1：延迟高于它就跳

    /** 跳转次数（日志 / 单测） */
    var jumps = 0L; private set
    private var dSum = 0.0; private var dN = 0L

    /** 当前设置下的延迟范围（ms，[最小, 最大]），旁路为 0 */
    fun delayRangeMs(): Pair<Float, Float> {
        if (abs(semis) < EPS) return 0f to 0f
        val lo0: Double; val hi0: Double
        if (ratio > 1) { lo0 = trig - xf * (ratio - 1); hi0 = (lo + SEARCH).toDouble() } else { lo0 = lo.toDouble(); hi0 = dMax + xf * (1 - ratio) }
        return (maxOf(0.0, lo0) * 1000 / sr).toFloat() to (hi0 * 1000 / sr).toFloat()
    }

    /** 实测平均延迟（ms），自上次调用起；没有数据返回 0 */
    fun takeMeanDelayMs(): Float { val m = if (dN == 0L) 0.0 else dSum / dN; dSum = 0.0; dN = 0; return (m * 1000 / sr).toFloat() }

    fun setSemis(s: Float) {
        val v = if (s.isNaN()) 0f else s.coerceIn(-24f, 24f)
        if (v == semis) return
        val wasOn = abs(semis) >= EPS
        semis = v
        val on = abs(v) >= EPS
        if (on) {
            ratio = 2.0.pow(v / 12.0)
            params()
            if (!wasOn) {
                // 旁路 → 移调：读头放到窗口中间，和原声淡入
                rp = w - (lo + SEARCH / 2).toDouble(); xfLeft = 0; active = true
                dryFade = XF_MAX; fadeToShift = true
            }
        } else if (wasOn) {
            // 移调 → 旁路：旧读头继续跑一段，和原声淡出
            dryFade = XF_MAX; fadeToShift = false
        }
    }

    private fun params() {
        val r = ratio
        if (r > 1) {
            // 交叉淡化期间读头会多追近 xf*(r-1)：高倍率时缩短淡化，控制延迟
            xf = minOf(XF_MAX, maxOf(sr / 400, (sr * 0.0125 / (r - 1)).toInt()))
            trig = xf * (r - 1) + GUARD + r
            lo = maxOf((trig + xf * (r - 1)).toInt() + 1, GUARD)
        } else {
            xf = XF_MAX
            lo = GUARD + 2
            dMax = (lo + SEARCH + XF_DOWN).toDouble()
        }
    }

    /** 清空延迟线（两段不该接起来的声音之间调用，例如 MeanVC2 静音后重置） */
    fun reset() {
        ring.fill(0f); w = 0; xfLeft = 0; dryFade = 0
        active = abs(semis) >= EPS
        if (active) rp = -(lo + SEARCH / 2).toDouble()
    }

    private fun at(i: Long): Float = ring[(i and MASK.toLong()).toInt()]

    /** 4 点 Hermite（Catmull-Rom）插值 */
    private fun read(p: Double): Float {
        val i = floor(p).toLong(); val t = (p - i).toFloat()
        val y0 = at(i - 1); val y1 = at(i); val y2 = at(i + 1); val y3 = at(i + 2)
        val c1 = 0.5f * (y2 - y0)
        val c2 = y0 - 2.5f * y1 + 2f * y2 - 0.5f * y3
        val c3 = 0.5f * (y3 - y0) + 1.5f * (y1 - y2)
        return ((c3 * t + c2) * t + c1) * t + y1
    }

    /** 在 [jLo, jHi] 个整数位移里找与 rp 之前 CORR 个样本最像的位置；sign=-1 往回（延迟加大），+1 往前 */
    private fun bestShift(jLo: Int, jHi: Int, sign: Int): Int {
        if (jHi <= jLo) return jLo
        val base = floor(rp).toLong() - CORR
        val ref = FloatArray(CORR) { at(base + it) }
        var eRef = 0.0; for (v in ref) eRef += v * v
        if (eRef < 1e-9) return (jLo + jHi) / 2   // 静音：随便跳，取中间
        var best = jLo; var bestC = -2.0
        // 候选窗口能量滑动计算
        val start0 = base + sign * jLo
        var e = 0.0; for (k in 0 until CORR) { val v = at(start0 + k); e += v * v }
        var j = jLo
        while (true) {
            val st = base + sign * j
            var c = 0.0
            for (k in 0 until CORR) c += ref[k] * at(st + k)
            val n = c / sqrt(eRef * e + 1e-12)
            if (n > bestC) { bestC = n; best = j }
            if (j == jHi) break
            // 窗口移到 j+1：sign=-1 时窗口往前（旧样本）挪一格
            if (sign < 0) { val add = at(st - 1); val sub = at(st + CORR - 1); e += add * add - sub * sub }
            else { val add = at(st + CORR); val sub = at(st); e += add * add - sub * sub }
            if (e < 0) e = 0.0
            j++
        }
        return best
    }

    private fun jump() {
        val d = w - rp
        val shift: Double
        if (ratio > 1) {
            // 往回跳：新延迟 ∈ [lo, lo+SEARCH]
            val jLo = maxOf(1, (lo - d).toInt() + 1)
            val j = bestShift(jLo, jLo + SEARCH, -1)
            shift = -j.toDouble()
        } else {
            // 往前跳：新延迟 ∈ [lo, lo+SEARCH]
            val jHi = (d - lo).toInt()
            val jLo = maxOf(1, jHi - SEARCH)
            val j = bestShift(jLo, maxOf(jLo, jHi), +1)
            shift = j.toDouble()
        }
        op = rp; rp += shift
        xfLen = xf; xfLeft = xf
        jumps++
    }

    /** 处理任意长度，输出等长 */
    fun process(x: FloatArray): FloatArray {
        val on = abs(semis) >= EPS
        if (!on && dryFade == 0) {
            // 旁路：只写延迟线（以便随时切回移调），输出原样
            for (v in x) { ring[(w and MASK.toLong()).toInt()] = v; w++ }
            active = false
            return x.copyOf()
        }
        val out = FloatArray(x.size)
        val r = ratio
        for (i in x.indices) {
            ring[(w and MASK.toLong()).toInt()] = x[i]; w++
            var y = read(rp)
            if (xfLeft > 0) {
                val t = (xfLen - xfLeft + 0.5) / xfLen
                val a = (0.5 - 0.5 * cos(PI * t)).toFloat()
                y = a * y + (1 - a) * read(op)
                op += r; xfLeft--
            }
            rp += r
            val d = w - rp
            dSum += d; dN++
            if (xfLeft == 0) {
                if (r > 1 && d < trig) jump()
                else if (r < 1 && d > dMax) jump()
            }
            if (dryFade > 0) {
                val t = (XF_MAX - dryFade + 0.5) / XF_MAX
                val a = (0.5 - 0.5 * cos(PI * t)).toFloat()   // 0 → 1
                val g = if (fadeToShift) a else 1 - a          // 移调声占比
                y = g * y + (1 - g) * x[i]
                dryFade--
            }
            out[i] = y
        }
        if (!on && dryFade == 0) { active = false; xfLeft = 0 }
        return out
    }
}
