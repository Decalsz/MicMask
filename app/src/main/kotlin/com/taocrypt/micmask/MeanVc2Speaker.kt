package com.taocrypt.micmask

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.taocrypt.micmask.OrtLoad.closeOwned
import java.io.File
import java.nio.FloatBuffer

/**
 * MeanVC2 说话人编码器（feat/meanvc2 P2「提取声纹」）。
 *
 * 模型：官方仓库 meanvc2/hashes.json 的 sets.speaker_int8 = speaker/speaker.int8.onnx（约 387 MB，CC BY-SA 3.0），
 * 即 Microsoft UniSpeech 的 WavLM-Large + ECAPA-TDNN 说话人验证模型（wavlm_large_finetune.pth），
 * 由 kiarina/MeanVC2-ONNX（HF @ 2db97430c6e315a819daa30e255e14615205a3d1）tool/export_speaker.py 导出并 int8 量化。
 *
 * 输入输出（meanvc2/manifest.json 与 export_speaker.py）：输入 `wav` [1, 样本数]，16 kHz 单声道 float（-1..1），长度可变；
 * 输出 `embedding` [1, 256]。整段波形的 layer-norm（s3prl normalize=True）已写进图里，所以不需要另算 fbank / 特征，也不需要归一化幅度；
 * 输出是原始声纹（不做 L2 归一化），直接交给 gtm / DiT 的 spks（上游 stream_vc.py set_target：vc_spk_emb = speaker(wav)，
 * 早期随包的测试声纹 emb_female.txt（已随 MeanVC2 测速删除）模长约 2.18，也说明不归一化）。
 * 预处理逐行对应上游 make_check_fixture.py load()：读成 float、多声道取平均、重采样到 16 kHz，此外不做任何处理；
 * 首尾静音裁剪是 MicMask 加的（[trim]），只去掉无声部分，不改动有声段的波形。
 * 上游 Dart（lib/src/speaker.dart SpeakerEncoder.embed）同样只是把 Float32List 包成 [1, n] 喂 `wav`、取 `embedding`。
 *
 * 只在提取时加载、用完立刻 [close]（模型大，常驻会占 400 MB 以上内存）；不建 .ort 缓存（会再写一份几百 MB 的文件）。
 */
class MeanVc2Speaker private constructor(private val env: OrtEnvironment, private val s: OrtSession, val loadMs: Long) : AutoCloseable {
    companion object {
        const val SR = 16000
        const val DIM = 256
        /** 录音时长：至少 5 s 才能停，10 s 自动停 */
        const val REC_MIN_S = 5
        const val REC_MAX_S = 10
        /** 有效语音（非静音帧合计）少于这个就让用户重录 */
        const val MIN_VOICED_MS = 3000
        /** 送进编码器的最长音频（裁静音后）；WavLM 自注意力随长度平方增长，太长又慢又费内存，上游也只要几秒干净语音 */
        const val MAX_INPUT_S = 20

        fun load(f: File, threads: Int): MeanVc2Speaker {
            val env = OrtEnvironment.getEnvironment()
            val t0 = System.nanoTime()
            val s = OrtLoad.create(env, f.absolutePath) {
                OrtSession.SessionOptions().apply {
                    setIntraOpNumThreads(threads); setInterOpNumThreads(1)
                    setExecutionMode(OrtSession.SessionOptions.ExecutionMode.SEQUENTIAL)
                    setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                }
            }
            return MeanVc2Speaker(env, s, (System.nanoTime() - t0) / 1_000_000)
        }

        /**
         * 裁首尾静音（16 kHz）：20 ms 一帧算能量，门限 = max(最响帧 − 35 dB, −55 dBFS)，高于门限算有声；
         * 从第一个有声帧前 150 ms 到最后一个有声帧后 150 ms 保留，其余丢掉。中间的停顿保留（不改动句子本身）。
         */
        fun trim(x: FloatArray): Trimmed {
            val fr = SR / 50
            val n = x.size / fr
            if (n == 0) return Trimmed(FloatArray(0), 0, 0, 0)
            val db = FloatArray(n) { f ->
                var e = 0.0
                for (i in f * fr until (f + 1) * fr) e += x[i].toDouble() * x[i]
                (10 * kotlin.math.log10(e / fr + 1e-12)).toFloat()
            }
            val top = db.maxOrNull() ?: -120f
            val th = maxOf(top - 35f, -55f)
            val first = db.indexOfFirst { it > th }
            val last = db.indexOfLast { it > th }
            if (first < 0) return Trimmed(FloatArray(0), 0, x.size * 1000 / SR, 0)
            val pad = 150 / 20
            val a = maxOf(0, first - pad) * fr
            val b = minOf(x.size, (last + 1 + pad) * fr)
            val voiced = (first..last).count { db[it] > th } * 20
            return Trimmed(x.copyOfRange(a, b), voiced, a * 1000 / SR, (x.size - b) * 1000 / SR)
        }

        /**
         * 在 App 进程里用 AudioRecord 录机身麦（16 kHz 单声道，不经注入进程），阻塞。
         * [stop] 返回 true 时结束（调用方保证至少 [REC_MIN_S] 秒后才允许停），满 [REC_MAX_S] 秒自动结束；
         * [tick] 回调已录毫秒数与最近 100 ms 电平 dBFS。调用方需已拿到 RECORD_AUDIO 权限。
         */
        @SuppressLint("MissingPermission")
        fun record(stop: () -> Boolean, tick: (Int, Float) -> Unit): FloatArray {
            val min = AudioRecord.getMinBufferSize(SR, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val rec = AudioRecord(MediaRecorder.AudioSource.MIC, SR, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, SR / 5 * 2))
            if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); throw IllegalStateException(tr("无法创建 AudioRecord（麦克风被占用？）")) }
            val total = SR * REC_MAX_S
            val out = FloatArray(total); var n = 0
            val buf = ShortArray(SR / 10)
            try {
                rec.startRecording()
                while (n < total && !stop()) {
                    val k = rec.read(buf, 0, minOf(buf.size, total - n))
                    if (k < 0) throw IllegalStateException(tr("麦克风读取失败（{0}）", k))
                    var e = 0.0
                    for (i in 0 until k) { val v = buf[i] / 32768f; out[n + i] = v; e += v.toDouble() * v }
                    n += k
                    if (k > 0) tick(n * 1000 / SR, (10 * kotlin.math.log10(e / k + 1e-12)).toFloat())
                }
            } finally { runCatching { rec.stop() }; rec.release() }
            return out.copyOf(n)
        }

        /** 声纹文件内容：每行一个数，与测试声纹同格式（[MeanVc2Live.readEmb] 读） */
        fun embText(v: FloatArray): String = v.joinToString("\n") { "%.8f".format(java.util.Locale.ROOT, it) } + "\n"
    }

    /** 裁剪结果：[wav] 裁掉首尾静音后的音频；[voicedMs] 其中有声帧合计时长 */
    class Trimmed(val wav: FloatArray, val voicedMs: Int, val headMs: Int, val tailMs: Int)

    /** [wav]：16 kHz 单声道 float。返回 256 维声纹（原始值，不归一化） */
    fun embed(wav: FloatArray): FloatArray {
        require(wav.size >= SR) { "参考音频太短" }
        return OnnxTensor.createTensor(env, FloatBuffer.wrap(wav), longArrayOf(1, wav.size.toLong())).use { t ->
            s.run(mapOf("wav" to t)).use { r ->
                val o = r.get("embedding").get() as OnnxTensor
                val b = o.floatBuffer
                val v = FloatArray(b.remaining()).also { b.get(it) }
                require(v.size == DIM) { "编码器输出应为 $DIM 维，实际 ${v.size}" }
                require(v.all { it.isFinite() }) { "编码器输出含非法数值" }
                v
            }
        }
    }

    override fun close() { runCatching { s.closeOwned() } }
}
