package com.darulkirom.saveeditor

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.zip.*

enum class Kind { NUMBER, TEXT, BOOL }

data class Field(val id: Int, val group: String, val name: String, val value: String, val kind: Kind, val check: ((String) -> Boolean)? = null)

class SaveDoc(val format: String, val fields: List<Field>, val write: (Map<Int, String>) -> ByteArray) {
    fun wrap(label: String, f: (ByteArray) -> ByteArray) =
        SaveDoc("$label › $format", fields) { f(write(it)) }
}

/**
 * Semua format dibaca dan ditulis di perangkat. Tidak ada isi file yang dikirim ke server mana pun.
 */
object SaveCodec {
    const val MAX_BYTES = 8 * 1024 * 1024

    private fun unsupported() = tr("Format file ini belum didukung", "This file format is not supported yet")

    fun open(bytes: ByteArray, depth: Int = 0): SaveDoc {
        require(depth < 5) { tr("Lapisan file terlalu dalam", "File is nested too deeply") }
        require(bytes.isNotEmpty()) { tr("File kosong", "File is empty") }
        if (bytes.size > 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()) {
            val raw = GZIPInputStream(bytes.inputStream()).use { it.readLimited() }
            return open(raw, depth + 1).wrap("GZip") { out ->
                ByteArrayOutputStream().also { b -> GZIPOutputStream(b).use { it.write(out) } }.toByteArray()
            }
        }
        if (bytes[0] == 0x78.toByte()) {
            val raw = runCatching { InflaterInputStream(bytes.inputStream()).use { it.readLimited() } }.getOrNull()
            if (raw != null) return open(raw, depth + 1).wrap("Zlib") { out ->
                ByteArrayOutputStream().also { b -> DeflaterOutputStream(b).use { it.write(out) } }.toByteArray()
            }
        }
        // Unity (.NET BinaryFormatter) dan Ruby Marshal: biner, jadi harus dicek sebelum dianggap teks
        if (NrbfCodec.matches(bytes)) return NrbfCodec.open(bytes)
        if (MarshalCodec.matches(bytes)) return MarshalCodec.open(bytes)
        // Teks UTF-16 dengan BOM (umum di game Windows)
        if (bytes.size > 2 && ((bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) || (bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()))) {
            val charset = if (bytes[0] == 0xFF.toByte()) Charsets.UTF_16LE else Charsets.UTF_16BE
            val bom = bytes.copyOf(2)
            val inner = open(String(bytes, 2, bytes.size - 2, charset).toByteArray(Charsets.UTF_8), depth + 1)
            return inner.wrap("UTF-16") { out -> bom + String(out, Charsets.UTF_8).toByteArray(charset) }
        }
        val text = runCatching { Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString() }.getOrNull()
            ?: error(unsupported())
        // RPG Maker MZ: byte zlib disimpan sebagai string UTF-8
        if (text.startsWith("x") && text.all { it.code < 256 }) {
            val inner = runCatching { open(text.toByteArray(Charsets.ISO_8859_1), depth + 1) }.getOrNull()
            if (inner != null) return inner.wrap("RPG Maker MZ") { String(it, Charsets.ISO_8859_1).toByteArray() }
        }
        val t = text.removePrefix("\uFEFF").trim()
        if (t.startsWith("{") || t.startsWith("[")) return json(t)
        // RPG Maker MV (.rpgsave): JSON dikompres LZString lalu dijadikan Base64
        if (t.length >= 8 && t.matches(Regex("[A-Za-z0-9+/]+={0,3}"))) {
            val unpacked = runCatching { LzString.decompressFromBase64(t, MAX_BYTES) }.getOrNull()?.trim()
            if (unpacked != null && (unpacked.startsWith("{") || unpacked.startsWith("["))) {
                val doc = runCatching { json(unpacked) }.getOrNull()
                if (doc != null) return doc.wrap("LZString") { LzString.compressToBase64(String(it, Charsets.UTF_8)).toByteArray() }
            }
        }
        if (t.length >= 8 && t.length % 4 == 0 && t.matches(Regex("[A-Za-z0-9+/]+={0,2}"))) {
            val inner = runCatching { open(Base64.decode(t, Base64.DEFAULT), depth + 1) }.getOrNull()
            if (inner != null) return inner.wrap("Base64") { Base64.encode(it, Base64.NO_WRAP) }
        }
        // Teks yang berisi karakter kontrol sebenarnya data biner
        if (text.any { it.code < 32 && it != '\t' && it != '\r' && it != '\n' }) error(unsupported())
        return if ("<map" in t) prefs(text) else ini(text)
    }

    private fun java.io.InputStream.readLimited(): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (true) {
            val n = read(buf)
            if (n < 0) return out.toByteArray()
            out.write(buf, 0, n)
            require(out.size() <= MAX_BYTES) { tr("Hasil ekstrak terlalu besar", "Extracted data is too large") }
        }
    }

    fun convert(value: String, kind: Kind): Any = when (kind) {
        Kind.BOOL -> value.toBooleanStrict()
        Kind.NUMBER -> value.toLongOrNull() ?: value.toDouble().also { require(it.isFinite()) }
        Kind.TEXT -> value
    }

    fun valid(text: String, f: Field): Boolean = runCatching { convert(text, f.kind) }.isSuccess && (f.check?.invoke(text) ?: true)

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
            fields += Field(fields.size, group.ifEmpty { tr("Utama", "Main") }, name, v.toString(), kind)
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
            val group = sections.lastOrNull { it.range.first < m.range.first }?.groupValues?.get(1) ?: tr("Utama", "Main")
            Field(i, group, m.groupValues[1], v.value, kind)
        }.toList()
        return ranged("Key=Value", text, fields, ranges) { it.replace("\n", " ").replace("\r", "") }
    }

    private fun ranged(format: String, text: String, fields: List<Field>, ranges: List<IntRange>, escape: (String) -> String): SaveDoc {
        require(fields.isNotEmpty()) { unsupported() }
        return SaveDoc(format, fields) { edits ->
            val out = StringBuilder(text)
            edits.keys.sortedDescending().forEach { i ->
                out.replace(ranges[i].first, ranges[i].last + 1, escape(edits.getValue(i)))
            }
            out.toString().toByteArray()
        }
    }
}
