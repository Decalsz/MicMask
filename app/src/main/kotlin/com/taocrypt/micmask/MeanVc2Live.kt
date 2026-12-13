package com.taocrypt.micmask

import micmask.core.Resample3
import java.io.File

/**
 * MeanVC2 实时引擎（feat/meanvc2 P1）。由 [LiveRvc] 在音色是声纹音色（shell 收到 [MeanVc2Stream.SHELL_EMB]）时代管：
 * load / start / stop / release 都从 LiveRvc 转过来，InjectorService 不用分两套。
 *
 * 流程：io.pull（48 kHz，非阻塞）→ 3 倍抽取到 16 kHz → [MeanVc2Stream.process]（每 120 ms 一个 DiT 步，0/1/2 步突发）
 * → 3 倍内插回 48 kHz → io.push。预缓冲由注入服务按 onConfig(120) 设为 200 ms（12-13 测速模拟：首出后 180 ms 开播不断流）。
 *
 * 静音门限：低于门限仍照常推理（保持 ASR/DiT 缓存与节拍连续，输出乘 0）；连续静音超过 [IDLE_RESET_MS] 才停推理、
 * 按输入长度推静音，再开口时 reset 流式状态（多一次约 250 ms 首出延迟，由播放端的积压裁剪吸收）。
 * 变调：MeanVC2 输出的是目标声纹自己的音高，P1 不做移调（P3 计划做后处理移调）。
 */
class MeanVc2Live(private val threads: Int) {
    companion object {
        const val SR48 = 48000
        /** 每次最多拉 20 ms（与测速一致） */
        const val PULL = 960
        const val IDLE_RESET_MS = 10_000
        /** 注入服务的预缓冲 = 这个 + 80 ms */
        const val BLOCK_MS = 120

        fun readEmb(f: File): FloatArray {
            val v = f.readText().trim().split(Regex("[\\s,]+")).filter { it.isNotEmpty() }.map { it.toFloat() }.toFloatArray()
            require(v.size == 256) { "声纹文件应为 256 个数，实际 ${v.size}" }
            return v
        }
    }

    private var stream: MeanVc2Stream? = null
    private var embKey: String? = null
    @Volatile private var running = false
    private var th: Thread? = null

    // 状态（给 perf / 日志）
    @Volatile var steps = 0L; private set
    @Volatile var gatedMs = 0L; private set
    private val wStep = ArrayDeque<Long>()
    @Volatile private var over = 0L

    val loaded get() = stream != null

    /** [file] 图名 → 文件；[emb] 声纹文件。模型已在就只换声纹 */
    fun load(file: (String) -> File?, emb: File, onLog: (String) -> Unit) {
        check(!running) { "推理运行中不能重载" }
        val key = emb.length().toString() + ":" + emb.lastModified() + ":" + emb.readText().hashCode()
        val s = stream ?: run {
            onLog("加载 MeanVC2 …")
            MeanVc2Stream.load(file, threads).also { L.i("MeanVC2 实时：模型已加载 ${it.loadMs}ms 线程 $threads") }
        }
        stream = s
        if (key != embKey) {
            s.setTarget(readEmb(emb)); embKey = key
            L.i("MeanVC2 实时：目标声纹已设置（${emb.name}）")
        }
    }

    fun start(io: LiveRvc.Io, gateDb: () -> Float) {
        val s = checkNotNull(stream) { "MeanVC2 未加载" }
        if (running) return
        s.reset(); steps = 0; gatedMs = 0; over = 0; synchronized(wStep) { wStep.clear() }
        running = true
        th = Thread({
            runCatching { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO) }
            try { loop(s, io, gateDb) }
            catch (_: InterruptedException) {}
            catch (t: Throwable) { L.e("MeanVC2 实时：推理线程异常", t); running = false }
        }, "mv2-live").apply { start() }
        L.i("MeanVC2 实时：开始（每 ${PULL * 1000 / SR48}ms 拉取，块 ${BLOCK_MS}ms，线程 $threads，不移调）")
    }

    private fun loop(s: MeanVc2Stream, io: LiveRvc.Io, gateDb: () -> Float) {
        val down = Resample3.Down(); val up = Resample3.Up()
        var quietMs = 0L
        var idle = false
        var statT = System.nanoTime(); var nCalls = 0; var maxMs = 0L
        while (running) {
            val raw = io.pull(PULL)
            if (raw.isEmpty()) { Thread.sleep(5); continue }
            val x = FloatArray(raw.size) { raw[it] / 32768f }
            var peak = 0f; var e = 0.0
            for (v in x) { val a = kotlin.math.abs(v); if (a > peak) peak = a; e += v * v }
            val db = if (e <= 0) -120f else (10 * kotlin.math.log10(e / x.size)).toFloat()
            val gate = gateDb()
            val quiet = gate > -80f && db < gate
            val ms = raw.size * 1000L / SR48
            quietMs = if (quiet) quietMs + ms else 0
            if (quiet) gatedMs += ms
            if (idle && !quiet) {
                idle = false; s.reset(); down.reset(); up.reset()
                L.i("MeanVC2 实时：静音后再开口，重置流式状态")
            }
            if (!idle && quietMs >= IDLE_RESET_MS) { idle = true; L.i("MeanVC2 实时：静音 ${IDLE_RESET_MS / 1000}s，暂停推理") }
            if (idle) { io.push(ShortArray(raw.size)); continue }
            val t0 = System.nanoTime()
            val y16 = s.process(down.process(x))
            val dt = (System.nanoTime() - t0) / 1_000_000
            if (y16.isEmpty()) continue
            val n = maxOf(1, (y16.size + 160) / 1920)
            steps += n; nCalls++; if (dt > maxMs) maxMs = dt
            if (dt > BLOCK_MS * n) over++
            synchronized(wStep) { wStep.addLast(dt); while (wStep.size > 30) wStep.removeFirst() }
            val y = up.process(y16)
            val mute = quietMs > 300   // 门限下多于 300 ms 才压静，避免切掉字尾
            io.push(ShortArray(y.size) { if (mute) 0 else (y[it].coerceIn(-1f, 1f) * 32767f).toInt().toShort() })
            val now = System.nanoTime()
            if (now - statT > 5_000_000_000L) {
                L.m("MeanVC2 实时/5s 步数=$steps 调用=$nCalls 最长=${maxMs}ms 超预算累计=$over 门限静音累计=${gatedMs}ms 输入=${"%.0f".format(db)}dB")
                statT = now; nCalls = 0; maxMs = 0
            }
        }
    }

    fun stop() {
        if (!running) return
        running = false
        th?.interrupt()
        runCatching { th?.join(2000) }
        th = null
        L.i("MeanVC2 实时：停止，共 $steps 步，超预算 $over，门限静音 ${gatedMs}ms")
    }

    fun release() { stop(); runCatching { stream?.close() }; stream = null; embKey = null }

    fun perf(): String {
        val l = synchronized(wStep) { wStep.toList().sorted() }
        if (l.isEmpty()) return "blk:$BLOCK_MS;n:0;gated:0;drop:0"
        val p50 = l[(l.size - 1) / 2]; val p95 = l[((l.size - 1) * 0.95).toInt()]
        return "blk:$BLOCK_MS;feat:0;syn:$p50;lag:$p50;fp95:0;sp95:$p95;lp95:$p95;work:$p50;over:$over;n:$steps;drop:0;gated:0"
    }
}
