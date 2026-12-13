package com.darulkirom.saveeditor

import java.nio.ByteBuffer

/**
 * Pembaca dan penulis Java Serialization (ObjectOutputStream, magic AC ED 00 05), format save game
 * Java/libGDX/Minecraft modding. Nilai diedit di tempat: primitif diganti dengan ukuran sama, string
 * diganti beserta prefix panjangnya (Java tidak memakai offset, jadi ukuran boleh berubah).
 * Murni JVM tanpa API Android.
 */
object JavaSerialCodec {
    const val FORMAT = "Java Serialization"

    private const val MAX_FIELDS = 100_000
    private const val MAX_ARRAY_FIELDS = 2_000
    private const val MAX_DEPTH = 200
    private const val BASE = 0x7E0000
    private const val PRIMS = "BCDFIJSZ"

    private val BOXED = setOf(
        "java.lang.Integer", "java.lang.Long", "java.lang.Short", "java.lang.Byte",
        "java.lang.Double", "java.lang.Float", "java.lang.Boolean", "java.lang.Character",
    )
    private val INTERNAL = setOf("size", "loadFactor", "threshold", "modCount", "count", "elementCount", "capacityIncrement")

    /** Anggota internal koleksi java.util yang bila diubah merusak file (ukuran dan kapasitas). */
    private fun hidden(cls: String, member: String) = cls.startsWith("java.util.") && member in INTERNAL

    fun matches(b: ByteArray): Boolean =
        b.size > 6 && b[0] == 0xAC.toByte() && b[1] == 0xED.toByte() && b[2].toInt() == 0 && b[3].toInt() == 5

    fun open(b: ByteArray): SaveDoc {
        val r = Reader(b)
        r.parse()
        require(r.fields.isNotEmpty()) { tr("Tidak ada nilai yang bisa diedit", "No editable values found") }
        return SaveDoc(FORMAT, r.fields) { edits -> write(b, r, edits) }
    }

    private class Slot(val type: Char, val start: Int, val end: Int)

    private class Desc(val name: String, val flags: Int, val fields: List<Pair<Char, String>>) {
        var parent: Desc? = null
    }

    private fun encode(type: Char, raw: String, name: String): ByteArray {
        fun bad() = IllegalArgumentException(BinUtil.bad(name))
        return when (type) {
            'Z' -> byteArrayOf(if (raw.trim().toBooleanStrictOrNull() ?: throw bad()) 1 else 0)
            'B' -> BinUtil.be(BinUtil.int(raw, -128, 127, name), 1)
            'S' -> BinUtil.be(BinUtil.int(raw, Short.MIN_VALUE.toLong(), Short.MAX_VALUE.toLong(), name), 2)
            'I' -> BinUtil.be(BinUtil.int(raw, Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong(), name), 4)
            'J' -> BinUtil.be(BinUtil.int(raw, Long.MIN_VALUE, Long.MAX_VALUE, name), 8)
            'F' -> BinUtil.floatBits(BinUtil.dbl(raw, name), 4, false, name)
            'D' -> BinUtil.floatBits(BinUtil.dbl(raw, name), 8, false, name)
            'C' -> {
                require(raw.length == 1) { BinUtil.bad(name) }
                BinUtil.be(raw[0].code.toLong(), 2)
            }
            's' -> {
                val u = BinUtil.encodeMutf8(raw) ?: throw bad()
                BinUtil.be(u.size.toLong(), 2) + u
            }
            else -> throw bad()
        }
    }

    private fun write(b: ByteArray, r: Reader, edits: Map<Int, String>): ByteArray {
        if (edits.isEmpty()) return b
        return BinUtil.splice(b, edits.map { (i, v) ->
            val s = r.slots[i]
            BinUtil.Cut(s.start, s.end, encode(s.type, v, r.fields[i].name))
        })
    }

    private class Reader(val b: ByteArray) {
        var p = 0
        var depth = 0
        var scalar: String? = null
        val handles = ArrayList<Any?>()
        val fields = ArrayList<Field>()
        val slots = ArrayList<Slot>()

        fun fail(): Nothing = BinUtil.unsupported()

        fun need(n: Long) { if (n < 0 || n > b.size - p) fail() }
        fun u8(): Int { need(1); return b[p++].toInt() and 0xFF }
        fun peek(): Int { need(1); return b[p].toInt() and 0xFF }
        fun u16(): Int { need(2); val v = ((b[p].toInt() and 0xFF) shl 8) or (b[p + 1].toInt() and 0xFF); p += 2; return v }
        fun i32(): Int { need(4); val v = ByteBuffer.wrap(b, p, 4).int; p += 4; return v }
        fun i64(): Long { need(8); val v = ByteBuffer.wrap(b, p, 8).long; p += 8; return v }

        fun utf(): String {
            val n = u16()
            need(n.toLong())
            val s = BinUtil.decodeMutf8(b, p, n) ?: fail()
            p += n
            return s
        }

        fun ref(): Any? {
            val i = i32() - BASE
            if (i < 0 || i >= handles.size) fail()
            return handles[i]
        }

        fun add(kind: Kind, type: Char, group: String, name: String, value: String, start: Int, end: Int) {
            if (fields.size >= MAX_FIELDS) return
            fields += Field(
                fields.size, group.ifEmpty { tr("Utama", "Main") }, name.ifEmpty { "$" }, value, kind,
                check = { t -> runCatching { encode(type, t, name) }.isSuccess },
            )
            slots += Slot(type, start, end)
        }

        fun parse() {
            p = 4
            while (p < b.size) content("", "", true)
        }

        /** Satu elemen aliran: objek, string, array, referensi, blok data, dan seterusnya. */
        fun content(path: String, label: String, emit: Boolean) {
            if (++depth > MAX_DEPTH) fail()
            try {
                when (u8()) {
                    0x70 -> {}
                    0x71 -> { scalar = ref() as? String }
                    0x73 -> obj(path, label, emit)
                    0x74 -> {
                        val s = p
                        val n = u16()
                        need(n.toLong())
                        val text = BinUtil.decodeMutf8(b, p, n)
                        p += n
                        handles.add(text)
                        scalar = text
                        if (emit && text != null) add(Kind.TEXT, 's', path, label, text, s, p)
                    }
                    0x7C -> { val n = i64(); need(n); p += n.toInt(); handles.add(null) }
                    0x75 -> array(path, label, emit)
                    0x76 -> { classDesc(); handles.add(null) }
                    0x77 -> { val n = u8(); need(n.toLong()); p += n }
                    0x7A -> { val n = i32(); need(n.toLong()); p += n }
                    0x79 -> handles.clear()
                    0x7E -> {
                        classDesc() ?: fail()
                        handles.add(null)
                        content(path, label, false)
                    }
                    else -> fail()
                }
            } finally {
                depth--
            }
        }

        fun typeString() {
            when (u8()) {
                0x74 -> { val n = u16(); need(n.toLong()); p += n; handles.add(null) }
                0x7C -> { val n = i64(); need(n); p += n.toInt(); handles.add(null) }
                0x71 -> ref()
                else -> fail()
            }
        }

        fun classDesc(): Desc? {
            if (++depth > MAX_DEPTH) fail()
            try {
                return when (u8()) {
                    0x70 -> null
                    0x71 -> ref() as? Desc ?: fail()
                    0x72 -> {
                        val name = utf()
                        need(9)
                        p += 8
                        val flags = u8()
                        val slot = handles.size
                        handles.add(null)
                        val n = u16()
                        val list = ArrayList<Pair<Char, String>>()
                        repeat(n) {
                            val tc = u8().toChar()
                            val fname = utf()
                            if (tc == 'L' || tc == '[') typeString() else if (tc !in PRIMS) fail()
                            list += tc to fname
                        }
                        val d = Desc(name, flags, list)
                        handles[slot] = d
                        annotation("", false, false)
                        d.parent = classDesc()
                        d
                    }
                    0x7D -> {
                        val slot = handles.size
                        handles.add(null)
                        val n = i32()
                        if (n < 0 || n > 10_000) fail()
                        repeat(n) { utf() }
                        val d = Desc("(proxy)", 0x02, emptyList())
                        handles[slot] = d
                        annotation("", false, false)
                        d.parent = classDesc()
                        d
                    }
                    else -> fail()
                }
            } finally {
                depth--
            }
        }

        /** Isi anotasi sampai TC_ENDBLOCKDATA. Pada Map, elemen berpasangan kunci lalu nilai. */
        fun annotation(path: String, emit: Boolean, map: Boolean) {
            var i = 0
            while (true) {
                val t = peek()
                if (t == 0x78) { p++; return }
                if (t == 0x77 || t == 0x7A) { content(path, "", false); continue }
                if (map) {
                    if (i % 2 == 0) {
                        scalar = null
                        content(path, "", false)
                    } else {
                        val key = (scalar ?: "#${i / 2}").take(80).ifEmpty { "#${i / 2}" }
                        content(path, key, emit)
                    }
                } else content(path, "#$i", emit)
                i++
            }
        }

        fun isMap(name: String) = name.contains("Map") || name.contains("Hashtable")

        fun obj(path: String, label: String, emit: Boolean) {
            val d = classDesc() ?: fail()
            handles.add(null)
            val me = BinUtil.node(path, label, BinUtil.simple(d.name))
            val chain = ArrayList<Desc>()
            var c: Desc? = d
            while (c != null) {
                chain += c
                if (chain.size > 1000) fail()
                c = c.parent
            }
            val boxed = d.name in BOXED
            for (cd in chain.asReversed()) classData(cd, me, emit, if (boxed) path else me, if (boxed) label else null)
        }

        /** [flatGroup] dan [flatName] menggantikan grup dan nama untuk pembungkus seperti Integer. */
        fun classData(cd: Desc, me: String, emit: Boolean, flatGroup: String, flatName: String?) {
            if (cd.flags and 0x04 != 0) {
                if (cd.flags and 0x08 == 0) fail()
                annotation(me, emit, false)
                return
            }
            for ((tc, name) in cd.fields) {
                if (tc in PRIMS) {
                    val show = emit && !hidden(cd.name, name)
                    if (flatName != null && name == "value") prim(tc, flatGroup, flatName, show) else prim(tc, me, name, show)
                } else content(me, name, emit)
            }
            if (cd.flags and 0x01 != 0) annotation(me, emit, isMap(cd.name))
        }

        fun prim(tc: Char, group: String, name: String, emit: Boolean) {
            val s = p
            var kind = Kind.NUMBER
            val text = when (tc) {
                'Z' -> { kind = Kind.BOOL; (u8() != 0).toString() }
                'B' -> u8().toByte().toString()
                'C' -> { kind = Kind.TEXT; u16().toChar().toString() }
                'S' -> u16().toShort().toString()
                'I' -> i32().toString()
                'J' -> i64().toString()
                'F' -> { need(4); val v = ByteBuffer.wrap(b, p, 4).float; p += 4; v.toString() }
                'D' -> { need(8); val v = ByteBuffer.wrap(b, p, 8).double; p += 8; v.toString() }
                else -> fail()
            }
            scalar = text
            if (emit) add(kind, tc, group, name, text, s, p)
        }

        fun array(path: String, label: String, emit: Boolean) {
            val d = classDesc() ?: fail()
            handles.add(null)
            val len = i32()
            if (len < 0) fail()
            val me = BinUtil.join(path, label)
            val comp = d.name.getOrNull(1) ?: fail()
            if (comp in PRIMS) {
                val size = when (comp) { 'B', 'Z' -> 1; 'C', 'S' -> 2; 'I', 'F' -> 4; else -> 8 }
                need(len.toLong() * size)
                val on = emit && len <= MAX_ARRAY_FIELDS
                for (i in 0 until len) prim(comp, me, "#$i", on)
            } else {
                need(len.toLong())
                for (i in 0 until len) content(me, "#$i", emit)
            }
        }
    }
}
