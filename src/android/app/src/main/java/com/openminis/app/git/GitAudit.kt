package com.openminis.app.git

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * [T-git-03-refs] Git paneli denetim izi — JSONL, 2000 satır + 7 gün rotasyon.
 *
 * Her yazma/yıkıcı işlem `actor` (ajan/kullanıcı), `action`, `detail`, `ok`
 * ile kaydedilir. İçerik (diff, mesaj gövdesi) yazılmaz; yalnız meta veri.
 * Dosya: `files/git_audit.jsonl` (bu oturumun/cihazın eki).
 */
object GitAudit {
    const val MAX_LINES = 2000
    const val RETENTION_DAYS = 7
    private const val FILE = "git_audit.jsonl"
    private const val ARCHIVE_DIR = "git_audit"

    private fun file(context: Context): File =
        File(context.applicationContext.filesDir, FILE)

    private fun archive(context: Context, day: String): File =
        File(File(context.applicationContext.filesDir, ARCHIVE_DIR).apply { mkdirs() }, "audit-$day.jsonl")

    @Synchronized
    fun record(
        context: Context,
        action: String,
        actor: String = "agent",
        detail: String = "",
        ok: Boolean = true,
    ) {
        runCatching {
            val f = file(context)
            val line = JSONObject()
                .put("ts", System.currentTimeMillis())
                .put("action", action.take(64))
                .put("actor", actor.take(32))
                .put("detail", detail.take(300))
                .put("ok", ok)
                .toString()
            val existing = if (f.isFile) f.readLines() else emptyList()
            val all = existing + line
            val overflow = all.dropLast(MAX_LINES)
            if (overflow.isNotEmpty()) {
                val day = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
                val a = archive(context, day)
                val prev = if (a.isFile) a.readLines() else emptyList()
                a.writeText((prev + overflow).takeLast(MAX_LINES).joinToString("\n"))
                prune(context)
            }
            f.writeText(all.takeLast(MAX_LINES).joinToString("\n"))
        }
    }

    private fun prune(context: Context) {
        val cutoff = System.currentTimeMillis() - RETENTION_DAYS * 24L * 3600 * 1000
        File(context.applicationContext.filesDir, ARCHIVE_DIR).listFiles()?.forEach { f ->
            if (f.isFile && f.lastModified() < cutoff) runCatching { f.delete() }
        }
    }

    data class Entry(val tsMs: Long, val action: String, val actor: String, val detail: String, val ok: Boolean)

    fun recent(context: Context, limit: Int = 50): List<Entry> {
        val f = file(context)
        if (!f.isFile) return emptyList()
        return runCatching {
            f.readLines().takeLast(limit).mapNotNull { line ->
                val o = runCatching { JSONObject(line) }.getOrNull() ?: return@mapNotNull null
                Entry(
                    tsMs = o.optLong("ts", 0L),
                    action = o.optString("action"),
                    actor = o.optString("actor"),
                    detail = o.optString("detail"),
                    ok = o.optBoolean("ok", true),
                )
            }
        }.getOrDefault(emptyList())
    }

    internal fun resetForTest(context: Context) {
        runCatching { file(context).delete() }
        runCatching { File(context.applicationContext.filesDir, ARCHIVE_DIR).deleteRecursively() }
    }
}
