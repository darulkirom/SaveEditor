package com.darulkirom.saveeditor

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pembaca dan penulis BSON (MongoDB, LiteDB, dan sejumlah engine game). Dokumen BSON menyimpan panjang
 * totalnya di depan, jadi saat string berubah ukuran seluruh dokumen induk ditulis ulang dengan panjang
 * baru; elemen lain disalin apa adanya. Murni JVM tanpa API Android.
 */
object BsonCodec {
    const val FORMAT = "BSON"

    private const val MAX_FIELDS = 100_000
    private const val MAX_DEPTH = 100

    fun matches(b: ByteArray): Boolean =
        b.size >= 5 && le32(b, 0) == b.size && b[b.size - 1].toInt() == 0

    private fun le32(b: ByteArray, i: Int) =
        (b[i].toInt() and 0xFF) or ((b[i + 1].toInt() and 0xFF) shl 8) or
            ((b[i + 2].toInt() and 0xFF) shl 16) or ((b[i + 3].toInt() and 0xFF) shl 24)

    fun open(b: ByteArray): SaveDoc {
        val r = Reader(b)
        val root = r.doc("", "", true)
        if (r.p != b.size) BinUtil.unsupported()
        require(r.fields.isNotEmpty()) { tr("Tidak ada nilai yang bisa diedit", "No editable values found") }
        return SaveDoc(FORMAT, r.fields) { edits -> write(b, r, root, edits) }
    }

    /** Satu elemen: [start, valueStart) adalah tipe dan nama, [valueStart, end) adalah nilainya. */
    private class Elem(val start: Int, val valueStart: Int, val end: Int, val sub: Doc?, val field: Int)

    private class Doc(val elems: List<Elem>)

    private fun encode(type: Int, raw: String, name: String): ByteArray {
        fun bad() = IllegalArgumentException(BinUtil.bad(name))
        return when (type) {
            0x01 -> BinUtil.floatBits(BinUtil.dbl(raw, name), 8, true, name)
            0x08 -> byteArrayOf(if (raw.trim().toBooleanStrictOrNull() ?: throw bad()) 1 else 0)
            0x10 -> BinUtil.le(BinUtil.int(raw, Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong(), name), 4)
            0x09, 0x12 -> BinUtil.le(BinUtil.int(raw, Long.MIN_VALUE, Long.MAX_VALUE, name), 8)
            0x02 -> {
                val u = raw.toByteArray(Charsets.UTF_8)
                BinUtil.le(u.size + 1L, 4) + u + byteArrayOf(0)
            }
            else -> throw bad()
        }
    }

    private fun write(b: ByteArray, r: Reader, root: Doc, edits: Map<Int, String>): ByteArray {
        if (edits.isEmpty()) return b
        fun emit(d: Doc): ByteArray {
            val body = ByteArrayOutputStream()
            for (e in d.elems) {
                when {
                    e.sub != null -> {
                        body.write(b, e.start, e.valueStart - e.start)
                        body.write(emit(e.sub))
                    }
                    e.field >= 0 && e.field in edits -> {
                        body.write(b, e.start, e.valueStart - e.start)
                        body.write(encode(r.types[e.field], edits.getValue(e.field), r.fields[e.field].name))
                    }
                    else -> body.write(b, e.start, e.end - e.start)
                }
            }
            val out = ByteArrayOutputStream()
            out.write(BinUtil.le(body.size() + 5L, 4))
            out.write(body.toByteArray())
            out.write(0)
            return out.toByteArray()
        }
        return emit(root)
    }

    private class Reader(val b: ByteArray) {
        var p = 0
        var depth = 0
        val fields = ArrayList<Field>()
        val types = ArrayList<Int>()

        fun fail(): Nothing = BinUtil.unsupported()

        fun need(n: Long) { if (n < 0 || n > b.size - p) fail() }
        fun u8(): Int { need(1); return b[p++].toInt() and 0xFF }
        fun buf(n: Int): ByteBuffer { need(n.toLong()); return ByteBuffer.wrap(b, p, n).order(ByteOrder.LITTLE_ENDIAN) }
        fun i32(): Int { val v = buf(4).int; p += 4; return v }

        fun cstring(): String {
            val s = p
            while (u8() != 0) { /* sampai nol */ }
            return String(b, s, p - 1 - s, Charsets.UTF_8)
        }

        fun doc(path: String, label: String, emit: Boolean, array: Boolean = false): Doc {
            if (++depth > MAX_DEPTH) fail()
            try {
                val s = p
                val len = i32()
                if (len < 5 || len > b.size - s) fail()
                val end = s + len
                val me = BinUtil.join(path, label)
                val elems = ArrayList<Elem>()
                while (true) {
                    val es = p
                    val t = u8()
                    if (t == 0) break
                    val raw = cstring()
                    val name = if (array) "#$raw" else raw
                    val vs = p
                    var sub: Doc? = null
                    var field = -1
                    fun scalar(kind: Kind, text: String) {
                        if (emit && fields.size < MAX_FIELDS) {
                            field = fields.size
                            fields += Field(
                                field, me.ifEmpty { tr("Utama", "Main") }, name.ifEmpty { "$" }, text, kind,
                                check = { v -> runCatching { encode(t, v, name) }.isSuccess },
                            )
                            types += t
                        }
                    }
                    when (t) {
                        0x01 -> { val v = buf(8).double; p += 8; if (v.isFinite()) scalar(Kind.NUMBER, BinUtil.floatText(v)) }
                        0x02 -> {
                            val n = i32()
                            if (n < 1) fail()
                            need(n.toLong())
                            if (b[p + n - 1].toInt() != 0) fail()
                            val text = BinUtil.utf8(b, p, n - 1)
                            p += n
                            if (text != null) scalar(Kind.TEXT, text)
                        }
                        0x03 -> sub = doc(me, name, emit)
                        0x04 -> sub = doc(me, name, emit, true)
                        0x05 -> { val n = i32(); if (n < 0) fail(); need(n + 1L); p += n + 1 }
                        0x06, 0x0A, 0x7F, 0xFF -> {}
                        0x07 -> { need(12); p += 12 }
                        0x08 -> { val v = u8(); if (v > 1) fail(); scalar(Kind.BOOL, (v == 1).toString()) }
                        0x09, 0x12 -> { val v = buf(8).long; p += 8; scalar(Kind.NUMBER, v.toString()) }
                        0x10 -> { val v = i32(); scalar(Kind.NUMBER, v.toString()) }
                        0x11 -> { need(8); p += 8 }
                        0x13 -> { need(16); p += 16 }
                        0x0B -> { cstring(); cstring() }
                        0x0C -> { val n = i32(); if (n < 1) fail(); need(n + 12L); p += n + 12 }
                        0x0D, 0x0E -> { val n = i32(); if (n < 1) fail(); need(n.toLong()); p += n }
                        0x0F -> { p = vs; val n = i32(); if (n < 4) fail(); p = vs; need(n.toLong()); p += n }
                        else -> fail()
                    }
                    elems += Elem(es, vs, p, sub, field)
                }
                if (p != end) fail()
                return Doc(elems)
            } finally {
                depth--
            }
        }
    }
}
