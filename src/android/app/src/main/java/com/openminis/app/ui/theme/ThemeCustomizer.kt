package com.openminis.app.ui.theme

import android.content.Context
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

/**
 * [T-theme-custom] Kullanıcının kendi vurgu rengini seçebildiği "özel palet" katmanı.
 *
 * Tema stilinin (ThemeCatalog) üstüne biner: seçilen vurgu rengi `primary`,
 * `primaryContainer`, `secondary` ve ilgili "on*" renklerini türetir; zemin
 * tonları tema stiline kalır. Seçim `appearance` tercih dosyasında
 * `custom_accent` (ARGB Int) olarak saklanır; `MinisTheme` her yeniden
 * çizimde okur ve MainActivity prefs dinleyicisi değişimi anında yayar.
 */
object ThemeCustomizer {
    const val KEY_ACCENT = "custom_accent"

    /** Seçicide sunulan hazır vurgu renkleri. */
    val ACCENTS: List<Pair<String, Color>> = listOf(
        "Teal" to Color(0xFF0E8C8C),
        "Mavi" to Color(0xFF2F5FE0),
        "Mor" to Color(0xFF7A4DFF),
        "Pembe" to Color(0xFFD94F8B),
        "Kırmızı" to Color(0xFFD94040),
        "Turuncu" to Color(0xFFE86A33),
        "Yeşil" to Color(0xFF2F7A3E),
        "Altın" to Color(0xFFB8860B),
    )

    fun accent(context: Context): Color? {
        val raw = context.applicationContext
            .getSharedPreferences(com.openminis.app.config.PREF_APPEARANCE, Context.MODE_PRIVATE)
            .getInt(KEY_ACCENT, 0)
        return if (raw == 0) null else Color(raw)
    }

    fun setAccent(context: Context, color: Color?) {
        val prefs = context.applicationContext
            .getSharedPreferences(com.openminis.app.config.PREF_APPEARANCE, Context.MODE_PRIVATE)
        if (color == null) prefs.edit().remove(KEY_ACCENT).apply()
        else prefs.edit().putInt(KEY_ACCENT, color.toArgbInt()).apply()
    }

    private fun Color.toArgbInt(): Int =
        android.graphics.Color.argb(255, (red * 255).toInt(), (green * 255).toInt(), (blue * 255).toInt())

    /** Vurgu rengini şemaya uygular (açık/koyu moda göre tonlar türetilir). */
    fun applyTo(scheme: ColorScheme, dark: Boolean, accent: Color): ColorScheme {
        val surface = scheme.surface
        val onAccent = if (dark) Color(0xFF0A1A1A) else Color.White
        val container = if (dark) lerp(accent, Color.Black, 0.55f) else lerp(accent, Color.White, 0.78f)
        val onContainer = if (dark) lerp(accent, Color.White, 0.80f) else lerp(accent, Color.Black, 0.55f)
        return scheme.copy(
            primary = accent,
            onPrimary = onAccent,
            primaryContainer = container,
            onPrimaryContainer = onContainer,
            secondary = lerp(accent, scheme.onSurfaceVariant, 0.45f),
            secondaryContainer = lerp(container, surface, 0.35f),
            tertiary = lerp(accent, scheme.tertiary, 0.5f),
        )
    }
}
