package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Immutable
data class KagiExtendedColors(
    val brass: Color,
    val brassBright: Color,
    val brassDeep: Color,
    val vermilion: Color,
    val jade: Color,
    val jadeContainer: Color,
    val dialRingSurface: Color,
    val dialNotchLine: Color
)

val LocalKagiColors = staticCompositionLocalOf {
    KagiExtendedColors(
        brass = BrassGold,
        brassBright = BrightBrass,
        brassDeep = DeepBrass,
        vermilion = VermilionSeal,
        jade = JadeUnlock,
        jadeContainer = JadeContainer,
        dialRingSurface = BrushedSlate,
        dialNotchLine = HairlineIndigo
    )
}

private val DarkColorScheme = darkColorScheme(
    primary = BrassGold,
    onPrimary = ObsidianIndigo,
    primaryContainer = BrassContainer,
    onPrimaryContainer = BrightBrass,
    secondary = JadeUnlock,
    onSecondary = ObsidianIndigo,
    secondaryContainer = JadeContainer,
    onSecondaryContainer = JadeUnlock,
    tertiary = VermilionSeal,
    onTertiary = WashiCream,
    tertiaryContainer = VermilionContainer,
    onTertiaryContainer = VermilionSeal,
    background = ObsidianIndigo,
    onBackground = WashiCream,
    surface = DeepSlate,
    onSurface = WashiCream,
    surfaceVariant = BrushedSlate,
    onSurfaceVariant = MutedWashi,
    surfaceContainerLowest = ObsidianIndigo,
    surfaceContainerLow = DeepSlate,
    surfaceContainer = BrushedSlate,
    surfaceContainerHigh = ElevatedSlate,
    outline = HairlineIndigo,
    outlineVariant = Color(0xFF283144),
    error = VermilionSeal,
    onError = WashiCream
)

private val LightColorScheme = lightColorScheme(
    primary = BurnishedBrass,
    onPrimary = Color.White,
    primaryContainer = LightBrassContainer,
    onPrimaryContainer = Color(0xFF422C06),
    secondary = LightJade,
    onSecondary = Color.White,
    secondaryContainer = LightJadeContainer,
    onSecondaryContainer = Color(0xFF0A3D31),
    tertiary = LightVermilion,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFBDCD7),
    onTertiaryContainer = Color(0xFF6B180E),
    background = WashiBackground,
    onBackground = AizomeInk,
    surface = WashiElevated,
    onSurface = AizomeInk,
    surfaceVariant = WashiSurface,
    onSurfaceVariant = AizomeMuted,
    surfaceContainerLowest = WashiElevated,
    surfaceContainerLow = WashiBackground,
    surfaceContainer = WashiSurface,
    surfaceContainerHigh = Color(0xFFE6DEC9),
    outline = LightOutline,
    outlineVariant = Color(0xFFE2DAC8),
    error = LightVermilion,
    onError = Color.White
)

private val AppShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp)
)

@Composable
fun KagiGrammarTheme(
    darkTheme: Boolean = true,
    useSystemTheme: Boolean = false,
    content: @Composable () -> Unit
) {
    val effectiveDark = if (useSystemTheme) isSystemInDarkTheme() else darkTheme
    val colorScheme = if (effectiveDark) DarkColorScheme else LightColorScheme
    val extendedColors = if (effectiveDark) {
        KagiExtendedColors(
            brass = BrassGold,
            brassBright = BrightBrass,
            brassDeep = DeepBrass,
            vermilion = VermilionSeal,
            jade = JadeUnlock,
            jadeContainer = JadeContainer,
            dialRingSurface = BrushedSlate,
            dialNotchLine = HairlineIndigo
        )
    } else {
        KagiExtendedColors(
            brass = BurnishedBrass,
            brassBright = BrassGold,
            brassDeep = Color(0xFF6B4810),
            vermilion = LightVermilion,
            jade = LightJade,
            jadeContainer = LightJadeContainer,
            dialRingSurface = Color(0xFF1F2738),
            dialNotchLine = Color(0xFF3E4B66)
        )
    }

    CompositionLocalProvider(LocalKagiColors provides extendedColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            shapes = AppShapes,
            content = content
        )
    }
}
