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
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun Page(
    title: String,
    subtitle: String? = null,
    snackbar: SnackbarHostState? = null,
    onBack: (() -> Unit)? = null,
    large: Boolean = true,
    actions: @Composable RowScope.() -> Unit = {},
    fab: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val back: @Composable () -> Unit = {
        if (onBack != null) IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, tr("Kembali", "Back")) }
    }
    Scaffold(
        modifier = if (large) Modifier.nestedScroll(scroll.nestedScrollConnection) else Modifier,
        topBar = {
            if (large) LargeFlexibleTopAppBar(
                title = { Text(title) },
                subtitle = if (subtitle != null) ({ Text(subtitle) }) else null,
                navigationIcon = back,
                actions = actions,
                scrollBehavior = scroll,
            ) else TopAppBar(title = { Text(title) }, navigationIcon = back, actions = actions)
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
    subtitle: String? = null,
    snackbar: SnackbarHostState? = null,
    actions: @Composable RowScope.() -> Unit = {},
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
                Page(title, subtitle, snackbar, actions = actions, fab = fab) {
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
                    if (tile == null) Text(tr("Pilih salah satu kartu.", "Select a card.")) else key(tile.key) { detail(tile.key) }
                }
            }
        },
    )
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
        if (error != null) snackbar.showSnackbar(tr("Gagal", "Failed") + ": ${error.message}")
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
                        require(out.size() <= SaveCodec.MAX_BYTES) { tr("Maksimal 8 MB", "Maximum 8 MB") }
                    }
                    out.toByteArray()
                }
                val name = context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "save.dat"
                // Format teks dibaca di HP; selain itu dikonversi server.
                name to (runCatching { SaveCodec.open(bytes) }.getOrNull() ?: Remote.open(bytes, name))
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
                scope.launch { snackbar.showSnackbar(tr("File tersimpan", "File saved")) }
            }
        }
    }

    val doc = m.doc
    val groups = doc?.fields?.groupBy { it.group }.orEmpty()
    Browser(
        title = "Save Editor",
        subtitle = m.fileName.ifEmpty { null },
        tiles = groups.map { (name, list) -> Tile(name, name, "${list.size} " + tr("nilai", "values")) },
        snackbar = snackbar,
        fab = {
            if (doc != null) ExtendedFloatingActionButton(
                text = { Text(tr("Simpan", "Save") + " (${m.edits.size})") },
                icon = { Icon(Icons.Default.Done, null) },
                onClick = { export.launch(m.fileName) },
            )
        },
        header = {
            if (busy) LinearWavyProgressIndicator(Modifier.fillMaxWidth())
            Text(
                if (doc == null) tr(
                    "Buka file save (JSON, XML, INI, Base64, terkompres, Unity .dat). Format lain diunggah ke saveeditonline.com untuk dikonversi.",
                    "Open a save file (JSON, XML, INI, Base64, compressed, Unity .dat). Other formats are uploaded to saveeditonline.com for conversion.",
                )
                else "Format: ${doc.format}"
            )
            Button(onClick = { open.launch(arrayOf("*/*")) }, enabled = !busy, shapes = ButtonDefaults.shapes()) {
                Text(if (doc == null) tr("Pilih file", "Choose file") else tr("Ganti file", "Change file"))
            }
        },
    ) { group ->
        var query by remember { mutableStateOf("") }
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text(tr("Cari nama atau nilai", "Search name or value")) }, leadingIcon = { Icon(Icons.Default.Search, null) })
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
        val valid = SaveCodec.valid(text, f)
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(f.name) },
            text = {
                OutlinedTextField(text, { text = it }, isError = !valid,
                    supportingText = {
                        Text(
                            if (valid) tr("Asli", "Original") + ": ${f.value.take(60)}"
                            else tr("Masukkan angka yang valid", "Enter a valid number")
                        )
                    })
            },
            confirmButton = { Button(onClick = { m.edits[f.id] = text; editing = null }, enabled = valid, shapes = ButtonDefaults.shapes()) { Text(tr("Terapkan", "Apply")) } },
            dismissButton = { TextButton(onClick = { m.edits.remove(f.id); editing = null }) { Text(tr("Kembalikan asli", "Restore original")) } },
        )
    }
}
