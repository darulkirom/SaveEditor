package com.darulkirom.saveeditor

import android.content.Context
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

class ThemeState(context: Context) {
    private val p = context.getSharedPreferences("theme", Context.MODE_PRIVATE)
    var hue by mutableFloatStateOf(p.getFloat("hue", 165f))
    var chroma by mutableFloatStateOf(p.getFloat("chroma", 0.6f))
    var mode by mutableIntStateOf(p.getInt("mode", 0))
    var dynamic by mutableStateOf(p.getBoolean("dynamic", false))
    var amoled by mutableStateOf(p.getBoolean("amoled", false))
    fun save() = p.edit().putFloat("hue", hue).putFloat("chroma", chroma).putInt("mode", mode)
        .putBoolean("dynamic", dynamic).putBoolean("amoled", amoled).apply()
}

private fun scheme(h: Float, s: Float, dark: Boolean): ColorScheme {
    fun tone(l: Int, sat: Float = s, shift: Float = 0f) = Color.hsl((h + shift) % 360f, sat, l / 100f)
    fun n(l: Int) = tone(l, s * 0.15f)
    fun pick(light: Int, night: Int) = if (dark) night else light
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = tone(pick(28, 78)), onPrimary = tone(pick(100, 12)),
        primaryContainer = tone(pick(88, 24)), onPrimaryContainer = tone(pick(10, 92)),
        secondary = tone(pick(32, 78), s * 0.45f), onSecondary = tone(pick(100, 14), s * 0.45f),
        secondaryContainer = tone(pick(89, 26), s * 0.45f), onSecondaryContainer = tone(pick(12, 92), s * 0.45f),
        tertiary = tone(pick(32, 80), s, 60f), onTertiary = tone(pick(100, 14), s, 60f),
        tertiaryContainer = tone(pick(89, 26), s, 60f), onTertiaryContainer = tone(pick(12, 92), s, 60f),
        background = n(pick(98, 7)), surface = n(pick(98, 7)),
        onBackground = n(pick(10, 91)), onSurface = n(pick(10, 91)),
        surfaceVariant = n(pick(90, 25)), onSurfaceVariant = n(pick(28, 80)),
        surfaceContainerLowest = n(pick(100, 4)), surfaceContainerLow = n(pick(96, 10)),
        surfaceContainer = n(pick(94, 12)), surfaceContainerHigh = n(pick(92, 16)),
        surfaceContainerHighest = n(pick(89, 20)), outline = n(pick(48, 58)), outlineVariant = n(pick(80, 30)),
    )
}

@Composable
fun AppTheme(t: ThemeState, content: @Composable () -> Unit) {
    val dark = when (t.mode) { 1 -> false; 2 -> true; else -> isSystemInDarkTheme() }
    val ctx = LocalContext.current
    var colors = if (t.dynamic && Build.VERSION.SDK_INT >= 31) {
        if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
    } else scheme(t.hue, t.chroma, dark)
    if (dark && t.amoled) colors = colors.copy(background = Color.Black, surface = Color.Black)
    MaterialExpressiveTheme(colorScheme = colors, motionScheme = MotionScheme.expressive(), content = content)
}
