package com.darulkirom.saveeditor

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

/** Alat bersama untuk codec biner. Murni JVM tanpa API Android. */
internal object BinUtil {
    fun unsupported(): Nothing =
        throw IllegalArgumentException(tr("Format file ini belum didukung", "This file format is not supported yet"))

    fun bad(name: String) = tr("Nilai tidak valid untuk $name", "Invalid value for $name")

    fun join(parent: String, name: String) =
        if (parent.isEmpty()) name else if (name.isEmpty()) parent else "$parent / $name"

    /** Nama kelas pendek untuk label grup: "a.b.Outer$Inner" menjadi "Inner". */
    fun simple(cls: String) = cls.substringAfterLast('.').substringAfterLast('$').ifEmpty { cls }

    /** Nama grup sebuah objek: kelasnya, atau label induknya, atau "#i Kelas" untuk elemen koleksi. */
    fun node(path: String, label: String, cls: String): String {
        val own = when {
            label.isEmpty() -> cls
            label.startsWith("#") -> "$label $cls"
            else -> label
        }
        return join(path, own)
    }

    fun be(v: Long, n: Int) = ByteArray(n) { (v shr (8 * (n - 1 - it))).toByte() }
    fun le(v: Long, n: Int) = ByteArray(n) { (v shr (8 * it)).toByte() }

    fun int(text: String, min: Long, max: Long, name: String): Long {
        val v = text.trim().toLongOrNull() ?: throw IllegalArgumentException(bad(name))
        require(v in min..max) { bad(name) }
        return v
    }

    fun dbl(text: String, name: String): Double {
        val d = text.trim().toDoubleOrNull() ?: throw IllegalArgumentException(bad(name))
        require(d.isFinite()) { bad(name) }
        return d
    }

    fun floatText(d: Double): String =
        if (d == Math.rint(d) && Math.abs(d) < 1e15) d.toLong().toString() else d.toString()

    fun floatBits(d: Double, bytes: Int, little: Boolean, name: String): ByteArray {
        val buf = ByteBuffer.allocate(bytes).order(if (little) java.nio.ByteOrder.LITTLE_ENDIAN else java.nio.ByteOrder.BIG_ENDIAN)
        if (bytes == 4) {
            val f = d.toFloat()
            require(f.isFinite()) { bad(name) }
            buf.putFloat(f)
        } else buf.putDouble(d)
        return buf.array()
    }

    /** UTF-8 ketat: null jika byte tidak valid. */
    fun utf8(b: ByteArray, off: Int, len: Int): String? = runCatching {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(b, off, len)).toString()
    }.getOrNull()

    /** Modified UTF-8 (DataInput.readUTF) milik Java dan NBT. */
    fun decodeMutf8(b: ByteArray, off: Int, len: Int): String? = runCatching {
        require(len in 0..65535)
        val buf = ByteArray(len + 2)
        buf[0] = (len shr 8).toByte()
        buf[1] = len.toByte()
        System.arraycopy(b, off, buf, 2, len)
        DataInputStream(buf.inputStream()).readUTF()
    }.getOrNull()

    fun encodeMutf8(s: String): ByteArray? = runCatching {
        val o = ByteArrayOutputStream()
        DataOutputStream(o).writeUTF(s)
        o.toByteArray().copyOfRange(2, o.size())
    }.getOrNull()

    class Cut(val start: Int, val end: Int, val bytes: ByteArray)

    /** Ganti potongan [start, end) dengan byte baru; potongan tidak boleh saling tumpang tindih. */
    fun splice(b: ByteArray, cuts: List<Cut>): ByteArray {
        val out = ByteArrayOutputStream(b.size + 64)
        var last = 0
        for (c in cuts.sortedBy { it.start }) {
            out.write(b, last, c.start - last)
            out.write(c.bytes)
            last = c.end
        }
        out.write(b, last, b.size - last)
        return out.toByteArray()
    }
}
