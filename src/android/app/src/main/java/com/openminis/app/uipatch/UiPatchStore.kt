package com.openminis.app.uipatch

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * [T-runtime-ui-patch] Yama deposu — tek kaynak (StateFlow + SharedPreferences).
 *
 * Ekranlar [patches] akışını toplar; [add]/[remove]/[setEnabled] çağrısı
 * anında tüm dinleyen ekranları yeniden çizer. Diske JSON olarak yazılır,
 * uygulama yeniden başlasa da yama kalır.
 */
object UiPatchStore {
    private const val PREFS = "runtime_ui_patches"
    private const val KEY = "patches_json"
    private const val MAX_PATCHES = 24

    private val _patches = MutableStateFlow<List<UiPatch>>(emptyList())
    val patches: StateFlow<List<UiPatch>> = _patches.asStateFlow()

    @Volatile private var loaded = false

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun ensureLoaded(context: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            _patches.value = UiPatchCodec.decode(prefs(context).getString(KEY, "") ?: "")
            loaded = true
        }
    }

    private fun persist(context: Context, list: List<UiPatch>) {
        _patches.value = list
        prefs(context).edit().putString(KEY, UiPatchCodec.encode(list)).apply()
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
        persist(context, next.sortedBy { it.order })
        return Result.success(withId)
    }

    fun remove(context: Context, id: String): Boolean {
        ensureLoaded(context)
        val cur = _patches.value
        val next = cur.filterNot { it.id == id }
        if (next.size == cur.size) return false
        persist(context, next)
        return true
    }

    fun setEnabled(context: Context, id: String, on: Boolean): Boolean {
        ensureLoaded(context)
        val cur = _patches.value
        if (cur.none { it.id == id }) return false
        persist(context, cur.map { if (it.id == id) it.copy(enabled = on) else it })
        return true
    }

    fun clear(context: Context, screen: String? = null) {
        ensureLoaded(context)
        val next = if (screen.isNullOrBlank()) emptyList() else _patches.value.filterNot { it.screen == screen }
        persist(context, next)
    }
}
