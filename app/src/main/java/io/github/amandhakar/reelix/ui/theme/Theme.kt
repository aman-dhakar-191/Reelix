package io.github.amandhakar.reelix.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Reelix "Reel drop" palette: mint reel on deep navy, from the logo.
val Mint = Color(0xFF3DDC97)
val Navy = Color(0xFF14172C)

private val ReelDark = darkColorScheme(
    primary = Mint,
    onPrimary = Color(0xFF00391F),
    primaryContainer = Color(0xFF0F5137),
    onPrimaryContainer = Color(0xFFB4F5D5),
    secondary = Color(0xFF9DB0FF),
    onSecondary = Color(0xFF0F1D5C),
    background = Color(0xFF0B0D1A),
    onBackground = Color(0xFFEEF0FA),
    surface = Color(0xFF14172C),
    onSurface = Color(0xFFEEF0FA),
    surfaceVariant = Color(0xFF232743),
    onSurfaceVariant = Color(0xFFA9AEC8),
    surfaceContainerLowest = Color(0xFF080A14),
    surfaceContainerLow = Color(0xFF14172C),
    surfaceContainer = Color(0xFF1B1F3B),
    surfaceContainerHigh = Color(0xFF232743),
    surfaceContainerHighest = Color(0xFF2C3150),
    outline = Color(0xFF4A5070),
    outlineVariant = Color(0xFF2C3150),
    error = Color(0xFFFF8A8A),
    onError = Color(0xFF4A0008),
)

private val ReelLight = lightColorScheme(
    primary = Color(0xFF0A7A4E),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFB4F5D5),
    onPrimaryContainer = Color(0xFF002113),
    secondary = Color(0xFF3B4C9B),
    onSecondary = Color.White,
    background = Color(0xFFF7F8FC),
    onBackground = Color(0xFF14172C),
    surface = Color.White,
    onSurface = Color(0xFF14172C),
    surfaceVariant = Color(0xFFE6E8F2),
    onSurfaceVariant = Color(0xFF4A4F66),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF7F8FC),
    surfaceContainer = Color(0xFFF0F2F8),
    surfaceContainerHigh = Color(0xFFE6E8F2),
    surfaceContainerHighest = Color(0xFFDDE0EC),
    outline = Color(0xFF7A7F96),
    outlineVariant = Color(0xFFD0D3E0),
)

@Composable
fun ReelixTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) ReelDark else ReelLight,
        content = content,
    )
}
