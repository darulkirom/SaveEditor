package com.darulkirom.saveeditor

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

data class Release(val code: Int, val apk: String, val notes: String)

object Updater {
    private fun connect(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15000
        readTimeout = 30000
        check(responseCode == 200) { "HTTP $responseCode (repo harus publik dan punya release)" }
    }

    fun latest(): Release {
        val json = JSONObject(connect("https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases/latest")
            .inputStream.bufferedReader().use { it.readText() })
        val apk = json.getJSONArray("assets").getJSONObject(0).getString("browser_download_url")
        return Release(json.getString("tag_name").removePrefix("v").toInt(), apk, json.optString("body"))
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
