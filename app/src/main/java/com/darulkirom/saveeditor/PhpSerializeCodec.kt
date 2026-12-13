package com.darulkirom.saveeditor

/**
 * Pembaca dan penulis PHP serialize() (a:2:{s:3:"abc";i:1;}), dipakai save game PHP dan web game.
 * Isinya teks tetapi panjang string dihitung dalam byte, jadi dibaca sebagai byte. Nilai diedit di
 * tempat: angka, boolean, float, dan string (beserta panjangnya). Murni JVM tanpa API Android.
 */
object PhpSerializeCodec {
    const val FORMAT = "PHP serialize"

    private const val MAX_FIELDS = 100_000
    private const val MAX_DEPTH = 200

    private const val INT = 0
    private const val FLOAT = 1
    private const val BOOL = 2
    private const val STR = 3

    fun matches(b: ByteArray): Boolean {
        if (b.size < 2) return false
        val c = b[0].toInt().toChar()
        return (c in "aOisbd" && b[1].toInt() == ':'.code) || (c == 'N' && b[1].toInt() == ';'.code)
    }

    fun open(b: ByteArray): SaveDoc {
        val r = Reader(b)
        r.parse()
        require(r.fields.isNotEmpty()) { tr("Tidak ada nilai yang bisa diedit", "No editable values found") }
        return SaveDoc(FORMAT, r.fields) { edits -> write(b, r, edits) }
    }

    private class Slot(val type: Int, val start: Int, val end: Int)

    private fun encode(type: Int, raw: String, name: String): ByteArray {
        fun bad() = IllegalArgumentException(BinUtil.bad(name))
        return when (type) {
            INT -> BinUtil.int(raw, Long.MIN_VALUE, Long.MAX_VALUE, name).toString().toByteArray()
            FLOAT -> BinUtil.floatText(BinUtil.dbl(raw, name)).toByteArray()
            BOOL -> (if (raw.trim().toBooleanStrictOrNull() ?: throw bad()) "1" else "0").toByteArray()
            else -> {
                val u = raw.toByteArray(Charsets.UTF_8)
                "${u.size}:\"".toByteArray() + u + "\"".toByteArray()
            }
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
        val fields = ArrayList<Field>()
        val slots = ArrayList<Slot>()

        fun fail(): Nothing = BinUtil.unsupported()

        fun need(n: Int) { if (n < 0 || n > b.size - p) fail() }
        fun u8(): Int { need(1); return b[p++].toInt() and 0xFF }
        fun expect(c: Char) { if (u8() != c.code) fail() }

        fun until(end: Char): String {
            val s = p
            while (u8() != end.code) { /* sampai penutup */ }
            return String(b, s, p - 1 - s, Charsets.ISO_8859_1)
        }

        fun count(end: Char): Int {
            val n = until(end).toIntOrNull() ?: fail()
            if (n < 0) fail()
            return n
        }

        fun add(kind: Kind, type: Int, group: String, name: String, value: String, start: Int, end: Int) {
            if (fields.size >= MAX_FIELDS) return
            fields += Field(
                fields.size, group.ifEmpty { tr("Utama", "Main") }, name.ifEmpty { "$" }, value, kind,
                check = { t -> runCatching { encode(type, t, name) }.isSuccess },
            )
            slots += Slot(type, start, end)
        }

        fun parse() {
            value("", "", true)
            while (p < b.size && b[p].toInt().toChar().isWhitespace()) p++
            if (p != b.size) fail()
        }

        /** Nama properti objek PHP dibungkus karakter nol: "\0*\0nama" atau "\0Kelas\0nama". */
        fun clean(s: String) = if (s.startsWith("\u0000")) s.substringAfter('\u0000').substringAfter('\u0000') else s

        fun key(): String {
            val t = u8().toChar()
            expect(':')
            return when (t) {
                'i' -> "#" + until(';')
                's' -> {
                    val n = count(':')
                    expect('"')
                    need(n)
                    val s = String(b, p, n, Charsets.UTF_8)
                    p += n
                    expect('"')
                    expect(';')
                    clean(s)
                }
                else -> fail()
            }
        }

        fun members(n: Int, me: String, emit: Boolean) {
            if (n > b.size) fail()
            expect('{')
            repeat(n) { value(me, key(), emit) }
            expect('}')
        }

        fun value(path: String, label: String, emit: Boolean) {
            if (++depth > MAX_DEPTH) fail()
            try {
                when (u8().toChar()) {
                    'N' -> expect(';')
                    'b' -> {
                        expect(':')
                        val s = p
                        val v = u8()
                        if (v != '0'.code && v != '1'.code) fail()
                        val e = p
                        expect(';')
                        if (emit) add(Kind.BOOL, BOOL, path, label, (v == '1'.code).toString(), s, e)
                    }
                    'i' -> {
                        expect(':')
                        val s = p
                        val t = until(';')
                        if (t.toLongOrNull() == null) fail()
                        if (emit) add(Kind.NUMBER, INT, path, label, t, s, p - 1)
                    }
                    'd' -> {
                        expect(':')
                        val s = p
                        val t = until(';')
                        val d = t.toDoubleOrNull()
                        if (emit && d != null && d.isFinite()) add(Kind.NUMBER, FLOAT, path, label, t, s, p - 1)
                    }
                    's' -> {
                        expect(':')
                        val s = p
                        val n = count(':')
                        expect('"')
                        need(n)
                        val text = BinUtil.utf8(b, p, n)
                        p += n
                        expect('"')
                        val e = p
                        expect(';')
                        if (emit && text != null) add(Kind.TEXT, STR, path, label, text, s, e)
                    }
                    'a' -> {
                        expect(':')
                        members(count(':'), BinUtil.join(path, label), emit)
                    }
                    'O' -> {
                        expect(':')
                        val len = count(':')
                        expect('"')
                        need(len)
                        val cls = String(b, p, len, Charsets.UTF_8)
                        p += len
                        expect('"')
                        expect(':')
                        val n = count(':')
                        members(n, BinUtil.node(path, label, BinUtil.simple(cls.replace('\\', '.'))), emit)
                    }
                    'r', 'R' -> { expect(':'); until(';') }
                    'E' -> {
                        expect(':')
                        val len = count(':')
                        expect('"')
                        need(len)
                        p += len
                        expect('"')
                        expect(';')
                    }
                    else -> fail()
                }
            } finally {
                depth--
            }
        }
    }
}
