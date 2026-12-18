package com.openminis.app.ui.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import com.openminis.app.R
import com.openminis.app.data.model.ModelEntry
import com.openminis.app.data.model.ProviderInstance

/**
 * [T-role-model-assignment] Üye / ekip modeli ataması bölümü.
 *
 * Kategori (ekip) adına bir model kaydı atanır; o ekipten çağrılan her rol
 * (ve üye) slot havuzu yerine bu modeli kullanır. Kayıt kimliği uuid olduğundan
 * aynı adlı modelin farklı anahtarlardaki kopyaları karışmaz: seçenek etiketi
 * "model adı · sağlayıcı örneği (anahtar) adı" biçimindedir.
 * MultiAgentSettingsScreen'den çıkarıldı (dosya satır tavanı).
 */
@Composable
internal fun RoleModelAssignmentSection(
    roleModels: Map<String, String>,
    candidates: List<ModelEntry>,
    instancesById: Map<String, ProviderInstance>,
    maxConcurrent: Int,
    onAssign: (team: String, entryId: String) -> Unit,
    providerCaps: Map<String, Int> = emptyMap(),
    onProviderCap: (providerId: String, cap: Int) -> Unit = { _, _ -> },
) {
    var pickTeam by remember { mutableStateOf<String?>(null) }
    val teamNames = com.openminis.app.tools.CollabRoles.categoryNames().filter { it != "Özel Roller" }
    SettingsSection(
        header = stringResource(R.string.settings_multi_agent_section_models),
        footer = stringResource(R.string.settings_multi_agent_footer_models, maxConcurrent),
    ) {
        teamNames.forEachIndexed { i, team ->
            val assigned = roleModels[team.lowercase()]?.let { id -> candidates.find { it.id == id } }
            Box {
                SettingsValueRow(
                    title = team,
                    value = assigned?.let { roleModelOptionLabel(it, instancesById) }
                        ?: stringResource(R.string.settings_multi_agent_slot_main),
                    onClick = if (candidates.isEmpty()) null else ({ pickTeam = team }),
                    showDivider = i < teamNames.lastIndex,
                )
                DropdownMenu(expanded = pickTeam == team, onDismissRequest = { pickTeam = null }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.settings_multi_agent_slot_main)) },
                        onClick = {
                            onAssign(team, "")
                            pickTeam = null
                        },
                    )
                    candidates.forEach { entry ->
                        DropdownMenuItem(
                            text = { Text(roleModelOptionLabel(entry, instancesById)) },
                            onClick = {
                                onAssign(team, entry.id)
                                pickTeam = null
                            },
                        )
                    }
                }
            }
        }
        // [T-provider-concurrency] Sağlayıcı örneği (anahtar) başına eşzamanlı
        // lane sınırı. Aynı sağlayıcıya ait 3 anahtar 3 ayrı örnektir: biri
        // doyunca diğerleri kullanılmaya devam eder. "—" = genel sınır.
        val capCycle = listOf(1, 2, 3, 4, 8, 0)
        val enabledInstances = instancesById.values.filter { it.isEnabled }
        enabledInstances.forEachIndexed { i, inst ->
            val cap = providerCaps[inst.id] ?: 0
            val label = inst.label.ifBlank { inst.id.take(8) }
            SettingsValueRow(
                title = label,
                value = if (cap > 0) "$cap" else "—",
                showDivider = i < enabledInstances.lastIndex,
                onClick = {
                    val next = capCycle[(capCycle.indexOf(cap).let { if (it < 0) 0 else it } + 1) % capCycle.size]
                    onProviderCap(inst.id, next)
                },
            )
        }
    }
}

/** Model adı · sağlayıcı örneği (anahtar) adı — aynı adlı kopyaları ayırt eder. */
private fun roleModelOptionLabel(
    entry: ModelEntry,
    instancesById: Map<String, ProviderInstance>,
): String = buildString {
    append(entry.model.displayName)
    instancesById[entry.providerInstanceId]?.label?.takeIf { it.isNotBlank() }?.let {
        append(" · ").append(it)
    }
}
