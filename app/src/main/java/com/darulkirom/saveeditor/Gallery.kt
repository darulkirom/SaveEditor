package com.darulkirom.saveeditor

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.staggeredgrid.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.material3.carousel.HorizontalMultiBrowseCarousel
import androidx.compose.material3.carousel.rememberCarouselState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.materialkolor.PaletteStyle
import kotlinx.coroutines.launch

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMediumEmphasized)
            content()
        }
    }
}

@Composable
private fun Toggle(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(checked, onChange)
    }
}

@Composable
fun ThemeScreen(t: ThemeState) = Page("Tema") {
    LazyVerticalStaggeredGrid(
        StaggeredGridCells.Adaptive(320.dp), Modifier.fillMaxSize(),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalItemSpacing = 12.dp,
    ) {
        item {
            Section("Warna") {
                Toggle("Ikuti wallpaper (Android 12+)", t.dynamic) { t.dynamic = it; t.save() }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    seeds.forEachIndexed { i, (name, color) ->
                        FilterChip(selected = !t.dynamic && t.seed == i, onClick = { t.seed = i; t.dynamic = false; t.save() },
                            label = { Text(name) },
                            leadingIcon = { Surface(Modifier.size(16.dp), MaterialTheme.shapes.extraLarge, color) {} })
                    }
                }
            }
        }
        item {
            Section("Gaya palet") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PaletteStyle.entries.forEach { s ->
                        FilterChip(selected = t.style == s.name, enabled = !t.dynamic, onClick = { t.style = s.name; t.save() }, label = { Text(s.name) })
                    }
                }
            }
        }
        item {
            Section("Tampilan dan gerak") {
                Choices(listOf("Sistem", "Terang", "Gelap"), t.mode) { t.mode = it; t.save() }
                Choices(listOf("Expressive", "Standard"), t.motion) { t.motion = it; t.save() }
                Toggle("Hitam AMOLED", t.amoled) { t.amoled = it; t.save() }
            }
        }
        item {
            val c = MaterialTheme.colorScheme
            Section("Palet aktif") {
                listOf("Primary" to c.primary, "Secondary" to c.secondary, "Tertiary" to c.tertiary,
                    "Primary container" to c.primaryContainer, "Surface container" to c.surfaceContainerHighest, "Error" to c.error
                ).forEach { (name, color) ->
                    Surface(Modifier.fillMaxWidth(), MaterialTheme.shapes.medium, color) { Text(name, Modifier.padding(12.dp)) }
                }
            }
        }
    }
}

private val demos: List<Pair<String, @Composable () -> Unit>> = listOf(
    "Tombol" to {
        Button({}) { Text("Filled") }
        FilledTonalButton({}) { Text("Tonal") }
        ElevatedButton({}) { Text("Elevated") }
        OutlinedButton({}) { Text("Outlined") }
        TextButton({}) { Text("Text") }
    },
    "Button group" to {
        var i by remember { mutableIntStateOf(0) }
        Choices(listOf("Hari", "Minggu", "Bulan"), i) { i = it }
    },
    "Segmented button" to {
        var i by remember { mutableIntStateOf(0) }
        SingleChoiceSegmentedButtonRow {
            listOf("Satu", "Dua", "Tiga").forEachIndexed { n, label ->
                SegmentedButton(selected = i == n, onClick = { i = n }, shape = SegmentedButtonDefaults.itemShape(n, 3)) { Text(label) }
            }
        }
    },
    "Split button" to {
        var open by remember { mutableStateOf(false) }
        SplitButtonLayout(
            leadingButton = { SplitButtonDefaults.LeadingButton(onClick = {}) { Text("Simpan") } },
            trailingButton = {
                SplitButtonDefaults.TrailingButton(checked = open, onCheckedChange = { open = it }) {
                    Icon(Icons.Default.KeyboardArrowDown, "Opsi")
                }
            },
        )
        DropdownMenu(open, { open = false }) { DropdownMenuItem(text = { Text("Simpan sebagai") }, onClick = { open = false }) }
    },
    "Icon button" to {
        var on by remember { mutableStateOf(false) }
        IconButton({}) { Icon(Icons.Default.Favorite, "Suka") }
        FilledIconButton({}) { Icon(Icons.Default.Edit, "Edit") }
        OutlinedIconButton({}) { Icon(Icons.Default.Share, "Bagikan") }
        FilledIconToggleButton(on, { on = it }) { Icon(Icons.Default.Star, "Bintang") }
    },
    "FAB" to {
        SmallFloatingActionButton({}) { Icon(Icons.Default.Add, "Tambah") }
        FloatingActionButton({}) { Icon(Icons.Default.Add, "Tambah") }
        LargeFloatingActionButton({}) { Icon(Icons.Default.Add, "Tambah") }
        ExtendedFloatingActionButton({}) { Text("Extended") }
    },
    "FAB menu" to {
        var open by remember { mutableStateOf(false) }
        FloatingActionButtonMenu(
            expanded = open,
            button = { ToggleFloatingActionButton(open, { open = it }) { Icon(if (open) Icons.Default.Close else Icons.Default.Add, "Menu") } },
        ) {
            FloatingActionButtonMenuItem(onClick = { open = false }, text = { Text("Baru") }, icon = { Icon(Icons.Default.Edit, null) })
            FloatingActionButtonMenuItem(onClick = { open = false }, text = { Text("Bagikan") }, icon = { Icon(Icons.Default.Share, null) })
        }
    },
    "Floating toolbar" to {
        HorizontalFloatingToolbar(expanded = true) {
            IconButton({}) { Icon(Icons.Default.Edit, "Edit") }
            IconButton({}) { Icon(Icons.Default.Share, "Bagikan") }
            IconButton({}) { Icon(Icons.Default.Delete, "Hapus") }
        }
    },
    "Chip" to {
        var on by remember { mutableStateOf(true) }
        AssistChip({}, { Text("Assist") })
        FilterChip(on, { on = !on }, { Text("Filter") })
        InputChip(on, { on = !on }, { Text("Input") })
        SuggestionChip({}, { Text("Suggestion") })
    },
    "Pilihan" to {
        var a by remember { mutableStateOf(true) }
        Checkbox(a, { a = it })
        RadioButton(a, { a = true })
        RadioButton(!a, { a = false })
        Switch(a, { a = it })
    },
    "Slider" to {
        var v by remember { mutableFloatStateOf(0.4f) }
        var r by remember { mutableStateOf(0.2f..0.8f) }
        Slider(v, { v = it })
        RangeSlider(r, { r = it })
    },
    "Text field" to {
        var s by remember { mutableStateOf("") }
        TextField(s, { s = it }, label = { Text("Filled") })
        OutlinedTextField(s, { s = it }, label = { Text("Outlined") })
    },
    "Progress" to {
        LinearWavyProgressIndicator()
        CircularWavyProgressIndicator()
        LoadingIndicator()
        ContainedLoadingIndicator()
    },
    "Dialog, sheet, snackbar" to {
        var dialog by remember { mutableStateOf(false) }
        var sheet by remember { mutableStateOf(false) }
        val host = remember { SnackbarHostState() }
        val scope = rememberCoroutineScope()
        Button({ dialog = true }) { Text("Dialog") }
        Button({ sheet = true }) { Text("Bottom sheet") }
        Button({ scope.launchSnack(host) }) { Text("Snackbar") }
        SnackbarHost(host)
        if (dialog) AlertDialog({ dialog = false }, { TextButton({ dialog = false }) { Text("Oke") } }, title = { Text("Dialog") })
        if (sheet) ModalBottomSheet({ sheet = false }) { Text("Isi bottom sheet", Modifier.padding(32.dp)) }
    },
    "Tanggal dan waktu" to {
        TimePicker(rememberTimePickerState())
        DatePicker(rememberDatePickerState())
    },
    "Card dan list" to {
        Card { Text("Filled card", Modifier.padding(24.dp)) }
        OutlinedCard { Text("Outlined card", Modifier.padding(24.dp)) }
        ListItem(headlineContent = { Text("List item") }, supportingContent = { Text("Teks pendukung") }, leadingContent = { Icon(Icons.Default.Person, null) })
        HorizontalDivider()
    },
    "Carousel" to {
        HorizontalMultiBrowseCarousel(rememberCarouselState { 8 }, preferredItemWidth = 160.dp, itemSpacing = 8.dp) { i ->
            Surface(Modifier.height(160.dp).fillMaxWidth(), color = MaterialTheme.colorScheme.primaryContainer) { Text("Item ${i + 1}", Modifier.padding(16.dp)) }
        }
    },
    "Navigasi" to {
        var i by remember { mutableIntStateOf(0) }
        PrimaryTabRow(i) { listOf("Tab 1", "Tab 2").forEachIndexed { n, label -> Tab(i == n, { i = n }, text = { Text(label) }) } }
        ShortNavigationBar {
            ShortNavigationBarItem(selected = i == 0, onClick = { i = 0 }, icon = { Icon(Icons.Default.Home, null) }, label = { Text("Beranda") })
            ShortNavigationBarItem(selected = i == 1, onClick = { i = 1 }, icon = { BadgedBox(badge = { Badge { Text("3") } }) { Icon(Icons.Default.Email, null) } }, label = { Text("Pesan") })
        }
    },
)

private fun kotlinx.coroutines.CoroutineScope.launchSnack(host: SnackbarHostState) {
    launch { host.showSnackbar("Ini snackbar") }
}

@Composable
fun ComponentsScreen() = Browser(
    title = "Komponen",
    tiles = demos.map { Tile(it.first, it.first, "Material 3") },
) { key ->
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
        demos.first { it.first == key }.second()
    }
}
