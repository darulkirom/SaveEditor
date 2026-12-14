package com.darulkirom.saveeditor

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.graphics.Color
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
            ) else TopAppBar(title = { Text(title, maxLines = 1) }, navigationIcon = back, actions = actions)
        },
        snackbarHost = { snackbar?.let { SnackbarHost(it) } },
        floatingActionButton = fab,
    ) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).padding(horizontal = 16.dp), Arrangement.spacedBy(12.dp), content = content)
    }
}

data class Tile(val key: String, val title: String, val subtitle: String, val edited: Int = 0)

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
    detail: @Composable ColumnScope.(key: String, dual: Boolean) -> Unit,
) {
    val navigator = rememberListDetailPaneScaffoldNavigator<String>()
    val scope = rememberCoroutineScope()
    val selected = navigator.currentDestination?.contentKey
    // Dua panel tampil berdampingan (tablet, lipat, landscape lebar): kontrol cukup di panel daftar.
    val dual = navigator.scaffoldDirective.maxHorizontalPartitions > 1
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
                                Column(
                                    Modifier.fillMaxWidth().heightIn(min = 132.dp).padding(16.dp),
                                    verticalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Surface(
                                        shape = MaterialTheme.shapes.large,
                                        color = MaterialTheme.colorScheme.secondaryContainer,
                                    ) {
                                        Text(
                                            tile.title.take(1).uppercase(),
                                            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                            style = MaterialTheme.typography.titleMediumEmphasized,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        )
                                    }
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(tile.title, style = MaterialTheme.typography.titleMediumEmphasized, maxLines = 2)
                                        Text(tile.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        if (tile.edited > 0) Text(
                                            "${tile.edited} " + tr("diubah", "edited"),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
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
                Page(
                    tile?.title ?: "Detail",
                    large = false,
                    onBack = if (navigator.canNavigateBack()) ({ scope.launch { navigator.navigateBack() }; Unit }) else null,
                    fab = { if (!dual) fab() },
                ) {
                    if (selected == null) Text(tr("Pilih salah satu kartu.", "Select a card."), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else key(selected) { detail(selected, dual) }
                }
            }
        },
    )
}

private const val ALL = "\u0000all"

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
                name to SaveCodec.open(bytes)
            }
            m.load(name, doc)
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
    val visible by remember(doc) { derivedStateOf { doc?.fields?.filter { m.matches(it) }.orEmpty() } }
    val groups by remember(doc) { derivedStateOf { visible.groupBy { it.group } } }
    val total = doc?.fields?.size ?: 0

    val tiles = buildList {
        if (groups.size > 1) add(
            Tile(ALL, tr("Semua nilai", "All values"), "${visible.size} " + tr("nilai", "values"), visible.count { it.id in m.edits })
        )
        groups.forEach { (name, list) ->
            add(Tile(name, name, "${list.size} " + tr("nilai", "values"), list.count { it.id in m.edits }))
        }
    }

    Browser(
        title = "Save Editor",
        subtitle = m.fileName.ifEmpty { null },
        tiles = tiles,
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
            FileCard(doc, busy) { open.launch(arrayOf("*/*")) }
            if (doc != null) {
                FilterBar(m, visible.size, total)
                if (m.filtering && visible.isEmpty()) {
                    Text(tr("Tidak ada nilai yang cocok.", "No matching values."), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TextButton(onClick = m::clearFilters) { Text(tr("Reset filter", "Reset filters")) }
                }
            }
        },
    ) { group, dual ->
        val list = if (group == ALL) visible else groups[group].orEmpty()
        // Panel tunggal (HP): pencarian juga tersedia di sini supaya tidak perlu kembali ke daftar.
        if (!dual) FilterBar(m, visible.size, total)
        if (list.isEmpty()) Text(tr("Tidak ada nilai yang cocok.", "No matching values."), color = MaterialTheme.colorScheme.onSurfaceVariant)
        LazyColumn(
            Modifier.weight(1f),
            contentPadding = PaddingValues(bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
        ) {
            items(list.size, key = { list[it].id }) { i ->
                val f = list[i]
                val value = m.edits[f.id] ?: f.value
                val edited = f.id in m.edits
                SegmentedListItem(
                    onClick = { if (f.kind == Kind.BOOL) m.set(f, (!value.toBoolean()).toString()) else editing = f },
                    shapes = ListItemDefaults.segmentedShapes(i, list.size),
                    colors = ListItemDefaults.segmentedColors(),
                    supportingContent = {
                        Column {
                            Text(value, maxLines = 2, color = if (edited) MaterialTheme.colorScheme.primary else Color.Unspecified)
                            if (group == ALL) Text(
                                f.group, maxLines = 1,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    trailingContent = if (f.kind == Kind.BOOL) ({ Switch(value.toBoolean(), { m.set(f, it.toString()) }) }) else null,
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
                            else if (f.kind == Kind.NUMBER) tr("Masukkan angka yang valid", "Enter a valid number")
                            else tr("Nilai tidak valid", "Invalid value")
                        )
                    })
            },
            confirmButton = { Button(onClick = { m.set(f, text); editing = null }, enabled = valid, shapes = ButtonDefaults.shapes()) { Text(tr("Terapkan", "Apply")) } },
            dismissButton = { TextButton(onClick = { m.edits.remove(f.id); editing = null }) { Text(tr("Kembalikan asli", "Restore original")) } },
        )
    }
}

@Composable
private fun FileCard(doc: SaveDoc?, busy: Boolean, onOpen: () -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(20.dp), Arrangement.spacedBy(16.dp)) {
            if (doc == null) {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Icon(
                        Icons.Default.Edit,
                        contentDescription = null,
                        Modifier.padding(14.dp).size(28.dp),
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
                Text(tr("Mulai dari file save", "Start with a save file"), style = MaterialTheme.typography.headlineSmall)
                Text(
                    tr(
                        "JSON, XML PlayerPrefs, INI, Base64, GZip/Zlib, RPG Maker (MV, MZ, XP, VX, Ace), dan Unity .dat. Semua dibaca di perangkat, isi file tidak dikirim ke server mana pun.",
                        "JSON, XML PlayerPrefs, INI, Base64, GZip/Zlib, RPG Maker (MV, MZ, XP, VX, Ace) and Unity .dat. Everything is read on the device; file contents are never sent to any server.",
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(onClick = onOpen, enabled = !busy, shapes = ButtonDefaults.shapes()) {
                    Icon(Icons.Default.Edit, null)
                    Spacer(Modifier.width(8.dp))
                    Text(tr("Pilih file save", "Choose save file"))
                }
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.primaryContainer,
                    ) {
                        Icon(
                            Icons.Default.Edit,
                            contentDescription = null,
                            Modifier.padding(12.dp).size(24.dp),
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(doc.format, style = MaterialTheme.typography.titleMediumEmphasized)
                        Text(
                            "${doc.fields.size} " + tr("nilai", "values"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = onOpen, enabled = !busy) {
                        Icon(Icons.Default.Edit, null)
                        Spacer(Modifier.width(4.dp))
                        Text(tr("Ganti", "Change"))
                    }
                }
            }
        }
    }
}

/** Kolom pencarian dan chip filter jenis nilai. Dipakai bersama oleh panel daftar dan panel detail. */
@Composable
private fun FilterBar(m: EditorModel, shown: Int, total: Int) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            m.query, { m.query = it }, Modifier.fillMaxWidth(), singleLine = true,
            shape = MaterialTheme.shapes.extraLarge,
            label = { Text(tr("Cari nama, grup, atau nilai", "Search name, group or value")) },
            leadingIcon = { Icon(Icons.Default.Search, null) },
            trailingIcon = if (m.query.isNotEmpty()) ({
                IconButton({ m.query = "" }) { Icon(Icons.Default.Clear, tr("Hapus", "Clear")) }
            }) else null,
        )
        Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
            KindChip(tr("Angka", "Numbers"), m.kind == Kind.NUMBER) { m.kind = if (m.kind == Kind.NUMBER) null else Kind.NUMBER }
            KindChip(tr("Teks", "Text"), m.kind == Kind.TEXT) { m.kind = if (m.kind == Kind.TEXT) null else Kind.TEXT }
            KindChip(tr("Saklar", "Toggles"), m.kind == Kind.BOOL) { m.kind = if (m.kind == Kind.BOOL) null else Kind.BOOL }
            KindChip(tr("Diubah", "Edited"), m.onlyEdited) { m.onlyEdited = !m.onlyEdited }
        }
        if (m.filtering) {
            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.secondaryContainer,
            ) {
                Text(
                    "$shown / $total " + tr("nilai ditampilkan", "values shown"),
                    Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
        }
    }
}

@Composable
private fun KindChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        leadingIcon = if (selected) ({ Icon(Icons.Default.Done, null, Modifier.size(FilterChipDefaults.IconSize)) }) else null,
    )
}
