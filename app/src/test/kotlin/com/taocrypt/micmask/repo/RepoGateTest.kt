package com.taocrypt.micmask.repo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** round6：下载前的仓库判定（与「添加仓库」同一套官方识别 OfficialRepo.isOfficial） */
class RepoGateTest {
    private val off = "https://a.example.invalid/Taocrypt/MicMask"   // 虚构主机，只测判定
    private val third = "https://example.invalid/other/repo"

    @Test fun none() {
        assertEquals(RepoGate.State.NONE, RepoGate.check(emptyList()))
        assertEquals(RepoGate.State.NONE, RepoGate.check(listOf("", " ")))
    }

    @Test fun noOfficial() {
        assertEquals(RepoGate.State.NO_OFFICIAL, RepoGate.check(listOf(third)))
        assertEquals(RepoGate.State.NO_OFFICIAL, RepoGate.check(listOf(third, "https://example.invalid/taocrypt-micmask")))
    }

    @Test fun official() {
        assertEquals(RepoGate.State.OK, RepoGate.check(listOf(off)))
        assertEquals(RepoGate.State.OK, RepoGate.check(listOf(third, off.lowercase())))
        assertEquals(RepoGate.State.OK, RepoGate.check(listOf("https://b.example.invalid/models/Taocrypt/MicMask/resolve/master/models.json")))
        assertEquals(RepoGate.State.OK, RepoGate.check(listOf("https://x.invalid\\Taocrypt\\MicMask")))
    }

    @Test fun sameAsAddRepoRule() {
        // 与添加仓库时的判定一致：check 判 OK 当且仅当某个地址 OfficialRepo.isOfficial
        for (l in listOf(listOf(off), listOf(third), listOf(third, off))) {
            assertEquals(l.any { OfficialRepo.isOfficial(it) }, RepoGate.check(l) == RepoGate.State.OK)
        }
    }

    @Test fun blocks() {
        assertTrue(RepoGate.blocks(RepoGate.State.NONE, acked = true))
        assertTrue(RepoGate.blocks(RepoGate.State.NO_OFFICIAL, acked = false))
        assertFalse(RepoGate.blocks(RepoGate.State.NO_OFFICIAL, acked = true))
        assertFalse(RepoGate.blocks(RepoGate.State.OK, acked = false))
    }
}
