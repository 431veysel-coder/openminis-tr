package com.openminis.app.miniapp

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * [T-mini-apps] Mini Uygulamalar Çekmecesi — veri modeli + kalıcı depo.
 *
 * "Mini uygulama", APK derlemeden eklenen küçük bir yetenektir: simge + ad +
 * bir eylem + isteğe bağlı parametreler. Uygulamanın kendi araç gereçleriyle
 * (sohbet istemi, rota, URL, kopyalama, sandbox komutu, başka bir mini
 * uygulama, araç çağrısı) bağlanır; bileşenler birbirini çağırabilir
 * (`run` → başka miniapp), çünkü her biri aynı runner üzerinden çalışır.
 *
 * Depolama: `files/miniapps/apps.json` (JSON). Her uygulama bir [MiniApp]
 * kaydıdır; `MinisApp`/ilk okuma `ensureLoaded` ile yükler.
 */
data class MiniApp(
    val id: String,
    val name: String,
    val desc: String = "",
    /** Simge anahtarı (UiPatchIcons kataloğu ile aynı adlar; bilinmeyen → spark). */
    val icon: String = "widgets",
    /** "prompt" | "route" | "url" | "copy" | "shell" | "miniapp" | "tool" | "text" | "web" */
    val kind: String = "prompt",
    /** Eylem gövdesi: prompt metni, rota, URL, kopyalanacak metin, komut, hedef miniapp id'si, araç adı. */
    val value: String = "",
    /** "tool" için JSON argümanları; "shell" için ek parametreler; "text" gövdesi. */
    val args: String = "",
    val color: String = "default",
    /** Aynı anda bir kez mi çalışsın (kilit). */
    val singleInstance: Boolean = false,
    /** Sıralama / kategori etiketi. */
    val category: String = "Genel",
    val order: Int = 100,
    val enabled: Boolean = true,
    val createdAtMs: Long = 0L,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("name", name).put("desc", desc).put("icon", icon)
        .put("kind", kind).put("value", value).put("args", args).put("color", color)
        .put("singleInstance", singleInstance).put("category", category)
        .put("order", order).put("enabled", enabled).put("createdAtMs", createdAtMs)

    fun isValid(): Boolean = name.isNotBlank() && name.length <= 60 &&
        kind in KINDS && value.length <= 8000

    companion object {
        // [T-miniapp-library] web: çekmecede bir uygulama gibi açılan HTML/JS mini uygulaması
    val KINDS = listOf("prompt", "route", "url", "copy", "shell", "miniapp", "tool", "text", "web")
        val COLORS = listOf("default", "accent", "success", "warn", "danger")
        val CATEGORIES = listOf("Genel", "Üretkenlik", "Araçlar", "Geliştirici", "İçerik", "Ekran")

        fun fromJson(o: JSONObject): MiniApp? = runCatching {
            MiniApp(
                id = o.optString("id"),
                name = o.optString("name"),
                desc = o.optString("desc", ""),
                icon = o.optString("icon", "widgets"),
                kind = o.optString("kind", "prompt"),
                value = o.optString("value", ""),
                args = o.optString("args", ""),
                color = o.optString("color", "default"),
                singleInstance = o.optBoolean("singleInstance", false),
                category = o.optString("category", "Genel"),
                order = o.optInt("order", 100),
                enabled = o.optBoolean("enabled", true),
                createdAtMs = o.optLong("createdAtMs", 0L),
            )
        }.getOrNull()
    }
}

object MiniAppStore {
    private const val MAX_APPS = 64
    private val _apps = MutableStateFlow<List<MiniApp>>(emptyList())
    val apps: StateFlow<List<MiniApp>> = _apps.asStateFlow()

    @Volatile private var loaded = false

    private fun file(context: Context): File =
        File(context.applicationContext.filesDir, "miniapps/apps.json")

    @Synchronized
    fun ensureLoaded(context: Context) {
        if (loaded) return
        loaded = true
        _apps.value = runCatching {
            val f = file(context)
            if (!f.exists()) return@runCatching emptyList()
            val arr = JSONArray(f.readText())
            buildList {
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { o -> MiniApp.fromJson(o)?.let { add(it) } }
                }
            }.sortedBy { it.order }
        }.getOrDefault(emptyList())
    }

    fun forContext(context: Context): List<MiniApp> {
        ensureLoaded(context)
        return _apps.value.filter { it.enabled }.sortedBy { it.order }
    }

    fun add(context: Context, app: MiniApp): Result<MiniApp> {
        ensureLoaded(context)
        if (!app.isValid()) return Result.failure(IllegalArgumentException("Geçersiz mini uygulama: ad ve tür kontrol et."))
        val cur = _apps.value
        if (cur.size >= MAX_APPS && cur.none { it.id == app.id }) {
            return Result.failure(IllegalStateException("En fazla $MAX_APPS mini uygulama."))
        }
        val withId = if (app.id.isBlank()) {
            // [T-miniapp-id-collision] aynı ms'de eklense bile id tekil kalsın
            var n = 0
            var id: String
            do { id = "ma" + System.currentTimeMillis().toString(36) + (if (n == 0) "" else "_$n"); n++ } while (cur.any { it.id == id })
            app.copy(id = id)
        } else app
        val next = (cur.filterNot { it.id == withId.id } + withId).sortedBy { it.order }
        _apps.value = next
        persist(context, next)
        return Result.success(withId)
    }

    fun remove(context: Context, id: String): Boolean {
        ensureLoaded(context)
        val cur = _apps.value
        val next = cur.filterNot { it.id == id }
        if (next.size == cur.size) return false
        _apps.value = next
        persist(context, next)
        // [T-miniapp-storage] uygulama silinince kalıcı dosyaları da gider
        com.openminis.app.miniapp.MiniAppStorage.remove(context, id)
        return true
    }

    fun setEnabled(context: Context, id: String, on: Boolean): Boolean {
        ensureLoaded(context)
        val cur = _apps.value
        if (cur.none { it.id == id }) return false
        _apps.value = cur.map { if (it.id == id) it.copy(enabled = on) else it }
        persist(context, _apps.value)
        return true
    }

    fun find(context: Context, idOrName: String): MiniApp? {
        ensureLoaded(context)
        return _apps.value.firstOrNull { it.id == idOrName || it.name.equals(idOrName, ignoreCase = true) }
    }

    private fun persist(context: Context, list: List<MiniApp>) {
        runCatching {
            val f = file(context)
            f.parentFile?.mkdirs()
            val arr = JSONArray()
            list.forEach { arr.put(it.toJson()) }
            f.writeText(arr.toString())
        }
    }

    /** Testler için: bellekteki durumu sıfırla. */
    internal fun resetForTest() {
        loaded = false
        _apps.value = emptyList()
    }
}
