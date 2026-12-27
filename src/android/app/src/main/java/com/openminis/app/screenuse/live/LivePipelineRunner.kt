package com.openminis.app.screenuse.live

import android.content.Context
import com.openminis.app.MinisApp
import com.openminis.app.data.model.LLMMessage
import com.openminis.app.data.model.ModelEntry
import com.openminis.app.data.model.ProviderInstance
import com.openminis.app.data.model.ThinkingLevel
import com.openminis.app.data.model.hasImageInput
import com.openminis.app.data.repository.ProviderRepository
import com.openminis.app.data.repository.requestCredential
import com.openminis.app.provider.ProviderFactory

/**
 * [T-live-intervention-pipeline] Görgülü model çözücüsü + tek tur isteği.
 *
 * Native Gemini Live faturalandırma ister; bunun yerine kullanıcının zaten
 * açık olan görgülü modeli (örn. evren üzerindeki `qwen3-vl-30b`) ile
 * "ekran karesi → model → kısa yanıt → seslendirme" hattı kurulur.
 */
object LivePipelineRunner {

    data class Choice(
        val entryUuid: String,
        val modelId: String,
        val displayName: String,
        val instanceId: String,
        val instanceLabel: String,
        val apiKey: String,
        val entry: ModelEntry,
        val instance: ProviderInstance,
    )

    /** Aday görgülü modeller: önce tercih (override), sonra qwen3-vl, sonra ilk görgülü. */
    fun resolve(context: Context, preferred: String = ""): Choice? {
        val app = context.applicationContext as? MinisApp ?: return null
        val repo = app.providerRepositoryOrNull ?: return null
        return resolve(repo, preferred)
    }

    fun resolve(repo: ProviderRepository, preferred: String): Choice? {
        val cfg = repo.config.value
        val enabled = cfg.instances.filter { it.isEnabled }.associateBy { it.id }
        val candidates = cfg.modelEntries
            .filter { !it.isHidden && enabled.containsKey(it.providerInstanceId) && it.model.hasImageInput }
        if (candidates.isEmpty()) return null
        val pref = preferred.trim()
        val ordered = buildList {
            if (pref.isNotEmpty()) {
                candidates.firstOrNull { it.uuid == pref || it.model.id == pref }?.let { add(it) }
            }
            candidates.filter { it.model.id.contains("qwen3-vl", ignoreCase = true) }.forEach { e ->
                if (none { it.uuid == e.uuid }) add(e)
            }
            candidates.forEach { e -> if (none { it.uuid == e.uuid }) add(e) }
        }
        for (e in ordered) {
            val inst = enabled[e.providerInstanceId] ?: continue
            val key = runCatching { repo.requestCredential(inst)?.first }.getOrNull().orEmpty()
            if (key.isBlank() && !inst.allowsEmptyAPIKey) continue
            return Choice(
                entryUuid = e.uuid,
                modelId = e.model.id,
                displayName = e.model.displayName.ifBlank { e.model.id },
                instanceId = inst.id,
                instanceLabel = inst.label.ifBlank { inst.id },
                apiKey = key,
                entry = e,
                instance = inst,
            )
        }
        return null
    }

    /**
     * Ekran karesi (+ isteğe bağlı kullanıcı sorusu) ile tek tur istek.
     * [snapshot] jpeg'i varsa görsel parça olarak eklenir, ağaç metni bağlam
     * olarak verilir. Dönen metin boşsa null.
     */
    suspend fun ask(
        context: Context,
        choice: Choice,
        snapshot: ScreenSnapshot?,
        userPrompt: String,
        systemPrompt: String,
        maxTokens: Int = 220,
    ): String? {
        // [T-live-intervention-pipeline] qwen3-vl gibi görgülü bir model katalogda
        // "image" kipliği olmadan da görünebilir; provider bu durumda görseli metin
        // taslağına çevirir. Model adı VL ise görsel kipliğini gönderimde zorlarız.
        val model = if (choice.entry.baseModel.hasImageInput) choice.entry.baseModel else {
            val mods = choice.entry.baseModel.inputModalities.orEmpty().toMutableList()
            if (mods.none { it.contains("image", ignoreCase = true) }) mods += "image"
            choice.entry.baseModel.copy(inputModalities = mods)
        }
        val provider = runCatching {
            ProviderFactory.create(choice.instance, choice.apiKey, model, context)
        }.getOrNull() ?: return null
        val parts = mutableListOf<LLMMessage.ImagePart>()
        snapshot?.jpeg?.let { parts += LLMMessage.ImagePart(data = it, mimeType = "image/jpeg") }
        val prompt = buildString {
            append(userPrompt.trim())
            val tree = snapshot?.treeText
            if (!tree.isNullOrBlank()) {
                append("\n\n[Ekran ağacı]\n")
                append(tree.take(1800))
            }
        }
        val msg = LLMMessage(
            role = LLMMessage.Role.USER,
            content = prompt,
            imageParts = parts,
        )
        val resp = runCatching {
            provider.sendMessage(
                messages = listOf(msg),
                systemPrompt = systemPrompt,
                maxTokens = maxTokens,
                temperature = 0.2,
                thinkingLevel = ThinkingLevel.OFF,
            )
        }.getOrNull()
        val text = resp?.text?.trim().orEmpty()
        return text.ifBlank { null }
    }

    /** Ekran izleme istemi: ekranda ne olduğunu kısa söyle + tek öneri. */
    val SCREEN_PROMPT: String =
        "Bu, kullanıcının Android ekranının anlık görüntüsü. " +
            "Ekranda ne olduğunu tek cümleyle söyle ve kullanıcıya tek, kısa, uygulanabilir bir öneri ver. " +
            "Cevabın en fazla 2 cümle olsun, Türkçe yaz. Görüntü anlamsız/boşsa 'Ekran okunamadı' de."
}
