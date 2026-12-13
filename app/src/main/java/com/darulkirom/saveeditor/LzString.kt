package com.darulkirom.saveeditor

/**
 * Port LZString (compressToBase64 dan decompressFromBase64), format .rpgsave bawaan RPG Maker MV.
 * Murni JVM tanpa API Android.
 */
object LzString {
    private const val KEY = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/="

    fun compressToBase64(input: String): String {
        val dict = HashMap<String, Int>()
        val pending = HashSet<String>()
        val out = StringBuilder()
        var w = ""
        var enlargeIn = 2
        var dictSize = 3
        var numBits = 2
        var cur = 0
        var pos = 0

        fun bit(b: Int) {
            cur = (cur shl 1) or b
            if (pos == 5) {
                pos = 0
                out.append(KEY[cur])
                cur = 0
            } else pos++
        }

        fun bits(value: Int, n: Int) {
            var v = value
            repeat(n) { bit(v and 1); v = v shr 1 }
        }

        fun grow() {
            enlargeIn--
            if (enlargeIn == 0) {
                enlargeIn = 1 shl numBits
                numBits++
            }
        }

        fun emit(token: String) {
            if (token in pending) {
                val c = token[0].code
                if (c < 256) { bits(0, numBits); bits(c, 8) } else { bits(1, numBits); bits(c, 16) }
                grow()
                pending.remove(token)
            } else bits(dict.getValue(token), numBits)
            grow()
        }

        for (ch in input) {
            val c = ch.toString()
            if (c !in dict) {
                dict[c] = dictSize++
                pending += c
            }
            val wc = w + c
            if (wc in dict) w = wc
            else {
                emit(w)
                dict[wc] = dictSize++
                w = c
            }
        }
        if (w.isNotEmpty()) emit(w)
        bits(2, numBits)
        while (true) {
            cur = cur shl 1
            if (pos == 5) { out.append(KEY[cur]); break } else pos++
        }
        while (out.length % 4 != 0) out.append('=')
        return out.toString()
    }

    /** Null kalau masukan bukan LZString yang valid atau hasilnya lebih dari [maxLength] karakter. */
    fun decompressFromBase64(input: String, maxLength: Int = Int.MAX_VALUE): String? {
        val text = input.trim().trimEnd('=')
        if (text.isEmpty()) return null
        val vals = IntArray(text.length)
        for (i in text.indices) {
            val v = KEY.indexOf(text[i])
            if (v < 0 || v == 64) return null
            vals[i] = v
        }
        var cur = vals[0]
        var index = 1
        var pos = 32

        fun read(n: Int): Int {
            var bits = 0
            for (i in 0 until n) {
                val r = cur and pos
                pos = pos shr 1
                if (pos == 0) {
                    pos = 32
                    cur = if (index < vals.size) vals[index] else 0
                    index++
                }
                if (r > 0) bits = bits or (1 shl i)
            }
            return bits
        }

        val dict = ArrayList<String>()
        repeat(3) { dict.add("") }
        var enlargeIn = 4
        var dictSize = 4
        var numBits = 3
        val result = StringBuilder()

        val first = when (read(2)) {
            0 -> read(8).toChar().toString()
            1 -> read(16).toChar().toString()
            else -> return null
        }
        dict.add(first)
        var w = first
        result.append(first)

        while (true) {
            if (index > vals.size) return null
            var code = read(numBits)
            when (code) {
                0 -> { dict.add(read(8).toChar().toString()); dictSize++; code = dictSize - 1; enlargeIn-- }
                1 -> { dict.add(read(16).toChar().toString()); dictSize++; code = dictSize - 1; enlargeIn-- }
                2 -> return result.toString()
            }
            if (enlargeIn == 0) {
                enlargeIn = 1 shl numBits
                numBits++
            }
            val entry = when {
                code in 3 until dict.size -> dict[code]
                code == dictSize -> w + w[0]
                else -> return null
            }
            result.append(entry)
            if (result.length > maxLength) return null
            dict.add(w + entry[0])
            dictSize++
            enlargeIn--
            w = entry
            if (enlargeIn == 0) {
                enlargeIn = 1 shl numBits
                numBits++
            }
        }
    }
}
