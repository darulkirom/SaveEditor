package com.darulkirom.saveeditor

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

data class Release(val code: Int, val version: String, val apk: String, val notes: String)

object Updater {
    private fun connect(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15000
        readTimeout = 30000
        check(responseCode == 200) { "HTTP $responseCode (repo harus publik dan punya release)" }
    }

    fun latest(): Release {
        val json = JSONObject(connect("https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases/latest")
            .inputStream.bufferedReader().use { it.readText() })
        val tag = json.getString("tag_name").removePrefix("v")
        val code = tag.toIntOrNull() ?: error("Tag rilis tidak valid: ${json.getString("tag_name")}")
        val assets = json.getJSONArray("assets")
        val apk = (0 until assets.length())
            .map { assets.getJSONObject(it) }
            .firstOrNull { it.optString("name").endsWith(".apk", ignoreCase = true) }
            ?.getString("browser_download_url")
            ?: error("Rilis terbaru tidak berisi file APK")
        val version = json.optString("name").ifBlank { "1.0.$code" }
        return Release(code, version, apk, json.optString("body"))
    }

    fun hasUpdate(release: Release, currentCode: Int, currentVersion: String): Boolean =
        release.code > currentCode || compareVersions(release.version, currentVersion) > 0

    private fun compareVersions(first: String, second: String): Int {
        fun parts(value: String) = Regex("""\d+""").findAll(value)
            .mapNotNull { it.value.toLongOrNull() }
            .toList()

        val a = parts(first)
        val b = parts(second)
        for (i in 0 until maxOf(a.size, b.size)) {
            val comparison = a.getOrElse(i) { 0L }.compareTo(b.getOrElse(i) { 0L })
            if (comparison != 0) return comparison
        }
        return 0
    }

    fun download(context: Context, release: Release, progress: (Float) -> Unit): File {
        val file = File(context.cacheDir, "update.apk")
        val c = connect(release.apk)
        val total = c.contentLengthLong
        c.inputStream.use { input ->
            file.outputStream().use { out ->
                val buf = ByteArray(65536)
                var done = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    done += n
                    if (total > 0) progress(done.toFloat() / total)
                }
                check(total <= 0 || done == total) { "Unduhan terputus" }
            }
        }
        return file
    }

    fun install(context: Context, file: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        context.startActivity(Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
