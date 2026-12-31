package com.openminis.app.tools

import android.content.Context
import com.openminis.app.data.model.AgentToolDefinition
import com.openminis.app.data.model.AgentToolParam
import com.openminis.app.data.model.ModelEntry
import com.openminis.app.data.model.hasAudioInput
import com.openminis.app.data.model.hasAudioOutput
import com.openminis.app.data.model.hasImageInput
import com.openminis.app.screenuse.live.LiveCapabilityPolicy
import com.openminis.app.screenuse.live.LiveInterventionEngine
import com.openminis.app.screenuse.live.LiveModelProfile
import org.json.JSONObject

/**
 * [T-live-intervention-v2] `live_intervention` aracı — kullanıcı/ajan canlı
 * müdahale oturumunu buradan yönetir.
 *
 *   - `start`  : Gemini Live oturumunu açar (ekran kareleri + mikrofon).
 *   - `stop`   : kapatır.
 *   - `status` : durum (faz, model, gönderilen kare sayısı, son cümle).
 *   - `say`    : modele metinle talimat/bağlam verir.
 *   - `pause` / `resume` : kullanıcı araya girdi → bekle / devam.
 *   - `lanes`  : seçili modelin hangi hatta düşeceğini açıklar.
 */
object LiveInterventionTool {
    const val NAME = "live_intervention"

    fun definition(): AgentToolDefinition = AgentToolDefinition(
        name = NAME,
        description = "Canlı müdahale oturumu (gerçek zamanlı ekran + ses): " +
            "action=start → Gemini Live oturumunu açar (ekran kareleri + mikrofon + sesli yanıt), " +
            "action=stop → kapatır, action=status → durum, action=say → modele metinle araya gir (text zorunlu), " +
            "action=pause/resume → kullanıcı araya girdiğinde bekle/devam, " +
            "action=lanes → seçili modelin hangi canlı hatta düşeceğini ve neden hazır olmadığını söyler. " +
            "Kullanıcı Ayarlar → Arka plan → 'Canlı müdahale' anahtarını AÇMADAN oturum başlamaz (izin duvarı). " +
            "Çalışırken kalıcı bildirim + Durdur düğmesi görünür; kullanıcı durdurmadiği sürece süre otomatik yenilenir.",
        parameters = mapOf(
            "tool_title" to AgentToolParam("string", "Kısa durum başlığı, ör. 'Canlı müdahale'."),
            "action" to AgentToolParam("string", "start, stop, status, say, pause, resume, lanes veya models."),
            "text" to AgentToolParam("string", "say: modele iletilecek metin."),
            "model_entry_id" to AgentToolParam("string", "lanes: yetenek raporu istenen model girişi (isteğe bağlı)."),
        ),
        required = listOf("tool_title"),
        propertyOrdering = listOf("tool_title", "action", "text", "model_entry_id"),
    )

    fun execute(argsJson: String, sessionId: String? = null, context: Context? = null): ToolExecutionResult {
        val obj = runCatching { JSONObject(argsJson) }.getOrNull()
            ?: return ToolExecutionResult("Geçersiz JSON.", false, errorCode = ToolErrorCode.INVALID_ARGUMENTS)
        val toolTitle = obj.optString("tool_title", "Canlı müdahale")
        val action = obj.optString("action", "status").lowercase()
        val ctx = context ?: return ToolExecutionResult(
            "Bu araç uygulama bağlamı gerektirir.", false,
            errorCode = ToolErrorCode.EXECUTION_FAILED, toolTitle = toolTitle,
        )
        return when (action) {
            "start" -> {
                val out = LiveInterventionEngine.start(ctx)
                ToolExecutionResult(out.message, out.ok, toolTitle = toolTitle)
            }
            "stop" -> {
                LiveInterventionEngine.stop()
                ToolExecutionResult("Canlı müdahale oturumu kapatıldı.", true, toolTitle = toolTitle)
            }
            "status" -> {
                val s = LiveInterventionEngine.status.value
                val text = "faz=${s.phase} · model=${s.model} · hat=${s.lane} · sesliGiris=${if (s.voiceInput) "acik" else "yok (gozlemci)"} · kare=${s.framesSent} · " +
                    "ses=${s.audioChunksSent} · son='${s.caption ?: ""}'" + (s.lastError?.let { " · hata=$it" } ?: "")
                ToolExecutionResult(text, true, toolTitle = toolTitle)
            }
            "say" -> {
                val text = obj.optString("text", "").trim()
                if (text.isEmpty()) {
                    ToolExecutionResult("say için text gerekli.", false, errorCode = ToolErrorCode.INVALID_ARGUMENTS, toolTitle = toolTitle)
                } else {
                    val ok = LiveInterventionEngine.say(text)
                    ToolExecutionResult(if (ok) "Metin canlı oturuma gönderildi." else "Oturum açık değil.",
                        ok, toolTitle = toolTitle)
                }
            }
            "pause" -> {
                LiveInterventionEngine.pauseByUser()
                ToolExecutionResult("Canlı oturum duraklatıldı (kullanıcı araya girdi).", true, toolTitle = toolTitle)
            }
            "resume" -> {
                LiveInterventionEngine.resumeByUser(ctx)
                ToolExecutionResult("Canlı oturum devam ediyor.", true, toolTitle = toolTitle)
            }
            "lanes" -> ToolExecutionResult(describeLanes(ctx, obj.optString("model_entry_id", "")),
                true, toolTitle = toolTitle)
            // [T-canli-ekran-03-model] sağlayıcıdan bağımsız model kataloğu (tüm etkin sağlayıcılar)
            "models" -> {
                val list = com.openminis.app.screenuse.live.LiveModelCatalog.list(ctx)
                val arr = org.json.JSONArray()
                list.forEach { e ->
                    arr.put(
                        org.json.JSONObject()
                            .put("provider", e.providerInstanceLabel)
                            .put("providerType", e.providerType)
                            .put("model", e.modelId)
                            .put("entryId", e.uuid)
                            .put("lane", e.lane.name)
                            .put("laneLabel", e.laneLabel)
                            .put("canHear", e.canHear)
                            .put("readsPixels", e.readsPixels),
                    )
                }
                ToolExecutionResult(
                    org.json.JSONObject()
                        .put("summary", com.openminis.app.screenuse.live.LiveModelCatalog.summary(ctx))
                        .put("count", arr.length()).put("models", arr).toString(2),
                    true, toolTitle = toolTitle,
                )
            }
            else -> ToolExecutionResult("Bilinmeyen action: $action", false, errorCode = ToolErrorCode.INVALID_ARGUMENTS, toolTitle = toolTitle)
        }
    }

    private fun describeLanes(ctx: Context, modelEntryId: String): String {
        val app = ctx.applicationContext as? com.openminis.app.MinisApp
        val repo = app?.providerRepositoryOrNull
        val cfg = repo?.config?.value
            ?: return "Sağlayıcı yapılandırması yüklenmedi."
        val entry: ModelEntry? = if (modelEntryId.isNotBlank()) {
            cfg.modelEntries.firstOrNull { it.uuid == modelEntryId || it.id == modelEntryId }
        } else null
        if (entry == null) {
            val gemini = cfg.instances.any { it.providerType == com.openminis.app.data.model.ProviderType.gemini && it.isEnabled }
            val liveModels = cfg.modelEntries
                .filter { LiveCapabilityPolicy.looksLikeLiveModel(it.model.id) }
                .map { it.model.id }
            val pipe = com.openminis.app.screenuse.live.LivePipelineRunner.resolve(ctx, "")
            return buildString {
                append("Gemini sağlayıcısı: ").append(if (gemini) "var" else "yok")
                append(" · canlı modeller: ").append(if (liveModels.isEmpty()) "bulunamadı" else liveModels.joinToString())
                append(" · görgülü model hattı: ").append(if (pipe == null) "yok" else "${pipe.modelId} (${pipe.instanceLabel})")
            }
        }
        val inst = cfg.instances.firstOrNull { it.id == entry.providerInstanceId }
        val m = entry.model
        val profile = LiveModelProfile(
            modelId = m.id,
            hasImageInput = m.hasImageInput,
            hasAudioInput = m.hasAudioInput,
            hasAudioOutput = m.hasAudioOutput,
            providerType = inst?.providerType?.name ?: "",
        )
        val decision = LiveCapabilityPolicy.decide(profile)
        return LiveCapabilityPolicy.describe(decision, profile)
    }
}
