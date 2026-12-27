package com.openminis.app.tools

import android.content.Context
import com.openminis.app.appmap.AppMapDoc
import com.openminis.app.appmap.AppMapEntry
import com.openminis.app.data.model.AgentToolDefinition
import com.openminis.app.data.model.AgentToolParam
import com.openminis.app.sandbox.ExecutionCoordinator
import com.openminis.app.sandbox.SessionWorkspace
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * [T-app-map-editable] `app_map` aracı — uygulamanın değiştirilebilir haritası.
 *
 * Harita katalogu `assets/canvas/app-map-screens.json` dosyasından gelir
 * (76 ekran: id, rota, başlık, kaynak dosya, düğmeler, metin anahtarları).
 * Bu araç katalogu oturum çalışma alanına kopyalar
 * (`designer/app-map/screens.json`) ve orada düzenler; Tuval ekranı Harita
 * modunu açtığında bu kopyayı okur — derleme gerekmez.
 */
object AppMapTool {
    const val NAME = "app_map"
    private const val ASSET = "canvas/app-map-screens.json"
    private const val WORKSPACE_CATALOG = "designer/app-map/screens.json"

    fun definition(): AgentToolDefinition = AgentToolDefinition(
        name = NAME,
        description = "Uygulamanın değiştirilebilir haritası: her ekranın kimliği, rotası, başlığı, " +
            "kaynak dosyası, düğmeleri ve metin anahtarları. " +
            "action=overview → tüm ekranlar; action=search query=... → arama; action=screen id=... → ayrıntı; " +
            "action=edit id=... ile title/route/note/buttons/texts değiştir → Tuval → Uygulama Haritası bu kopyayı okur (derleme yok); " +
            "action=add id,title,route → özel girdi; action=remove id; action=reset → kopyayı sil, katalogun kendisine dön.",
        parameters = mapOf(
            "tool_title" to AgentToolParam("string", "Kısa durum başlığı, ör. 'Haritayı oku' / 'Haritada düzenle'."),
            "action" to AgentToolParam("string", "overview, search, screen, edit, add, remove veya reset. Varsayılan: overview."),
            "id" to AgentToolParam("string", "Ekran kimliği (ör. chat, gitpanel, settings)."),
            "query" to AgentToolParam("string", "search: aranacak metin."),
            "title" to AgentToolParam("string", "edit/add: ekran başlığı."),
            "route" to AgentToolParam("string", "edit/add: rota."),
            "note" to AgentToolParam("string", "edit/add: serbest not."),
            "buttons" to AgentToolParam("array", "edit: düğme etiketleri listesi."),
            "texts" to AgentToolParam("array", "edit: metin anahtarları listesi."),
            "source_file" to AgentToolParam("string", "add: kaynak dosya yolu."),
        ),
        required = listOf("tool_title"),
        propertyOrdering = listOf("tool_title", "action", "id", "query", "title", "route", "note", "buttons", "texts", "source_file"),
    )

    fun execute(argsJson: String, sessionId: String? = null, context: Context? = null): ToolExecutionResult {
        val obj = runCatching { JSONObject(argsJson) }.getOrNull()
            ?: return ToolExecutionResult("Geçersiz JSON.", false, errorCode = ToolErrorCode.INVALID_ARGUMENTS)
        val toolTitle = obj.optString("tool_title", "Uygulama haritası")
        val ctx = context ?: return ToolExecutionResult(
            "Bu araç uygulama bağlamı gerektirir.", false,
            errorCode = ToolErrorCode.EXECUTION_FAILED, toolTitle = toolTitle,
        )
        val owner = runCatching { ExecutionCoordinator.ownerSessionId(sessionId.orEmpty()) }.getOrDefault("")
        val workspaceDir = SessionWorkspace.hostDir(ctx.filesDir, owner, "workspace")
        val overrideFile = File(workspaceDir, WORKSPACE_CATALOG)
        val assetJson = runCatching {
            ctx.assets.open(ASSET).bufferedReader().use { it.readText() }
        }.getOrDefault("")
        val base = AppMapDoc.parse(assetJson)

        // Görünüm: çalışma alanı kopyası varsa o, yoksa asset.
        val overrideText = if (overrideFile.isFile) runCatching { overrideFile.readText() }.getOrDefault("") else ""
        val current = if (overrideText.isNotBlank()) AppMapDoc.parse(overrideText) else base

        fun save(list: List<AppMapEntry>): Boolean = runCatching {
            overrideFile.parentFile?.mkdirs()
            overrideFile.writeText(AppMapDoc.encode(list))
            true
        }.getOrDefault(false)

        val action = obj.optString("action", "overview").lowercase()
        return when (action) {
            "overview" -> ToolExecutionResult(
                "${current.size} ekran${if (overrideText.isNotBlank()) " (düzenlenmiş kopya)" else " (katalog)"}:\n" +
                    AppMapDoc.overview(current, withNotes = true),
                true, toolTitle = toolTitle,
            )
            "search" -> {
                val hits = AppMapDoc.search(current, obj.optString("query", ""))
                ToolExecutionResult(
                    "${hits.size} sonuç:\n" + AppMapDoc.overview(hits, withNotes = true),
                    true, toolTitle = toolTitle,
                )
            }
            "screen" -> {
                val id = obj.optString("id", "")
                val e = current.firstOrNull { it.id == id }
                    ?: return fail("Ekran bulunamadı: $id", toolTitle)
                ToolExecutionResult(
                    "id=${e.id}\nbaşlık=${e.title}\nrota=${e.route}\nkaynak=${e.sourceFile}\n" +
                        "düğmeler=${e.buttons.joinToString()}\nmetinler=${e.texts.joinToString()}\nnot=${e.note}",
                    true, toolTitle = toolTitle,
                )
            }
            "edit" -> {
                val id = obj.optString("id", "")
                val edit = AppMapDoc.Edit(
                    title = obj.optString("title", "").takeIf { it.isNotEmpty() },
                    route = obj.optString("route", "").takeIf { it.isNotEmpty() },
                    note = if (obj.has("note")) obj.optString("note") else null,
                    buttons = obj.optJSONArray("buttons")?.let { arr -> (0 until arr.length()).map { arr.optString(it) } },
                    texts = obj.optJSONArray("texts")?.let { arr -> (0 until arr.length()).map { arr.optString(it) } },
                )
                val next = AppMapDoc.applyEdit(current, id, edit)
                    ?: return fail("Ekran bulunamadı: $id", toolTitle)
                if (!save(next)) return fail("Kopya yazılamadı.", toolTitle)
                ToolExecutionResult(
                    "Harita güncellendi: $id → ${overrideFile.absolutePath}",
                    true, toolTitle = toolTitle,
                )
            }
            "add" -> {
                val id = obj.optString("id", "").trim()
                val title = obj.optString("title", "").trim()
                if (id.isEmpty() || title.isEmpty()) return fail("add için id ve title gerekli.", toolTitle)
                val entry = AppMapEntry(
                    id = id,
                    route = obj.optString("route", ""),
                    title = title,
                    sourceFile = obj.optString("source_file", ""),
                    buttons = obj.optJSONArray("buttons").toStringList(),
                    texts = obj.optJSONArray("texts").toStringList(),
                    note = obj.optString("note", ""),
                )
                val next = AppMapDoc.add(current, entry) ?: return fail("Bu id zaten var: $id", toolTitle)
                if (!save(next)) return fail("Kopya yazılamadı.", toolTitle)
                ToolExecutionResult("Haritaya eklendi: $id", true, toolTitle = toolTitle)
            }
            "remove" -> {
                val id = obj.optString("id", "")
                val next = AppMapDoc.remove(current, id) ?: return fail("Ekran bulunamadı: $id", toolTitle)
                if (!save(next)) return fail("Kopya yazılamadı.", toolTitle)
                ToolExecutionResult("Haritadan çıkarıldı: $id", true, toolTitle = toolTitle)
            }
            "reset" -> {
                runCatching { overrideFile.delete() }
                ToolExecutionResult("Harita kataloğa döndü (${base.size} ekran).", true, toolTitle = toolTitle)
            }
            else -> fail("Bilinmeyen action: $action", toolTitle)
        }
    }

    private fun JSONArray?.toStringList(): List<String> {
        if (this == null) return emptyList()
        return (0 until length()).mapNotNull { optString(it).takeIf { s -> s.isNotBlank() } }
    }

    private fun fail(msg: String, toolTitle: String) =
        ToolExecutionResult(msg, false, errorCode = ToolErrorCode.INVALID_ARGUMENTS, toolTitle = toolTitle)
}
