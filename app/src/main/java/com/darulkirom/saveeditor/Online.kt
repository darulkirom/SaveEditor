package com.darulkirom.saveeditor

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.util.Base64
import android.webkit.*
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView

/** Harus dibuat sebagai properti Activity agar launcher terdaftar tepat waktu. */
class OnlineWeb(private val activity: ComponentActivity) {
    private var chooser: ValueCallback<Array<Uri>>? = null
    private var pending: ByteArray? = null
    var progress by mutableIntStateOf(100)

    private val pick = activity.registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        chooser?.onReceiveValue(if (uri == null) null else arrayOf(uri))
        chooser = null
    }
    private val create = activity.registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val bytes = pending
        if (uri != null && bytes != null) {
            runCatching { activity.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(bytes) } }
                .onSuccess { toast("File tersimpan") }.onFailure { toast("Gagal menyimpan: ${it.message}") }
        }
        pending = null
    }

    private fun toast(text: String) = Toast.makeText(activity, text, Toast.LENGTH_SHORT).show()

    @get:SuppressLint("SetJavaScriptEnabled")
    val view: WebView by lazy {
        WebView(activity).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            addJavascriptInterface(Bridge(), "AndroidSave")
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val host = request.url.host.orEmpty()
                    if (host == "saveeditonline.com" || host.endsWith(".saveeditonline.com")) return false
                    runCatching { activity.startActivity(Intent(Intent.ACTION_VIEW, request.url)) }
                    return true
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView, newProgress: Int) { this@OnlineWeb.progress = newProgress }
                override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
                    chooser?.onReceiveValue(null)
                    chooser = callback
                    pick.launch(arrayOf("*/*"))
                    return true
                }
            }
            setDownloadListener { url, agent, disposition, mime, _ ->
                val name = URLUtil.guessFileName(url, disposition, mime)
                if (url.startsWith("blob:") || url.startsWith("data:")) {
                    evaluateJavascript(
                        "fetch(${org.json.JSONObject.quote(url)}).then(r=>r.blob()).then(b=>{const f=new FileReader();" +
                            "f.onload=()=>AndroidSave.save(${org.json.JSONObject.quote(name)},f.result.split(',')[1]);f.readAsDataURL(b)})", null
                    )
                } else {
                    val request = DownloadManager.Request(Uri.parse(url))
                        .addRequestHeader("User-Agent", agent)
                        .addRequestHeader("Cookie", CookieManager.getInstance().getCookie(url).orEmpty())
                        .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    if (Build.VERSION.SDK_INT >= 29) request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name)
                    else request.setDestinationInExternalFilesDir(activity, Environment.DIRECTORY_DOWNLOADS, name)
                    activity.getSystemService(DownloadManager::class.java).enqueue(request)
                    toast("Mengunduh $name")
                }
            }
            loadUrl("https://www.saveeditonline.com/")
        }
    }

    private inner class Bridge {
        @JavascriptInterface
        fun save(name: String, base64: String) {
            activity.runOnUiThread {
                pending = Base64.decode(base64, Base64.DEFAULT)
                create.launch(name)
            }
        }
    }
}

@Composable
fun OnlineScreen(web: OnlineWeb) {
    BackHandler(enabled = web.view.canGoBack()) { web.view.goBack() }
    Page("Online (saveeditonline.com)", large = false) {
        if (web.progress < 100) LinearWavyProgressIndicator(progress = { web.progress / 100f }, modifier = Modifier.fillMaxWidth())
        AndroidView(
            factory = { web.view.also { (it.parent as? android.view.ViewGroup)?.removeView(it) } },
            modifier = Modifier.weight(1f).fillMaxWidth(),
        )
    }
}
