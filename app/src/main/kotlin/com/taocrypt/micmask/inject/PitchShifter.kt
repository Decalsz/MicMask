package com.taocrypt.micmask.inject

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow

/**
 * Native JNI bridge to Signalsmith Stretch (MIT) compiled inside libmicmask_vocoder.so.
 * Provides real-time formant-preserving pitch shifting (non-AI, lightweight on MT6769).
 */
internal object FormantNative {
    @Volatile private var loaded: Boolean? = null

    fun available(): Boolean {
        loaded?.let { return it }
        synchronized(this) {
            loaded?.let { return it }
            val ok = runCatching { System.loadLibrary("micmask_vocoder"); true }.getOrDefault(false)
            loaded = ok
            return ok
        }
    }

    @JvmStatic external fun nCreate(sampleRate: Int): Long
    @JvmStatic external fun nConfigure(
        handle: Long,
        pitchRatio: Float,
        formantFactor: Float,
        formantBaseHz: Float,
        tonalityHz: Float
    )
    @JvmStatic external fun nProcess(handle: Long, input: FloatArray, output: FloatArray, count: Int)
    @JvmStatic external fun nReset(handle: Long)
    @JvmStatic external fun nFree(handle: Long)
}

/**
 * Drop-in upgrade for MicMask's basic (non-AI) PitchShifter:
 * - Primary: C++ Signalsmith Stretch with automatic vocal-tract formant compensation
 *   so raising pitch sounds like a natural female/anime voice instead of a chipmunk,
 *   and lowering pitch sounds fuller instead of monstrous.
 * - Fallback: original dual-tap delay-line shifter if the native library cannot be loaded.
 */
class PitchShifter(private val sr: Int, windowMs: Int = 40) {

    // ---- Native formant engine state ----
    private val hop = (sr / 100).coerceIn(128, 512) // 480 samples = 10 ms @ 48 kHz
    private val inBuf = FloatArray(hop)
    private val outBuf = FloatArray(hop)
    private var bufPos = 0
    private var handle: Long = if (FormantNative.available()) {
        runCatching { FormantNative.nCreate(sr) }.getOrDefault(0L)
    } else 0L
    private var lastRatio = -1f

    // ---- Fallback dual-tap delay line (original MicMask shifter) ----
    private val win = (sr * windowMs / 1000).coerceAtLeast(256)
    private val size = win * 2
    private val fbBuf = FloatArray(size)
    private var fbW = 0
    private var fbPhase = 0f
    private var aaRatio = 0f
    private var aaOn = false
    private val aa1 = FloatArray(7)
    private val aa2 = FloatArray(7)

    fun process(x: Float, ratio: Float): Float {
        val h = handle
        if (h != 0L) {
            if (lastRatio < 0f || abs(ratio - lastRatio) > ratio * 0.005f) {
                lastRatio = ratio
                val semis = (12.0 * ln(ratio.toDouble().coerceAtLeast(0.25)) / ln(2.0)).toFloat()
                // Smart natural formant curve (no chipmunk, no monster):
                // Raising pitch +8 st shifts formants gently ~+2.2 st (natural feminine vocal tract).
                // Lowering pitch -8 st shifts formants gently ~-2.2 st (natural masculine vocal tract).
                val formantSemis = (semis * 0.28f).coerceIn(-3.5f, 3.8f)
                val formantFactor = 2.0.pow(formantSemis / 12.0).toFloat()
                // Rough fundamental base Hz of the speaker's ORIGINAL voice for smoother formant tracking
                val baseHz = when {
                    semis > 1.0f -> 135f  // male -> female / anime style
                    semis < -1.0f -> 210f // female -> male style
                    else -> 0f            // auto detect
                }
                FormantNative.nConfigure(h, ratio, formantFactor, baseHz, 7500f)
            }
            val y = outBuf[bufPos]
            inBuf[bufPos] = x
            bufPos++
            if (bufPos >= hop) {
                FormantNative.nProcess(h, inBuf, outBuf, hop)
                bufPos = 0
            }
            return y
        }
        return processFallback(x, ratio)
    }

    fun close() {
        val h = handle
        if (h != 0L) {
            handle = 0L
            runCatching { FormantNative.nFree(h) }
        }
    }

    protected fun finalize() {
        close()
    }

    // ---- Fallback implementation ----
    private fun setAa(ratio: Float) {
        aaRatio = ratio
        aaOn = ratio > 2.0001f
        if (!aaOn) return
        val fc = (0.45f * sr / ratio).coerceAtLeast(1500f)
        lp(aa1, fc, 0.5412)
        lp(aa2, fc, 1.3066)
    }

    private fun lp(q: FloatArray, f: Float, Q: Double) {
        val w = 2 * Math.PI * f / sr
        val c = Math.cos(w)
        val a = Math.sin(w) / (2 * Q)
        val a0 = 1 + a
        q[0] = ((1 - c) / 2 / a0).toFloat()
        q[1] = ((1 - c) / a0).toFloat()
        q[2] = q[0]
        q[3] = (-2 * c / a0).toFloat()
        q[4] = ((1 - a) / a0).toFloat()
    }

    private fun bq(q: FloatArray, x: Float): Float {
        val y = q[0] * x + q[5]
        q[5] = q[1] * x - q[3] * y + q[6]
        q[6] = q[2] * x - q[4] * y
        return y
    }

    private fun processFallback(x: Float, ratio: Float): Float {
        if (ratio != aaRatio && (abs(ratio - aaRatio) > aaRatio * 0.005f || (ratio > 2.0001f) != aaOn)) setAa(ratio)
        fbBuf[fbW] = if (aaOn) bq(aa2, bq(aa1, x)) else x
        fbPhase += 1f - ratio
        while (fbPhase < 0f) fbPhase += win
        while (fbPhase >= win) fbPhase -= win
        val d1 = fbPhase
        var d2 = fbPhase + win / 2f
        if (d2 >= win) d2 -= win
        val g1 = 1f - abs(d1 - win / 2f) / (win / 2f)
        val g2 = 1f - abs(d2 - win / 2f) / (win / 2f)
        val y = readFb(d1) * g1 + readFb(d2) * g2
        fbW = (fbW + 1) % size
        return y
    }

    private fun readFb(delay: Float): Float {
        var p = fbW - delay
        while (p < 0f) p += size
        val i = p.toInt()
        val f = p - i
        val a = fbBuf[i % size]
        val b = fbBuf[(i + 1) % size]
        return a + (b - a) * f
    }
}
