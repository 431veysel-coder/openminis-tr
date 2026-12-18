package com.openminis.app.ui.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Language
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.openminis.app.R
import com.openminis.app.ui.theme.m3Icon

/**
 * [T-translate-icon] Küçük çeviri simgesi: herhangi bir metin bölümünün yanına
 * konur; dokununca [onClick] çağrılır. Derin düşünme bloğunda dil simgesi,
 * genel metin bloklarında [AssistantTranslateButton] ile aynı görsel dili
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
