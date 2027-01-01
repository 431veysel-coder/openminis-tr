package com.openminis.app.tools

import android.content.Context
import com.openminis.app.data.CompactMarkerArchive
import com.openminis.app.data.ContextLedger
import com.openminis.app.data.ContextManager
import com.openminis.app.data.model.AgentToolDefinition
import com.openminis.app.data.model.AgentToolParam
import org.json.JSONArray
import org.json.JSONObject

/**
 * [T-oturum-baglam-00] `context` aracı — ajanın kendi bağlam penceresini
 * görmesi ve (kullanıcı onayıyla) sıkıştırması.
 *
 * Okuma (otomatik): status · breakdown · stats · markers
 * Yazma (ASK): compact · clear_tool_results · clear_reasoning · undo_compact
 *
 * Oturum kapsamlı: `session` parametresi yoktur. Gerçek sıkıştırma işini
 * uygulama [ContextManager.hooks] üzerinden yapar; bağlı değilse yazma
 * eylemleri `NOT_RUNNING` döner (sahte başarı yok).
 */
object ContextTool {
    const val NAME = "context"

    val READ_ACTIONS: Set<String> = setOf("status", "breakdown", "stats", "markers", "defter", "audit")
    val WRITE_ACTIONS: Set<String> = setOf(
        "compact", "clear_tool_results", "clear_reasoning", "undo_compact", "defter_guncelle",
    )

    fun definition(): AgentToolDefinition = AgentToolDefinition(
        name = NAME,
        description = "Oturumun bağlam penceresi: doluluk, parçalayıcı, sıkıştırma ve temizlik. " +
            "action=status (token/pencere/%/karar/tier/trimLevel) | breakdown (sistem·hafıza·geçmiş·araç) | " +
            "stats (marker sayısı, oturum kaydı) | markers (etkin + geçersizleşmiş) | audit (bağlam olayları) | " +
            "compact (throughId?, preview?) | clear_tool_results | clear_reasoning | undo_compact (markerId). " +
            "Okuma otomatik; yazma kullanıcı onayı ister (ASK). Oturum kapsamlıdır.",
        parameters = mapOf(
            "tool_title" to AgentToolParam("string", "Kısa durum başlığı."),
            "action" to AgentToolParam("string", "status, breakdown, stats, markers, audit, defter, defter_guncelle, compact, clear_tool_results, clear_reasoning, undo_compact."),
            "throughId" to AgentToolParam("string", "compact: bu mesaja kadar sıkıştır (boşsa politika sınırı)."),
            "preview" to AgentToolParam("boolean", "compact: yalnız önizleme (uygulama yapılmaz)."),
            "markerId" to AgentToolParam("string", "undo_compact: geri alınacak marker kimliği."),
            "path" to AgentToolParam("string", "defter_guncelle: dosya yolu."),
            "summary" to AgentToolParam("string", "defter_guncelle: 1 satır özet (içerik değil)."),
            "content" to AgentToolParam("string", "defter_guncelle: dosya içeriği (boyut/satır/sha için; deftere girmez)."),
            "status" to AgentToolParam("string", "defter_guncelle: A (yeni) | M (değişti)."),
            "limit" to AgentToolParam("integer", "audit: en fazla olay (1-100, varsayılan 20)."),
        ),
        required = listOf("tool_title"),
        propertyOrdering = listOf("tool_title", "action", "throughId", "preview", "markerId", "path", "summary", "content", "status", "limit"),
    )

    fun execute(argsJson: String, sessionId: String? = null, context: Context? = null): ToolExecutionResult {
        val obj = runCatching { JSONObject(argsJson) }.getOrNull()
            ?: return ToolExecutionResult("Geçersiz JSON.", false, errorCode = ToolErrorCode.INVALID_ARGUMENTS)
        val title = obj.optString("tool_title", "Bağlam")
        val ctx = context ?: return ToolExecutionResult(
            "Bu araç uygulama bağlamı gerektirir.", false,
            errorCode = ToolErrorCode.EXECUTION_FAILED, toolTitle = title,
        )
        val sid = sessionId?.takeIf { it.isNotBlank() }
            ?: return ToolExecutionResult("Oturum bağlamı yok.", false, toolTitle = title)
        val action = obj.optString("action", "status").lowercase()
        val snap = ContextManager.snapshot(ctx, sid)
        return try {
            when (action) {
                "status" -> {
                    // [T-baglam-kanca] Defter satırı sayacı — ayrı `defter`
                    // çağrısına gerek kalmadan durumda görünür.
                    val defterCount = ContextLedger.list(ctx, sid).size
                    if (snap == null) return ToolExecutionResult(
                        JSONObject().put("tracked", false).put("defter", defterCount)
                            .put("note", "Bağlam kaydı yok (henüz ilk tur ölçülmedi).").toString(2),
                        false, toolTitle = title,
                    )
                    val r = ContextManager.evaluate(snap.tokens, snap.window)
                    ToolExecutionResult(
                        JSONObject()
                            .put("tokens", snap.tokens).put("window", snap.window)
                            .put("percent", snap.percent).put("tier", snap.tier)
                            .put("decision", r.decision.name).put("trimLevel", r.trimLevel.name)
                            .put("compactAt", r.tier.compactAt).put("markers", snap.markers)
                            .put("defter", defterCount)
                            .put("updatedAt", snap.updatedAt).toString(2),
                        true, toolTitle = title,
                    )
                }
                "breakdown" -> {
                    if (snap == null) return ToolExecutionResult("Bağlam kaydı yok.", false, toolTitle = title)
                    val m = com.openminis.app.agent.ContextAssemblySnapshot.latest
                    val sections = JSONArray()
                    m?.sections?.forEach { (label, chars) ->
                        sections.put(JSONObject().put("label", label.take(60)).put("chars", chars))
                    }
                    ToolExecutionResult(
                        JSONObject().put("tokens", snap.tokens).put("window", snap.window)
                            .put("percent", snap.percent)
                            .put("assemblySections", sections)
                            .put("note", if (m == null) "bağlam derleme anlık görüntüsü yok" else "son derleme")
                            .toString(2),
                        true, toolTitle = title,
                    )
                }
                "stats" -> {
                    val archived = CompactMarkerArchive.forSession(ctx, sid)
                    ToolExecutionResult(
                        JSONObject()
                            .put("tracked", snap != null)
                            .put("tokens", snap?.tokens ?: 0)
                            .put("markers", snap?.markers ?: 0)
                            .put("invalidatedMarkers", archived.size)
                            .put("hooks", ContextManager.hooks != null)
                            .put("busy", ContextManager.isBusy())
                            .toString(2),
                        true, toolTitle = title,
                    )
                }
                "defter" -> {
                    val entries = ContextLedger.list(ctx, sid)
                    val arr = JSONArray()
                    entries.forEach { e ->
                        arr.put(
                            JSONObject().put("path", e.path).put("summary", e.summary)
                                .put("bytes", e.bytes).put("lines", e.lines)
                                .put("sha256", e.sha256).put("status", e.status),
                        )
                    }
                    ToolExecutionResult(
                        JSONObject().put("count", entries.size).put("files", arr)
                            .put("render", ContextLedger.render(ctx, sid)).toString(2),
                        true, toolTitle = title,
                    )
                }
                // [T-oturum-baglam-02] bağlam olayları denetim kaydı (JSONL).
                "audit" -> {
                    val limit = obj.optInt("limit", 20).coerceIn(1, 100)
                    val entries = com.openminis.app.data.ContextAudit.forSession(ctx, sid, limit)
                    val arr = JSONArray()
                    entries.forEach { e ->
                        arr.put(
                            JSONObject().put("kind", e.kind).put("detail", e.detail)
                                .put("ok", e.ok).put("atMs", e.atMs),
                        )
                    }
                    ToolExecutionResult(
                        JSONObject().put("count", arr.length()).put("events", arr).toString(2),
                        true, toolTitle = title,
                    )
                }
                "markers" -> {
                    val archived = CompactMarkerArchive.forSession(ctx, sid)
                    val arr = JSONArray()
                    archived.forEach { e ->
                        arr.put(
                            JSONObject().put("id", e.id).put("reason", e.reason)
                                .put("summaryPreview", e.summaryPreview).put("atMs", e.atMs),
                        )
                    }
                    ToolExecutionResult(
                        JSONObject().put("active", snap?.markers ?: 0)
                            .put("invalidated", arr).toString(2),
                        true, toolTitle = title,
                    )
                }
                // ---- yazma (ASK) ----
                "defter_guncelle" -> {
                    val path = obj.optString("path").trim()
                    if (path.isEmpty()) return ToolExecutionResult("path gerekli.", false, toolTitle = title)
                    val e = ContextLedger.record(
                        ctx, sid, path, obj.optString("summary"),
                        content = obj.optString("content").takeIf { it.isNotEmpty() },
                        status = obj.optString("status", "M").take(1).uppercase(),
                    ) ?: return ToolExecutionResult("Deftere yazılamadı: $path", false, toolTitle = title)
                    ToolExecutionResult(
                        JSONObject().put("saved", e.path).put("bytes", e.bytes)
                            .put("lines", e.lines).put("sha256", e.sha256.take(12)).toString(2),
                        true, toolTitle = title,
                    )
                }
                "compact", "clear_tool_results", "clear_reasoning", "undo_compact" -> {
                    // Önizleme hiçbir şey uygulamaz; motora dokunmadan yalnız sayı döner.
                    if (obj.optBoolean("preview", false) && action == "compact") {
                        return ToolExecutionResult(
                            JSONObject().put("preview", true)
                                .put("tokens", snap?.tokens ?: 0)
                                .put("window", snap?.window ?: 0)
                                .put("compactAt", snap?.let { ContextManager.evaluate(it.tokens, it.window).tier.compactAt } ?: 0)
                                .put("note", "önizleme — uygulamak için preview=false").toString(2),
                            true, toolTitle = title,
                        )
                    }
                    val h = ContextManager.hooks
                        ?: return ToolExecutionResult(
                            "Bağlam yöneticisi bu oturumda etkin değil (NOT_RUNNING).",
                            false, toolTitle = title,
                        )
                    if (!ContextManager.tryBegin()) {
                        return ToolExecutionResult("Bağlam işlemi sürüyor (BUSY).", false, toolTitle = title)
                    }
                    try {
                        // h.compact/clear*/undoCompact suspend — araç yüzeyi senkron olduğu
                        // için ayrı bir bloklama köprüsüyle çağrılır (çağrı arka plan iş parçacığında).
                        val err = kotlinx.coroutines.runBlocking {
                            when (action) {
                                "compact" -> h.compact(sid, obj.optString("throughId").takeIf { it.isNotBlank() })
                                "clear_tool_results" -> h.clearToolResults(sid)
                                "clear_reasoning" -> h.clearReasoning(sid)
                                else -> h.undoCompact(sid, obj.optString("markerId").trim())
                            }
                        }
                        if (err != null) ToolExecutionResult("İşlem başarısız: $err", false, toolTitle = title)
                        else ToolExecutionResult("Tamam: $action", true, toolTitle = title)
                    } finally {
                        ContextManager.release()
                    }
                }
                else -> ToolExecutionResult(
                    "Bilinmeyen eylem: $action (bilinen: ${(READ_ACTIONS + WRITE_ACTIONS).joinToString(", ")})",
                    false, errorCode = ToolErrorCode.INVALID_ARGUMENTS, toolTitle = title,
                )
            }
        } catch (e: Exception) {
            ToolExecutionResult("Bağlam hatası: ${e.message}", false, toolTitle = title)
        }
    }
}
