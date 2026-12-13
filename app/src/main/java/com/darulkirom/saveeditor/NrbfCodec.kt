package com.darulkirom.saveeditor

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pembaca dan penulis .NET BinaryFormatter (MS-NRBF), format save bawaan banyak game Unity (.dat).
 * Nilai diedit di tempat: primitif diganti dengan ukuran sama, string diganti beserta prefix panjangnya.
 * Murni JVM tanpa API Android supaya bisa diuji di luar HP.
 */
object NrbfCodec {
    const val FORMAT = "Unity BinaryFormatter"

    private const val STRING = 18
    private const val MAX_FIELDS = 100_000
    private const val MAX_ARRAY_FIELDS = 2_000
    private const val MAX_DEPTH = 200

    /** Header 17 byte (rekaman 0, versi 1.0) dan diakhiri rekaman MessageEnd (11). */
    fun matches(b: ByteArray): Boolean =
        b.size > 18 && b[0].toInt() == 0 && b[b.size - 1].toInt() == 11 &&
            le32(b, 9) == 1 && le32(b, 13) == 0 && b[17].toInt() in 1..17

    fun open(b: ByteArray): SaveDoc {
        val r = Reader(b)
        r.parse()
        require(r.fields.isNotEmpty()) { tr("Tidak ada nilai yang bisa diedit", "No editable values found") }
        return SaveDoc(FORMAT, r.fields) { edits -> write(b, r, edits) }
    }

    private fun le32(b: ByteArray, i: Int) =
        (b[i].toInt() and 0xFF) or ((b[i + 1].toInt() and 0xFF) shl 8) or
            ((b[i + 2].toInt() and 0xFF) shl 16) or ((b[i + 3].toInt() and 0xFF) shl 24)

    private fun clean(n: String) =
        if (n.startsWith("<") && n.endsWith(">k__BackingField")) n.substring(1, n.length - ">k__BackingField".length) else n

    private fun join(parent: String, name: String) = if (parent.isEmpty()) name else "$parent / $name"

    /** Anggota internal koleksi .NET yang tidak berguna untuk diedit. */
    private fun hidden(cls: String, member: String) =
        cls.startsWith("System.Collections") && (member == "_version" || member == "Version" || member == "HashSize")

    private class Slot(val pt: Int, val start: Int, val end: Int)

    private class Meta(val name: String, val names: List<String>, val types: List<Int>, val extra: List<Int>)

    private fun bad(name: String) = tr("Nilai tidak valid untuk $name", "Invalid value for $name")

    private fun varint(n: Int): ByteArray {
        val out = ByteArrayOutputStream()
        var v = n
        while (v >= 0x80) { out.write((v and 0x7F) or 0x80); v = v ushr 7 }
        out.write(v)
        return out.toByteArray()
    }

    private fun encode(pt: Int, raw: String, name: String): ByteArray {
        val text = if (pt == STRING || pt == 3) raw else raw.trim()
        fun int(min: Long, max: Long): Long {
            val v = text.toLongOrNull() ?: throw IllegalArgumentException(bad(name))
            require(v in min..max) { bad(name) }
            return v
        }
        fun le(v: Long, n: Int) = ByteArray(n) { (v shr (8 * it)).toByte() }
        fun buf(n: Int) = ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN)
        return when (pt) {
            1 -> byteArrayOf(if (text.toBooleanStrictOrNull() ?: throw IllegalArgumentException(bad(name))) 1 else 0)
            2 -> le(int(0, 255), 1)
            10 -> le(int(-128, 127), 1)
            7 -> le(int(Short.MIN_VALUE.toLong(), Short.MAX_VALUE.toLong()), 2)
            14 -> le(int(0, 65535), 2)
            8 -> le(int(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()), 4)
            15 -> le(int(0, 4294967295L), 4)
            9 -> le(int(Long.MIN_VALUE, Long.MAX_VALUE), 8)
            16 -> le((text.toULongOrNull() ?: throw IllegalArgumentException(bad(name))).toLong(), 8)
            11 -> {
                val f = text.toFloatOrNull() ?: throw IllegalArgumentException(bad(name))
                require(f.isFinite()) { bad(name) }
                buf(4).putFloat(f).array()
            }
            6 -> {
                val d = text.toDoubleOrNull() ?: throw IllegalArgumentException(bad(name))
                require(d.isFinite()) { bad(name) }
                buf(8).putDouble(d).array()
            }
            3 -> {
                require(text.length == 1 && !text[0].isSurrogate()) { bad(name) }
                text.toByteArray(Charsets.UTF_8)
            }
            STRING -> {
                val u = text.toByteArray(Charsets.UTF_8)
                varint(u.size) + u
            }
            else -> throw IllegalArgumentException(bad(name))
        }
    }

    private fun write(b: ByteArray, r: Reader, edits: Map<Int, String>): ByteArray {
        if (edits.isEmpty()) return b
        val out = ByteArrayOutputStream(b.size + 64)
        var last = 0
        for (i in edits.keys.sorted()) {
            val s = r.slots[i]
            out.write(b, last, s.start - last)
            out.write(encode(s.pt, edits.getValue(i), r.fields[i].name))
            last = s.end
        }
        out.write(b, last, b.size - last)
        return out.toByteArray()
    }

    private class Reader(val b: ByteArray) {
        var p = 0
        var root = 0
        var depth = 0
        val metas = HashMap<Int, Meta>()
        val refs = HashMap<Int, Pair<String, String>>()
        val fields = ArrayList<Field>()
        val slots = ArrayList<Slot>()

        fun fail(): Nothing =
            throw IllegalArgumentException(tr("Format file ini belum didukung", "This file format is not supported yet"))

        fun need(n: Int) { if (n < 0 || n > b.size - p) fail() }
        fun u8(): Int { need(1); return b[p++].toInt() and 0xFF }
        fun i32(): Int { need(4); val v = le32(b, p); p += 4; return v }
        fun buf(n: Int): ByteBuffer { need(n); return ByteBuffer.wrap(b, p, n).order(ByteOrder.LITTLE_ENDIAN) }

        fun varint(): Int {
            var shift = 0
            var result = 0
            repeat(5) {
                val x = u8()
                result = result or ((x and 0x7F) shl shift)
                if (x and 0x80 == 0) return result
                shift += 7
            }
            fail()
        }

        fun str(): String {
            val n = varint()
            need(n)
            val s = String(b, p, n, Charsets.UTF_8)
            p += n
            return s
        }

        fun parse() {
            if (u8() != 0) fail()
            root = i32()
            i32()
            if (i32() != 1 || i32() != 0) fail()
            while (true) {
                need(1)
                if (b[p].toInt() == 11) break
                record("", "", true)
            }
        }

        /** Letak sebuah objek: dari referensi yang sudah terlihat, dari posisinya inline, atau akar. */
        fun home(id: Int, parent: String, name: String, top: Boolean): String {
            refs[id]?.let { return join(it.first, it.second) }
            if (!top) {
                refs[id] = parent to name
                return join(parent, name)
            }
            return if (id == root) "" else "Obj$id"
        }

        fun add(kind: Kind, pt: Int, group: String, name: String, value: String, start: Int, end: Int) {
            if (fields.size >= MAX_FIELDS) return
            fields += Field(
                fields.size, group.ifEmpty { tr("Utama", "Main") }, name, value, kind,
                check = { t -> runCatching { encode(pt, t, name) }.isSuccess },
            )
            slots += Slot(pt, start, end)
        }

        /** Baca satu rekaman; hasilnya jumlah slot yang terisi (null berulang bisa lebih dari satu). */
        fun record(parent: String, name: String, top: Boolean): Int {
            if (++depth > MAX_DEPTH) fail()
            try {
                return when (val t = u8()) {
                    12 -> { i32(); str(); record(parent, name, top) }
                    6 -> {
                        val id = i32()
                        val s = p
                        val v = str()
                        val known = refs[id]
                        val g = if (top) known?.first ?: "" else parent
                        val n = if (top) known?.second ?: "String$id" else name
                        add(Kind.TEXT, STRING, g, n, v, s, p)
                        1
                    }
                    8 -> { prim(u8(), parent, name, true); 1 }
                    9 -> { refs.putIfAbsent(i32(), parent to name); 1 }
                    10 -> 1
                    13 -> maxOf(1, u8())
                    14 -> maxOf(1, i32())
                    1, 4, 5 -> { obj(t, parent, name, top); 1 }
                    7 -> { binArray(parent, name, top); 1 }
                    15 -> { primArray(parent, name, top); 1 }
                    16, 17 -> { refArray(parent, name, top); 1 }
                    else -> fail()
                }
            } finally {
                depth--
            }
        }

        fun extra(type: Int): Int = when (type) {
            0, 7 -> u8()
            3 -> { str(); -1 }
            4 -> { str(); i32(); -1 }
            1, 2, 5, 6 -> -1
            else -> fail()
        }

        fun obj(t: Int, parent: String, name: String, top: Boolean) {
            val id = i32()
            val meta = if (t == 1) metas[i32()] ?: fail() else {
                val cn = str()
                val n = i32()
                if (n !in 0..10_000) fail()
                val names = List(n) { str() }
                val types = List(n) { u8() }
                val extras = types.map { extra(it) }
                if (t == 5) i32()
                Meta(cn, names, types, extras)
            }
            metas[id] = meta
            val path = home(id, parent, name, top)
            var i = 0
            while (i < meta.names.size) {
                val member = clean(meta.names[i])
                if (meta.types[i] == 0) {
                    prim(meta.extra[i], path, member, !hidden(meta.name, member))
                    i++
                } else {
                    i += record(path, member, false)
                }
            }
        }

        fun binArray(parent: String, name: String, top: Boolean) {
            val id = i32()
            val kind = u8()
            val rank = i32()
            if (rank !in 1..32) fail()
            var total = 1L
            repeat(rank) {
                val len = i32()
                if (len < 0) fail()
                total *= len
                if (total > Int.MAX_VALUE) fail()
            }
            if (kind >= 3) repeat(rank) { i32() }
            val itemType = u8()
            extra(itemType)
            if (itemType == 0) fail() // elemen primitif mentah belum didukung
            val path = home(id, parent, name, top)
            var i = 0L
            while (i < total) i += record(path, "#$i", false)
        }

        fun primArray(parent: String, name: String, top: Boolean) {
            val id = i32()
            val len = i32()
            val pt = u8()
            if (len < 0) fail()
            val path = home(id, parent, name, top)
            val emit = len <= MAX_ARRAY_FIELDS
            for (i in 0 until len) prim(pt, path, if (emit) "#$i" else "", emit)
        }

        fun refArray(parent: String, name: String, top: Boolean) {
            val id = i32()
            val len = i32()
            if (len < 0) fail()
            val path = home(id, parent, name, top)
            var i = 0
            while (i < len) i += record(path, "#$i", false)
        }

        fun prim(pt: Int, group: String, name: String, emit: Boolean) {
            val s = p
            val text: String
            var kind = Kind.NUMBER
            var editable = true
            when (pt) {
                1 -> { text = (u8() != 0).toString(); kind = Kind.BOOL }
                2 -> text = u8().toString()
                3 -> {
                    val first = u8()
                    val n = if (first < 0x80) 1 else if (first < 0xE0) 2 else if (first < 0xF0) 3 else 4
                    need(n - 1)
                    p += n - 1
                    text = String(b, s, n, Charsets.UTF_8)
                    kind = Kind.TEXT
                }
                5 -> { str(); text = ""; editable = false }
                6 -> { text = buf(8).getDouble().toString(); p += 8 }
                7 -> { text = buf(2).getShort().toString(); p += 2 }
                8 -> text = i32().toString()
                9 -> { text = buf(8).getLong().toString(); p += 8 }
                10 -> text = u8().toByte().toString()
                11 -> { text = buf(4).getFloat().toString(); p += 4 }
                12, 13 -> { need(8); p += 8; text = ""; editable = false }
                14 -> { text = (buf(2).getShort().toInt() and 0xFFFF).toString(); p += 2 }
                15 -> text = (i32().toLong() and 0xFFFFFFFFL).toString()
                16 -> { text = buf(8).getLong().toULong().toString(); p += 8 }
                else -> fail()
            }
            if (emit && editable) add(kind, pt, group, name, text, s, p)
        }
    }
}
