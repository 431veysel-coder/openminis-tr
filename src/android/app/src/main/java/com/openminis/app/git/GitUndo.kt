package com.openminis.app.git

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * [T-git-panel-undo] Son yıkıcı git işlemi için tek adımlık geri alma kaydı.
 *
 * Kayıt depo içinde `.git/minis-undo/` altında tutulur — repo ile birlikte
 * taşınır, kullanıcı silince gider. Tek slot (son işlem); her yeni yıkıcı işlem
 * önceki kaydı ezer.
 *
 * Kayıt türleri:
 *  - `discard`  → yedeklenen dosyalar (`files/<id>/<göreli yol>`), geri yükleme = kopyala
 *  - `reset`    → `oldHead`, `mode`; geri alma = aynı mod ile oldHead'e dön
 *  - `revert`   → `oldHead`; geri alma = `reset --soft oldHead` (revert commit'i geri çekilir)
 *  - `amend`    → `oldHead`; geri alma = `reset --soft oldHead`
 */
object GitUndo {
    private const val DIR = ".git/minis-undo"
    private const val META = "meta.json"
    private const val FILES = "files"

    data class Entry(
        val id: String,
        val kind: String,
        val oldHead: String? = null,
        val mode: String? = null,
        val paths: List<String> = emptyList(),
        val atMs: Long = 0L,
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("id", id).put("kind", kind)
            .put("oldHead", oldHead ?: JSONObject.NULL)
            .put("mode", mode ?: JSONObject.NULL)
            .put("paths", JSONArray(paths))
            .put("atMs", atMs)

        companion object {
            fun fromJson(o: JSONObject): Entry = Entry(
                id = o.optString("id"),
                kind = o.optString("kind"),
                oldHead = o.optString("oldHead").takeIf { it.isNotBlank() && it != "null" },
                mode = o.optString("mode").takeIf { it.isNotBlank() && it != "null" },
                paths = o.optJSONArray("paths")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty(),
                atMs = o.optLong("atMs", 0L),
            )
        }
    }

    private fun dirOf(repoDir: File): File = File(repoDir, DIR)

    fun fileBackupDir(repoDir: File, id: String): File = File(File(dirOf(repoDir), FILES), id)

    /** Yeni kayıt yazar (önceki kaydın dosyalarını temizler). */
    fun save(repoDir: File, entry: Entry) {
        val d = dirOf(repoDir)
        last(repoDir)?.let { old -> if (old.id != entry.id) runCatching { File(File(d, FILES), old.id).deleteRecursively() } }
        d.mkdirs()
        File(d, META).writeText(entry.toJson().toString())
    }

    fun last(repoDir: File): Entry? = runCatching {
        val f = File(dirOf(repoDir), META)
        if (!f.isFile) null else Entry.fromJson(JSONObject(f.readText()))
    }.getOrNull()

    fun clear(repoDir: File) {
        runCatching { dirOf(repoDir).deleteRecursively() }
    }

    /** Tek satırlık kullanıcı özeti (araç yanıtı ve UI ipucu için). */
    fun describe(e: Entry): String = when (e.kind) {
        "discard" -> "discard: ${e.paths.joinToString(", ").ifBlank { "?" }}"
        "reset" -> "reset --${e.mode ?: "mixed"} ${e.oldHead?.take(7) ?: "?"}"
        "revert" -> "revert (önceki HEAD ${e.oldHead?.take(7) ?: "?"})"
        "amend" -> "amend (önceki HEAD ${e.oldHead?.take(7) ?: "?"})"
        else -> e.kind
    }
}
