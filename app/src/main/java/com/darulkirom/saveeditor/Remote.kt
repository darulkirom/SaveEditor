package com.darulkirom.saveeditor

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Konversi file save lewat server saveeditonline.com (tanpa memuat situsnya).
 * Server mengubah file jadi data JSON, perubahan dikirim sebagai patch, hasilnya diunduh dalam format asli.
 * Endpoint tidak resmi: bisa berubah kapan saja.
 */
object Remote {
    private const val BASE = "https://www.saveeditonline.com"

    fun open(bytes: ByteArray, fileName: String): SaveDoc {
        val session = Session()
        session.get("/")
        checkError(session.post("/UploadCheck", ByteArray(0), null).text())

        val boundary = "----SaveEditor${System.nanoTime()}"
        val safeName = fileName.replace(Regex("[\"\r\n]"), "_")
        val head = "--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"$safeName\"\r\n" +
            "Content-Type: application/octet-stream\r\n\r\n"
        val body = head.toByteArray() + bytes + "\r\n--$boundary--\r\n".toByteArray()
        val upload = checkError(session.post("/UploadSave", body, "multipart/form-data; boundary=$boundary").text())
        val id = upload.optString("id")
        require(id.isNotEmpty()) { tr("Server tidak mengenali file ini", "The server did not recognize this file") }

        val form = session.get("/SaveEdit2?id=${encode(id)}&fileName=${encode(upload.optString("f", safeName))}").text()
        fun find(pattern: String) = Regex(pattern).find(form)?.groupValues?.get(1)
        val payloadUrl = find("""payloadUrl = "([^"]+)"""")
        val token = find("""__RequestVerificationToken" type="hidden" value="([^"]+)""")
        val saveId = find("""name="SaveFileId" value="([^"]+)""")
        require(payloadUrl != null && token != null && saveId != null) {
            tr("Format ini belum didukung aplikasi", "This format is not supported by the app yet")
        }

        val payload = JSONObject(session.get(payloadUrl).text())
        val names = payload.getJSONArray("names")
        val rows = payload.getJSONArray("data")
        val fields = ArrayList<Field>(rows.length())
        val paths = ArrayList<String>(rows.length())
        for (i in 0 until rows.length()) {
            val row = rows.getJSONArray(i)
            parse(row, names, fields.size)?.let { (field, path) ->
                fields += field
                paths += path
            }
        }
        require(fields.isNotEmpty()) { tr("Tidak ada nilai yang bisa diedit", "No editable values found") }

        return SaveDoc("Online", fields) { edits ->
            if (edits.isEmpty()) return@SaveDoc bytes
            val patch = JSONArray()
            edits.forEach { (index, value) ->
                patch.put(JSONObject().put("path", paths[index]).put("value", SaveCodec.convert(value, fields[index].kind)))
            }
            val form2 = "__RequestVerificationToken=${encode(token)}&SaveFileId=${encode(saveId)}&PatchJson=${encode(patch.toString())}"
            val saved = session.post("/JsonSave", form2.toByteArray(), "application/x-www-form-urlencoded")
            val location = saved.location
                ?: error(tr("Server gagal menyimpan, buka ulang file", "Server could not save, reopen the file"))
            session.get(location).bytes
        }
    }

    /** Baris data: [tipe, nilai, (selisih), ...segmen path]. Segmen negatif = indeks array. */
    private fun parse(row: JSONArray, names: JSONArray, id: Int): Pair<Field, String>? {
        val type = row.getInt(0)
        if (type !in 1..4) return null
        val segments = (if (type == 4) 3 else 2).let { start -> (start until row.length()).map { row.getInt(it) } }
        val parts = segments.map { if (it >= 0) names.getString(it) else (-it - 1).toString() }
        val path = parts.joinToString("") { "/" + it.replace("~", "~0").replace("/", "~1") }
        val kind = when (type) { 2 -> Kind.TEXT; 3 -> Kind.BOOL; else -> Kind.NUMBER }
        val value = when (kind) {
            Kind.BOOL -> (row.getInt(1) == 1).toString()
            Kind.TEXT -> if (row.isNull(1)) "" else row.getString(1)
            Kind.NUMBER -> number(row.get(1).toString())
        }
        val group = parts.dropLast(1).joinToString(" / ").ifEmpty { tr("Utama", "Main") }
        return Field(id, group, parts.lastOrNull() ?: "$", value, kind) to path
    }

    private fun number(text: String) = text.removeSuffix(".0")

    private fun encode(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun checkError(text: String): JSONObject {
        val json = runCatching { JSONObject(text) }.getOrNull()
            ?: error(tr("Jawaban server tidak dikenal", "Unexpected server response"))
        val message = if (json.isNull("error")) "" else json.optString("error")
        require(message.isEmpty()) { message }
        return json
    }

    private class Response(val bytes: ByteArray, val location: String?) {
        fun text() = String(bytes)
    }

    private class Session {
        private val cookies = LinkedHashMap<String, String>()

        fun get(path: String): Response {
            var response = request(path, null, null)
            var hops = 0
            while (response.location != null && hops++ < 5) response = request(response.location!!, null, null)
            return response
        }

        fun post(path: String, body: ByteArray, type: String?) = request(path, body, type)

        private fun request(path: String, body: ByteArray?, type: String?): Response {
            val url = URL(URL(BASE), path)
            require(url.protocol == "https" && url.host == "www.saveeditonline.com") {
                tr("Server mengalihkan ke alamat lain", "Server redirected elsewhere")
            }
            val c = url.openConnection() as HttpURLConnection
            try {
                c.instanceFollowRedirects = false
                c.connectTimeout = 20_000
                c.readTimeout = 90_000
                c.setRequestProperty("User-Agent", "Mozilla/5.0 SaveEditor")
                if (cookies.isNotEmpty()) c.setRequestProperty("Cookie", cookies.entries.joinToString("; ") { "${it.key}=${it.value}" })
                if (body != null) {
                    c.requestMethod = "POST"
                    c.doOutput = true
                    if (type != null) c.setRequestProperty("Content-Type", type)
                    c.setFixedLengthStreamingMode(body.size)
                    c.outputStream.use { it.write(body) }
                }
                val code = c.responseCode
                c.headerFields.filterKeys { it.equals("Set-Cookie", true) }.values.flatten().forEach {
                    val pair = it.substringBefore(';')
                    cookies[pair.substringBefore('=')] = pair.substringAfter('=')
                }
                require(code != 429) { tr("Batas pemakaian server tercapai, coba lagi nanti", "Server usage limit reached, try again later") }
                require(code < 400) { tr("Server menolak", "Server error") + " (HTTP $code)" }
                val bytes = c.inputStream.use { it.readBytes() }
                return Response(bytes, if (code in 300..399) c.getHeaderField("Location") else null)
            } finally {
                c.disconnect()
            }
        }
    }
}
