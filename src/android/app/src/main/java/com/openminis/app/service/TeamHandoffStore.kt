package com.openminis.app.service

import android.content.Context
import com.openminis.app.util.SecretMasking
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * [T-ekip-00-guvenlik] Oturum devri (handoff) kayıtları — oturum başına,
 * `files/team-handoff/<session>.json`, en fazla 20 kayıt.
 *
 * Özet metinleri diske yazılmadan önce [SecretMasking] ile maskelenir ve
 * 8 KB'da kırpılır; üye transcript'leri aktarılmaz (yalnız başlık + son adım).
 */
object TeamHandoffStore {
    private const val DIR = "team-handoff"
    private const val MAX = 20
    private const val SUMMARY_MAX = 8000

    data class Handoff(
        val id: String,
        val from: String,
        val to: String?,
        val task: String,
        val summary: String,
        val createdAt: Long,
    )

    private fun file(ctx: Context, sessionId: String): File =
        File(File(ctx.applicationContext.filesDir, DIR).apply { mkdirs() }, "${safe(sessionId)}.json")

    private fun safe(s: String): String = s.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80)

    fun list(ctx: Context, sessionId: String): List<Handoff> = runCatching {
        val f = file(ctx, sessionId)
        if (!f.isFile) return emptyList()
        val arr = JSONArray(f.readText())
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            Handoff(
                id = o.optString("id"),
                from = o.optString("from"),
                to = o.optString("to").takeIf { it.isNotBlank() && it != "null" },
                task = o.optString("task"),
                summary = o.optString("summary"),
                createdAt = o.optLong("createdAt", 0L),
            )
        }
    }.getOrDefault(emptyList())

    fun create(ctx: Context, sessionId: String, to: String?, members: List<TeamRosterStore.Entry>): Handoff {
        val parts = ArrayList<String>()
        parts += "Üyeler: ${members.size}"
        members.take(12).forEach { m ->
            parts += "- ${m.title.ifBlank { m.id }} [${m.status}] ${m.lastStep.take(80)}"
        }
        val raw = parts.joinToString("\n")
        val summary = SecretMasking.mask(raw).take(SUMMARY_MAX)
        val h = Handoff(
            id = "hf-" + System.currentTimeMillis().toString(36),
            from = sessionId,
            to = to,
            task = "oturum devri",
            summary = summary,
            createdAt = System.currentTimeMillis(),
        )
        val existing = list(ctx, sessionId)
        val arr = JSONArray()
        (existing + h).takeLast(MAX).forEach { x ->
            arr.put(
                JSONObject().put("id", x.id).put("from", x.from).put("to", x.to ?: JSONObject.NULL)
                    .put("task", x.task).put("summary", x.summary).put("createdAt", x.createdAt),
            )
        }
        runCatching { file(ctx, sessionId).writeText(arr.toString()) }
        return h
    }

    internal fun resetForTest(ctx: Context) {
        runCatching { File(ctx.applicationContext.filesDir, DIR).deleteRecursively() }
    }
}
