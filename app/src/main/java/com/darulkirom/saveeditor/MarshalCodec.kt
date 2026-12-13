package com.darulkirom.saveeditor

import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

/**
 * Pembaca dan penulis Ruby Marshal 4.8, format save RPG Maker XP/VX/Ace (.rxdata, .rvdata, .rvdata2).
 * Nilai diedit di tempat: angka, boolean, float, dan string diganti byte-nya. Referensi di Marshal
 * memakai nomor urut (bukan offset), jadi ukuran data boleh berubah. Objek biner (misalnya Table)
 * dibiarkan apa adanya. Murni JVM tanpa API Android.
 */
object MarshalCodec {
    const val FORMAT = "Ruby Marshal"

    private const val MAX_FIELDS = 100_000
    private const val MAX_DEPTH = 200
    private const val TYPES = "0TFi:;\"I@[{}ocmMSuUeCl/fd"

    private const val INT = 0
    private const val FLOAT = 1
    private const val STR = 2
    private const val BOOL = 3

    fun matches(b: ByteArray): Boolean =
        b.size > 3 && b[0].toInt() == 4 && b[1].toInt() == 8 && b[2].toInt().toChar() in TYPES

    fun open(b: ByteArray): SaveDoc {
        val r = Reader(b)
        r.parse()
        require(r.fields.isNotEmpty()) { tr("Tidak ada nilai yang bisa diedit", "No editable values found") }
        return SaveDoc(FORMAT, r.fields) { edits -> write(b, r, edits) }
    }

    private class Slot(val type: Int, val start: Int, val end: Int) {
        var ascii = false
    }

    private fun join(parent: String, name: String) = if (parent.isEmpty()) name else if (name.isEmpty()) parent else "$parent / $name"

    private fun utf8(b: ByteArray, off: Int, len: Int): String? = runCatching {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(b, off, len)).toString()
    }.getOrNull()

    /** Bilangan bulat Marshal (w_long): 1 sampai 5 byte. */
    private fun pack(v: Int): ByteArray {
        if (v == 0) return byteArrayOf(0)
        if (v in 1..122) return byteArrayOf((v + 5).toByte())
        if (v in -123..-1) return byteArrayOf((v - 5).toByte())
        val out = ByteArray(5)
        var x = v
        for (i in 1..4) {
            out[i] = (x and 0xFF).toByte()
            x = x shr 8
            if (x == 0) { out[0] = i.toByte(); return out.copyOf(i + 1) }
            if (x == -1) { out[0] = (-i).toByte(); return out.copyOf(i + 1) }
        }
        throw IllegalStateException()
    }

    private fun integer(v: BigInteger): ByteArray {
        // 'i' hanya dipakai di rentang 31 bit supaya aman untuk Ruby 32-bit (RPG Maker VX Ace)
        if (v.bitLength() <= 30) return byteArrayOf('i'.code.toByte()) + pack(v.toInt())
        val mag = v.abs().toByteArray().dropWhile { it.toInt() == 0 }.reversed().toMutableList()
        if (mag.size % 2 == 1) mag.add(0)
        val sign = if (v.signum() < 0) '-' else '+'
        return byteArrayOf('l'.code.toByte(), sign.code.toByte()) + pack(mag.size / 2) + mag.toByteArray()
    }

    private fun floatText(d: Double): String =
        if (d == Math.rint(d) && Math.abs(d) < 1e15) d.toLong().toString() else d.toString()

    private fun encode(s: Slot, raw: String, name: String): ByteArray {
        fun bad(): Nothing = throw IllegalArgumentException(tr("Nilai tidak valid untuk $name", "Invalid value for $name"))
        return when (s.type) {
            BOOL -> byteArrayOf((if (raw.trim().toBooleanStrictOrNull() ?: bad()) 'T' else 'F').code.toByte())
            INT -> integer(raw.trim().toBigIntegerOrNull() ?: bad())
            FLOAT -> {
                val d = raw.trim().toDoubleOrNull() ?: bad()
                if (!d.isFinite()) bad()
                val t = floatText(d).toByteArray(Charsets.ISO_8859_1)
                pack(t.size) + t
            }
            else -> {
                if (s.ascii && raw.any { it.code > 127 }) bad()
                val u = raw.toByteArray(Charsets.UTF_8)
                pack(u.size) + u
            }
        }
    }

    private fun write(b: ByteArray, r: Reader, edits: Map<Int, String>): ByteArray {
        if (edits.isEmpty()) return b
        val out = ByteArrayOutputStream(b.size + 64)
        var last = 0
        for (i in edits.keys.sorted()) {
            val s = r.slots[i]
            out.write(b, last, s.start - last)
            out.write(encode(s, edits.getValue(i), r.fields[i].name))
            last = s.end
        }
        out.write(b, last, b.size - last)
        return out.toByteArray()
    }

    private class Reader(val b: ByteArray) {
        var p = 0
        var depth = 0

        /** Teks skalar terakhir yang dibaca; dipakai sebagai label kunci Hash. */
        var scalar: String? = null
        val symbols = ArrayList<String>()
        val fields = ArrayList<Field>()
        val slots = ArrayList<Slot>()

        fun fail(): Nothing =
            throw IllegalArgumentException(tr("Format file ini belum didukung", "This file format is not supported yet"))

        fun need(n: Int) { if (n < 0 || n > b.size - p) fail() }
        fun u8(): Int { need(1); return b[p++].toInt() and 0xFF }
        fun peek(): Int { need(1); return b[p].toInt() and 0xFF }

        fun packed(): Int {
            val c = u8().toByte().toInt()
            if (c == 0) return 0
            if (c > 0) {
                if (c > 4) return c - 5
                var x = 0
                for (i in 0 until c) x = x or (u8() shl (8 * i))
                return x
            }
            if (c < -4) return c + 5
            var x = -1
            for (i in 0 until -c) {
                x = x and (0xFF shl (8 * i)).inv()
                x = x or (u8() shl (8 * i))
            }
            return x
        }

        /** Jumlah elemen atau panjang byte; tiap elemen minimal satu byte. */
        fun count(): Int {
            val n = packed()
            need(n)
            return n
        }

        fun newSymbol(): String {
            val n = count()
            val s = String(b, p, n, Charsets.UTF_8)
            p += n
            symbols += s
            return s
        }

        fun sym(): String = when (u8()) {
            ':'.code -> newSymbol()
            ';'.code -> symbols.getOrNull(packed()) ?: fail()
            else -> fail()
        }

        fun add(kind: Kind, slot: Slot, group: String, name: String, value: String) {
            if (fields.size >= MAX_FIELDS) return
            fields += Field(
                fields.size, group.ifEmpty { tr("Utama", "Main") }, name.ifEmpty { "$" }, value, kind,
                check = { t -> runCatching { encode(slot, t, name) }.isSuccess },
            )
            slots += slot
        }

        fun parse() {
            var part = 0
            while (p < b.size) {
                if (p + 1 >= b.size || b[p].toInt() != 4 || b[p + 1].toInt() != 8) {
                    if (part == 0) fail() else break
                }
                p += 2
                symbols.clear()
                value("", if (part == 0) "" else tr("Bagian", "Part") + " ${part + 1}", true)
                part++
            }
        }

        fun node(path: String, label: String, cls: String): String {
            val own = when {
                label.isEmpty() -> cls
                label.startsWith("#") -> "$label $cls"
                else -> label
            }
            return join(path, own)
        }

        /** Satu nilai bernama [label] di dalam wadah [path]. */
        fun value(path: String, label: String, emit: Boolean) {
            if (++depth > MAX_DEPTH) fail()
            try {
                val start = p
                val t = u8().toChar()
                when (t) {
                    '0' -> {}
                    'T', 'F' -> if (emit) add(Kind.BOOL, Slot(BOOL, start, p), path, label, (t == 'T').toString())
                    'i' -> {
                        val v = packed()
                        scalar = v.toString()
                        if (emit) add(Kind.NUMBER, Slot(INT, start, p), path, label, v.toString())
                    }
                    'l' -> {
                        val negative = u8() == '-'.code
                        val n = count()
                        need(n * 2)
                        val mag = ByteArray(n * 2) { b[p + n * 2 - 1 - it] }
                        p += n * 2
                        val v = BigInteger(1, mag).let { if (negative) it.negate() else it }
                        scalar = v.toString()
                        if (emit) add(Kind.NUMBER, Slot(INT, start, p), path, label, v.toString())
                    }
                    'f' -> {
                        val lenPos = p
                        val n = count()
                        val text = String(b, p, n, Charsets.ISO_8859_1).substringBefore('\u0000')
                        p += n
                        scalar = text
                        val d = text.toDoubleOrNull()
                        if (emit && d != null && d.isFinite()) {
                            add(Kind.NUMBER, Slot(FLOAT, lenPos, p), path, label, text.removeSuffix(".0"))
                        }
                    }
                    ':' -> { scalar = newSymbol() }
                    ';' -> { scalar = symbols.getOrNull(packed()) ?: fail() }
                    '"' -> {
                        val lenPos = p
                        val n = count()
                        val text = utf8(b, p, n)
                        p += n
                        scalar = text
                        if (emit && text != null) add(Kind.TEXT, Slot(STR, lenPos, p), path, label, text)
                    }
                    'I' -> {
                        val before = slots.size
                        val inner = peek().toChar()
                        value(path, label, emit)
                        val textSlot = if (inner == '"' && slots.size == before + 1) slots.last() else null
                        val keep = scalar
                        repeat(count()) {
                            if (sym() == "E") {
                                when (u8().toChar()) {
                                    'F' -> { textSlot?.ascii = true }
                                    'T' -> {}
                                    else -> fail()
                                }
                            } else value("", "", false)
                        }
                        scalar = keep
                    }
                    '@' -> { packed() }
                    '[' -> {
                        val me = join(path, label)
                        repeat(count()) { i -> value(me, "#$i", emit) }
                        scalar = null
                    }
                    '{', '}' -> {
                        val me = join(path, label)
                        repeat(count()) { i ->
                            scalar = null
                            value("", "", false)
                            val key = (scalar ?: "#$i").take(80)
                            scalar = null
                            value(me, key, emit)
                        }
                        if (t == '}') value("", "", false)
                        scalar = null
                    }
                    'o' -> {
                        val me = node(path, label, sym())
                        repeat(count()) { value(me, sym().removePrefix("@"), emit) }
                        scalar = null
                    }
                    'S' -> {
                        val me = node(path, label, sym())
                        repeat(count()) { value(me, sym(), emit) }
                        scalar = null
                    }
                    'c', 'm', 'M' -> { p += count() }
                    'u' -> { sym(); p += count() }
                    'U', 'e', 'C', 'd' -> { sym(); value(path, label, emit) }
                    '/' -> { p += count(); u8() }
                    else -> fail()
                }
            } finally {
                depth--
            }
        }
    }
}
