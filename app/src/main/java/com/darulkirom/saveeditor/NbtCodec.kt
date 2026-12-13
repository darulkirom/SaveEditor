package com.darulkirom.saveeditor

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pembaca dan penulis NBT: Minecraft Java (big-endian, setelah GZip dibuka), Bedrock (little-endian),
 * dan level.dat Bedrock dengan header 8 byte. Nilai diedit di tempat; NBT tidak memakai offset sehingga
 * ukuran string boleh berubah. Murni JVM tanpa API Android.
 */
object NbtCodec {
    const val FORMAT = "NBT"

    private const val MAX_FIELDS = 100_000
    private const val MAX_ARRAY_FIELDS = 2_000
    private const val MAX_DEPTH = 200

    fun matches(b: ByteArray): Boolean = b.size > 4 && (b[0].toInt() == 10 || (b.size > 12 && b[8].toInt() == 10))

    fun open(b: ByteArray): SaveDoc {
        val variants = ArrayList<Triple<Int, Boolean, Int>>()
        if (b[0].toInt() == 10) { variants += Triple(0, false, 0); variants += Triple(0, true, 0) }
        if (b.size > 12 && b[8].toInt() == 10 && ByteBuffer.wrap(b, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int == b.size - 8) {
            variants += Triple(8, true, 8)
        }
        for ((start, little, header) in variants) {
            val r = Reader(b, start, little)
            if (runCatching { r.parse() }.isSuccess && r.fields.isNotEmpty()) {
                val label = if (little) "NBT Bedrock" else "NBT Java"
                return SaveDoc(label, r.fields) { edits -> write(b, r, edits, header) }
            }
        }
        BinUtil.unsupported()
    }

    private class Slot(val type: Int, val start: Int, val end: Int)

    private fun encode(type: Int, raw: String, name: String, little: Boolean): ByteArray {
        fun num(v: Long, n: Int) = if (little) BinUtil.le(v, n) else BinUtil.be(v, n)
        fun bad() = IllegalArgumentException(BinUtil.bad(name))
        return when (type) {
            1 -> num(BinUtil.int(raw, -128, 127, name), 1)
            2 -> num(BinUtil.int(raw, Short.MIN_VALUE.toLong(), Short.MAX_VALUE.toLong(), name), 2)
            3 -> num(BinUtil.int(raw, Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong(), name), 4)
            4 -> num(BinUtil.int(raw, Long.MIN_VALUE, Long.MAX_VALUE, name), 8)
            5 -> BinUtil.floatBits(BinUtil.dbl(raw, name), 4, little, name)
            6 -> BinUtil.floatBits(BinUtil.dbl(raw, name), 8, little, name)
            8 -> {
                val u = if (little) raw.toByteArray(Charsets.UTF_8) else BinUtil.encodeMutf8(raw) ?: throw bad()
                if (u.size > 65535) throw bad()
                num(u.size.toLong(), 2) + u
            }
            else -> throw bad()
        }
    }

    private fun write(b: ByteArray, r: Reader, edits: Map<Int, String>, header: Int): ByteArray {
        if (edits.isEmpty()) return b
        val out = BinUtil.splice(b, edits.map { (i, v) ->
            val s = r.slots[i]
            BinUtil.Cut(s.start, s.end, encode(s.type, v, r.fields[i].name, r.little))
        })
        if (header > 0) System.arraycopy(BinUtil.le((out.size - header).toLong(), 4), 0, out, 4, 4)
        return out
    }

    private class Reader(val b: ByteArray, val start: Int, val little: Boolean) {
        var p = start
        var depth = 0
        val order: ByteOrder = if (little) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN
        val fields = ArrayList<Field>()
        val slots = ArrayList<Slot>()

        fun fail(): Nothing = BinUtil.unsupported()

        fun need(n: Long) { if (n < 0 || n > b.size - p) fail() }
        fun u8(): Int { need(1); return b[p++].toInt() and 0xFF }
        fun buf(n: Int): ByteBuffer { need(n.toLong()); return ByteBuffer.wrap(b, p, n).order(order) }
        fun u16(): Int { val v = buf(2).short.toInt() and 0xFFFF; p += 2; return v }
        fun i32(): Int { val v = buf(4).int; p += 4; return v }

        fun str(): String {
            val n = u16()
            need(n.toLong())
            val s = (if (little) BinUtil.utf8(b, p, n) else BinUtil.decodeMutf8(b, p, n)) ?: fail()
            p += n
            return s
        }

        fun add(kind: Kind, type: Int, group: String, name: String, value: String, s: Int) {
            if (fields.size >= MAX_FIELDS) return
            fields += Field(
                fields.size, group.ifEmpty { tr("Utama", "Main") }, name.ifEmpty { "$" }, value, kind,
                check = { t -> runCatching { encode(type, t, name, little) }.isSuccess },
            )
            slots += Slot(type, s, p)
        }

        fun parse() {
            if (u8() != 10) fail()
            val root = str()
            payload(10, "", root, true)
            if (p != b.size) fail()
        }

        fun prim(t: Int, path: String, name: String, emit: Boolean) {
            val s = p
            val text = when (t) {
                1 -> u8().toByte().toString()
                2 -> u16().toShort().toString()
                3 -> i32().toString()
                4 -> { val v = buf(8).long; p += 8; v.toString() }
                5 -> { val v = buf(4).float; p += 4; v.toString() }
                6 -> { val v = buf(8).double; p += 8; v.toString() }
                else -> fail()
            }
            if (emit) add(Kind.NUMBER, t, path, name, text, s)
        }

        fun payload(t: Int, path: String, label: String, emit: Boolean) {
            if (++depth > MAX_DEPTH) fail()
            try {
                when (t) {
                    1, 2, 3, 4, 5, 6 -> prim(t, path, label, emit)
                    8 -> {
                        val s = p
                        val text = str()
                        if (emit) add(Kind.TEXT, 8, path, label, text, s)
                    }
                    7, 11, 12 -> {
                        val n = i32()
                        val elem = when (t) { 7 -> 1; 11 -> 3; else -> 4 }
                        if (n < 0) fail()
                        need(n.toLong() * (if (t == 7) 1 else if (t == 11) 4 else 8))
                        val me = BinUtil.join(path, label)
                        val on = emit && n <= MAX_ARRAY_FIELDS
                        for (i in 0 until n) prim(elem, me, "#$i", on)
                    }
                    9 -> {
                        val et = u8()
                        val n = i32()
                        if (n < 0 || (n > 0 && et == 0)) fail()
                        if (n > b.size) fail()
                        val me = BinUtil.join(path, label)
                        for (i in 0 until n) payload(et, me, "#$i", emit)
                    }
                    10 -> {
                        val me = BinUtil.join(path, label)
                        while (true) {
                            val ct = u8()
                            if (ct == 0) break
                            payload(ct, me, str(), emit)
                        }
                    }
                    else -> fail()
                }
            } finally {
                depth--
            }
        }
    }
}
