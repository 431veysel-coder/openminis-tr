package com.openminis.app.ui.settings

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.material.icons.filled.Check
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openminis.app.R
import com.openminis.app.ui.theme.ThemeCatalog
import android.content.SharedPreferences

// [T-theme-catalog] Seçili tema stili (renk + köşe). ThemeCatalog id'lerinden biri.
const val KEY_THEME_STYLE = "theme_style"
fun getThemeStyle(context: Context): String =
    getAppearancePrefs(context).getString(KEY_THEME_STYLE, com.openminis.app.ui.theme.ThemeCatalog.DEFAULT_ID)
        ?: com.openminis.app.ui.theme.ThemeCatalog.DEFAULT_ID


/**
 * [T-theme-catalog] "Tema stili" seçici — renk paleti + köşe şekli.
 *
 * Görünüm modu (Sistem/Açık/Koyu) ile bağımsız çalışır: buradaki seçim hangi
 * paletin/köşelerin kullanılacağını, mod ise açık/koyu tercihini belirler.
 * Seçim `KEY_THEME_STYLE`'a yazılır, MainActivity'nin prefs dinleyicisi
 * anında yeniden çizer (uygulama yeniden başlatmaya gerek yok).
 */
@Composable
internal fun ThemeStyleSection(prefs: () -> SharedPreferences) {
    val context = LocalContext.current
    var current by androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf(getThemeStyle(context))
    }
    SettingsSection(
        header = stringResource(R.string.appearance_section_theme_style),
        footer = stringResource(R.string.appearance_theme_style_footer),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            ThemeCatalog.ALL.forEach { preset ->
                val selected = current == preset.id
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 3.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(
                            if (selected) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surfaceContainerHigh
                        )
                        .border(
                            1.dp,
                            if (selected) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                            RoundedCornerShape(14.dp),
                        )
                        .clickable {
                            current = preset.id
                            prefs().edit().putString(KEY_THEME_STYLE, preset.id).apply()
                        }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    // Renk noktası: açık + koyu iki yarı
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(preset.swatch),
                        contentAlignment = Alignment.BottomEnd,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(12.dp)
                                .clip(CircleShape)
                                .background(preset.dark.surface)
                                .border(1.dp, Color.White.copy(alpha = 0.5f), CircleShape)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = preset.label,
                            fontSize = 14.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = stringResource(
                                if (selected) R.string.appearance_theme_style_selected
                                else R.string.appearance_theme_style_tap
                            ),
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (selected) {
                        Icon(
                            imageVector = com.openminis.app.ui.theme.m3Icon(
                                androidx.compose.material.icons.Icons.Default.Check
                            ),
                            contentDescription = stringResource(R.string.appearance_theme_style_selected),
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }
}


/**
 * [T-theme-custom] Özel vurgu rengi seçici — tema stilinin üstüne biner.
 * Renk seçilince `ThemeCustomizer.KEY_ACCENT` yazılır; MainActivity prefs
 * dinleyicisi değişimi anında uygular (yeniden başlatma yok).
 */
@Composable
internal fun AccentColorSection(prefs: () -> SharedPreferences) {
    val context = LocalContext.current
    var current by androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf(com.openminis.app.ui.theme.ThemeCustomizer.accent(context))
    }
    SettingsSection(
        header = stringResource(R.string.appearance_section_accent),
        footer = stringResource(R.string.appearance_accent_footer),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            com.openminis.app.ui.theme.ThemeCustomizer.ACCENTS.forEach { (name, color) ->
                val selected = current == color
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(color)
                        .border(
                            width = if (selected) 2.5.dp else 1.dp,
                            color = if (selected) MaterialTheme.colorScheme.onSurface
                            else MaterialTheme.colorScheme.outlineVariant,
                            shape = CircleShape,
                        )
                        .clickable {
                            val next = if (selected) null else color
                            current = next
                            com.openminis.app.ui.theme.ThemeCustomizer.setAccent(context, next)
                        },
                )
            }
        }
    }
}
