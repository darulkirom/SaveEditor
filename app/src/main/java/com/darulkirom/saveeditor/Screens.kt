package com.darulkirom.saveeditor

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.adaptive.layout.AnimatedPane
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffoldRole
import androidx.compose.material3.adaptive.navigation.NavigableListDetailPaneScaffold
import androidx.compose.material3.adaptive.navigation.rememberListDetailPaneScaffoldNavigator
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun Page(
    title: String,
    snackbar: SnackbarHostState? = null,
    onBack: (() -> Unit)? = null,
    fab: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(title = { Text(title) }, navigationIcon = {
                if (onBack != null) IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Kembali") }
            })
        },
        snackbarHost = { snackbar?.let { SnackbarHost(it) } },
        floatingActionButton = fab,
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).padding(horizontal = 16.dp), Arrangement.spacedBy(12.dp), content = content)
    }
}

data class Tile(val key: String, val title: String, val subtitle: String)

/** Canonical list-detail: grid kartu di panel daftar, isi di panel detail. */
@Composable
fun Browser(
    title: String,
    tiles: List<Tile>,
    snackbar: SnackbarHostState? = null,
    fab: @Composable () -> Unit = {},
    header: @Composable ColumnScope.() -> Unit = {},
    detail: @Composable ColumnScope.(String) -> Unit,
) {
    val navigator = rememberListDetailPaneScaffoldNavigator<String>()
    val scope = rememberCoroutineScope()
    val selected = navigator.currentDestination?.contentKey
    NavigableListDetailPaneScaffold(
        navigator = navigator,
        listPane = {
            AnimatedPane {
                Page(title, snackbar, fab = fab) {
                    header()
                    LazyVerticalGrid(
                        GridCells.Adaptive(150.dp), Modifier.weight(1f),
                        contentPadding = PaddingValues(bottom = 96.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(tiles, key = { it.key }) { tile ->
                            Card(
                                onClick = { scope.launch { navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, tile.key) } },
                                colors = CardDefaults.cardColors(
                                    containerColor = if (tile.key == selected) MaterialTheme.colorScheme.secondaryContainer
                                    else MaterialTheme.colorScheme.surfaceContainerHigh
                                ),
                                shape = MaterialTheme.shapes.large,
                            ) {
                                Column(Modifier.fillMaxWidth().heightIn(min = 96.dp).padding(16.dp), Arrangement.spacedBy(4.dp)) {
                                    Text(tile.title, style = MaterialTheme.typography.titleMediumEmphasized, maxLines = 2)
                                    Text(tile.subtitle, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
            }
        },
        detailPane = {
            AnimatedPane {
                val tile = tiles.firstOrNull { it.key == selected }
                Page(tile?.title ?: "Detail", onBack = if (navigator.canNavigateBack()) ({ scope.launch { navigator.navigateBack() }; Unit }) else null) {
                    if (tile == null) Text("Pilih salah satu kartu.") else key(tile.key) { detail(tile.key) }
                }
            }
        },
    )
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
    val groups = doc?.fields?.groupBy { it.group }.orEmpty()
    Browser(
        title = "Save Editor",
        tiles = groups.map { (name, list) -> Tile(name, name, "${list.size} nilai") },
        snackbar = snackbar,
        fab = {
            if (doc != null) ExtendedFloatingActionButton(
                text = { Text("Simpan (${m.edits.size})") },
                icon = { Icon(Icons.Default.Done, null) },
                onClick = { export.launch(m.fileName) },
            )
        },
        header = {
            if (busy) LinearWavyProgressIndicator(Modifier.fillMaxWidth())
            Text(if (doc == null) "JSON, RPG Maker MZ, PlayerPrefs XML, INI. Format lain: pakai tab Online." else "${m.fileName} (${doc.format})")
            Button(onClick = { open.launch(arrayOf("*/*")) }, enabled = !busy) { Text(if (doc == null) "Pilih file" else "Ganti file") }
        },
    ) { group ->
        var query by remember { mutableStateOf("") }
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text("Cari nama atau nilai") }, leadingIcon = { Icon(Icons.Default.Search, null) })
        val list = groups[group].orEmpty().filter { it.name.contains(query, true) || (m.edits[it.id] ?: it.value).contains(query, true) }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
            items(list.size) { i ->
                val f = list[i]
                val value = m.edits[f.id] ?: f.value
                SegmentedListItem(
                    onClick = { if (f.kind == Kind.BOOL) m.edits[f.id] = (!value.toBoolean()).toString() else editing = f },
                    shapes = ListItemDefaults.segmentedShapes(i, list.size),
                    colors = ListItemDefaults.segmentedColors(),
                    supportingContent = { Text(value, maxLines = 2) },
                    trailingContent = if (f.kind == Kind.BOOL) ({ Switch(value.toBoolean(), { m.edits[f.id] = it.toString() }) }) else null,
                ) { Text(f.name) }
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
fun AboutScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("Versi ${BuildConfig.VERSION_NAME}") }
    var busy by remember { mutableStateOf(false) }
    var release by remember { mutableStateOf<Release?>(null) }
    var progress by remember { mutableFloatStateOf(0f) }

    Page("Tentang") {
        ElevatedCard(Modifier.widthIn(max = 600.dp).fillMaxWidth()) {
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
    }
}
