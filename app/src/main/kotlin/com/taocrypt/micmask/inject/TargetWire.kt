package com.taocrypt.micmask.inject

/**
 * TX_LIVE_START / TX_ARM 里目标 uid 列表的编解码（round5；纯逻辑，JVM 单测 TargetWireTest 用假 Parcel）。
 *
 * 12-13 的 bug：注入端 `n = readInt().coerceIn(0, 16)` 只读 16 个 uid，App 发了 17 个以上时，多出的 uid 被当成
 * semis / source / external / primeMs / rvcHere 读，AI 变声退成普通变声。现在：注入端按 n 把 uid 全部读掉（只保留前 [MAX] 个），
 * App 端发之前截断到 [MAX] 并提示。两端同一 APK（构建标识不一致会重启注入进程），不再出现新 App 配旧注入进程。
 */
object TargetWire {
    /** 一次最多接管的目标 uid（含按用户勾选的分身；注入端按包名再补的分身不经过这里） */
    const val MAX = 64
    /** 旧注入进程（round5 之前）读 uid 的上限 */
    const val OLD_MAX = 16

    /** Parcel 的最小读写面（真机用 Parcel 适配，单测用 ByteBuffer） */
    interface Wire {
        fun writeInt(v: Int)
        fun writeFloat(v: Float)
        fun readInt(): Int
        fun readFloat(): Float
        /** 剩余可读字节数 */
        fun avail(): Int
    }

    /** App 端：超过 [max] 个时截断，返回 (发出去的, 丢掉的个数) */
    fun clamp(uids: IntArray, max: Int = MAX): Pair<IntArray, Int> =
        if (uids.size <= max) uids to 0 else uids.copyOf(max) to (uids.size - max)

    fun writeUids(w: Wire, uids: IntArray) { w.writeInt(uids.size); uids.forEach { w.writeInt(it) } }

    /**
     * 注入端：按 n 把 uid 全部读掉，只保留前 [max] 个；n 不合理（负数 / 超过剩余字节）时只读剩余里能读的。
     * 返回 (保留的 uid, 收到的总数)。
     */
    fun readUids(r: Wire, max: Int = MAX): Pair<IntArray, Int> {
        val n = r.readInt()
        val total = n.coerceIn(0, maxOf(0, r.avail() / 4))
        val keep = IntArray(minOf(total, max))
        for (i in 0 until total) { val u = r.readInt(); if (i < keep.size) keep[i] = u }
        return keep to n
    }

    /** TX_LIVE_START 的头部（uid 之后、高级参数 tune 之前的字段） */
    data class LiveHead(val uids: IntArray, val semis: Float, val source: Int, val external: Boolean, val primeMs: Int, val rvcHere: Boolean, val uidsSent: Int = uids.size)

    fun writeLiveHead(w: Wire, h: LiveHead) {
        writeUids(w, h.uids)
        w.writeFloat(h.semis); w.writeInt(h.source); w.writeInt(if (h.external) 1 else 0); w.writeInt(h.primeMs); w.writeInt(if (h.rvcHere) 1 else 0)
    }

    /** 与原来注入端的读法一致：external / primeMs / rvcHere 是追加字段，读不到时 false / 100 / false */
    fun readLiveHead(r: Wire, max: Int = MAX): LiveHead {
        val (uids, n) = readUids(r, max)
        val semis = r.readFloat()
        val src = r.readInt()
        val ext = r.avail() >= 4 && r.readInt() == 1
        val prime = if (r.avail() >= 4) r.readInt() else 100
        val rvc = r.avail() >= 4 && r.readInt() == 1
        return LiveHead(uids, semis, src, ext, prime, rvc, n)
    }
}
