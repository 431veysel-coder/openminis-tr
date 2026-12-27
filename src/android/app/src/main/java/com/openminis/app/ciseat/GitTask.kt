package com.openminis.app.ciseat

import org.json.JSONArray
import org.json.JSONObject

/**
 * [T-git-task-desk] Git panelindeki modele devredilen görev kaydı.
 *
 * Sohbetteki ajan dosyaları hazırlayıp bu kaydı oluşturur; git panelinin
 * modeli (BuildSeatStore.modelEntryUuid) görevi yürütür, hata görürse
 * logla birlikte yeniden dener (maxAttempts) ve sonucu buraya yazar.
 * Sohbetten bağımsız çalışır.
 */
data class GitTask(
    val id: String,
    val title: String,
    val brief: String,
    val files: List<String> = emptyList(),
    val branch: String = "",
    val status: GitTaskStatus = GitTaskStatus.QUEUED,
    val attempt: Int = 0,
    val maxAttempts: Int = 3,
    val lastError: String? = null,
    val result: String = "",
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis(),
) {
    fun isTerminal(): Boolean = status == GitTaskStatus.DONE || status == GitTaskStatus.CANCELLED || status == GitTaskStatus.FAILED

    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("title", title).put("brief", brief)
        .put("files", JSONArray(files)).put("branch", branch)
        .put("status", status.name).put("attempt", attempt).put("maxAttempts", maxAttempts)
        .put("lastError", lastError ?: "").put("result", result)
        .put("createdAtMs", createdAtMs).put("updatedAtMs", updatedAtMs)

    companion object {
        fun fromJson(o: JSONObject): GitTask? = runCatching {
            GitTask(
                id = o.optString("id"),
                title = o.optString("title"),
                brief = o.optString("brief"),
                files = o.optJSONArray("files").strList(),
                branch = o.optString("branch", ""),
                status = GitTaskStatus.valueOf(o.optString("status", "QUEUED")),
                attempt = o.optInt("attempt", 0),
                maxAttempts = o.optInt("maxAttempts", 3).coerceIn(1, 5),
                lastError = o.optString("lastError", "").takeIf { it.isNotBlank() },
                result = o.optString("result", ""),
                createdAtMs = o.optLong("createdAtMs", 0L),
                updatedAtMs = o.optLong("updatedAtMs", 0L),
            )
        }.getOrNull()
    }
}

enum class GitTaskStatus { QUEUED, RUNNING, NEEDS_FIX, DONE, FAILED, CANCELLED }

/** Saf durum geçişleri — JVM testinde doğrulanır. */
object GitTaskFlow {
    /** Bir çalıştırma denemesi başlar. */
    fun start(t: GitTask, nowMs: Long): GitTask =
        t.copy(status = GitTaskStatus.RUNNING, attempt = t.attempt + 1, updatedAtMs = nowMs)

    /** Deneme hata verdi: hak varsa tekrar kuyruğa, yoksa FAILED. */
    fun onFailure(t: GitTask, error: String, nowMs: Long): GitTask {
        val tries = maxOf(t.attempt, 1)
        val canRetry = tries < t.maxAttempts
        return t.copy(
            status = if (canRetry) GitTaskStatus.QUEUED else GitTaskStatus.FAILED,
            lastError = error.take(1000),
            updatedAtMs = nowMs,
        )
    }

    /** Deneme başarılı: sonuç kaydedilir. */
    fun onSuccess(t: GitTask, result: String, nowMs: Long): GitTask =
        t.copy(status = GitTaskStatus.DONE, result = result, lastError = null, updatedAtMs = nowMs)

    /** CI derlemesi başarısız: görev DONE olsa bile yeni bir düzeltme turuna alınır. */
    fun needsFix(t: GitTask, logTail: String, nowMs: Long): GitTask? {
        if (t.attempt >= t.maxAttempts) return null
        return t.copy(status = GitTaskStatus.NEEDS_FIX, lastError = logTail.takeLast(800), updatedAtMs = nowMs)
    }
}

object GitTaskCodec {
    fun encode(list: List<GitTask>): String {
        val arr = JSONArray()
        for (t in list) arr.put(t.toJson())
        return arr.toString()
    }

    fun decode(raw: String): List<GitTask> {
        if (raw.isBlank()) return emptyList()
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        val out = mutableListOf<GitTask>()
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { o -> GitTask.fromJson(o)?.let { out += it } }
        return out
    }
}

private fun JSONArray?.strList(): List<String> {
    if (this == null) return emptyList()
    return (0 until length()).mapNotNull { optString(it).takeIf { s -> s.isNotBlank() } }
}
