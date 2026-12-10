package de.cubicmeta.mon.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import de.cubicmeta.mon.ThemeMode

/** cubic mon brand colors. */
object Brand {
    val TealLight = Color(0xFF52F0D2)
    /** Darker than the logo's teal so text on light backgrounds stays readable. */
    val TealText = Color(0xFF007A6C)
    val Graphite = Color(0xFF3A4042)
    val GraphiteLight = Color(0xFF505759)
    val Ink = Color(0xFF202828)
}

// Fixed brand colors instead of dynamic (wallpaper) colors, so the app always looks like cubic mon.
private val LightColors = lightColorScheme(
    primary = Brand.TealText,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFC4F5E9),
    onPrimaryContainer = Color(0xFF00382D),
    secondary = Brand.Graphite,
    onSecondary = Color.White,
    // Selected chips and segmented buttons use the secondary container: keep them on brand.
    secondaryContainer = Color(0xFFC4F5E9),
    onSecondaryContainer = Color(0xFF00382D),
    tertiary = Brand.GraphiteLight,
    onTertiary = Color.White,
    background = Color(0xFFFAFAFA),
    onBackground = Brand.Ink,
    surface = Color(0xFFFAFAFA),
    onSurface = Brand.Ink,
    surfaceVariant = Color(0xFFEDEFEE),
    onSurfaceVariant = Color(0xFF5A5F5D),
    surfaceContainer = Color(0xFFF0F2F1),
    surfaceContainerHighest = Color(0xFFE6E9E8),
    outline = Color(0xFFB4B9B7),
)

private val DarkColors = darkColorScheme(
    primary = Brand.TealLight,
    onPrimary = Color(0xFF00382D),
    primaryContainer = Color(0xFF00513F),
    onPrimaryContainer = Color(0xFFC4F5E9),
    secondary = Color(0xFFC8C8C8),
    onSecondary = Brand.Ink,
    secondaryContainer = Color(0xFF00513F),
    onSecondaryContainer = Color(0xFFC4F5E9),
    tertiary = Color(0xFFBDBDBD),
    onTertiary = Brand.Ink,
    background = Color(0xFF161717),
    onBackground = Color(0xFFE6E6E6),
    surface = Color(0xFF161717),
    onSurface = Color(0xFFE6E6E6),
    surfaceVariant = Color(0xFF2A2C2B),
    onSurfaceVariant = Color(0xFFB9BDBB),
    surfaceContainer = Color(0xFF1F2120),
    surfaceContainerHighest = Color(0xFF2E3130),
    outline = Color(0xFF6B706E),
)

/**
 * One color per memory band, stacked bottom-up in this order. A tonal set from the cubic meta
 * palette: graphite for the kernel, the slate and the two blues around the main teal for the
 * process memory, and the soft peach for the cache that is as good as free. The neighbours were
 * checked for colorblind-safe separation in both modes (worst adjacent pair ΔE 15 light / 17
 * dark); "free" is a neutral surface tone, since it is the absence of use rather than a category.
 */
@Immutable
data class MemoryBandColors(
    val kernel: Color,
    val other: Color,
    val apps: Color,
    val mapped: Color,
    val cache: Color,
    val free: Color,
    /** The "used in this view" line drawn over the bands. */
    val usedLine: Color,
)

private val LightBands = MemoryBandColors(
    kernel = Brand.Graphite,
    other = Color(0xFF3B7080),
    apps = Color(0xFF29E2BE),
    mapped = Color(0xFF1A659E),
    cache = Color(0xFFF7C59F),
    free = Color(0xFFD3D8D6),
    usedLine = Brand.Ink,
)

// Graphite and the blue are stepped lighter so they stay apart from the slate and the surface.
private val DarkBands = MemoryBandColors(
    kernel = Color(0xFF9AA1A3),
    other = Color(0xFF3B7080),
    apps = Color(0xFF29E2BE),
    mapped = Color(0xFF2B7FBF),
    cache = Color(0xFFF7C59F),
    free = Color(0xFF3C403F),
    usedLine = Color(0xFFF2F2F2),
)

val LocalMemoryBandColors = staticCompositionLocalOf { LightBands }

/** Line colours for the series charts, by index within a chart: teal, blue, orange, slate. */
@Immutable
data class ChartColors(val series: List<Color>)

private val LightChart = ChartColors(listOf(Brand.TealText, Color(0xFF1A659E), Color(0xFFD9822B), Color(0xFF3B7080)))
private val DarkChart = ChartColors(listOf(Brand.TealLight, Color(0xFF5AA9E6), Color(0xFFF7C59F), Color(0xFF7FB8C8)))

val LocalChartColors = staticCompositionLocalOf { LightChart }

/** Whether [mode] means dark colours right now; [ThemeMode.SYSTEM] follows the system setting. */
@Composable
fun ThemeMode.isDark(): Boolean = when (this) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

@Composable
fun MonTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalMemoryBandColors provides if (dark) DarkBands else LightBands,
        LocalChartColors provides if (dark) DarkChart else LightChart,
    ) {
        MaterialTheme(colorScheme = if (dark) DarkColors else LightColors, content = content)
    }
}
