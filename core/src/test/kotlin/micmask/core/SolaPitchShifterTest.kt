package micmask.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** MeanVC2 后处理移调（SOLA 延迟线）。纯 JVM，不依赖 Android / tr() */
class SolaPitchShifterTest {
    private val sr = 48000

    private fun sine(f: Double, seconds: Double, amp: Float = 0.5f) = FloatArray((sr * seconds).toInt()) { (amp * sin(2 * PI * f * it / sr)).toFloat() }

    /** 按 20 ms 一块喂（与 MeanVc2Live 的拉取粒度同量级） */
    private fun run(p: SolaPitchShifter, x: FloatArray, block: Int = 960): FloatArray {
        val out = FloatArray(x.size); var i = 0
        while (i < x.size) { val n = minOf(block, x.size - i); p.process(x.copyOfRange(i, i + n)).copyInto(out, i); i += n }
        return out
    }

    /** Goertzel 扫频，返回 [lo, hi] Hz 内能量最大的频率（1 Hz 步长） */
    private fun peakHz(x: FloatArray, lo: Int, hi: Int): Int {
        var best = lo; var bestP = -1.0
        for (f in lo..hi) {
            val w = 2 * PI * f / sr; val c = 2 * cos(w)
            var s1 = 0.0; var s2 = 0.0
            for (i in x.indices) {
                val win = 0.5 - 0.5 * cos(2 * PI * i / (x.size - 1))
                val s0 = x[i] * win + c * s1 - s2; s2 = s1; s1 = s0
            }
            val p = s1 * s1 + s2 * s2 - c * s1 * s2
            if (p > bestP) { bestP = p; best = f }
        }
        return best
    }

    private fun rms(x: FloatArray) = sqrt(x.sumOf { it.toDouble() * it } / x.size)

    @Test fun up12_440_to_880() {
        val p = SolaPitchShifter(sr); p.setSemis(12f)
        val y = run(p, sine(440.0, 2.0))
        val seg = y.copyOfRange(sr / 2, sr / 2 + sr)      // 跳过开头淡入
        val f = peakHz(seg, 100, 2000)
        println("SOLA +12：主频 $f Hz，跳转 ${p.jumps} 次，延迟范围 ${p.delayRangeMs()} ms，平均 ${"%.1f".format(p.takeMeanDelayMs())} ms，RMS ${"%.3f".format(rms(seg))}")
        assertTrue("+12 半音主频应约 880 Hz，实际 $f", f in 870..890)
        assertTrue("音量不应塌掉", rms(seg) > 0.25)
    }

    @Test fun down12_440_to_220() {
        val p = SolaPitchShifter(sr); p.setSemis(-12f)
        val y = run(p, sine(440.0, 2.0))
        val seg = y.copyOfRange(sr / 2, sr / 2 + sr)
        val f = peakHz(seg, 100, 2000)
        println("SOLA -12：主频 $f Hz，跳转 ${p.jumps} 次，延迟范围 ${p.delayRangeMs()} ms，平均 ${"%.1f".format(p.takeMeanDelayMs())} ms，RMS ${"%.3f".format(rms(seg))}")
        assertTrue("-12 半音主频应约 220 Hz，实际 $f", f in 215..225)
        assertTrue("音量不应塌掉", rms(seg) > 0.25)
    }

    @Test fun zero_is_bypass() {
        val p = SolaPitchShifter(sr); p.setSemis(0f)
        val x = sine(440.0, 1.0)
        val y = run(p, x)
        assertArrayEquals(x, y, 0f)
        assertEquals(0f, p.delayRangeMs().second, 0f)
    }

    @Test fun back_to_zero_ends_in_bypass() {
        val p = SolaPitchShifter(sr); p.setSemis(5f)
        run(p, sine(440.0, 0.5))
        p.setSemis(0f)
        run(p, sine(440.0, 0.1))              // 淡出到原声
        val x = sine(300.0, 0.2)
        assertArrayEquals(x, p.process(x), 0f)
    }

    @Test fun small_shifts_and_extremes() {
        for (s in listOf(1f, -1f, 3f, 7f, -7f, 19f, 24f, -24f)) {
            val p = SolaPitchShifter(sr); p.setSemis(s)
            val y = run(p, sine(440.0, 1.5))
            val seg = y.copyOfRange(sr / 2, sr / 2 + sr / 2)
            val want = 440.0 * Math.pow(2.0, s / 12.0)
            val f = peakHz(seg, 80, 2000)
            val (lo, hi) = p.delayRangeMs()
            println("SOLA ${s} 半音：期望 ${"%.0f".format(want)} Hz 实测 $f Hz，延迟 ${"%.1f".format(lo)}–${"%.1f".format(hi)} ms，平均 ${"%.1f".format(p.takeMeanDelayMs())} ms")
            assertTrue("$s 半音主频偏差过大：$f vs $want", kotlin.math.abs(f - want) / want < 0.03)
            assertTrue("$s 半音最大延迟应 ≤ 40 ms，实际 $hi", hi <= 40f)
        }
    }
}
