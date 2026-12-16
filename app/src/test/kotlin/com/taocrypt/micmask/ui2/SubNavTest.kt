package com.taocrypt.micmask.ui2

import org.junit.Assert.assertEquals
import org.junit.Test

class SubNavTest {
    @Test fun aboutChildrenReturnToAbout() {
        var s = SubNav.push(emptyList(), "about")
        for (c in listOf("feedback", "privacy", "logs", "mirrors", "disclaimer", "refs")) {
            val t = SubNav.push(s, c)
            assertEquals(listOf("about", c), t)
            assertEquals(listOf("about"), SubNav.pop(t))
        }
        s = SubNav.pop(s)
        assertEquals(emptyList<String>(), s)
    }

    @Test fun mainEntryReturnsHome() {
        val s = SubNav.push(emptyList(), "logs")
        assertEquals(emptyList<String>(), SubNav.pop(s))
    }

    @Test fun samePageAndLoop() {
        val s = listOf("about", "logs")
        assertEquals(s, SubNav.push(s, "logs"))
        assertEquals(listOf("about"), SubNav.push(s, "about"))
        assertEquals(listOf("about", "logs", "manual"), SubNav.push(s, "manual"))
    }

    @Test fun popEmptyAndDepthCap() {
        assertEquals(emptyList<String>(), SubNav.pop(emptyList()))
        var s = emptyList<String>()
        repeat(40) { s = SubNav.push(s, "p$it") }
        assertEquals(SubNav.MAX_DEPTH, s.size)
        assertEquals("p39", s.last())
    }
}
