package com.openminis.app.miniapp

import android.content.Context
import com.openminis.app.MinisApp
import com.openminis.app.data.model.LLMMessage
import com.openminis.app.data.model.ThinkingLevel
import com.openminis.app.data.repository.ProviderRepository
import com.openminis.app.data.repository.requestCredential
import com.openminis.app.provider.ProviderFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

/**
 * [T-miniapp-live] Mini uygulama CANLI DESTEĞİ — ekran okuyucunun mini
 * uygulama karşılığı.
 *
 * Kullanıcı bir mini uygulamayı açıp "canlı destek"i açar: seçtiği modeller
 * uygulamanın HTML'ini ve dosya listesini **görür**, verilen talimatla
 * düzenler, kaydeder ve ekran **anında** yenilenir (version StateFlow).
 *
 * Çoklu model: her rol kendi modeliyle çalışır — bir model hızlı yetersiz
 * kalırsa iş paylaşılır:
 *   plan   → ne yapılacak (kısa plan)
 *   design → sadece görünüm/markup
 *   code   → HTML+JS düzeltmesi (asıl üretim)
 *   apply  → dosyayı uygular + yenileme tetikler (model değil, mekanik adım)
 *
 * Model seçimi `miniapp_role_models` tercihinde rol→modelEntryUuid olarak
 * saklanır; boşsa ilk kullanılabilir model kullanılır (GitTaskDesk ile aynı
 * yaklaşım).
 */
object MiniAppLiveAssist {

    data class Role(val id: String, val label: String, val systemPrompt: String)

    val ROLES: List<Role> = listOf(
        Role("plan", "Planlama",
            "Sen bir yazılım planlayıcısısın. Verilen mini uygulama için yapılacak değişikliği " +
                "en fazla 5 maddede, kısa ve uygulanabilir yaz. Kod yazma."),
        Role("design", "Tasarım",
            "Sen bir arayüz tasarımcısısın. Verilen mini uygulamanın görünümünü (renk, tipografi, " +
                "yerleşim, erişilebilirlik) iyileştir. Çıktın tam HTML belgesi olsun."),
        Role("code", "Kodlama",
            "Sen bir kıdemli web geliştiricisin. Verilen HTML'i talimata göre düzelt; çıktın " +
                "YALNIZCA tam HTML belgesi (<!doctype html> … </html>) olsun, açıklama yok. " +
                "CDN kullanma, tek dosya yaz."),
        Role("apply", "Uygulama",
            "Değişikliği özetle ve uygula; çıktı kısa bir onay cümlesi olsun."),
    )

    data class AssistState(
        val busy: Boolean = false,
        val role: String = "",
        val caption: String = "",
        val lastError: String? = null,
        /** Her HTML değişiminde artar — görüntüleyici bu değere bakıp yeniler. */
        val version: Int = 0,
        val history: List<String> = emptyList(),
    )

    private val _state = MutableStateFlow(AssistState())
    val state: StateFlow<AssistState> = _state.asStateFlow()

    private const val PREFS = "miniapp_live_prefs"
    private const val KEY_MODELS = "role_models"
    private const val MAX_TOKENS = 6000
    private const val TIMEOUT_MS = 120_000L

    // ---- rol → model ----

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun roleModels(context: Context): Map<String, String> = runCatching {
        val raw = prefs(context).getString(KEY_MODELS, null) ?: return emptyMap()
        val o = JSONObject(raw)
        ROLES.associate { it.id to o.optString(it.id, "") }
    }.getOrDefault(emptyMap())

    fun setRoleModel(context: Context, roleId: String, modelEntryUuid: String?) {
        val cur = roleModels(context).toMutableMap()
        cur[roleId] = modelEntryUuid.orEmpty()
        val o = JSONObject()
        cur.forEach { (k, v) -> if (v.isNotBlank()) o.put(k, v) }
        prefs(context).edit().putString(KEY_MODELS, o.toString()).apply()
    }

    // ---- ana giriş ----

    /**
     * Talimatı uygulamaya canlı uygular: model HTML'i üretir → diske yazılır →
     * `version` artar (görüntüleyici yenilenir).
     */
    suspend fun edit(context: Context, appId: String, instruction: String): Result<String> {
        val app = MiniAppStore.find(context, appId)
            ?: return Result.failure(IllegalStateException("Mini uygulama yok: $appId"))
        if (instruction.isBlank()) return Result.failure(IllegalArgumentException("Talimat boş."))
        val html = MiniAppStorage.read(context, appId, "index.html")
            ?: app.value.takeIf { it.startsWith("<") }
            ?: return Result.failure(IllegalStateException("Uygulamanın HTML'i bulunamadı."))

        _state.value = _state.value.copy(busy = true, lastError = null, caption = "")
        return runCatching {
            // 1) plan (varsa)
            val plan = runRole(context, "plan", instruction, html)?.takeIf { it.isNotBlank() }
            // 2) kod (HTML üret)
            val newHtml = runRole(context, "code", buildCodePrompt(instruction, plan, html), html)
                ?.let { extractHtml(it) }
                ?: error("Model geçerli HTML döndürmedi.")
            // 3) disk
            MiniAppStorage.write(context, appId, "index.html", newHtml)
            _state.value = _state.value.copy(
                busy = false,
                version = _state.value.version + 1,
                caption = "Uygulandı: ${newHtml.length} karakter",
                history = (_state.value.history + instruction.take(80)).takeLast(12),
            )
            "Uygulandı (${newHtml.length} karakter) — ekran yenilendi."
        }.onFailure { e ->
            _state.value = _state.value.copy(busy = false, lastError = e.message)
        }
    }

    /** Sadece tasarım rolüyle görünümü yeniler (isteğe bağlı hızlı iyileştirme). */
    suspend fun redesign(context: Context, appId: String, instruction: String): Result<String> {
        val html = MiniAppStorage.read(context, appId, "index.html")
            ?: return Result.failure(IllegalStateException("Uygulamanın HTML'i bulunamadı."))
        _state.value = _state.value.copy(busy = true, role = "design", lastError = null)
        return runCatching {
            val out = runRole(context, "design", buildCodePrompt(instruction, null, html), html)
                ?.let { extractHtml(it) } ?: error("Tasarım modeli HTML döndürmedi.")
            MiniAppStorage.write(context, appId, "index.html", out)
            _state.value = _state.value.copy(
                busy = false, role = "", version = _state.value.version + 1,
                caption = "Tasarım güncellendi (${out.length} karakter)",
            )
            "Tasarım güncellendi."
        }.onFailure { e ->
            _state.value = _state.value.copy(busy = false, role = "", lastError = e.message)
        }
    }

    private fun buildCodePrompt(instruction: String, plan: String?, html: String): String = buildString {
        append("Talimat: ").append(instruction.trim()).append("\n\n")
        if (!plan.isNullOrBlank()) append("Plan:\n").append(plan.take(1500)).append("\n\n")
        append("Mevcut HTML:\n").append(html.take(12000)).append("\n\n")
        append("Güncellenmiş tam HTML belgesini yaz.")
    }

    internal fun extractHtml(raw: String): String? {
        var s = raw.trim()
        val fence = Regex("```(?:html)?\\s*([\\s\\S]*?)```").find(s)
        if (fence != null) s = fence.groupValues[1].trim()
        val start = s.indexOf("<!doctype", ignoreCase = true).let { if (it >= 0) it else s.indexOf("<html", ignoreCase = true) }
        if (start < 0) return null
        val endIdx = s.lastIndexOf("</html>", ignoreCase = true)
        if (endIdx < 0) return null
        return s.substring(start, endIdx + "</html>".length).trim().ifBlank { null }
    }

    // ---- model çağrısı (rol bazlı) ----

    private suspend fun runRole(
        context: Context,
        roleId: String,
        userPrompt: String,
        html: String,
    ): String? {
        val role = ROLES.firstOrNull { it.id == roleId } ?: return null
        _state.value = _state.value.copy(role = roleId)
        val app = context.applicationContext as? MinisApp ?: return null
        val repo = app.providerRepositoryOrNull ?: return null
        val cfg = repo.config.value
        val enabled = cfg.instances.filter { it.isEnabled }.associateBy { it.id }
        val wanted = roleModels(context)[roleId].orEmpty()
        val entry = wanted.takeIf { it.isNotBlank() }?.let { id -> cfg.modelEntries.firstOrNull { it.uuid == id } }
            ?: cfg.modelEntries.firstOrNull { e -> !e.isHidden && enabled.containsKey(e.providerInstanceId) }
            ?: return null
        val inst = enabled[entry.providerInstanceId] ?: return null
        val key = runCatching { repo.requestCredential(inst)?.first }.getOrNull().orEmpty()
        val provider = ProviderFactory.create(inst, key, entry.baseModel, context)
        val resp = withTimeout(TIMEOUT_MS) {
            withContext(Dispatchers.IO) {
                provider.sendMessage(
                    messages = listOf(LLMMessage(role = LLMMessage.Role.USER, content = userPrompt)),
                    systemPrompt = role.systemPrompt,
                    maxTokens = MAX_TOKENS,
                    temperature = entry.overrides.temperature ?: 0.3,
                    thinkingLevel = ThinkingLevel.OFF,
                )
            }
        }
        _state.value = _state.value.copy(role = "")
        return resp.text.trim().ifBlank { null }
    }

    internal fun resetForTest() {
        _state.value = AssistState()
    }
}
