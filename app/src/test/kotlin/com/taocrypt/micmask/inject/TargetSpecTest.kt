package com.taocrypt.micmask.inject

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 「指定 App」按用户分别勾选：条目格式、旧配置惰性迁移、模块白名单（与 loader.cpp listedIn 同规则） */
class TargetSpecTest {
    private val mm = "com.tencent.mm"
    private val qq = "com.tencent.mobileqq"

    @Test fun parseTokens() {
        assertEquals(TargetSpec.Entry(mm, null), TargetSpec.parseToken(mm))
        assertEquals(TargetSpec.Entry(mm, 999), TargetSpec.parseToken("$mm@999"))
        assertNull(TargetSpec.parseToken("$mm@x"))
        assertNull(TargetSpec.parseToken("$mm@-1"))
        assertEquals(listOf(TargetSpec.Entry(mm, 0), TargetSpec.Entry(qq, null)), TargetSpec.parse("$mm@0, $qq;$mm@0"))
        assertEquals(setOf(mm, qq), TargetSpec.pkgs(listOf("$mm@0", "$mm@999", qq)))
        assertEquals(mm, TargetSpec.pkgOf("$mm@999"))
    }

    @Test fun legacyBareMeansAllUsers() {
        val sel = setOf(mm)
        assertTrue(TargetSpec.isOn(sel, mm, 0))
        assertTrue(TargetSpec.isOn(sel, mm, 999))
        assertEquals(mapOf<String, Set<Int>?>(mm to null), TargetSpec.userFilter(sel))
    }

    @Test fun toggleMigratesLegacyLazily() {
        // 旧配置纯包名，界面列出主空间 0 和分身 999：取消分身 → 只剩主空间
        val a = TargetSpec.toggle(setOf(mm, qq), mm, 999, listOf(0, 999))
        assertEquals(setOf("$mm@0", qq), a)
        assertTrue(TargetSpec.isOn(a, mm, 0)); assertFalse(TargetSpec.isOn(a, mm, 999))
        // 再勾上分身
        val b = TargetSpec.toggle(a, mm, 999, listOf(0, 999))
        assertEquals(setOf("$mm@0", "$mm@999", qq), b)
        // 只装在分身里的应用：只勾分身
        val c = TargetSpec.toggle(emptySet(), "com.x.only", 999, listOf(999))
        assertEquals(setOf("com.x.only@999"), c)
        assertEquals(mapOf<String, Set<Int>?>("com.x.only" to setOf(999)), TargetSpec.userFilter(c))
    }

    @Test fun formatSorted() {
        assertEquals("$mm,$mm@0,$mm@999,$qq@10", TargetSpec.format(listOf("$qq@10", "$mm@999", mm, "$mm@0", "$mm@999")))
    }

    @Test fun zygTextAndModuleRules() {
        val text = TargetSpec.zygText(listOf("$mm@999", qq, "bad pkg", "x"))
        assertEquals("$qq\n$mm\n$mm@999\n".lines().sorted(), text.lines().sorted())
        // 新模块：mm 只在 999 加载；qq（旧写法）所有用户
        assertFalse(TargetSpec.moduleHit(text, mm, 0))
        assertTrue(TargetSpec.moduleHit(text, mm, 999))
        assertTrue(TargetSpec.moduleHit(text, qq, 0))
        assertTrue(TargetSpec.moduleHit(text, qq, 999))
        assertFalse(TargetSpec.moduleHit(text, "com.tencent.mmx", 0))
        // 旧模块只认裸包名：mm 在所有用户加载（兼容，超集）
        assertTrue(TargetSpec.oldModuleHit(text, mm))
        assertEquals("", TargetSpec.zygText(emptyList()))
    }
}
