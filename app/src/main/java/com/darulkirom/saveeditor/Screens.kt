package com.darulkirom.saveeditor

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun Page(title: String, snackbar: SnackbarHostState? = null, fab: @Composable () -> Unit = {}, content: @Composable ColumnScope.() -> Unit) {
    Scaffold(
        topBar = { LargeFlexibleTopAppBar(title = { Text(title) }) },
        snackbarHost = { snackbar?.let { SnackbarHost(it) } },
        floatingActionButton = fab,
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad), contentAlignment = Alignment.TopCenter) {
            Column(Modifier.widthIn(max = 840.dp).fillMaxSize().padding(horizontal = 16.dp), Arrangement.spacedBy(12.dp), content = content)
        }
    }
}

@Composable
fun Choices(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
        labels.forEachIndexed { i, label ->
            ToggleButton(
                checked = i == selected,
                onCheckedChange = { onSelect(i) },
                modifier = Modifier.weight(1f),
                shapes = when (i) {
                    0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                    labels.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                },
                contentPadding = PaddingValues(horizontal = 4.dp),
            ) { Text(label, maxLines = 1) }
        }
    }
}

@Composable
fun EditorScreen(m: EditorModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var busy by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf<Field?>(null) }

    fun task(block: suspend () -> Unit) = scope.launch {
        busy = true
        val error = runCatching { block() }.exceptionOrNull()
        busy = false
        if (error != null) snackbar.showSnackbar("Gagal: ${error.message}")
    }

    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) task {
            val (name, doc) = withContext(Dispatchers.IO) {
                val bytes = context.contentResolver.openInputStream(uri)!!.use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        require(out.size() <= SaveCodec.MAX_BYTES) { "Maksimal 8 MB" }
                    }
                    out.toByteArray()
                }
                val name = context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "save.dat"
                name to SaveCodec.open(bytes)
            }
            m.edits.clear()
            m.fileName = name
            m.doc = doc
        }
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val doc = m.doc
        if (uri != null && doc != null) {
            val changes = m.edits.toMap()
            task {
                withContext(Dispatchers.IO) {
                    val bytes = doc.write(changes)
                    context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(bytes) }
                }
                scope.launch { snackbar.showSnackbar("File tersimpan") }
            }
        }
    }

    val doc = m.doc
    Page("Save Editor", snackbar, fab = {
        if (doc != null) ExtendedFloatingActionButton(
            text = { Text("Simpan (${m.edits.size})") },
            icon = { Icon(Icons.Default.Done, null) },
            onClick = { export.launch(m.fileName) },
        )
    }) {
        if (busy) LinearWavyProgressIndicator(Modifier.fillMaxWidth())
        if (doc == null) {
            ElevatedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(24.dp), Arrangement.spacedBy(12.dp)) {
                    Text("Buka file save", style = MaterialTheme.typography.headlineSmallEmphasized)
                    Text("JSON, RPG Maker MZ, Unity PlayerPrefs XML, INI, serta yang dibungkus GZip, Zlib, atau Base64. File diproses di perangkat.")
                    Button(onClick = { open.launch(arrayOf("*/*")) }, enabled = !busy) { Text("Pilih file") }
                }
            }
            return@Page
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(m.fileName, style = MaterialTheme.typography.titleMediumEmphasized)
                Text("${doc.format}, ${doc.fields.size} nilai", style = MaterialTheme.typography.bodySmall)
            }
            FilledTonalButton(onClick = { open.launch(arrayOf("*/*")) }) { Text("Ganti") }
        }
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("Cari nama, grup, atau nilai") }, leadingIcon = { Icon(Icons.Default.Search, null) })
        Choices(listOf("Semua") + Kind.entries.map { it.label }, filter) { filter = it }
        val groups = doc.fields.filter { f ->
            (filter == 0 || f.kind.ordinal == filter - 1) &&
                (f.name.contains(query, true) || f.group.contains(query, true) || (m.edits[f.id] ?: f.value).contains(query, true))
        }.groupBy { it.group }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 96.dp), verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
            if (groups.isEmpty()) item { Text("Tidak ada yang cocok. Ubah kata kunci atau filter.") }
            groups.forEach { (group, list) ->
                item { Text(group, Modifier.padding(top = 16.dp, bottom = 6.dp), style = MaterialTheme.typography.titleSmallEmphasized, color = MaterialTheme.colorScheme.primary) }
                items(list.size) { i ->
                    val f = list[i]
                    val value = m.edits[f.id] ?: f.value
                    SegmentedListItem(
                        onClick = { if (f.kind == Kind.BOOL) m.edits[f.id] = (!value.toBoolean()).toString() else editing = f },
                        shapes = ListItemDefaults.segmentedShapes(i, list.size),
                        colors = ListItemDefaults.segmentedColors(),
                        supportingContent = if (f.kind == Kind.BOOL) null else ({ Text(value, maxLines = 2) }),
                        trailingContent = if (f.kind == Kind.BOOL) ({ Switch(value.toBoolean(), { m.edits[f.id] = it.toString() }) }) else null,
                    ) { Text(f.name) }
                }
            }
        }
    }

    editing?.let { f ->
        var text by remember(f) { mutableStateOf(m.edits[f.id] ?: f.value) }
        val valid = runCatching { SaveCodec.convert(text, f.kind) }.isSuccess
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(f.name) },
            text = {
                OutlinedTextField(text, { text = it }, isError = !valid,
                    supportingText = { Text(if (valid) "Asli: ${f.value.take(60)}" else "Masukkan angka yang valid") })
            },
            confirmButton = { Button(onClick = { m.edits[f.id] = text; editing = null }, enabled = valid) { Text("Terapkan") } },
            dismissButton = { TextButton(onClick = { m.edits.remove(f.id); editing = null }) { Text("Kembalikan asli") } },
        )
    }
}

@Composable
fun ThemeScreen(t: ThemeState) = Page("Theme builder") {
    Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(16.dp)) {
        Text("Mode tampilan", style = MaterialTheme.typography.titleMedium)
        Choices(listOf("Sistem", "Terang", "Gelap"), t.mode) { t.mode = it; t.save() }
        Text("Warna dasar: ${t.hue.toInt()}°")
        Slider(t.hue, { t.hue = it }, valueRange = 0f..359f, enabled = !t.dynamic, onValueChangeFinished = { t.save() })
        Text("Kekuatan warna: ${(t.chroma * 100).toInt()}%")
        Slider(t.chroma, { t.chroma = it }, valueRange = 0.1f..1f, enabled = !t.dynamic, onValueChangeFinished = { t.save() })
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Warna dinamis (Android 12+)", Modifier.weight(1f))
            Switch(t.dynamic, { t.dynamic = it; t.save() })
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Hitam AMOLED", Modifier.weight(1f))
            Switch(t.amoled, { t.amoled = it; t.save() })
        }
        Text("Pratinjau", style = MaterialTheme.typography.titleMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({}) { Text("Utama") }
            FilledTonalButton({}) { Text("Tonal") }
            OutlinedButton({}) { Text("Garis") }
            FilterChip(selected = true, onClick = {}, label = { Text("Chip") })
            AssistChip(onClick = {}, label = { Text("Bantuan") })
            SmallFloatingActionButton({}) { Icon(Icons.Default.Add, "Tambah") }
            LoadingIndicator()
            CircularWavyProgressIndicator()
        }
    }
}

@Composable
fun AboutScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("Versi ${BuildConfig.VERSION_NAME}") }
    var busy by remember { mutableStateOf(false) }
    var release by remember { mutableStateOf<Release?>(null) }
    var progress by remember { mutableFloatStateOf(0f) }

    Page("Tentang") {
        ElevatedCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(24.dp), Arrangement.spacedBy(12.dp)) {
                Text("Pembaruan aplikasi", style = MaterialTheme.typography.titleLargeEmphasized)
                Text(status)
                if (busy) LinearWavyProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                Button(enabled = !busy, onClick = {
                    scope.launch {
                        busy = true
                        progress = 0f
                        runCatching {
                            val r = release
                            if (r == null) {
                                val latest = withContext(Dispatchers.IO) { Updater.latest() }
                                if (latest.code > BuildConfig.VERSION_CODE) {
                                    release = latest
                                    status = "Tersedia versi 1.0.${latest.code}\n${latest.notes}"
                                } else status = "Sudah versi terbaru"
                            } else {
                                val file = withContext(Dispatchers.IO) { Updater.download(context, r) { progress = it } }
                                Updater.install(context, file)
                            }
                        }.onFailure { status = "Gagal: ${it.message}" }
                        busy = false
                    }
                }) { Text(if (release == null) "Cek pembaruan" else "Unduh dan pasang") }
            }
        }
        Text("Belum didukung: RPG Maker MV (.rpgsave), Ren'Py, Unreal GVAS, Godot biner, Flash .sol, dan ES3 terenkripsi. Selalu simpan cadangan file asli.")
    }
}
