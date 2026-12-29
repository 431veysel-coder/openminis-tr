package com.openminis.app.desktop

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * [T-miniapp-platform] "Son olaylar" şeridi — sohbet/MiniApp tarafında olan
 * işler masaüstü ekranına buradan yansır (DesktopPrefs.mirror açıksa).
 *
 * Kalıcı: `desktop_events` tercih dosyasında son [MAX] satır (JSON dizi)
 * tutulur; ekran `events` akışını izler.
 */
object DesktopEvents {
    private const val PREFS = "desktop_events"
    private const val KEY = "lines"
    private const val MAX = 24

    private val _events = MutableStateFlow<List<String>>(emptyList())
    val events: StateFlow<List<String>> = _events.asStateFlow()

    private val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())

    fun ensureLoaded(context: Context) {
        if (_events.value.isNotEmpty()) return
        val raw = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, "") ?: ""
        if (raw.isNotBlank()) {
            val lines = raw.split('\n').filter { it.isNotBlank() }.takeLast(MAX)
            _events.value = lines
        }
    }

    /** Yeni olay ekler (yansıtma kapalıysa yoksayar). */
    fun push(context: Context, text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        runCatching {
            if (!DesktopPrefs.mirror(context)) return
            val line = "${fmt.format(Date())} · ${t.take(160)}"
            val next = (_events.value + line).takeLast(MAX)
            _events.value = next
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY, next.joinToString("\n")).apply()
        }
    }

    fun clear(context: Context) {
        _events.value = emptyList()
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().remove(KEY).apply()
    }

    internal fun resetForTest(context: Context) {
        _events.value = emptyList()
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().commit()
    }
}
