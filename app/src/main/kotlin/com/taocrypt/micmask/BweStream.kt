package com.taocrypt.micmask

import micmask.core.Resample3
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** 高频补全的三个级别，按降级顺序 */
enum class BweLevel { LAVASR, NOVASR, PLAIN }

/**
 * 一个高频补全模型：输入块窗口（48 kHz 波形 [win48]、对应的 16 kHz 波形 [win16]，二者覆盖同一段时间），
 * 返回与 [win48] 等长、对齐的 48 kHz 波形（只取其 8 kHz 以上）。
 */
fun interface BweModel { fun run(win48: FloatArray, win16: FloatArray): FloatArray }

/**
 * 实时高频补全（纯 JVM，不依赖 Android / ORT；模型由 [models] 注入，BweSr 给的是 ORT 版，单测给假模型）。
 *
 * 用法：代替 MeanVc2Live.loop() 里的 up.process(y16)。[process] 每次返回 3 × 输入个 48 kHz 样本，整体比输入晚固定的 [delay] 个样本
 * （块长 + 交叉淡化 + 右侧上下文 + 余量），开头那段输出静音。
 *  - 低频：MeanVC2 输出经 Resample3.Up 到 48 kHz 的那一路（延迟 [delay]）走 LR4 低通；
 *  - 高频：每凑够一块（[geo]：块长、两侧上下文、交叉淡化）就把窗口交给后台线程跑模型，结果按 [OverlapJoin] 拼接后走 LR4 高通；
 *    到输出时间该块还没算完（断流）或已降到 PLAIN，就用普通重采样那一路顶上（高通后几乎为 0），HF 增益 10 ms 渐变，不咔哒。
 *  - 降级：后台线程按 [BweGuard] 判断，连续 [degradeN] 块耗时超过块长（或出错）降一级 LavaSR → NovaSR → 普通重采样；
 *    低频路一直在，降级不影响变声、也不改变延迟。
 * [async]=false 时模型在 [process] 里同步跑（单测用）。
 */
class BweStream(
    models: Map<BweLevel, BweModel>,
    val geo: BweBlocks,
    /** 输出比「块到齐」再多等的样本数（48 kHz），给后台线程算这块的时间 */
    margin: Int,
    private val degradeN: Int = 3,
    private val async: Boolean = true,
    /** 在途块还没算完时，输出线程最多等它这么久（ms），超时算断流 */
    private val waitMs: Long = 40,
    private val log: (String) -> Unit = {},
) : AutoCloseable {
    private val models = models.filterKeys { it != BweLevel.PLAIN }
    private val guard = BweGuard(BweLevel.entries.filter { it == BweLevel.PLAIN || it in this.models }, degradeN)
    /** 额外延迟（48 kHz 样本） */
    val delay: Int = geo.block + geo.xfade + geo.ctx + margin
    val blockMs: Double get() = geo.block * 1000.0 / BweDsp.SR
    @Volatile var level: BweLevel = guard.level; private set

    private val up = Resample3.Up()
    private val lr = LinkwitzRiley4()
    private val join = OverlapJoin(geo.block, geo.xfade)
    private val in48 = Hist(); private val in16 = Hist()
    private var nextJob = 0L                 // 下一个要提交的块
    private var outPos = -delay.toLong()     // 下一个输出样本在输入时间轴上的位置
    private var curBlock = Long.MIN_VALUE    // 当前输出所在块
    private var curHf: FloatArray? = null
    private var g = 0f                       // HF 增益（0 = 普通重采样，1 = 补全）
    private val gStep = 1f / (BweDsp.SR / 100)

    private class Result(val gen: Int, val seg: FloatArray?)
    private val results = ConcurrentHashMap<Long, Result>()
    private val inflight = ConcurrentHashMap<Long, Int>()
    private val gen = AtomicInteger(0)
    private val exec = if (async) Executors.newSingleThreadExecutor { r -> Thread(r, "bwe-sr").apply { isDaemon = true; priority = Thread.NORM_PRIORITY } } else null

    // 统计（给日志）
    @Volatile var blocks = 0L; private set
    @Volatile var misses = 0L; private set
    @Volatile var degrades = 0; private set
    private val times = ArrayDeque<Double>()
    @Volatile private var maxMs = 0.0

    /** 输入 16 kHz（MeanVC2 输出），返回 3 × 输入个 48 kHz 样本 */
    fun process(y16: FloatArray): FloatArray {
        val y48 = up.process(y16)
        in48.append(y48); in16.append(y16)
        // 够一块就提交
        while (in48.end >= geo.needInput(nextJob)) { submit(nextJob); nextJob++ }
        val out = FloatArray(y48.size)
        for (i in out.indices) {
            val p = outPos + i
            val k = Math.floorDiv(p, geo.block.toLong())
            if (k != curBlock) { curBlock = k; curHf = resolve(k) }
            val plain = in48.get(p)
            val hf = curHf
            val target = if (hf != null) 1f else 0f
            if (g < target) g = minOf(target, g + gStep) else if (g > target) g = maxOf(target, g - gStep)
            val h = if (hf != null) hf[(p - k * geo.block).toInt()] else plain
            val hpIn = g * h + (1 - g) * plain
            out[i] = lr.low(plain) + lr.high(hpIn)
        }
        outPos += out.size
        // 留下：还要输出的部分与下一个窗口的起点
        val keepFrom = minOf(outPos, geo.winStart(nextJob))
        in48.trim(keepFrom); in16.trim(keepFrom / 3)
        return out
    }

    private fun submit(k: Long) {
        if (level == BweLevel.PLAIN) return
        if (inflight.size >= 2) { log("高频补全：后台还有 ${inflight.size} 块没算完，块 $k 跳过"); return }
        val s0 = geo.winStart(k)
        val w48 = in48.copy(s0, geo.window)
        val w16 = in16.copy(s0 / 3, geo.window / 3)
        val my = gen.get()
        inflight[k] = my
        val job = Runnable {
            try {
                val lv = guard.level
                val m = models[lv]
                var seg: FloatArray? = null
                if (m != null) {
                    val t0 = System.nanoTime()
                    try {
                        val y = m.run(w48, w16)
                        require(y.size == w48.size) { "模型输出 ${y.size} 个样本，应为 ${w48.size}" }
                        seg = geo.keep(y)
                        val ms = (System.nanoTime() - t0) / 1e6
                        note(ms)
                        guard.onBlock(ms, blockMs)?.let { nl -> degraded(lv, nl, "连续 $degradeN 块耗时超过块长 ${"%.0f".format(blockMs)}ms（最近 ${"%.0f".format(ms)}ms）") }
                    } catch (t: Throwable) {
                        if (t is InterruptedException) throw t
                        guard.onError()?.let { nl -> degraded(lv, nl, "出错：${t.message ?: t.javaClass.simpleName}") }
                    }
                }
                if (gen.get() == my) results[k] = Result(my, seg)
            } finally { inflight.remove(k) }
        }
        if (exec != null) exec.execute(job) else job.run()
    }


    private fun degraded(from: BweLevel, to: BweLevel, why: String) {
        level = to; degrades++
        log("高频补全：降级 ${from.name} → ${to.name}（$why），不影响变声")
    }

    private fun note(ms: Double) {
        synchronized(times) { times.addLast(ms); while (times.size > 30) times.removeFirst() }
        if (ms > maxMs) maxMs = ms
        blocks++
    }

    /** 块 k 的补全结果（拼接后 block 个样本）；没有（PLAIN / 缺失）返回 null */
    private fun resolve(k: Long): FloatArray? {
        if (k < 0) { join.drop(); return null }
        // 丢掉过期结果
        results.keys.filter { it < k }.forEach { results.remove(it) }
        var r = results.remove(k)
        if (r == null && inflight.containsKey(k) && waitMs > 0) {
            val until = System.nanoTime() + waitMs * 1_000_000
            while (r == null && inflight.containsKey(k) && System.nanoTime() < until) { Thread.sleep(1); r = results.remove(k) }
            if (r == null) r = results.remove(k)
        }
        val seg = r?.takeIf { it.gen == gen.get() }?.seg
        if (seg == null) {
            if (r == null && k < nextJob && level != BweLevel.PLAIN) { misses++ }
            join.drop(); return null
        }
        return join.add(seg)
    }

    /** 最近一段的统计：块数、耗时 p50 / 最长、断流、级别 */
    fun stats(): String {
        val l = synchronized(times) { times.toList().sorted() }
        val p50 = if (l.isEmpty()) 0.0 else l[(l.size - 1) / 2]
        val s = "高频补全 ${level.name} 块=$blocks 块耗时p50=${"%.0f".format(p50)}ms 最长=${"%.0f".format(maxMs)}ms（块长 ${"%.0f".format(blockMs)}ms） 断流=$misses 降级=$degrades 额外延迟=${delay * 1000 / BweDsp.SR}ms"
        maxMs = 0.0
        return s
    }

    /** 重新开始（静音后再开口）：清掉内容，延迟不变（开头 [delay] 个样本输出静音） */
    fun reset() {
        gen.incrementAndGet()
        results.clear()
        up.reset(); lr.reset(); join.drop()
        in48.clear(); in16.clear()
        nextJob = 0; outPos = -delay.toLong(); curBlock = Long.MIN_VALUE; curHf = null; g = 0f
    }

    override fun close() {
        gen.incrementAndGet()
        exec?.shutdownNow()
        runCatching { exec?.awaitTermination(2, TimeUnit.SECONDS) }
    }

    /** 按绝对下标存的输入历史（下标 < 0 或已裁掉的位置读作 0） */
    private class Hist {
        private var buf = FloatArray(1 shl 16)
        private var base = 0L      // buf[0] 对应的绝对下标
        private var n = 0
        val end get() = base + n
        fun append(x: FloatArray) {
            if (n + x.size > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, n + x.size))
            System.arraycopy(x, 0, buf, n, x.size); n += x.size
        }
        fun get(i: Long): Float { val j = i - base; return if (j < 0 || j >= n) 0f else buf[j.toInt()] }
        fun copy(start: Long, len: Int) = FloatArray(len) { get(start + it) }
        fun trim(from: Long) {
            val d = (from - base).coerceIn(0L, n.toLong()).toInt()
            if (d == 0) return
            System.arraycopy(buf, d, buf, 0, n - d); n -= d; base += d
        }
        fun clear() { base = 0; n = 0 }
    }
}
