package com.openminis.app.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * [T-oturum-baglam-00] Bayatlayan compact marker'ların geçersizleştirme
 * kaydı — silmeden önce arşive yazılır (atölye: "silme değil, pasifleştirme").
 *
 * Room şeması değiştirmeden pasifleştirme: `pruneStaleCompactMarkers` satırı
 * silmeden önce buraya `{ id, sessionId, reason, summaryPreview, atMs }`
 * yazar. `context` aracı `markers` eyleminde hem etkin hem geçersizleşmiş
 * kayıtları gösterebilir; özet metni maskelenir + 200 karakterle kırpılır.
 */
object CompactMarkerArchive {
    private const val FILE = "compact_marker_archive.json"
    const val MAX = 100
    const val PREVIEW_CHARS = 200

    data class Entry(
        val id: String,
        val sessionId: String,
        val reason: String,
        val summaryPreview: String,
        val atMs: Long,
    )

    private fun file(context: Context): File = File(context.applicationContext.filesDir, FILE)

    /**
     * [T-oturum-baglam-00] `CompactMarkerPrune` Context taşımadığı için
     * silmeden önce bu kancayı çağırır. Uygulama açılışında [install] ile
     * bağlanır; bağlı değilse arşiv çağrısı atlanır (silme davranışı aynı).
     */
    @Volatile
    var pending: ((id: String, sessionId: String, summary: String) -> Unit)? = null
        private set

    fun install(context: Context) {
        val app = context.applicationContext
        pending = { id, sessionId, summary ->
            record(app, id, sessionId, reason = "ANCHOR_DELETED", summary = summary)
        }
    }

    fun list(context: Context): List<Entry> = runCatching {
        val f = file(context)
        if (!f.isFile) return emptyList()
        val arr = JSONArray(f.readText())
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            Entry(
                id = o.optString("id"), sessionId = o.optString("sessionId"),
                reason = o.optString("reason"), summaryPreview = o.optString("summaryPreview"),
                atMs = o.optLong("atMs"),
            )
        }
    }.getOrDefault(emptyList())

    fun forSession(context: Context, sessionId: String): List<Entry> =
        list(context).filter { it.sessionId == sessionId }

    fun record(
        context: Context,
        id: String,
        sessionId: String,
        reason: String,
        summary: String,
    ) {
        val e = Entry(
            id = id, sessionId = sessionId, reason = reason,
            summaryPreview = com.openminis.app.util.SecretMasking.mask(summary).take(PREVIEW_CHARS),
            atMs = System.currentTimeMillis(),
        )
        val all = (list(context) + e).takeLast(MAX)
        val arr = JSONArray()
        all.forEach { x ->
            arr.put(
                JSONObject().put("id", x.id).put("sessionId", x.sessionId)
                    .put("reason", x.reason).put("summaryPreview", x.summaryPreview)
                    .put("atMs", x.atMs),
            )
        }
        runCatching { file(context).writeText(arr.toString()) }
    }

    internal fun resetForTest(context: Context) {
        runCatching { file(context).delete() }
    }
}
