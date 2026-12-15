package com.taocrypt.micmask

import org.junit.Test

/** 变调按引擎分开（feat/meanvc2 P3）：RVC / 声纹两类各记最后一次的音高偏移（纯逻辑，不调 tr()） */
class VoiceCfgSemisTest {
    @Test
    fun sameEngineUntouched() {
        check(VoiceCfg.semisSwitch(false, false, false, 5f) { 1f } == null)
        check(VoiceCfg.semisSwitch(true, true, false, 2f) { 1f } == null)
    }

    @Test
    fun targetConfigWins() {
        check(VoiceCfg.semisSwitch(false, true, true, 5f) { error("有独立配置时不读") } == null)
    }

    @Test
    fun rvcToMv2DefaultsToZero() {
        val r = VoiceCfg.semisSwitch(false, true, false, 7f) { null }!!
        check(r.saveKey == VoiceCfg.KEY_SEMIS_RVC && r.save == 7f && r.restore == 0f) { r }
    }

    @Test
    fun roundTripRestoresEachEngine() {
        val p = HashMap<String, Float>()
        // RVC +7 → 声纹（默认 0）
        var r = VoiceCfg.semisSwitch(false, true, false, 7f) { p[it] }!!
        p[r.saveKey] = r.save; var cur = r.restore
        check(cur == 0f)
        // 声纹里调到 -2 → 回 RVC，恢复 +7
        cur = -2f
        r = VoiceCfg.semisSwitch(true, false, false, cur) { p[it] }!!
        p[r.saveKey] = r.save; cur = r.restore
        check(cur == 7f && p[VoiceCfg.KEY_SEMIS_MV2] == -2f)
        // 再去声纹，恢复 -2
        r = VoiceCfg.semisSwitch(false, true, false, cur) { p[it] }!!
        check(r.restore == -2f)
    }

    @Test
    fun badStoredValueSanitized() {
        check(VoiceCfg.semisSwitch(false, true, false, 0f) { Float.NaN }!!.restore == 0f)
        check(VoiceCfg.semisSwitch(true, false, false, 0f) { 99f }!!.restore == 24f)
    }
}
