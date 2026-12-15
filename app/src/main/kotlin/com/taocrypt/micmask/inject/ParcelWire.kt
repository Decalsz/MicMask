package com.taocrypt.micmask.inject

import android.os.Parcel

/** [TargetWire.Wire] 的 Parcel 适配（round5） */
internal class ParcelWire(private val p: Parcel) : TargetWire.Wire {
    override fun writeInt(v: Int) = p.writeInt(v)
    override fun writeFloat(v: Float) = p.writeFloat(v)
    override fun readInt(): Int = p.readInt()
    override fun readFloat(): Float = p.readFloat()
    override fun avail(): Int = p.dataAvail()
}
