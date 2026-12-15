package com.taocrypt.micmask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 音效分组改名 / 移动：重名、空名、保留名、配置迁移 */
class SfxGroupsTest {
    private val groups = listOf("效果包", "主播常用", "快捷录音")

    @Test fun rename() {
        assertEquals(SfxGroups.Check.Ok("搞笑"), SfxGroups.checkNew("  搞笑 ", groups, "主播常用"))
        assertEquals(SfxGroups.Check.Empty, SfxGroups.checkNew("   ", groups, "主播常用"))
        assertEquals(SfxGroups.Check.Empty, SfxGroups.checkNew("///", groups, "主播常用"))
        assertEquals(SfxGroups.Check.Reserved, SfxGroups.checkNew("本地", groups, "主播常用"))
        assertEquals(SfxGroups.Check.Reserved, SfxGroups.checkNew("预设音效", groups, "主播常用"))
        assertEquals(SfxGroups.Check.Reserved, SfxGroups.checkNew("效果包", groups, "主播常用"))
        assertEquals(SfxGroups.Check.Same, SfxGroups.checkNew("主播常用", groups, "主播常用"))
        assertEquals(SfxGroups.Check.Exists("快捷录音"), SfxGroups.checkNew("快捷录音", groups, "主播常用"))
        // 大小写不同算重名（目录在部分文件系统上不区分大小写）
        assertEquals(SfxGroups.Check.Exists("ABC"), SfxGroups.checkNew("abc", groups + "ABC", "主播常用"))
        // 非法字符替换、超长截断
        val c = SfxGroups.checkNew("a/b" + "x".repeat(60), groups)
        assertTrue(c is SfxGroups.Check.Ok && c.name.startsWith("a_b") && c.name.length == 40)
    }

    @Test fun moveAndConfig() {
        assertEquals("效果包", SfxGroups.dirOf("预设音效"))
        assertEquals("大笑 (3)", SfxGroups.uniqueName("大笑") { it == "大笑" || it == "大笑 (2)" })
        assertEquals("新的", SfxGroups.uniqueName("新的") { false })
        assertEquals("搞笑/大笑", SfxGroups.renameId("主播常用/大笑", "主播常用", "搞笑"))
        assertEquals("主播常用2/大笑", SfxGroups.renameId("主播常用2/大笑", "主播常用", "搞笑"))
        assertEquals(setOf("搞笑", "x"), SfxGroups.renameOff(setOf("主播常用", "x"), "主播常用", "搞笑"))
        assertEquals(setOf("x"), SfxGroups.renameOff(setOf("x"), "主播常用", "搞笑"))
    }
}
