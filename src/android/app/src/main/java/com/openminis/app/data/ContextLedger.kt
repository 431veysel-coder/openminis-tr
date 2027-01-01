package com.openminis.app.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * [T-baglam-defteri] Dış bellek defteri — `kod-hazirlik` protokolünün
 * uygulamadaki otomatiği (hibrit yapının B katmanı).
 *
 * Fikir: dosya içeriği bağlama değil deftere yazılır; bağlamda yalnız
 * **işaretçi** durur (yol + 1 satır özet + boyut + sha). Model gerektiğinde
 * yolu okur, içeriği açar. Böylece her yazılan dosya bağlamı doldurmaz.
 *
 * Oturum başına dosya: `files/context-ledger/<session>.json`
 * Şema `kod-hazirlik/INDEX.json` (schema 1) ile aynı alan adlarını taşır
 * (path · bytes · lines · sha256 · summary · status) → ürün ve atölye
 * defterleri aynı okuyucuyla gezilebilir.
 *
 * Bağlam maliyeti: [render] çıktısı en fazla [MAX_LINES] satır — ~50 token.
 */
object ContextLedger {
    const val SCHEMA = 1
    private const val PREFIX = "ctx:"
    private const val MAX_ENTRIES = 200
    private const val MAX_LINES = 12
    private const val SUMMARY_MAX = 120

    data class Entry(
        val path: String,
        val summary: String,
        val bytes: Long,
        val lines: Int,
        val sha256: String,
        val status: String = "M",
        val updatedAt: Long = 0L,
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("path", path).put("summary", summary).put("bytes", bytes)
            .put("lines", lines).put("sha256", sha256).put("status", status)
            .put("updatedAt", updatedAt)

        companion object {
            fun fromJson(o: JSONObject): Entry = Entry(
                path = o.optString("path"),
                summary = o.optString("summary"),
                bytes = o.optLong("bytes"),
                lines = o.optInt("lines"),
                sha256 = o.optString("sha256"),
                status = o.optString("status", "M"),
                updatedAt = o.optLong("updatedAt"),
            )
        }
    }

    private fun dir(ctx: Context): File =
        File(ctx.applicationContext.filesDir, "context-ledger").apply { mkdirs() }

    private fun file(ctx: Context, sessionId: String): File =
        File(dir(ctx), sessionId.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80) + ".json")

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }.take(64)

    /** Defteri okur (yoksa boş). */
    fun list(ctx: Context, sessionId: String): List<Entry> = runCatching {
        val f = file(ctx, sessionId)
        if (!f.isFile) return emptyList()
        // Kayıt biçimi: { schema, sessionId, updatedAt, files: [...] } — eski
        // düz dizi biçimi de okunur (geriye uyum).
        val txt = f.readText()
        val arr = runCatching { JSONArray(txt) }.getOrElse {
            JSONObject(txt).optJSONArray("files") ?: JSONArray()
        }
        (0 until arr.length()).mapNotNull { i ->
            arr.optJSONObject(i)?.let { Entry.fromJson(it) }
        }
    }.getOrDefault(emptyList())

    private fun save(ctx: Context, sessionId: String, entries: List<Entry>) {
        val arr = JSONArray()
        entries.takeLast(MAX_ENTRIES).forEach { arr.put(it.toJson()) }
        val root = JSONObject()
            .put("schema", SCHEMA).put("sessionId", sessionId)
            .put("updatedAt", System.currentTimeMillis())
            .put("files", arr)
        runCatching { file(ctx, sessionId).writeText(root.toString()) }
    }

    /**
     * Bir dosyayı deftere yazar. [content] verilmezse diskten okunur.
     * Özet maskelenir ve [SUMMARY_MAX]'a kırpılır; içerik deftere **girmez**.
     */
    fun record(
        ctx: Context,
        sessionId: String,
        path: String,
        summary: String,
        content: String? = null,
        status: String = "M",
    ): Entry? {
        val p = path.trim()
        if (p.isEmpty()) return null
        val text = content ?: runCatching { File(p).let { if (it.isFile) it.readText() else null } }.getOrNull()
        val bytes = (text ?: "").toByteArray(Charsets.UTF_8).size.toLong()
        val lines = if (text == null) 0 else run {
            val parts = text.split('\n')
            (if (parts.isNotEmpty() && parts.last().isEmpty()) parts.size - 1 else parts.size)
        }
        val e = Entry(
            path = p,
            summary = com.openminis.app.util.SecretMasking.mask(summary.trim()).take(SUMMARY_MAX),
            bytes = bytes,
            lines = lines,
            sha256 = sha256((text ?: "").toByteArray(Charsets.UTF_8)),
            status = status,
            updatedAt = System.currentTimeMillis(),
        )
        val cur = list(ctx, sessionId).filterNot { it.path == p } + e
        save(ctx, sessionId, cur)
        return e
    }

    fun remove(ctx: Context, sessionId: String, path: String): Boolean {
        val cur = list(ctx, sessionId)
        val next = cur.filterNot { it.path == path.trim() }
        if (next.size == cur.size) return false
        save(ctx, sessionId, next)
        return true
    }

    fun clear(ctx: Context, sessionId: String) {
        runCatching { file(ctx, sessionId).delete() }
    }

    /** Bağlam için tek bakışta defter satırı (≤ [MAX_LINES] satır, ~50 token). */
    fun render(ctx: Context, sessionId: String): String {
        val all = list(ctx, sessionId)
        if (all.isEmpty()) return ""
        val shown = all.takeLast(MAX_LINES)
        val sb = StringBuilder()
        sb.append("[defter: ").append(all.size).append(" dosya")
        if (all.size > shown.size) sb.append(", son ").append(shown.size).append(" gösteriliyor")
        sb.append("]\n")
        shown.forEach { e ->
            sb.append("- ").append(e.path).append(" — ").append(e.summary)
                .append(" (").append(e.bytes).append(" B)").append('\n')
        }
        return sb.toString().trimEnd()
    }

    /** Sistem istemine eklenecek tek satırlık işaretçi (defter boşsa boş). */
    fun hint(ctx: Context, sessionId: String): String {
        val n = list(ctx, sessionId).size
        return if (n == 0) "" else "[defter: $n dosya — context action=defter ile oku]"
    }
}
