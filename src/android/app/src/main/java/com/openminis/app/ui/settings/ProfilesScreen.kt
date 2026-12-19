package com.openminis.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openminis.app.R
import com.openminis.app.agent.ProfileStore

/**
 * [T-profiles] Çoklu profil ekranı: her profil bir kimlik paketidir
 * (SOUL.md + rol/ekip model atamaları). Bir profle dokununca aktif olur;
 * mevcut durum profilin kendi klasörüne kaydedilir, hedefin kimliği uygulanır.
 */
@Composable
internal fun ProfilesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var profiles by remember { mutableStateOf<List<ProfileStore.Profile>>(emptyList()) }
    var showNew by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var refresh by remember { mutableStateOf(0) }

    LaunchedEffect(refresh) {
        ProfileStore.ensureInitialized(context)
        profiles = ProfileStore.list(context)
    }

    SettingsScaffold(title = stringResource(R.string.profiles_title), onBack = onBack) {
        SettingsSection(
            header = stringResource(R.string.profiles_title),
            footer = stringResource(R.string.settings_profiles_subtitle),
        ) {
            if (profiles.isEmpty()) {
                Text(
                    "Henüz profil yok.",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }
            profiles.forEachIndexed { i, p ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            if (p.active) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surfaceContainerHigh,
                        )
                        .clickable {
                            if (!p.active) {
                                ProfileStore.switchTo(context, p.id)
                                refresh++
                            }
                        }
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = p.name,
                            fontSize = 15.sp,
                            fontWeight = if (p.active) FontWeight.SemiBold else FontWeight.Normal,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = if (p.active) "Aktif · dokunulmaz" else "Geçmek için dokun",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (!p.active) {
                        TextButton(onClick = {
                            if (ProfileStore.delete(context, p.id)) refresh++
                        }) {
                            Text("Sil", color = MaterialTheme.colorScheme.error)
                        }
                    } else {
                        Text(
                            text = "✓ Aktif",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.width(4.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                    .clickable { newName = ""; showNew = true }
                    .padding(horizontal = 12.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "＋ Yeni profil (mevcut kimlikten kopyala)",
                    fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }

    if (showNew) {
        AlertDialog(
            onDismissRequest = { showNew = false },
            title = { Text("Yeni profil") },
            text = {
                OutlinedTextField(
                    value = newName,
                    onValueChange = { newName = it },
                    singleLine = true,
                    label = { Text("Profil adı") },
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = newName.isNotBlank(),
                    onClick = {
                        ProfileStore.saveActive(context)
                        val created = ProfileStore.create(context, newName.trim())
                        ProfileStore.switchTo(context, created.id)
                        showNew = false
                        refresh++
                    },
                ) { Text("Oluştur") }
            },
            dismissButton = {
                TextButton(onClick = { showNew = false }) { Text("İptal") }
            },
        )
    }
}
