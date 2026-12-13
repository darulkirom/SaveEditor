package com.darulkirom.saveeditor

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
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
        if (onBack != null) IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Kembali") }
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
                    if (tile == null) Text("Pilih salah satu kartu.") else key(tile.key) { detail(tile.key) }
                }
            }
        },
    )
}

@Composable
fun EditorScreen(m: EditorModel, update: UpdateModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var busy by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Field?>(null) }
    var showUpdate by remember { mutableStateOf(false) }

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
        subtitle = m.fileName.ifEmpty { null },
        tiles = groups.map { (name, list) -> Tile(name, name, "${list.size} nilai") },
        snackbar = snackbar,
        actions = {
            IconButton({ showUpdate = true }) {
                BadgedBox(badge = { if (update.release != null) Badge() }) { Icon(Icons.Default.Info, "Versi dan pembaruan") }
            }
        },
        fab = {
            if (doc != null) ExtendedFloatingActionButton(
                text = { Text("Simpan (${m.edits.size})") },
                icon = { Icon(Icons.Default.Done, null) },
                onClick = { export.launch(m.fileName) },
            )
        },
        header = {
            if (busy) LinearWavyProgressIndicator(Modifier.fillMaxWidth())
            Text(
                if (doc == null) "Buka file save: .dat, JSON, XML, INI, atau terkompres. File biner yang formatnya belum dikenali dibuka dalam mode hex."
                else "Format: ${doc.format}"
            )
            Button(onClick = { open.launch(arrayOf("*/*")) }, enabled = !busy, shapes = ButtonDefaults.shapes()) {
                Text(if (doc == null) "Pilih file" else "Ganti file")
            }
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
                val mono = if (f.kind == Kind.HEX) FontFamily.Monospace else null
                SegmentedListItem(
                    onClick = { if (f.kind == Kind.BOOL) m.edits[f.id] = (!value.toBoolean()).toString() else editing = f },
                    shapes = ListItemDefaults.segmentedShapes(i, list.size),
                    colors = ListItemDefaults.segmentedColors(),
                    supportingContent = { Text(value, maxLines = 2, fontFamily = mono) },
                    trailingContent = if (f.kind == Kind.BOOL) ({ Switch(value.toBoolean(), { m.edits[f.id] = it.toString() }) }) else null,
                ) { Text(f.name, fontFamily = mono) }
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
                    textStyle = if (f.kind == Kind.HEX) LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace) else LocalTextStyle.current,
                    supportingText = {
                        Text(
                            when {
                                valid -> "Asli: ${f.value.take(60)}"
                                f.kind == Kind.HEX -> "Hex tidak valid atau jumlah byte berubah"
                                else -> "Masukkan angka yang valid"
                            }
                        )
                    })
            },
            confirmButton = { Button(onClick = { m.edits[f.id] = text; editing = null }, enabled = valid, shapes = ButtonDefaults.shapes()) { Text("Terapkan") } },
            dismissButton = { TextButton(onClick = { m.edits.remove(f.id); editing = null }) { Text("Kembalikan asli") } },
        )
    }

    if (showUpdate) UpdateDialog(update) { showUpdate = false }
}

@Composable
fun UpdateDialog(u: UpdateModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Versi ${BuildConfig.VERSION_NAME}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
                Text(u.status)
                if (u.busy) {
                    if (u.downloading) LinearWavyProgressIndicator(progress = { u.progress }, modifier = Modifier.fillMaxWidth())
                    else LinearWavyProgressIndicator(Modifier.fillMaxWidth())
                }
            }
        },
        confirmButton = {
            Button(enabled = !u.busy, shapes = ButtonDefaults.shapes(), onClick = {
                scope.launch { if (u.release == null) u.check() else u.install(context) }
            }) { Text(if (u.release == null) "Cek ulang" else "Unduh dan pasang") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Tutup") } },
    )
}

@Composable
fun OnlineScreenPlaceholder() = Unit
