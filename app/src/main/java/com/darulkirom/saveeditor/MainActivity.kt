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

    /** Pencarian dan filter dipakai bersama oleh panel daftar dan panel detail. */
    var query by mutableStateOf("")
    var kind by mutableStateOf<Kind?>(null)
    var onlyEdited by mutableStateOf(false)

    val filtering: Boolean get() = query.isNotBlank() || kind != null || onlyEdited

    fun load(name: String, doc: SaveDoc) {
        edits.clear()
        clearFilters()
        fileName = name
        this.doc = doc
    }

    fun clearFilters() {
        query = ""
        kind = null
        onlyEdited = false
    }

    /** Simpan perubahan; kalau sama dengan nilai asli, perubahan dibatalkan supaya tidak dihitung sebagai diubah. */
    fun set(f: Field, value: String) {
        if (value == f.value) edits.remove(f.id) else edits[f.id] = value
    }

    /** Cocokkan nama, grup, atau nilai (termasuk nilai yang sudah diedit) dengan pencarian dan filter. */
    fun matches(f: Field): Boolean {
        if (kind != null && f.kind != kind) return false
        if (onlyEdited && f.id !in edits) return false
        val q = query.trim()
        if (q.isEmpty()) return true
        return f.name.contains(q, true) || f.group.contains(q, true) || (edits[f.id] ?: f.value).contains(q, true)
    }
}

/** Status versi dan pembaruan. Dicek otomatis sekali saat aplikasi dibuka. */
class UpdateModel : ViewModel() {
    /** Berupa fungsi supaya teks ikut berubah saat bahasa diganti. */
    var status by mutableStateOf<() -> String>({ tr("Belum dicek", "Not checked yet") })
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
            if (Updater.hasUpdate(latest, BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME)) {
                release = latest
                status = { tr("Tersedia versi", "Version available") + " ${latest.version}\n${latest.notes}" }
            } else status = { tr("Sudah versi terbaru", "You are up to date") }
        }.onFailure { e -> status = { tr("Gagal cek pembaruan", "Update check failed") + ": ${e.message}" } }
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
        }.onFailure { e -> status = { tr("Gagal", "Failed") + ": ${e.message}" } }
        downloading = false
        busy = false
    }
}

class MainActivity : ComponentActivity() {
    private val model: EditorModel by viewModels()
    private val update: UpdateModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.load(this)
        enableEdgeToEdge()
        setContent {
            var page by rememberSaveable { mutableIntStateOf(0) }
            LaunchedEffect(Unit) { update.autoCheck() }
            AppTheme {
                val pages = listOf("Editor" to Icons.Default.Edit, tr("Setting", "Settings") to Icons.Default.Settings)
                NavigationSuiteScaffold(navigationSuiteItems = {
                    pages.forEachIndexed { i, (label, icon) ->
                        item(
                            selected = page == i,
                            onClick = { page = i },
                            icon = { BadgedBox(badge = { if (i == 1 && update.release != null) Badge() }) { Icon(icon, null) } },
                            label = { Text(label, maxLines = 1) },
                        )
                    }
                }) {
                    when (page) {
                        0 -> EditorScreen(model)
                        else -> SettingsScreen(update)
                    }
                }
            }
        }
    }
}
