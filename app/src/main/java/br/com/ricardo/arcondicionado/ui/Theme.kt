package br.com.ricardo.arcondicionado.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.wear.compose.material.Colors
import androidx.wear.compose.material.MaterialTheme

/** Paleta "Minimalista Premium Dark". */
object Palette {
    val Background = Color(0xFF000000)
    val BackgroundAlt = Color(0xFF101522)
    val Surface = Color(0xFF171F30)
    val Cyan = Color(0xFF36C9FF)
    val Blue = Color(0xFF3987E8)
    val Green = Color(0xFF20D6A0)
    val Error = Color(0xFFFF6474)
    val Text = Color(0xFFFFFFFF)
    val TextSecondary = Color(0xFFA0AABA)
    val Divider = Color(0xFF252C3A)

    // Complementares (usados com parcimônia)
    val Amber = Color(0xFFFFC857)   // sol da temperatura externa / reconectando
    val Off = Color(0xFF3A4256)     // botão de energia desligado
}

private val WearColors = Colors(
    primary = Palette.Cyan,
    primaryVariant = Palette.Blue,
    secondary = Palette.Cyan,
    secondaryVariant = Palette.Blue,
    background = Palette.Background,
    surface = Palette.Surface,
    error = Palette.Error,
    onPrimary = Palette.Background,
    onSecondary = Palette.Background,
    onBackground = Palette.Text,
    onSurface = Palette.Text,
    onSurfaceVariant = Palette.TextSecondary,
    onError = Palette.Background,
)

@Composable
fun AcTheme(content: @Composable () -> Unit) {
    MaterialTheme(colors = WearColors, content = content)
}
