package com.openminis.app.gitprep

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * [T-git-prep-status] Dosya hazırlık durumu deposu (StateFlow + SharedPreferences).
 *
 * Git paneli satırları [items] akışını toplar; ajan `git_prep` aracıyla
 * durumu yazdığı anda rozet güncellenir. [GitTaskDesk] görevi almadan önce
 * [GitPrepGate] üzerinden bu depoya bakar.
 */
object GitPrepStore {
    private const val PREFS = "minis_git_prep"
    private const val KEY = "items_json"
    private const val MAX_ITEMS = 200

    private val _items = MutableStateFlow<List<GitPrepItem>>(emptyList())
    val items: StateFlow<List<GitPrepItem>> = _items.asStateFlow()

    @Volatile private var loaded = false

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun ensureLoaded(ctx: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            _items.value = GitPrepCodec.decode(prefs(ctx).getString(KEY, "") ?: "")
            loaded = true
        }
    }

    private fun persist(ctx: Context, list: List<GitPrepItem>) {
        val next = list.take(MAX_ITEMS)
        _items.value = next
        prefs(ctx).edit().putString(KEY, GitPrepCodec.encode(next)).apply()
    }

    fun set(ctx: Context, path: String, status: GitPrepStatus, note: String = ""): GitPrepItem {
        ensureLoaded(ctx)
        val item = GitPrepItem(path.trim(), status, note.trim().take(160), System.currentTimeMillis())
        val next = _items.value.filterNot { it.path == item.path } + item
        persist(ctx, next.sortedByDescending { it.updatedAtMs })
        return item
    }

    fun clear(ctx: Context, path: String? = null): Boolean {
        ensureLoaded(ctx)
        val next = if (path.isNullOrBlank()) emptyList() else _items.value.filterNot { it.path == path }
        if (next.size == _items.value.size) return false
        persist(ctx, next)
        return true
    }

    fun forPath(path: String): GitPrepItem? = _items.value.firstOrNull { it.path == path }

    fun summary(ctx: Context): String {
        ensureLoaded(ctx)
        val list = _items.value
        if (list.isEmpty()) return "Hazırlık durumu girilmemiş dosya yok."
        val by = list.groupBy { it.status }
        return buildString {
            append("${list.size} dosya: ")
            append(GitPrepStatus.entries.joinToString(" · ") { st -> "${st.label} ${by[st]?.size ?: 0}" })
            append("\n")
            for (it in list) {
                append("  ${it.status.glyph} ${it.path} — ${it.status.label}")
                if (it.note.isNotBlank()) append(" (${it.note})")
                append("\n")
            }
        }.trimEnd()
    }
}
