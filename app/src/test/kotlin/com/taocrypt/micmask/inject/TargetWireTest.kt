package com.taocrypt.micmask.inject

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** 目标 uid 超过 16 个时 TX_LIVE_START 参数不再错位（12-13「无法 AI 变声」） */
class TargetWireTest {
    private class Buf : TargetWire.Wire {
        val b: ByteBuffer = ByteBuffer.allocate(4096).order(ByteOrder.LITTLE_ENDIAN)
        var rd = 0
        override fun writeInt(v: Int) { b.putInt(v) }
        override fun writeFloat(v: Float) { b.putFloat(v) }
        override fun readInt(): Int { val v = b.getInt(rd); rd += 4; return v }
        override fun readFloat(): Float { val v = b.getFloat(rd); rd += 4; return v }
        override fun avail(): Int = b.position() - rd
    }

    private fun uids(n: Int) = IntArray(n) { 10200 + it * 7 }

    @Test fun nineteenUidsKeepTail() {
        val w = Buf()
        val u = uids(19)
        TargetWire.writeLiveHead(w, TargetWire.LiveHead(u, 12f, 7, true, 120, true))
        w.writeInt(0x5EED)   // 高级参数的第一个字段（档位），不能被吃掉
        val h = TargetWire.readLiveHead(w)
        assertArrayEquals(u, h.uids)
        assertEquals(19, h.uidsSent)
        assertEquals(12f, h.semis, 0f)
        assertEquals(7, h.source)
        assertTrue(h.external)
        assertEquals(120, h.primeMs)
        assertTrue(h.rvcHere)
        assertEquals(0x5EED, w.readInt())
    }

    @Test fun overMaxReadsAllKeepsFirst() {
        val w = Buf()
        val u = uids(70)
        TargetWire.writeLiveHead(w, TargetWire.LiveHead(u, -3.5f, 1, false, 300, true))
        w.writeInt(42)
        val h = TargetWire.readLiveHead(w)
        assertEquals(TargetWire.MAX, h.uids.size)
        assertArrayEquals(u.copyOf(TargetWire.MAX), h.uids)
        assertEquals(70, h.uidsSent)
        assertEquals(-3.5f, h.semis, 0f)
        assertEquals(1, h.source)
        assertEquals(300, h.primeMs)
        assertTrue(h.rvcHere)
        assertEquals(42, w.readInt())
    }

    @Test fun oldAppWithoutOptionalFields() {
        val w = Buf()
        TargetWire.writeUids(w, uids(3)); w.writeFloat(2f); w.writeInt(1)
        val h = TargetWire.readLiveHead(w)
        assertEquals(3, h.uids.size); assertEquals(2f, h.semis, 0f); assertEquals(1, h.source)
        assertEquals(false, h.external); assertEquals(100, h.primeMs); assertEquals(false, h.rvcHere)
    }

    @Test fun corruptCountDoesNotOverread() {
        val w = Buf()
        w.writeInt(1000); w.writeInt(10001); w.writeInt(10002)
        val (k, n) = TargetWire.readUids(w)
        assertEquals(1000, n)
        assertArrayEquals(intArrayOf(10001, 10002), k)
        assertEquals(0, w.avail())
    }

    @Test fun clampApp() {
        val (a, cut) = TargetWire.clamp(uids(19))
        assertEquals(19, a.size); assertEquals(0, cut)
        val (b, cut2) = TargetWire.clamp(uids(80))
        assertEquals(64, b.size); assertEquals(16, cut2)
    }
}
