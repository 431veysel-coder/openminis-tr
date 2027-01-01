package com.openminis.app.screenuse.live

import android.content.Context
import com.openminis.app.MinisApp
import com.openminis.app.data.model.ProviderType
import com.openminis.app.data.model.hasImageInput
import com.openminis.app.data.model.hasAudioInput
import com.openminis.app.data.model.hasAudioOutput

/**
 * [T-canli-ekran-03-model] Sağlayıcıdan bağımsız canlı model kataloğu.
 *
 * Tüm etkin sağlayıcı örneklerinin (gizli olmayan) model girişlerini tek listede
 * toplar; her giriş için hat kararını [LiveCapabilityPolicy.decide] verir.
 * Gemini'ye özel bir filtre yoktur — kullanıcının eklediği her sağlayıcı
 * (Claude, OpenAI, xAI, OpenRouter, Kimi, NVIDIA…) listede görünür.
 */
object LiveModelCatalog {

    data class Entry(
        val providerInstanceId: String,
        val providerInstanceLabel: String,
        val providerType: String,
        val modelId: String,
        val displayName: String,
        val uuid: String,
        val lane: LiveLane,
        val laneLabel: String,
        val canHear: Boolean,
        val modelSpeaks: Boolean,
        val readsPixels: Boolean,
        val usableNative: Boolean,
        val usablePipeline: Boolean,
    )

    /** Etkin sağlayıcıların tüm görünür model girişleri (hat kararıyla). */
    fun list(ctx: Context): List<Entry> {
        val app = ctx.applicationContext as? MinisApp ?: return emptyList()
        val repo = app.providerRepositoryOrNull ?: return emptyList()
        val cfg = repo.config.value
        val enabled = cfg.instances.filter { it.isEnabled }.associateBy { it.id }
        val out = ArrayList<Entry>()
        for (e in cfg.modelEntries) {
            if (e.isHidden) continue
            val inst = enabled[e.providerInstanceId] ?: continue
            val m = e.model
            val ptype = providerKey(inst.providerType)
            val profile = LiveModelProfile(
                modelId = m.id,
                hasImageInput = m.hasImageInput,
                hasAudioInput = m.hasAudioInput,
                hasAudioOutput = m.hasAudioOutput,
                providerType = ptype,
            )
            val d = LiveCapabilityPolicy.decide(profile)
            out += Entry(
                providerInstanceId = inst.id,
                providerInstanceLabel = inst.label.ifBlank { inst.id },
                providerType = ptype,
                modelId = m.id,
                displayName = m.displayName.ifBlank { m.id },
                uuid = e.uuid,
                lane = d.lane,
                laneLabel = d.label(),
                canHear = d.canHear,
                modelSpeaks = d.modelSpeaks,
                readsPixels = d.readsPixels,
                usableNative = d.lane == LiveLane.NATIVE_REALTIME,
                usablePipeline = d.lane == LiveLane.PIPELINE || d.lane == LiveLane.TURN_BASED,
            )
        }
        // Sıra: kullanıcı seçimi → native → görüntülü pipeline → diğer pipeline → turn-based
        val pref = LiveInterventionPrefs.modelOverride(ctx).trim()
        return out.sortedWith(
            compareBy<Entry> { if (pref.isNotEmpty() && (it.uuid == pref || it.modelId == pref)) 0 else 1 }
                .thenBy { when (it.lane) { LiveLane.NATIVE_REALTIME -> 0; LiveLane.PIPELINE -> 1; else -> 2 } }
                .thenBy { if (it.readsPixels) 0 else 1 }
                .thenBy { it.displayName.lowercase() },
        )
    }

    /** Paket/providers JSON anahtarı: ProviderType → camelCase adı (ör. openAI, gemini). */
    fun providerKey(t: ProviderType): String = t.name

    /** Özet: kaç sağlayıcı örneği / kaç model / hangi hatlarda. */
    fun summary(ctx: Context): String {
        val list = list(ctx)
        if (list.isEmpty()) return "canlı için uygun model yok (Ayarlar → Sağlayıcılar)"
        val native = list.count { it.usableNative }
        val pipe = list.count { it.usablePipeline }
        val provs = list.map { it.providerInstanceLabel }.distinct().size
        return "$provs sağlayıcı · ${list.size} model · $native canlı · $pipe sesli hat"
    }
}
