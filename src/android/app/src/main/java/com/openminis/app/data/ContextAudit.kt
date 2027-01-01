package com.openminis.app.data

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * [T-oturum-baglam-02] Bağlam olayları denetim kaydı — JSONL, satır tavanı + günlük arşiv.
 *
 * Kim yazıyor: `context` aracının yazma eylemleri (compact / undo_compact /
 * clear_tool_results / clear_reasoning) kanca üzerinden buraya bir satır düşer.
 * Okuma: `context action=audit` (yeni) / `ContextAudit.recent`.
 *
 * Satır: `{atMs, kind, sessionId, detail, ok}` — `detail` maskeli + 200 kr.
 * Rotasyon: satır sayısı [MAX_LINES]'i aşarsa taşan kısım
 * `context_audit-<yyyyMMdd>.jsonl` arşivine eklenir; en yeni [KEEP_ARCHIVES]
 * arşiv tutulur, eskisi silinir.
 */
object ContextAudit {
    private const val FILE = "context_audit.jsonl"
    const val MAX_LINES = 2000
    const val KEEP_ARCHIVES = 7
    const val DETAIL_MAX = 200

    data class Entry(
        val atMs: Long,
        val kind: String,
        val sessionId: String,
        val detail: String,
        val ok: Boolean,
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("atMs", atMs).put("kind", kind).put("sessionId", sessionId)
            .put("detail", detail).put("ok", ok)

        companion object {
            fun fromJson(o: JSONObject): Entry = Entry(
                atMs = o.optLong("atMs"),
                kind = o.optString("kind"),
                sessionId = o.optString("sessionId"),
                detail = o.optString("detail"),
                ok = o.optBoolean("ok", true),
            )
        }
    }

    private fun file(context: Context): File =
        File(context.applicationContext.filesDir, FILE)

    @Synchronized
    fun record(context: Context, kind: String, sessionId: String, detail: String = "", ok: Boolean = true) {
        runCatching {
            val f = file(context)
            val line = Entry(
                atMs = System.currentTimeMillis(),
                kind = kind.take(40),
                sessionId = sessionId.take(80),
                detail = com.openminis.app.util.SecretMasking.mask(detail).take(DETAIL_MAX),
                ok = ok,
            ).toJson().toString()
            f.appendText(line + "\n")
            val all = f.readLines()
            if (all.size > MAX_LINES) {
                val overflow = all.dropLast(MAX_LINES)
                val keep = all.takeLast(MAX_LINES)
                archive(context, overflow)
                f.writeText(keep.joinToString("\n") + "\n")
            }
        }
    }

    private fun archive(context: Context, lines: List<String>) {
        if (lines.isEmpty()) return
        val day = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
        val dir = context.applicationContext.filesDir
        val af = File(dir, "context_audit-$day.jsonl")
        af.appendText(lines.joinToString("\n") + "\n")
        val archives = dir.listFiles()
            ?.filter { it.name.startsWith("context_audit-") && it.name.endsWith(".jsonl") }
            ?.sortedBy { it.name }
            ?: return
        if (archives.size > KEEP_ARCHIVES) {
            archives.take(archives.size - KEEP_ARCHIVES).forEach { runCatching { it.delete() } }
        }
    }

    fun recent(context: Context, limit: Int = 50): List<Entry> {
        val f = file(context)
        if (!f.isFile) return emptyList()
        return runCatching {
            f.readLines().filter { it.isNotBlank() }.takeLast(limit.coerceAtLeast(1))
                .mapNotNull { l -> runCatching { Entry.fromJson(JSONObject(l)) }.getOrNull() }
        }.getOrDefault(emptyList())
    }

    fun forSession(context: Context, sessionId: String, limit: Int = 50): List<Entry> =
        recent(context, MAX_LINES).filter { it.sessionId == sessionId }.takeLast(limit.coerceAtLeast(1))

    internal fun resetForTest(context: Context) {
        runCatching {
            val dir = context.applicationContext.filesDir
            dir.listFiles()?.forEach { f ->
                if (f.name == FILE || (f.name.startsWith("context_audit-") && f.name.endsWith(".jsonl"))) f.delete()
            }
        }
    }
}
