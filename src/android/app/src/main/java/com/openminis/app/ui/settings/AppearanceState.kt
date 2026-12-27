package com.openminis.app.ui.settings

import android.content.SharedPreferences
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.openminis.app.ui.theme.ThemeCatalog
import com.openminis.app.ui.theme.ThemeCustomizer

/**
 * [T-appearance-state] The appearance prefs the root setContent needs
 * (theme mode, theme style, app font base, dynamic color + accent tick),
 * moved out of MainActivity so the composition root keeps its line ceiling
 * and stays inside the UI-layer import budget.
 */
data class AppearanceState(
    val themeMode: Int,
    val themeStyle: String,
    val appBaseLevel: Int,
    val dynamicColor: Boolean,
    val accentTick: Int,
)

/**
 * Observes the appearance SharedPreferences and recomposes the caller when
 * any of the four prefs (or the custom accent) changes.
 */
@Composable
fun rememberAppearanceState(onKeepScreenAwakeChanged: () -> Unit): AppearanceState {
    val context = LocalContext.current
    val prefs = remember { getAppearancePrefs(context) }
    var themeMode by remember { mutableIntStateOf(prefs.getInt(KEY_THEME_MODE, 0)) }
    var themeStyle by remember { mutableStateOf(getThemeStyle(context)) }
    var accentTick by remember { mutableIntStateOf(0) }
    var appBaseLevel by remember { mutableIntStateOf(prefs.getInt(KEY_FONT_APP_BASE, 0)) }
    var dynamicColor by remember { mutableStateOf(prefs.getBoolean(KEY_DYNAMIC_COLOR, false)) }

    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { sp, key ->
            when (key) {
                KEY_THEME_MODE -> themeMode = sp.getInt(KEY_THEME_MODE, 0)
                KEY_THEME_STYLE -> themeStyle = sp.getString(KEY_THEME_STYLE, null) ?: ThemeCatalog.DEFAULT_ID
                ThemeCustomizer.KEY_ACCENT -> accentTick++
                KEY_FONT_APP_BASE -> appBaseLevel = sp.getInt(KEY_FONT_APP_BASE, 0)
                KEY_DYNAMIC_COLOR -> dynamicColor = sp.getBoolean(KEY_DYNAMIC_COLOR, false)
                KEY_KEEP_SCREEN_AWAKE -> onKeepScreenAwakeChanged()
            }
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return AppearanceState(themeMode, themeStyle, appBaseLevel, dynamicColor, accentTick)
}
