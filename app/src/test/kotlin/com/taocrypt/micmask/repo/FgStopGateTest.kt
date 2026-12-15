package com.taocrypt.micmask.repo

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 下载前台服务：start 后立刻失败（如没有启用仓库）也不能在 startForeground 之前 stopService；空仓库判定 */
class FgStopGateTest {
    @Test fun stopBeforeForegroundIsDeferred() {
        val g = FgStopGate()
        g.onStartRequested()
        assertFalse(g.onStopRequested())   // 还没 startForeground：不能直接 stopService
        assertTrue(g.onForeground())       // onStartCommand：先 startForeground，再 stopSelf
    }

    @Test fun normalStop() {
        val g = FgStopGate()
        g.onStartRequested()
        assertFalse(g.onForeground())
        assertTrue(g.onStopRequested())
        g.onDestroyed()
        g.onStartRequested()
        assertFalse(g.onForeground())      // 新一轮不受上一轮「待停」影响
    }

    @Test fun emptyRepos() {
        assertTrue(RepoGate.none(emptyList()))
        assertTrue(RepoGate.none(listOf("", "  ")))
        assertFalse(RepoGate.none(listOf("https://example.invalid/x")))
    }
}
