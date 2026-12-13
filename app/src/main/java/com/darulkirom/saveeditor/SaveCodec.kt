package com.darulkirom.saveeditor

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.zip.*

enum class Kind(val label: String) { NUMBER("Angka"), TEXT("Teks"), BOOL("Boolean"), HEX("Hex") }

data class Field(val id: Int, val group: String, val name: String, val value: String, val kind: Kind)

class SaveDoc(val format: String, val fields: List<Field>, val write: (Map<Int, String>) -> ByteArray) {
    fun wrap(label: String, f: (ByteArray) -> ByteArray) =
        SaveDoc("$label › $format", fields) { f(write(it)) }
}

object SaveCodec {
    const val MAX_BYTES = 8 * 1024 * 1024
    private const val HEX_MAX = 2 * 1024 * 1024
    private const val ROW = 16
    private const val BLOCK = 4096

    /**
     * [binary] true: file yang tidak dikenali dibuka sebagai hex.
     * false: dipakai untuk menebak lapisan (Base64, RPG Maker), gagal bila bukan format yang dikenal.
     */
    fun open(bytes: ByteArray, depth: Int = 0, binary: Boolean = true): SaveDoc {
        require(depth < 5) { "Lapisan file terlalu dalam" }
        require(bytes.isNotEmpty()) { "File kosong" }
        if (bytes.size > 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()) {
            val raw = GZIPInputStream(bytes.inputStream()).use { it.readLimited() }
            return open(raw, depth + 1, binary).wrap("GZip") { out ->
                ByteArrayOutputStream().also { b -> GZIPOutputStream(b).use { it.write(out) } }.toByteArray()
            }
        }
        if (bytes[0] == 0x78.toByte()) {
            val raw = runCatching { InflaterInputStream(bytes.inputStream()).use { it.readLimited() } }.getOrNull()
            if (raw != null) return open(raw, depth + 1, binary).wrap("Zlib") { out ->
                ByteArrayOutputStream().also { b -> DeflaterOutputStream(b).use { it.write(out) } }.toByteArray()
            }
        }
        val text = runCatching { Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString() }.getOrNull()
            ?: return if (binary) hex(bytes) else error("Format biner ini belum didukung")
        // RPG Maker MZ: byte zlib disimpan sebagai string UTF-8
        if (text.startsWith("x") && text.all { it.code < 256 }) {
            val inner = runCatching { open(text.toByteArray(Charsets.ISO_8859_1), depth + 1, false) }.getOrNull()
            if (inner != null) return inner.wrap("RPG Maker MZ") { String(it, Charsets.ISO_8859_1).toByteArray() }
        }
        val t = text.removePrefix("\uFEFF").trim()
        if (t.startsWith("{") || t.startsWith("[")) return json(t)
        if (t.length >= 8 && t.length % 4 == 0 && t.matches(Regex("[A-Za-z0-9+/]+={0,2}"))) {
            val inner = runCatching { open(Base64.decode(t, Base64.DEFAULT), depth + 1, false) }.getOrNull()
            if (inner != null) return inner.wrap("Base64") { Base64.encode(it, Base64.NO_WRAP) }
        }
        // Teks yang berisi karakter kontrol sebenarnya data biner
        if (text.any { it.code < 32 && it != '\t' && it != '\r' && it != '\n' }) {
            return if (binary) hex(bytes) else error("Format biner ini belum didukung")
        }
        val doc = runCatching { if ("<map" in t) prefs(text) else ini(text) }
        return doc.getOrElse { if (binary) hex(bytes) else throw it }
    }

    private fun java.io.InputStream.readLimited(): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (true) {
            val n = read(buf)
            if (n < 0) return out.toByteArray()
            out.write(buf, 0, n)
            require(out.size() <= MAX_BYTES) { "Hasil ekstrak terlalu besar" }
        }
    }

    fun hexBytes(s: String): ByteArray {
        val clean = s.filterNot { it.isWhitespace() }
        require(clean.isNotEmpty() && clean.length % 2 == 0 && clean.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) { "Hex tidak valid" }
        return ByteArray(clean.length / 2) { clean.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }

    fun convert(value: String, kind: Kind): Any = when (kind) {
        Kind.BOOL -> value.toBooleanStrict()
        Kind.NUMBER -> value.toLongOrNull() ?: value.toDouble().also { require(it.isFinite()) }
        Kind.TEXT -> value
        Kind.HEX -> hexBytes(value)
    }

    /** Nilai valid untuk field ini; baris hex harus tetap sama jumlah byte-nya. */
    fun valid(text: String, f: Field): Boolean = runCatching {
        val v = convert(text, f.kind)
        if (v is ByteArray) require(v.size == hexBytes(f.value).size)
    }.isSuccess

    /** Mode hex: satu field per 16 byte, dikelompokkan per 4 KB. Panjang file tidak berubah. */
    private fun hex(bytes: ByteArray): SaveDoc {
        require(bytes.size <= HEX_MAX) { "File biner terlalu besar untuk mode hex (maksimal 2 MB)" }
        val rows = (bytes.size + ROW - 1) / ROW
        val fields = ArrayList<Field>(rows)
        for (i in 0 until rows) {
            val start = i * ROW
            val end = minOf(start + ROW, bytes.size)
            val ascii = CharArray(end - start) { val c = bytes[start + it].toInt() and 0xFF; if (c in 32..126) c.toChar() else '.' }
            val hexText = (start until end).joinToString(" ") { "%02X".format(bytes[it].toInt() and 0xFF) }
            fields += Field(i, "0x%06X".format(start / BLOCK * BLOCK), "%06X  %s".format(start, String(ascii)), hexText, Kind.HEX)
        }
        return SaveDoc("Biner (mode hex)", fields) { edits ->
            val out = bytes.copyOf()
            edits.forEach { (id, v) ->
                val b = hexBytes(v)
                val start = id * ROW
                require(start + b.size <= out.size && b.size == minOf(ROW, bytes.size - start)) { "Jumlah byte harus tetap" }
                b.copyInto(out, start)
            }
            out
        }
    }

    private fun json(text: String): SaveDoc {
        fun walk(node: Any, path: String, visit: (String, String, Any, (Any) -> Unit) -> Unit) {
            fun child(name: String, v: Any, set: (Any) -> Unit) {
                if (v is JSONObject || v is JSONArray) walk(v, if (path.isEmpty()) name else "$path / $name", visit)
                else if (v != JSONObject.NULL) visit(path, name, v, set)
            }
            if (node is JSONObject) node.keys().asSequence().toList().forEach { k -> child(k, node.get(k)) { node.put(k, it) } }
            if (node is JSONArray) for (i in 0 until node.length()) child("#$i", node.get(i)) { node.put(i, it) }
        }
        fun parse() = JSONTokener(text).nextValue()
        val fields = mutableListOf<Field>()
        walk(parse(), "") { group, name, v, _ ->
            val kind = when (v) { is Boolean -> Kind.BOOL; is Number -> Kind.NUMBER; else -> Kind.TEXT }
            fields += Field(fields.size, group.ifEmpty { "Utama" }, name, v.toString(), kind)
        }
        return SaveDoc("JSON", fields) { edits ->
            if (edits.isEmpty()) return@SaveDoc text.toByteArray()
            val root = parse()
            var i = 0
            walk(root, "") { _, _, _, set ->
                edits[i]?.let { set(convert(it, fields[i].kind)) }
                i++
            }
            root.toString().toByteArray()
        }
    }

    private fun unxml(s: String) = s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")
    private fun xml(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun prefs(text: String): SaveDoc {
        val re = Regex("""<(int|long|float|boolean) name="([^"]*)" value="([^"]*)"|<(string) name="([^"]*)">([^<]*)</string>""")
        val ranges = mutableListOf<IntRange>()
        val fields = re.findAll(text).mapIndexed { i, m ->
            val isString = m.groups[4] != null
            val type = if (isString) "string" else m.groupValues[1]
            val value = m.groups[if (isString) 6 else 3]!!
            ranges += value.range
            val kind = when (type) { "string" -> Kind.TEXT; "boolean" -> Kind.BOOL; else -> Kind.NUMBER }
            Field(i, "PlayerPrefs", unxml(m.groupValues[if (isString) 5 else 2]), unxml(value.value), kind)
        }.toList()
        return ranged("XML PlayerPrefs", text, fields, ranges, ::xml)
    }

    private fun ini(text: String): SaveDoc {
        val re = Regex("""(?m)^[ \t]*([^=\[\];#\r\n]+?)[ \t]*=[ \t]*([^\r\n]*)""")
        val sections = Regex("""(?m)^[ \t]*\[([^\]\r\n]+)]""").findAll(text).toList()
        val ranges = mutableListOf<IntRange>()
        val fields = re.findAll(text).mapIndexed { i, m ->
            val v = m.groups[2]!!
            ranges += v.range
            val kind = if (v.value.toDoubleOrNull() != null) Kind.NUMBER else Kind.TEXT
            val group = sections.lastOrNull { it.range.first < m.range.first }?.groupValues?.get(1) ?: "Utama"
            Field(i, group, m.groupValues[1], v.value, kind)
        }.toList()
        return ranged("Key=Value", text, fields, ranges) { it.replace("\n", " ").replace("\r", "") }
    }

    private fun ranged(format: String, text: String, fields: List<Field>, ranges: List<IntRange>, escape: (String) -> String): SaveDoc {
        require(fields.isNotEmpty()) { "Tidak ada nilai yang bisa diedit (format belum didukung)" }
        return SaveDoc(format, fields) { edits ->
            val out = StringBuilder(text)
            edits.keys.sortedDescending().forEach { i ->
                out.replace(ranges[i].first, ranges[i].last + 1, escape(edits.getValue(i)))
            }
            out.toString().toByteArray()
        }
    }
}
