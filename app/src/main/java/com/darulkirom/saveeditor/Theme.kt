package com.darulkirom.saveeditor

import android.content.Context
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import com.materialkolor.rememberDynamicColorScheme

val seeds = listOf(
    "Teal" to Color(0xFF00897B), "Biru" to Color(0xFF1A73E8), "Ungu" to Color(0xFF6750A4),
    "Merah" to Color(0xFFB3261E), "Hijau" to Color(0xFF386A20), "Oranye" to Color(0xFFE8710A),
)

class ThemeState(context: Context) {
    private val p = context.getSharedPreferences("theme2", Context.MODE_PRIVATE)
    var seed by mutableIntStateOf(p.getInt("seed", 0))
    var style by mutableStateOf(p.getString("style", null) ?: PaletteStyle.Expressive.name)
    var mode by mutableIntStateOf(p.getInt("mode", 0))
    var motion by mutableIntStateOf(p.getInt("motion", 0))
    var dynamic by mutableStateOf(p.getBoolean("dynamic", false))
    var amoled by mutableStateOf(p.getBoolean("amoled", false))
    fun save() = p.edit().putInt("seed", seed).putString("style", style).putInt("mode", mode)
        .putInt("motion", motion).putBoolean("dynamic", dynamic).putBoolean("amoled", amoled).apply()
}

@Composable
fun AppTheme(t: ThemeState, content: @Composable () -> Unit) {
    val dark = when (t.mode) { 1 -> false; 2 -> true; else -> isSystemInDarkTheme() }
    val context = LocalContext.current
    val seeded = rememberDynamicColorScheme(
        seedColor = seeds[t.seed.coerceIn(seeds.indices)].second,
        isDark = dark,
        isAmoled = t.amoled,
        style = PaletteStyle.valueOf(t.style),
        specVersion = ColorSpec.SpecVersion.SPEC_2025,
    )
    var colors = seeded
    if (t.dynamic && Build.VERSION.SDK_INT >= 31) {
        colors = if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        if (dark && t.amoled) colors = colors.copy(background = Color.Black, surface = Color.Black)
    }
    MaterialExpressiveTheme(
        colorScheme = colors,
        motionScheme = if (t.motion == 0) MotionScheme.expressive() else MotionScheme.standard(),
        content = content,
    )
}
