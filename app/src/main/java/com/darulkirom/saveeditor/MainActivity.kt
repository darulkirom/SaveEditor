package com.darulkirom.saveeditor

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

class EditorModel : ViewModel() {
    var doc by mutableStateOf<SaveDoc?>(null)
    var fileName by mutableStateOf("")
    val edits = mutableStateMapOf<Int, String>()
}

class MainActivity : ComponentActivity() {
    private val model: EditorModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val theme = remember { ThemeState(applicationContext) }
            var page by rememberSaveable { mutableIntStateOf(0) }
            val pages = listOf("Editor" to Icons.Default.Edit, "Tema" to Icons.Default.Settings, "Tentang" to Icons.Default.Info)
            AppTheme(theme) {
                NavigationSuiteScaffold(navigationSuiteItems = {
                    pages.forEachIndexed { i, (label, icon) ->
                        item(selected = page == i, onClick = { page = i }, icon = { Icon(icon, null) }, label = { Text(label) })
                    }
                }) {
                    when (page) {
                        0 -> EditorScreen(model)
                        1 -> ThemeScreen(theme)
                        else -> AboutScreen()
                    }
                }
            }
        }
    }
}
