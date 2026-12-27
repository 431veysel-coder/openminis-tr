package com.openminis.app.miniapp

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * [T-miniapp-scripts] Mini uygulama BETİKLERİ.
 *
 * "Web sitesi yaptık ama uygulama içinde aktif çalışsın / veri üretsin" ihtiyacı
 * için iki betik türü:
 *
 *  - `js`    : görüntüleyici sayfa yüklendiğinde WebView'a enjekte edilir
 *              (DOM'u süsler, veriyi okuyup yazar, otomasyon çalıştırır).
 *  - `shell` : oturum sandbox'ında komut çalıştırır (dosya üretimi, `minis-*`
 *              CLI çağrısı, rapor aktarımı …). `onOpen=true` ise uygulama
 *              açıldığında bir kez koşar.
 *
 * Tanımlar uygulama klasöründeki `scripts.json`'da tutulur (uygulama ile
 * birlikte yaşar, silinince gider). Betik gövdesi 4000 karakterle sınırlıdır.
 */
object MiniAppScripts {

    data class Script(
        val id: String,
        val name: String,
        /** "js" | "shell" */
        val kind: String,
        val body: String,
        /** shell betiği: uygulama açılışında bir kez çalışsın. */
        val onOpen: Boolean = false,
        val enabled: Boolean = true,
    ) {
        fun toJson(): JSONObject = JSONObject()
            .put("id", id).put("name", name).put("kind", kind).put("body", body)
            .put("onOpen", onOpen).put("enabled", enabled)

        companion object {
            const val KINDS = "js,shell"
            val SCRIPT_KINDS = listOf("js", "shell")
            fun fromJson(o: JSONObject): Script? = runCatching {
                Script(
                    id = o.optString("id"),
                    name = o.optString("name"),
                    kind = o.optString("kind", "js").lowercase().let { if (it in SCRIPT_KINDS) it else "js" },
                    body = o.optString("body"),
                    onOpen = o.optBoolean("onOpen", false),
                    enabled = o.optBoolean("enabled", true),
                )
            }.getOrNull()
        }
    }

    private const val FILE = "scripts.json"
    private const val MAX_BODY = 4000
    private const val MAX_SCRIPTS = 16

    private fun file(context: Context, appId: String): File =
        File(MiniAppStorage.appDir(context, appId), FILE)

    fun load(context: Context, appId: String): List<Script> = runCatching {
        val f = file(context, appId)
        if (!f.isFile) return emptyList()
        val arr = JSONArray(f.readText())
        buildList {
            for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { o -> Script.fromJson(o)?.let { add(it) } }
        }
    }.getOrDefault(emptyList())

    /** [T-miniapp-id-collision] Aynı milisaniyede art arda ekleme id çakıştırmasın. */
    private fun uniqueId(prefix: String, existing: Set<String>): String {
        var n = 0
        while (true) {
            val id = prefix + System.currentTimeMillis().toString(36) + (if (n == 0) "" else "_$n")
            if (id !in existing) return id
            n++
        }
    }

    private fun save(context: Context, appId: String, list: List<Script>) {
        runCatching {
            MiniAppStorage.ensure(context, appId)
            val arr = JSONArray()
            list.forEach { arr.put(it.toJson()) }
            file(context, appId).writeText(arr.toString())
        }
    }

    fun add(context: Context, appId: String, script: Script): Result<Script> {
        if (script.body.isBlank()) return Result.failure(IllegalArgumentException("Betik gövdesi boş."))
        if (script.body.length > MAX_BODY) return Result.failure(IllegalArgumentException("Betik çok uzun (en fazla $MAX_BODY)."))
        val cur = load(context, appId)
        if (cur.size >= MAX_SCRIPTS) return Result.failure(IllegalStateException("En fazla $MAX_SCRIPTS betik."))
        val withId = if (script.id.isBlank()) script.copy(id = uniqueId("s", cur.map { it.id }.toSet())) else script
        val next = cur.filterNot { it.id == withId.id } + withId
        save(context, appId, next)
        return Result.success(withId)
    }

    fun remove(context: Context, appId: String, id: String): Boolean {
        val cur = load(context, appId)
        val next = cur.filterNot { it.id == id }
        if (next.size == cur.size) return false
        save(context, appId, next)
        return true
    }

    fun setEnabled(context: Context, appId: String, id: String, on: Boolean): Boolean {
        val cur = load(context, appId)
        if (cur.none { it.id == id }) return false
        save(context, appId, cur.map { if (it.id == id) it.copy(enabled = on) else it })
        return true
    }

    /** Görüntüleyicinin sayfa yüklenince enjekte edeceği JS betikleri. */
    fun enabledJs(context: Context, appId: String): List<String> =
        load(context, appId).filter { it.enabled && it.kind == "js" }.map { it.body }

    /** Uygulama açılışında koşacak shell betikleri (etkin + onOpen). */
    fun onOpenShell(context: Context, appId: String): List<Script> =
        load(context, appId).filter { it.enabled && it.kind == "shell" && it.onOpen }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Bir shell betiğini oturum sandbox'ında çalıştırır (60 sn). */
    suspend fun runShell(context: Context, sessionId: String, body: String): String =
        runCatching {
            withContext(Dispatchers.IO) {
                com.openminis.app.sandbox.ExecutionCoordinator
                    .execute(sessionId, body, timeout = 60_000L).output
            }
        }.getOrElse { "hata: ${it.message}" }

    /** Açılış shell betiklerini arka planda tetikler; kaç tanısının başladığını döner. */
    fun runOnOpenShell(context: Context, appId: String, sessionId: String?): Int {
        val scripts = onOpenShell(context, appId)
        if (scripts.isEmpty() || sessionId.isNullOrBlank()) return 0
        scripts.forEach { s ->
            scope.launch { runShell(context, sessionId, s.body) }
        }
        return scripts.size
    }
}
