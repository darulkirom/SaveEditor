package com.darulkirom.saveeditor

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

object Prefs {
    /** 0 = ikut sistem, 1 = terang, 2 = gelap */
    var theme by mutableIntStateOf(0)
        private set
    var lang by mutableStateOf("id")
        private set
    private var store: SharedPreferences? = null

    fun load(context: Context) {
        val p = context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)
        store = p
        theme = p.getInt("theme", 0)
        lang = p.getString("lang", "id") ?: "id"
    }

    fun updateTheme(value: Int) {
        theme = value
        store?.edit()?.putInt("theme", value)?.apply()
    }

    fun updateLang(value: String) {
        lang = value
        store?.edit()?.putString("lang", value)?.apply()
    }
}

fun tr(id: String, en: String) = if (Prefs.lang == "en") en else id

@Composable
fun SettingsScreen(u: UpdateModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    Page(tr("Setting", "Settings")) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 16.dp), Arrangement.spacedBy(12.dp)) {
            Section(tr("Tema", "Theme")) {
                Choices(listOf(tr("Sistem", "System"), tr("Terang", "Light"), tr("Gelap", "Dark")), Prefs.theme) { Prefs.updateTheme(it) }
            }
            Section(tr("Bahasa", "Language")) {
                Choices(listOf("Indonesia", "English"), if (Prefs.lang == "en") 1 else 0) { Prefs.updateLang(if (it == 1) "en" else "id") }
            }
            Section(tr("Versi", "Version") + " ${BuildConfig.VERSION_NAME}") {
                Text(u.status())
                if (u.busy) {
                    if (u.downloading) LinearWavyProgressIndicator(progress = { u.progress }, modifier = Modifier.fillMaxWidth())
                    else LinearWavyProgressIndicator(Modifier.fillMaxWidth())
                }
                Button(enabled = !u.busy, shapes = ButtonDefaults.shapes(), onClick = {
                    scope.launch { if (u.release == null) u.check() else u.install(context) }
                }) { Text(if (u.release == null) tr("Cek pembaruan", "Check for updates") else tr("Unduh dan pasang", "Download and install")) }
            }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large) {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMediumEmphasized)
            content()
        }
    }
}

@Composable
private fun Choices(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        labels.forEachIndexed { i, label ->
            SegmentedButton(
                selected = i == selected,
                onClick = { onSelect(i) },
                shape = SegmentedButtonDefaults.itemShape(i, labels.size),
            ) { Text(label, maxLines = 1) }
        }
    }
}
