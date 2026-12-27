package com.openminis.app.tools

import android.content.Context
import com.openminis.app.data.model.AgentToolDefinition
import com.openminis.app.data.model.AgentToolParam
import com.openminis.app.gitprep.GitPrepGate
import com.openminis.app.gitprep.GitPrepStatus
import com.openminis.app.gitprep.GitPrepStore
import org.json.JSONArray
import org.json.JSONObject

/**
 * [T-git-prep-status] `git_prep` aracı — git panelindeki her dosyanın
 * hazırlık durumu: hazır / hazırlanıyor / beklemede / yapılmayacak.
 *
 * Git paneli modeli (GitTaskDesk) görevi almadan önce buradaki durumlara
 * bakar; hazır olmayan dosya varsa görev başlamaz.
 */
object GitPrepTool {
    const val NAME = "git_prep"

    fun definition(): AgentToolDefinition = AgentToolDefinition(
        name = NAME,
        description = "Git paneli dosya hazırlık durumu: hangi dosya derlemeye HAZIR, hangisi HAZIRLANIYOR, " +
            "hangisi BEKLEMEDE, hangisi YAPILMAYACAK. " +
            "action=set path + status (READY|IN_PROGRESS|BLOCKED|WONT_DO) [+ note] → durumu yazar (git paneli rozeti güncellenir); " +
            "action=status → tüm dosyalar ve özet; action=gate paths[] → bu dosyalarla görev başlayabilir mi; " +
            "action=clear path → durumu sil.",
        parameters = mapOf(
            "tool_title" to AgentToolParam("string", "Kısa durum başlığı, ör. 'Dosya hazır'."),
            "action" to AgentToolParam("string", "set, status, gate veya clear. Varsayılan: status."),
            "path" to AgentToolParam("string", "Dosya yolu (depo köküne göre)."),
            "status" to AgentToolParam("string", "READY, IN_PROGRESS, BLOCKED veya WONT_DO."),
            "note" to AgentToolParam("string", "İsteğe bağlı kısa not."),
            "paths" to AgentToolParam("array", "gate: dosya yolları."),
        ),
        required = listOf("tool_title"),
        propertyOrdering = listOf("tool_title", "action", "path", "status", "note", "paths"),
    )

    fun execute(argsJson: String, sessionId: String? = null, context: Context? = null): ToolExecutionResult {
        val obj = runCatching { JSONObject(argsJson) }.getOrNull()
            ?: return ToolExecutionResult("Geçersiz JSON.", false, errorCode = ToolErrorCode.INVALID_ARGUMENTS)
        val toolTitle = obj.optString("tool_title", "Git hazırlığı")
        val ctx = context ?: return ToolExecutionResult(
            "Bu araç uygulama bağlamı gerektirir.", false,
            errorCode = ToolErrorCode.EXECUTION_FAILED, toolTitle = toolTitle,
        )
        GitPrepStore.ensureLoaded(ctx)
        return when (obj.optString("action", "status").lowercase()) {
            "set" -> {
                val path = obj.optString("path", "").trim()
                val st = GitPrepStatus.parse(obj.optString("status", ""))
                if (path.isEmpty() || st == null) {
                    ToolExecutionResult(
                        "set için path ve status (READY|IN_PROGRESS|BLOCKED|WONT_DO) gerekli.",
                        false, errorCode = ToolErrorCode.INVALID_ARGUMENTS, toolTitle = toolTitle,
                    )
                } else {
                    GitPrepStore.set(ctx, path, st, obj.optString("note", ""))
                    ToolExecutionResult("${st.glyph} $path → ${st.label}", true, toolTitle = toolTitle)
                }
            }
            "status" -> ToolExecutionResult(GitPrepStore.summary(ctx), true, toolTitle = toolTitle)
            "gate" -> {
                val paths = obj.optJSONArray("paths")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
                val v = GitPrepGate.check(paths, GitPrepStore.items.value)
                ToolExecutionResult(
                    (if (v.canStart) "BAŞLAYABİLİR: " else "BAŞLAYAMAZ: ") + v.reason,
                    true, toolTitle = toolTitle,
                )
            }
            "clear" -> {
                val path = obj.optString("path", "")
                val ok = GitPrepStore.clear(ctx, path)
                ToolExecutionResult(if (ok) "Hazırlık durumu silindi: $path" else "Kayıt yok: $path", ok, toolTitle = toolTitle)
            }
            else -> ToolExecutionResult(
                "Bilinmeyen action.", false, errorCode = ToolErrorCode.INVALID_ARGUMENTS, toolTitle = toolTitle,
            )
        }
    }
}
