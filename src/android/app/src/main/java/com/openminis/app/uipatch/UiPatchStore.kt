package com.openminis.app.uipatch

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/**
 * [T-runtime-ui-patch] Yama deposu — tek kaynak (StateFlow + SharedPreferences + dosya yansısı).
 *
 * Ekranlar [patches] ve [texts] akışlarını toplar; [add]/[remove]/[setEnabled]/
 * [setText] çağrısı anında tüm dinleyen ekranları yeniden çizer.
 *
 * **Dosya yansısı (derlemesiz genişletme):** durum aynı zamanda
 * `<filesDir>/minis-global/shared/uipatch/patches.json` dosyasına yazılır —
 * guest'te karşılığı `/var/minis/shared/uipatch/patches.json`. CLI (`minis ui patch ...`)
 * ya da ajan shell ile bu dosyayı düzenlerse [refreshIfChanged] değişikliği
 * yakalar (mtime) ve ekran kendiliğinden güncellenir. İki yön de derlemesizdir.
 */
object UiPatchStore {
    private const val PREFS = "runtime_ui_patches"
    private const val KEY = "patches_json"
    private const val KEY_TEXTS = "texts_json"
    private const val MAX_PATCHES = 32
    private const val MIRROR_SUBPATH = "minis-global/shared/uipatch/patches.json"

    private val _patches = MutableStateFlow<List<UiPatch>>(emptyList())
    val patches: StateFlow<List<UiPatch>> = _patches.asStateFlow()

    /** Dizge anahtarı → yeni metin (ör. "git_panel_changes" → "Değişikliklerim"). */
    private val _texts = MutableStateFlow<Map<String, String>>(emptyMap())
    val texts: StateFlow<Map<String, String>> = _texts.asStateFlow()

    @Volatile private var loaded = false
    @Volatile private var lastMirrorMs: Long = -1L

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun mirrorFile(context: Context): File =
        File(context.applicationContext.filesDir, MIRROR_SUBPATH)

    fun ensureLoaded(context: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            val f = mirrorFile(context)
            if (f.isFile) {
                val raw = runCatching { f.readText() }.getOrDefault("")
                val (p, t) = UiPatchCodec.decodeBundle(raw)
                if (p.isNotEmpty() || t.isNotEmpty()) {
                    _patches.value = p.sortedBy { it.order }
                    _texts.value = t
                    lastMirrorMs = f.lastModified()
                    loaded = true
                    return
                }
            }
            val pr = prefs(context)
            _patches.value = UiPatchCodec.decode(pr.getString(KEY, "") ?: "")
            _texts.value = decodeTexts(pr.getString(KEY_TEXTS, "") ?: "")
            loaded = true
        }
    }

    /** Guest/CLI dosyayı değiştirdiyse yeniden yükle (ucuz: yalnız mtime karşılaştırır). */
    fun refreshIfChanged(context: Context) {
        val f = mirrorFile(context)
        val ms = if (f.isFile) f.lastModified() else 0L
        if (ms <= 0L || ms == lastMirrorMs) return
        val raw = runCatching { f.readText() }.getOrDefault("")
        val (p, t) = UiPatchCodec.decodeBundle(raw)
        if (p.isEmpty() && t.isEmpty() && raw.isNotBlank()) return
        _patches.value = p.sortedBy { it.order }
        _texts.value = t
        lastMirrorMs = ms
        loaded = true
    }

    private fun decodeTexts(raw: String): Map<String, String> {
        if (raw.isBlank()) return emptyMap()
        val o = runCatching { org.json.JSONObject(raw) }.getOrNull() ?: return emptyMap()
        val out = mutableMapOf<String, String>()
        val keys = o.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val v = o.optString(k)
            if (k.isNotBlank() && v.isNotBlank()) out[k] = v
        }
        return out
    }

    private fun persist(context: Context) {
        val p = _patches.value
        val t = _texts.value
        prefs(context).edit()
            .putString(KEY, UiPatchCodec.encode(p))
            .putString(KEY_TEXTS, org.json.JSONObject(t).toString())
            .apply()
        runCatching {
            val f = mirrorFile(context)
            f.parentFile?.mkdirs()
            f.writeText(UiPatchCodec.encodeBundle(p, t))
            lastMirrorMs = f.lastModified()
        }
    }

    /** Ekranda gösterilecek etkin yamalar (sıralı). */
    fun forScreen(screen: String): List<UiPatch> =
        _patches.value.filter { it.enabled && (it.screen == screen || it.screen == "*") }.sortedBy { it.order }

    fun add(context: Context, patch: UiPatch): Result<UiPatch> {
        ensureLoaded(context)
        if (!patch.isValid()) return Result.failure(IllegalArgumentException("Geçersiz yama: alanları kontrol edin."))
        val cur = _patches.value
        if (cur.size >= MAX_PATCHES) return Result.failure(IllegalStateException("En fazla $MAX_PATCHES yama."))
        val withId = if (patch.id.isBlank()) patch.copy(id = "p" + System.currentTimeMillis().toString(36)) else patch
        val next = cur.filterNot { it.id == withId.id } + withId
        _patches.value = next.sortedBy { it.order }
        persist(context)
        return Result.success(withId)
    }

    fun remove(context: Context, id: String): Boolean {
        ensureLoaded(context)
        val cur = _patches.value
        val next = cur.filterNot { it.id == id }
        if (next.size == cur.size) return false
        _patches.value = next
        persist(context)
        return true
    }

    fun setEnabled(context: Context, id: String, on: Boolean): Boolean {
        ensureLoaded(context)
        val cur = _patches.value
        if (cur.none { it.id == id }) return false
        _patches.value = cur.map { if (it.id == id) it.copy(enabled = on) else it }
        persist(context)
        return true
    }

    fun clear(context: Context, screen: String? = null) {
        ensureLoaded(context)
        _patches.value = if (screen.isNullOrBlank()) emptyList() else _patches.value.filterNot { it.screen == screen }
        persist(context)
    }

    /** Dizgeyi geçersiz kıl: [key] kaynak adı (ör. "git_panel_changes"). */
    fun setText(context: Context, key: String, text: String) {
        ensureLoaded(context)
        val k = key.trim()
        if (k.isEmpty() || text.isBlank()) return
        _texts.value = _texts.value + (k to text.trim())
        persist(context)
    }

    fun clearText(context: Context, key: String? = null) {
        ensureLoaded(context)
        _texts.value = if (key.isNullOrBlank()) emptyMap() else _texts.value - key.trim()
        persist(context)
    }
}
