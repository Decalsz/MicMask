package com.taocrypt.micmask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/** MeanVC2 手动导入：文件名识别、流式 sha256 与校验 */
class Mv2ImportTest {
    @Test fun identifyNames() {
        assertEquals("fbank.onnx", Mv2Import.identify("fbank.onnx")?.name)
        assertEquals("asr.int8.onnx", Mv2Import.identify("ASR.INT8.onnx")?.name)
        assertEquals("asr.int8.onnx", Mv2Import.identify("asr.int8 (1).onnx")?.name)
        assertEquals("dit.int8.onnx", Mv2Import.identify("dit.int8（2）.onnx")?.name)
        assertEquals("vocos.int8.onnx", Mv2Import.identify("vocos.int8-1.onnx")?.name)
        assertEquals("gtm.onnx", Mv2Import.identify("meanvc2/gtm.onnx")?.name)
        assertEquals("gtm.onnx", Mv2Import.identify("gtm copy.onnx")?.name)
        val sp = Mv2Import.identify("speaker/speaker.int8 (3).onnx")
        assertEquals("speaker/speaker.int8.onnx", sp?.path); assertEquals(true, sp?.speaker)
        assertNull(Mv2Import.identify("hubert_dyn8.onnx"))
        assertNull(Mv2Import.identify("fbank.onnx.zip"))
        assertNull(Mv2Import.identify("dit.onnx"))
        assertEquals(5, Mv2Import.STREAM.size)
    }

    @Test fun hashAndCheck() {
        val data = ByteArray(200_000) { (it * 31 % 251).toByte() }
        val out = ByteArrayOutputStream()
        var ticks = 0L
        val (n, sha) = Mv2Import.copyHash(ByteArrayInputStream(data), out) { ticks = it }
        assertEquals(200_000L, n); assertEquals(200_000L, ticks)
        assertEquals(200_000, out.size())
        val expect = java.security.MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
        assertEquals(expect, sha)
        val spec = Mv2Import.Spec("x.onnx", "x.onnx", 200_000L, expect.uppercase(), false)
        assertNull(Mv2Import.mismatch(spec, n, sha))
        assertEquals("size", Mv2Import.mismatch(spec, n - 1, sha))
        assertEquals("sha", Mv2Import.mismatch(spec, n, "0".repeat(64)))
        // 空文件的 sha256
        val (n0, s0) = Mv2Import.copyHash(ByteArrayInputStream(ByteArray(0)), ByteArrayOutputStream())
        assertEquals(0L, n0); assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", s0)
    }

    @Test fun builtinTableMatchesRepoSets() {
        // 与 hashes.json 的 sets：stream_int8 五个、speaker_int8 一个；sha256 都是 64 位小写十六进制
        assertEquals(listOf("fbank.onnx", "asr.int8.onnx", "dit.int8.onnx", "vocos.int8.onnx", "gtm.onnx"), Mv2Import.STREAM.map { it.path })
        Mv2Import.ALL.forEach { assertEquals(true, Regex("[0-9a-f]{64}").matches(it.sha256)) }
        assertEquals(listOf("dit.int8.onnx", "gtm.onnx"), Mv2Import.missingStream(listOf("fbank.onnx", "asr.int8.onnx", "vocos.int8.onnx")))
    }
}
