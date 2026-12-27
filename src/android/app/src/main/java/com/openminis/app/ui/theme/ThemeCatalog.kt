package com.openminis.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * [T-theme-catalog] Uygulamanın seçilebilir tema kataloğu.
 *
 * "Tema" burada iki şeyi birden değiştirir: renk şeması (açık/koyu) ve köşe
 * yuvarlaklığı (shapes). "Görünüm modu" (Sistem/Açık/Koyu) tema stilinden
 * bağımsızdır — ikisi çapraz çalışır: her stilin bir açık ve bir koyu paleti
 * vardır. Duvar kağıdı (Monet) açıkken renkler sistem şemasından gelir, stil
 * yine de shapes'i etkiler.
 *
 * Kimlik `AppearanceScreen.KEY_THEME_STYLE` ("style_teal" varsayılan) olarak
 * saklanır; `MinisTheme(themeId = ...)` okur.
 */
data class ThemePreset(
    val id: String,
    /** Tema seçicide gösterilecek ad (TR). */
    val label: String,
    /** Seçicide renk noktası için birincil renk ipucu. */
    val swatch: Color,
    val light: ColorScheme,
    val dark: ColorScheme,
    val shapes: Shapes,
)

private val SoftShapes = Shapes(
    extraSmall = RoundedCornerShape(12.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

private val CrispShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(20.dp),
)

/** Bir renk şeması iskeleti — tüm yüzey/çizgi slotlarını verilen tonlardan türetir. */
private fun lightScheme(
    primary: Color, onPrimary: Color, primaryContainer: Color, onPrimaryContainer: Color,
    secondary: Color, secondaryContainer: Color, secondary2: Color, secondaryContainer2: Color,
    tertiary: Color, tertiaryContainer: Color, tertiary2: Color, tertiaryContainer2: Color,
    background: Color, onBackground: Color, surface: Color, onSurface: Color,
    surfaceVariant: Color, onSurfaceVariant: Color, outline: Color,
    containerLow: Color, container: Color, containerHigh: Color,
): ColorScheme = lightColorScheme(
    primary = primary, onPrimary = onPrimary,
    primaryContainer = primaryContainer, onPrimaryContainer = onPrimaryContainer,
    secondary = secondary, onSecondary = Color.White,
    secondaryContainer = secondaryContainer, onSecondaryContainer = secondary2,
    tertiary = secondary2, onTertiary = Color.White,
    tertiaryContainer = secondaryContainer2, onTertiaryContainer = tertiary2,
    background = background, onBackground = onBackground,
    surface = surface, onSurface = onSurface,
    surfaceVariant = surfaceVariant, onSurfaceVariant = onSurfaceVariant,
    surfaceContainerLowest = background,
    surfaceContainerLow = containerLow,
    surfaceContainer = container,
    surfaceContainerHigh = containerHigh,
    surfaceContainerHighest = containerHigh,
    outline = outline, outlineVariant = outline,
)

private fun darkScheme(
    primary: Color, onPrimary: Color, primaryContainer: Color, onPrimaryContainer: Color,
    secondary: Color, secondaryContainer: Color, secondary2: Color, secondaryContainer2: Color,
    tertiary: Color, tertiaryContainer: Color, tertiary2: Color, tertiaryContainer2: Color,
    background: Color, onBackground: Color, surface: Color, onSurface: Color,
    surfaceVariant: Color, onSurfaceVariant: Color, outline: Color,
    containerLow: Color, container: Color, containerHigh: Color,
): ColorScheme = darkColorScheme(
    primary = primary, onPrimary = onPrimary,
    primaryContainer = primaryContainer, onPrimaryContainer = onPrimaryContainer,
    secondary = secondary, onSecondary = Color.Black,
    secondaryContainer = secondaryContainer, onSecondaryContainer = secondary2,
    tertiary = secondary2, onTertiary = Color.Black,
    tertiaryContainer = secondaryContainer2, onTertiaryContainer = tertiary2,
    background = background, onBackground = onBackground,
    surface = surface, onSurface = onSurface,
    surfaceVariant = surfaceVariant, onSurfaceVariant = onSurfaceVariant,
    surfaceContainerLowest = background,
    surfaceContainerLow = containerLow,
    surfaceContainer = container,
    surfaceContainerHigh = containerHigh,
    surfaceContainerHighest = containerHigh,
    outline = outline, outlineVariant = outline,
)

object ThemeCatalog {
    const val DEFAULT_ID = "teal"

    /** Teal (varsayılan, mevcut Minis görünümü) — Theme.kt paletinden türetilir. */
    val TEAL = ThemePreset(
        id = "teal",
        label = "Teal (Minis)",
        swatch = Color(0xFF0E8C8C),
        light = lightScheme(
            primary = Color(0xFF0E8C8C), onPrimary = Color.White,
            primaryContainer = Color(0xFFB6EFEF), onPrimaryContainer = Color(0xFF003838),
            secondary = Color(0xFF4C6A6A), secondaryContainer = Color(0xFFCFEBEB),
            secondary2 = Color(0xFF2E5A5A), secondaryContainer2 = Color(0xFFD5E8E8),
            tertiary = Color(0xFF2E5A5A), tertiaryContainer = Color(0xFFD5E8E8),
            tertiary2 = Color(0xFF0E3A3A), tertiaryContainer2 = Color(0xFFE0F0F0),
            background = Color(0xFFF6F8F8), onBackground = Color(0xFF101414),
            surface = Color.White, onSurface = Color(0xFF101414),
            surfaceVariant = Color(0xFFEDF2F2), onSurfaceVariant = Color(0xFF4A5555),
            outline = Color(0xFF8A9898),
            containerLow = Color(0xFFFFFFFF), container = Color(0xFFFFFFFF), containerHigh = Color(0xFFF7F7FA),
        ),
        dark = darkScheme(
            primary = Color(0xFF7AD8D8), onPrimary = Color(0xFF003838),
            primaryContainer = Color(0xFF0B4A4A), onPrimaryContainer = Color(0xFFB6EFEF),
            secondary = Color(0xFFA8C8C8), secondaryContainer = Color(0xFF244040),
            secondary2 = Color(0xFF9FD0D0), secondaryContainer2 = Color(0xFF254444),
            tertiary = Color(0xFF9FD0D0), tertiaryContainer = Color(0xFF254444),
            tertiary2 = Color(0xFFC2E8E8), tertiaryContainer2 = Color(0xFF183838),
            background = Color(0xFF0E1212), onBackground = Color(0xFFE2E6E6),
            surface = Color(0xFF121616), onSurface = Color(0xFFE2E6E6),
            surfaceVariant = Color(0xFF1F2626), onSurfaceVariant = Color(0xFFB0BCBC),
            outline = Color(0xFF6C7A7A),
            containerLow = Color(0xFF1C1C1E), container = Color(0xFF1C1C1E), containerHigh = Color(0xFF2C2C2E),
        ),
        shapes = SoftShapes,
    )

    /** Gece Mavisi — mavi tonlu, sakin. */
    val MIDNIGHT = ThemePreset(
        id = "midnight",
        label = "Gece Mavisi",
        swatch = Color(0xFF3D6BFF),
        light = lightScheme(
            primary = Color(0xFF2F5FE0), onPrimary = Color.White,
            primaryContainer = Color(0xFFDCE3FF), onPrimaryContainer = Color(0xFF0A1E5C),
            secondary = Color(0xFF5A6890), secondaryContainer = Color(0xFFDDE4F8),
            secondary2 = Color(0xFF3E4C7A), secondaryContainer2 = Color(0xFFDCE5FA),
            tertiary = Color(0xFF3E4C7A), tertiaryContainer = Color(0xFFDCE5FA),
            tertiary2 = Color(0xFF1B2A55), tertiaryContainer2 = Color(0xFFE4EAFB),
            background = Color(0xFFF5F6FB), onBackground = Color(0xFF11141C),
            surface = Color.White, onSurface = Color(0xFF11141C),
            surfaceVariant = Color(0xFFEAF0FA), onSurfaceVariant = Color(0xFF4B5468),
            outline = Color(0xFF8892AA),
            containerLow = Color(0xFFFFFFFF), container = Color(0xFFFFFFFF), containerHigh = Color(0xFFF2F4FA),
        ),
        dark = darkScheme(
            primary = Color(0xFF9DB4FF), onPrimary = Color(0xFF0A1E5C),
            primaryContainer = Color(0xFF1B2D6B), onPrimaryContainer = Color(0xFFDCE3FF),
            secondary = Color(0xFFB0BCE0), secondaryContainer = Color(0xFF28345A),
            secondary2 = Color(0xFFA8B8F0), secondaryContainer2 = Color(0xFF2A3760),
            tertiary = Color(0xFFA8B8F0), tertiaryContainer = Color(0xFF2A3760),
            tertiary2 = Color(0xFFC8D4FF), tertiaryContainer2 = Color(0xFF1C2850),
            background = Color(0xFF0C1018), onBackground = Color(0xFFE2E6F2),
            surface = Color(0xFF131826), onSurface = Color(0xFFE2E6F2),
            surfaceVariant = Color(0xFF1F2740), onSurfaceVariant = Color(0xFFB0B9D0),
            outline = Color(0xFF6C768E),
            containerLow = Color(0xFF141A28), container = Color(0xFF141A28), containerHigh = Color(0xFF232B40),
        ),
        shapes = CrispShapes,
    )

    /** Gün Batımı — turuncu/mercan sıcak tema. */
    val SUNSET = ThemePreset(
        id = "sunset",
        label = "Gün Batımı",
        swatch = Color(0xFFE86A33),
        light = lightScheme(
            primary = Color(0xFFD9562B), onPrimary = Color.White,
            primaryContainer = Color(0xFFFFDDD1), onPrimaryContainer = Color(0xFF4A1403),
            secondary = Color(0xFF7A5A4A), secondaryContainer = Color(0xFFF7E0D4),
            secondary2 = Color(0xFF8A4A2A), secondaryContainer2 = Color(0xFFF8E3D6),
            tertiary = Color(0xFF8A4A2A), tertiaryContainer = Color(0xFFF8E3D6),
            tertiary2 = Color(0xFF5A2A14), tertiaryContainer2 = Color(0xFFFCEBE2),
            background = Color(0xFFFDF7F2), onBackground = Color(0xFF1C1310),
            surface = Color.White, onSurface = Color(0xFF1C1310),
            surfaceVariant = Color(0xFFF8EEE7), onSurfaceVariant = Color(0xFF5A4A42),
            outline = Color(0xFFA09088),
            containerLow = Color(0xFFFFFFFF), container = Color(0xFFFFFFFF), containerHigh = Color(0xFFFAF2EC),
        ),
        dark = darkScheme(
            primary = Color(0xFFFFB08A), onPrimary = Color(0xFF5A1C08),
            primaryContainer = Color(0xFF6E2A12), onPrimaryContainer = Color(0xFFFFDDD1),
            secondary = Color(0xFFD8B8A4), secondaryContainer = Color(0xFF4A3428),
            secondary2 = Color(0xFFE8B49A), secondaryContainer2 = Color(0xFF4E372B),
            tertiary = Color(0xFFE8B49A), tertiaryContainer = Color(0xFF4E372B),
            tertiary2 = Color(0xFFFFD4BE), tertiaryContainer2 = Color(0xFF3A2418),
            background = Color(0xFF16100D), onBackground = Color(0xFFF2E6E0),
            surface = Color(0xFF1E1612), onSurface = Color(0xFFF2E6E0),
            surfaceVariant = Color(0xFF2E231D), onSurfaceVariant = Color(0xFFD0C0B6),
            outline = Color(0xFF8E7C72),
            containerLow = Color(0xFF211814), container = Color(0xFF211814), containerHigh = Color(0xFF33261F),
        ),
        shapes = SoftShapes,
    )

    /** Orman — yeşil tonlu, doğal. */
    val FOREST = ThemePreset(
        id = "forest",
        label = "Orman",
        swatch = Color(0xFF2E7D32),
        light = lightScheme(
            primary = Color(0xFF2F7A3E), onPrimary = Color.White,
            primaryContainer = Color(0xFFC8F0CE), onPrimaryContainer = Color(0xFF0B2E14),
            secondary = Color(0xFF55705A), secondaryContainer = Color(0xFFD7EBD9),
            secondary2 = Color(0xFF3D6A48), secondaryContainer2 = Color(0xFFD5EBD9),
            tertiary = Color(0xFF3D6A48), tertiaryContainer = Color(0xFFD5EBD9),
            tertiary2 = Color(0xFF1E4630), tertiaryContainer2 = Color(0xFFE0F2E4),
            background = Color(0xFFF4F9F4), onBackground = Color(0xFF0F1A12),
            surface = Color.White, onSurface = Color(0xFF0F1A12),
            surfaceVariant = Color(0xFFE8F1E9), onSurfaceVariant = Color(0xFF48564B),
            outline = Color(0xFF86968A),
            containerLow = Color(0xFFFFFFFF), container = Color(0xFFFFFFFF), containerHigh = Color(0xFFF2F7F2),
        ),
        dark = darkScheme(
            primary = Color(0xFF8AD896), onPrimary = Color(0xFF0B3A18),
            primaryContainer = Color(0xFF1B4A26), onPrimaryContainer = Color(0xFFC8F0CE),
            secondary = Color(0xFFB0C8B4), secondaryContainer = Color(0xFF294430),
            secondary2 = Color(0xFFA2D4AC), secondaryContainer2 = Color(0xFF2C4832),
            tertiary = Color(0xFFA2D4AC), tertiaryContainer = Color(0xFF2C4832),
            tertiary2 = Color(0xFFC2E8C8), tertiaryContainer2 = Color(0xFF1E3D27),
            background = Color(0xFF0C130E), onBackground = Color(0xFFE0EAE2),
            surface = Color(0xFF121A14), onSurface = Color(0xFFE0EAE2),
            surfaceVariant = Color(0xFF1E2A21), onSurfaceVariant = Color(0xFFB0C0B4),
            outline = Color(0xFF6E8072),
            containerLow = Color(0xFF151E18), container = Color(0xFF151E18), containerHigh = Color(0xFF243129),
        ),
        shapes = SoftShapes,
    )

    /** Gece Siyahı — saf siyah, OLED dostu, keskin köşeler. */
    val OLED = ThemePreset(
        id = "oled",
        label = "Gece Siyahı (OLED)",
        swatch = Color(0xFF101010),
        light = lightScheme(
            primary = Color(0xFF1F1F1F), onPrimary = Color.White,
            primaryContainer = Color(0xFFE6E6E6), onPrimaryContainer = Color(0xFF111111),
            secondary = Color(0xFF5A5A5A), secondaryContainer = Color(0xFFE8E8E8),
            secondary2 = Color(0xFF3A3A3A), secondaryContainer2 = Color(0xFFE6E6E6),
            tertiary = Color(0xFF3A3A3A), tertiaryContainer = Color(0xFFE6E6E6),
            tertiary2 = Color(0xFF222222), tertiaryContainer2 = Color(0xFFECECEC),
            background = Color(0xFFFAFAFA), onBackground = Color(0xFF101010),
            surface = Color.White, onSurface = Color(0xFF101010),
            surfaceVariant = Color(0xFFF0F0F0), onSurfaceVariant = Color(0xFF4A4A4A),
            outline = Color(0xFF8A8A8A),
            containerLow = Color(0xFFFFFFFF), container = Color(0xFFFFFFFF), containerHigh = Color(0xFFF4F4F4),
        ),
        dark = darkScheme(
            primary = Color(0xFFE8E8E8), onPrimary = Color(0xFF101010),
            primaryContainer = Color(0xFF2A2A2A), onPrimaryContainer = Color(0xFFEDEDED),
            secondary = Color(0xFFB8B8B8), secondaryContainer = Color(0xFF1E1E1E),
            secondary2 = Color(0xFFCFCFCF), secondaryContainer2 = Color(0xFF202020),
            tertiary = Color(0xFFCFCFCF), tertiaryContainer = Color(0xFF202020),
            tertiary2 = Color(0xFFE8E8E8), tertiaryContainer2 = Color(0xFF181818),
            background = Color(0xFF000000), onBackground = Color(0xFFF0F0F0),
            surface = Color(0xFF000000), onSurface = Color(0xFFF0F0F0),
            surfaceVariant = Color(0xFF121212), onSurfaceVariant = Color(0xFFB8B8B8),
            outline = Color(0xFF6A6A6A),
            containerLow = Color(0xFF0A0A0A), container = Color(0xFF0A0A0A), containerHigh = Color(0xFF1A1A1A),
        ),
        shapes = CrispShapes,
    )

    val ALL: List<ThemePreset> = listOf(TEAL, MIDNIGHT, SUNSET, FOREST, OLED)

    fun byId(id: String?): ThemePreset = ALL.firstOrNull { it.id == id } ?: TEAL
}
