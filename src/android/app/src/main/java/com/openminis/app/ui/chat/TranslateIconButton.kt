package com.openminis.app.ui.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Language
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openminis.app.R
import com.openminis.app.i18n.TranslationOutcome
import com.openminis.app.i18n.TranslationPrefs
import com.openminis.app.i18n.TranslationRunner
import com.openminis.app.ui.theme.m3Icon
import kotlinx.coroutines.launch

/**
 * [T-translate-icon] Küçük çeviri simgesi: herhangi bir metin bölümünün yanına
 * konur; dokununca [onClick] çağrılır. Derin düşünme bloğunda dil simgesi,
 * genel metin bloklarında [TranslatableTextBlock] ile aynı görsel dili
 * paylaşır ("başka dilde olan bölümü çevir").
 */
@Composable
internal fun TranslateIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    contentDescription: String = stringResource(R.string.translate_action),
) {
    Box(modifier = modifier.size(24.dp), contentAlignment = Alignment.Center) {
        IconButton(onClick = onClick, modifier = Modifier.size(24.dp)) {
            Icon(
                m3Icon(Icons.Filled.Language),
                contentDescription = contentDescription,
                modifier = Modifier.size(14.dp),
                tint = if (active) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
            )
        }
    }
}

/**
 * [T-translate-icon-general] Genel amaçlı çevrilebilir metin bloğu: metnin
 * yanında küçük dil simgesi durur; dokununca metni Ayarlar → Çeviri'de kayıtlı
 * dil ve modelle çevirir, simge etkinleşir; tekrar dokununca orijinale döner.
 * Çeviri bir kez yapılır ve blok yaşadıkça önbellekte kalır (metin aynıysa
 * yeniden istek atılmaz).
 */
@Composable
internal fun TranslatableTextBlock(
    text: String,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = 13.sp,
    lineHeight: TextUnit = 18.sp,
    color: Color = MaterialTheme.colorScheme.onSurface,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var translated by remember(text) { mutableStateOf<String?>(null) }
    var busy by remember(text) { mutableStateOf(false) }
    var showTranslated by remember(text) { mutableStateOf(false) }
    Row(modifier = modifier, verticalAlignment = Alignment.Top) {
        // [T-chat-bang-approved] was a forced non-null after a null check on a
        // delegated Compose state — snapshot the value into a local so the
        // check and the read agree.
        val shownTranslation = translated
        Text(
            text = if (showTranslated && shownTranslation != null) shownTranslation else text,
            fontSize = fontSize,
            lineHeight = lineHeight,
            color = color,
            modifier = Modifier.weight(1f),
        )
        if (text.isNotBlank()) {
            if (busy) {
                Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 1.5.dp)
                }
            } else {
                TranslateIconButton(
                    onClick = {
                        if (showTranslated) {
                            showTranslated = false
                            return@TranslateIconButton
                        }
                        if (translated != null) {
                            showTranslated = true
                            return@TranslateIconButton
                        }
                        val lang = TranslationPrefs.lang(context)
                        busy = true
                        scope.launch {
                            try {
                                when (val r = TranslationRunner.translate(context, text, lang)) {
                                    is TranslationOutcome.Text -> {
                                        translated = r.value
                                        showTranslated = true
                                    }
                                    is TranslationOutcome.Failed -> {
                                        android.widget.Toast.makeText(context, r.message, android.widget.Toast.LENGTH_LONG).show()
                                    }
                                }
                            } finally {
                                busy = false
                            }
                        }
                    },
                    modifier = Modifier.padding(start = 4.dp),
                    active = showTranslated,
                )
            }
        }
    }
}
