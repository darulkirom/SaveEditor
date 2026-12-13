package com.darulkirom.saveeditor

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.ViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class EditorModel : ViewModel() {
    var doc by mutableStateOf<SaveDoc?>(null)
    var fileName by mutableStateOf("")
    val edits = mutableStateMapOf<Int, String>()
}

/** Status versi dan pembaruan. Dicek otomatis sekali saat aplikasi dibuka. */
class UpdateModel : ViewModel() {
    var status by mutableStateOf("Versi ${BuildConfig.VERSION_NAME}")
    var busy by mutableStateOf(false)
    var downloading by mutableStateOf(false)
    var release by mutableStateOf<Release?>(null)
    var progress by mutableFloatStateOf(0f)
    private var checked = false

    suspend fun autoCheck() {
        if (checked) return
        checked = true
        check()
    }

    suspend fun check() {
        busy = true
        runCatching {
            val latest = withContext(Dispatchers.IO) { Updater.latest() }
            if (latest.code > BuildConfig.VERSION_CODE) {
                release = latest
                status = "Tersedia versi 1.0.${latest.code}\n${latest.notes}"
            } else status = "Sudah versi terbaru"
        }.onFailure { status = "Gagal cek pembaruan: ${it.message}" }
        busy = false
    }

    suspend fun install(context: Context) {
        val r = release ?: return
        busy = true
        downloading = true
        progress = 0f
        runCatching {
            val file = withContext(Dispatchers.IO) { Updater.download(context, r) { progress = it } }
            Updater.install(context, file)
        }.onFailure { status = "Gagal: ${it.message}" }
        downloading = false
        busy = false
    }
}

class MainActivity : ComponentActivity() {
    private val model: EditorModel by viewModels()
    private val update: UpdateModel by viewModels()
    private val online = OnlineWeb(this)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            var page by rememberSaveable { mutableIntStateOf(0) }
            val pages = listOf("Editor" to Icons.Default.Edit, "Online" to Icons.Default.Search)
            LaunchedEffect(Unit) { update.autoCheck() }
            AppTheme {
                NavigationSuiteScaffold(navigationSuiteItems = {
                    pages.forEachIndexed { i, (label, icon) ->
                        item(selected = page == i, onClick = { page = i }, icon = { Icon(icon, null) }, label = { Text(label, maxLines = 1) })
                    }
                }) {
                    when (page) {
                        0 -> EditorScreen(model, update)
                        else -> OnlineScreen(online)
                    }
                }
            }
        }
    }
}
