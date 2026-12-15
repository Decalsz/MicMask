package com.taocrypt.micmask.inject

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 「指定 App」覆盖应用分身：uid 换算、pm list users 解析、录音中发现分身 uid 的判定 */
class CloneUidsTest {
    @Test fun uidMath() {
        assertEquals(10234, CloneUids.appId(99910234))
        assertEquals(999, CloneUids.userId(99910234))
        assertEquals(99910234, CloneUids.uidOf(999, 10234))
        assertEquals(1010234, CloneUids.uidOf(10, 10234))
        // 传进来的是别的用户的 uid 也只取 appId
        assertEquals(99910234, CloneUids.uidOf(999, 1010234))
        assertEquals(10234, CloneUids.uidOf(0, 10234))
    }

    @Test fun appUidRange() {
        assertTrue(CloneUids.isAppUid(10234))
        assertTrue(CloneUids.isAppUid(99910234))
        assertFalse(CloneUids.isAppUid(2000))
        assertFalse(CloneUids.isAppUid(1001))
        assertFalse(CloneUids.isAppUid(99901000))
        // 隔离进程 / 应用缓存 gid 段不算
        assertFalse(CloneUids.isAppUid(99000))
        assertFalse(CloneUids.isAppUid(50234))
        assertFalse(CloneUids.isAppUid(-1))
    }

    @Test fun parsePmUsers() {
        val miui = "Users:\n\tUserInfo{0:机主:c13} running\n\tUserInfo{999:XSpace:801010} running\n"
        assertEquals(listOf(0, 999), CloneUids.parsePmUsers(miui))
        val aosp14 = "Users:\n\tUserInfo{0:Owner:4c13} running\n\tUserInfo{10:Clone:1030} running\n\tUserInfo{11:Work profile:1030}\n"
        assertEquals(listOf(0, 10, 11), CloneUids.parsePmUsers(aosp14))
        assertEquals(emptyList<Int>(), CloneUids.parsePmUsers("Error: java.lang.SecurityException"))
        assertEquals(listOf(0), CloneUids.parsePmUsers("UserInfo{0:a:1} UserInfo{0:a:1}"))
    }

    @Test fun mergeKeepsOrder() {
        assertArrayEquals(intArrayOf(10234, 10500, 99910234), CloneUids.merge(intArrayOf(10234, 10500), listOf(99910234, 10234)))
        assertArrayEquals(intArrayOf(10234), CloneUids.merge(intArrayOf(10234), emptyList()))
    }

    @Test fun newCloneDetection() {
        val targets = intArrayOf(10234)
        val appIds = setOf(10234)
        val ex = setOf(2000, 10111)
        assertTrue(CloneUids.isNewClone(99910234, targets, appIds, ex))
        assertTrue(CloneUids.isNewClone(1010234, targets, appIds, ex))
        // 已在规则里
        assertFalse(CloneUids.isNewClone(10234, targets, appIds, ex))
        // 别的应用
        assertFalse(CloneUids.isNewClone(99910500, targets, appIds, ex))
        // 自己（MicMask 分身也不碰）
        assertFalse(CloneUids.isNewClone(10111, intArrayOf(10111), setOf(10111), ex))
        // 非应用 uid
        assertFalse(CloneUids.isNewClone(2000, targets, setOf(2000), emptySet()))
        // 没有目标 appId（自动识别范围）
        assertFalse(CloneUids.isNewClone(99910234, IntArray(0), emptySet(), ex))
    }

    @Test fun logLine() {
        assertEquals("com.tencent.mm → uid 10234,99910234", CloneUids.line("com.tencent.mm", listOf(10234, 99910234)))
    }

    @Test fun userKinds() {
        assertEquals(CloneUids.KIND_MAIN, CloneUids.userKind(0, 0, 0, null, null))
        assertEquals(CloneUids.KIND_CLONE, CloneUids.userKind(999, 0, 0x801010, "", "XSpace"))
        assertEquals(CloneUids.KIND_CLONE, CloneUids.userKind(10, 0, 0x1030, "android.os.usertype.profile.CLONE", "Clone"))
        assertEquals(CloneUids.KIND_WORK, CloneUids.userKind(11, 0, 0x1030, "android.os.usertype.profile.MANAGED", "Work profile"))
        assertEquals(CloneUids.KIND_WORK, CloneUids.userKind(12, 0, 0x20, "", ""))
        assertEquals(CloneUids.KIND_OTHER, CloneUids.userKind(13, 0, 0, "", "Guest"))
        assertEquals(CloneUids.KIND_CLONE, CloneUids.userKind(14, 0, 0, null, "应用分身"))
    }

    @Test fun pmUserInfos() {
        val t = "Users:\n\tUserInfo{0:机主:c13} running\n\tUserInfo{999:XSpace:801010} running\n\tUserInfo{11:Work profile:1030}\n"
        assertEquals(listOf(Triple(0, "机主", 0xc13), Triple(999, "XSpace", 0x801010), Triple(11, "Work profile", 0x1030)), CloneUids.parsePmUserInfos(t))
    }

    @Test fun userFilterAllowed() {
        val f = mapOf<Int, Set<Int>?>(10234 to setOf(0), 10500 to null)
        assertTrue(CloneUids.allowed(10234, f))
        assertFalse(CloneUids.allowed(99910234, f))
        assertTrue(CloneUids.allowed(99910500, f))
        assertTrue(CloneUids.allowed(99910777, f))   // 不在表里 = 不限
    }
}
