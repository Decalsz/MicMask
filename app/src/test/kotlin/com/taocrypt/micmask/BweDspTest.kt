package com.taocrypt.micmask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/** 高频补全纯 DSP（BweDsp / BweStream）单测，纯 JVM */
class BweDspTest {
    private fun noise(n: Int, seed: Long = 1): FloatArray { val r = java.util.Random(seed); return FloatArray(n) { (r.nextGaussian() * 0.2).toFloat() } }

    @Test fun stftIstftRoundTrip() {
        val x = noise(512 * 40)
        val (re, im, t) = BweDsp.stft(x)
        assertEquals(40, t)
        val y = BweDsp.istft(re, im, t)
        assertEquals(x.size, y.size)
        var e = 0.0
        for (i in x.indices) e = maxOf(e, abs((x[i] - y[i]).toDouble()))
        assertTrue("往返最大误差 $e", e < 1e-5)
    }

    @Test fun melShape() {
        val x = FloatArray(512 * 37) { (0.3 * sin(2 * PI * 440 * it / 48000)).toFloat() }
        val m = BweDsp.mel(x)
        assertEquals(80 * 37, m.size)
        assertEquals(37, BweDsp.frames(x.size))
        assertTrue(m.all { it.isFinite() && it >= kotlin.math.ln(1e-5f) - 1e-4f })
        // 440 Hz 落在低 mel 带：低带能量远大于高带
        val t = 37
        val lo = (0 until t).map { m[5 * t + it] }.average(); val hi = (0 until t).map { m[75 * t + it] }.average()
        assertTrue("lo=$lo hi=$hi", lo > hi + 3)
        // 滤波器：fmax 8000 以上的 bin 权重为 0（按 44100 构造，bin 间距 22050/1024）
        val maxBin = BweDsp.MEL_FB.maxOf { it.lo + it.w.size }
        assertTrue("最高非零 bin $maxBin", maxBin * 22050.0 / 1024 <= 8000.0 + 22050.0 / 1024)
    }

    @Test fun lrSumIsAllPass() {
        val lr = LinkwitzRiley4()
        val n = 8192
        val imp = FloatArray(n).also { it[0] = 1f }
        val h = lr.merge(imp, imp)
        val f = Fft(n); val re = DoubleArray(n) { h[it].toDouble() }; val im = DoubleArray(n)
        f.transform(re, im, false)
        var worst = 0.0
        for (b in 1 until n / 2) { val db = 20 * log10(sqrt(re[b] * re[b] + im[b] * im[b])); worst = maxOf(worst, abs(db)) }
        assertTrue("LR4 低通+高通 幅度偏差 $worst dB", worst < 0.01)
        // 单路：截止频率处各 -6 dB
        val lr2 = LinkwitzRiley4(); val lp = FloatArray(n) { lr2.low(imp[it]) }
        val r2 = DoubleArray(n) { lp[it].toDouble() }; val i2 = DoubleArray(n); f.transform(r2, i2, false)
        val b8 = (8000.0 / 48000 * n).toInt()
        val db8 = 20 * log10(sqrt(r2[b8] * r2[b8] + i2[b8] * i2[b8]))
        assertEquals(-6.02, db8, 0.1)
    }

    @Test fun crossFadeNoJump() {
        val block = 1536; val xf = 512
        val j = OverlapJoin(block, xf)
        val out = ArrayList<Float>()
        // 每块的内容是同一条正弦，但带不同直流偏移（模拟相邻窗口结果不一致）
        for (k in 0 until 6) {
            val off = if (k % 2 == 0) 0.05f else -0.05f
            val seg = FloatArray(block + xf) { i -> (0.5 * sin(2 * PI * 300 * (k * block + i) / 48000)).toFloat() + off }
            out += j.add(seg).toList()
        }
        var maxStep = 0f
        for (i in 1 until out.size) maxStep = maxOf(maxStep, abs(out[i] - out[i - 1]))
        // 正弦本身每样本最大变化 0.5·2π·300/48000 ≈ 0.0196；直流跳 0.1 被淡化到 0.1/512 量级
        assertTrue("最大相邻差 $maxStep", maxStep < 0.0196f + 0.1f / xf * 2)
        // 同内容（无偏移）时拼接结果等于原信号
        val j2 = OverlapJoin(block, xf); val sig = { i: Int -> (0.3 * sin(i * 0.01)).toFloat() }
        val o2 = (0 until 4).flatMap { k -> j2.add(FloatArray(block + xf) { sig(k * block + it) }).toList() }
        for (i in o2.indices) assertEquals(sig(i), o2[i], 1e-6f)
    }

    @Test fun guardDegrades() {
        val g = BweGuard(listOf(BweLevel.LAVASR, BweLevel.NOVASR, BweLevel.PLAIN), 3)
        assertNull(g.onBlock(400.0, 320.0)); assertNull(g.onBlock(400.0, 320.0))
        assertNull(g.onBlock(100.0, 320.0))                    // 不连续，清零
        assertNull(g.onBlock(400.0, 320.0)); assertNull(g.onBlock(400.0, 320.0))
        assertEquals(BweLevel.NOVASR, g.onBlock(400.0, 320.0))
        assertEquals(BweLevel.PLAIN, g.onError())
        assertNull(g.onError()); assertNull(g.onBlock(999.0, 1.0))
        assertEquals(BweLevel.PLAIN, g.level)
    }

    @Test fun streamDegradesAndKeepsAudio() {
        val geo = BweBlocks(1536, 1536, 1536)                  // 32 ms 块，便于测
        var lavaCalls = 0
        val slow = BweModel { w48, _ -> lavaCalls++; Thread.sleep(45); w48.copyOf() }
        val nova = BweModel { _, _ -> throw IllegalStateException("假模型出错") }
        val logs = ArrayList<String>()
        val s = BweStream(mapOf(BweLevel.LAVASR to slow, BweLevel.NOVASR to nova), geo, 1536, degradeN = 3, async = false, log = { logs += it })
        val x16 = FloatArray(16000) { (0.3 * sin(2 * PI * 200 * it / 16000)).toFloat() }
        val out = ArrayList<Float>()
        var i = 0
        while (i < x16.size) { val n = minOf(640, x16.size - i); out += s.process(x16.copyOfRange(i, i + n)).toList(); i += n }
        assertEquals(x16.size * 3, out.size)
        assertEquals(BweLevel.PLAIN, s.level)
        assertEquals(2, s.degrades)
        assertEquals(3, lavaCalls)
        assertTrue(logs.joinToString(), logs.any { it.contains("LAVASR → NOVASR") } && logs.any { it.contains("NOVASR → PLAIN") })
        // 降级后输出 ≈ 普通重采样（延迟 delay 后）：有声、没有爆音
        val tail = out.subList(out.size / 2, out.size)
        val rms = sqrt(tail.sumOf { (it * it).toDouble() } / tail.size)
        assertTrue("rms $rms", rms in 0.15..0.25)
        assertTrue(tail.all { abs(it) < 0.45f })
    }

    @Test fun streamIdentityModelIsTransparent() {
        // 模型原样返回输入 → 补全路 = 普通路，输出应等于「普通重采样延迟 delay 后过全通」，相邻块无跳变
        val geo = BweBlocks(3072, 1536, 1536)
        val id = BweModel { w48, _ -> w48.copyOf() }
        val s = BweStream(mapOf(BweLevel.LAVASR to id), geo, 1536, async = false)
        val ref = BweStream(emptyMap(), geo, 1536, async = false)   // 只有 PLAIN
        val x16 = FloatArray(24000) { (0.3 * sin(2 * PI * 330 * it / 16000)).toFloat() }
        var e = 0.0; var i = 0
        while (i < x16.size) {
            val c = x16.copyOfRange(i, minOf(i + 1920, x16.size))
            val a = s.process(c); val b = ref.process(c)
            for (k in a.indices) e = maxOf(e, abs((a[k] - b[k]).toDouble()))
            i += 1920
        }
        assertTrue("恒等模型与普通路最大差 $e", e < 1e-4)
        assertEquals(0L, s.misses)
    }

    @Test fun offlineLengthAndIdentity() {
        val x16 = FloatArray(16000 * 3 + 123) { (0.3 * sin(2 * PI * 250 * it / 16000)).toFloat() }
        val plain = BweOffline.process(x16, null)
        assertEquals(x16.size * 3, plain.size)
        // 恒等「模型」：高频 = 普通路 → 输出 = 普通路过 LR4 全通，能量不变
        val y = BweOffline.process(x16, BweModel { w48, _ -> w48.copyOf() })
        assertEquals(x16.size * 3, y.size)
        val e0 = plain.sumOf { (it * it).toDouble() }; val e1 = y.sumOf { (it * it).toDouble() }
        assertEquals(1.0, e1 / e0, 0.01)
    }
}
