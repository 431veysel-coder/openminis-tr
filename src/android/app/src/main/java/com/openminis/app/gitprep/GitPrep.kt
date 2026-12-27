package com.openminis.app.gitprep

import org.json.JSONArray
import org.json.JSONObject

/**
 * [T-git-prep-status] Git paneli dosya hazırlık durumu.
 *
 * Sohbet ajanı dosyaları hazırlarken her dosyaya bir hazırlık durumu yazar;
 * git paneli modeli (GitTaskDesk) görevi almadan önce bu kapıya bakar:
 * yalnız [GitPrepStatus.READY] dosyalar derlemeye gönderilebilir.
 */
enum class GitPrepStatus(val label: String, val glyph: String) {
    READY("Hazır", "✓"),
    IN_PROGRESS("Hazırlanıyor", "…"),
    BLOCKED("Beklemede", "!"),
    WONT_DO("Yapılmayacak", "×"),
    ;

    companion object {
        fun parse(raw: String): GitPrepStatus? =
            entries.firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) || it.label.equals(raw.trim(), ignoreCase = true) }
    }
}

data class GitPrepItem(
    val path: String,
    val status: GitPrepStatus,
    val note: String = "",
    val updatedAtMs: Long = 0L,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("path", path).put("status", status.name).put("note", note).put("updatedAtMs", updatedAtMs)

    companion object {
        fun fromJson(o: JSONObject): GitPrepItem? = runCatching {
            val st = GitPrepStatus.parse(o.optString("status")) ?: return null
            GitPrepItem(
                path = o.optString("path"),
                status = st,
                note = o.optString("note", ""),
                updatedAtMs = o.optLong("updatedAtMs", 0L),
            )
        }.getOrNull()
    }
}

/** Saf kapı: görev verilen dosyalarla başlayabilir mi? */
object GitPrepGate {
    data class Verdict(val canStart: Boolean, val blocking: List<GitPrepItem>, val reason: String)

    fun check(paths: List<String>, items: List<GitPrepItem>): Verdict {
        if (paths.isEmpty()) return Verdict(true, emptyList(), "dosya listesi boş — kapı serbest")
        val map = items.associateBy { it.path }
        val blocking = paths.mapNotNull { p ->
            val it = map[p] ?: GitPrepItem(p, GitPrepStatus.BLOCKED, "durum girilmemiş")
            if (it.status == GitPrepStatus.READY) null else it
        }
        if (blocking.isEmpty()) return Verdict(true, emptyList(), "tüm dosyalar hazır")
        val summary = blocking.joinToString(", ") { "${it.path} (${it.status.label})" }
        return Verdict(false, blocking, "hazır olmayan dosya var: $summary")
    }

    /** Derlemeye hazır olmayan dosyaları ayırır. */
    fun readyPaths(paths: List<String>, items: List<GitPrepItem>): List<String> {
        val map = items.associateBy { it.path }
        return paths.filter { map[it]?.status == GitPrepStatus.READY }
    }
}

object GitPrepCodec {
    fun encode(list: List<GitPrepItem>): String {
        val arr = JSONArray()
        for (i in list) arr.put(i.toJson())
        return arr.toString()
    }

    fun decode(raw: String): List<GitPrepItem> {
        if (raw.isBlank()) return emptyList()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        val out = mutableListOf<GitPrepItem>()
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { o -> GitPrepItem.fromJson(o)?.let { out += it } }
        return out
    }
}
