package com.openminis.app.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * [T-miniapp-platform] Masaüstü pencere yöneticisi (oturumluk, disk yok).
 *
 * Her pencere bir [Window] kaydıdır: kimlik, tür (miniapp/linux/terminal/chat/
 * apps/production), başlık, konum/size (normalize 0..1 alan), z-sırası ve
 * küçültülmüş bayrağı. Aynı tür+kimlik ikinci kez açılırsa mevcut pencere öne
 * alınır (tek örnek). Sürükleme [move] ile normalize konumu günceller; ekran
 * dışına taşmayı önlemek için [clamp] uygulanır.
 *
 * Pencere içeriğini yönlendirmek ekranın işidir (tür → hedef ekran/uygulama);
 * burada yalnız durum tutulur. Testler bu sınıfı doğrudan koşar.
 */
object DesktopWindowStore {

    data class Window(
        val id: String,
        val kind: String,
        /** MiniApp id'si, Linux app id'si veya hedef rota anahtarı. */
        val target: String = "",
        val title: String,
        val x: Float = 0.08f,
        val y: Float = 0.12f,
        val w: Float = 0.84f,
        val h: Float = 0.56f,
        val z: Int = 0,
        val minimized: Boolean = false,
        /** [T-desktop-window-lock] true ise AI open/move/close reddedilir (E_LOCKED). */
        val locked: Boolean = false,
        /** [T-desktop-window-max] true ise tam ekran; çözmede [restoreW]/[restoreH] geri gelir. */
        val maximized: Boolean = false,
        val restoreX: Float = 0.08f,
        val restoreY: Float = 0.12f,
        val restoreW: Float = 0.84f,
        val restoreH: Float = 0.56f,
    )

    val KINDS = listOf("miniapp", "linux", "terminal", "chat", "apps", "production")

    private val _windows = MutableStateFlow<List<Window>>(emptyList())
    val windows: StateFlow<List<Window>> = _windows.asStateFlow()

    /** Masaüstü açık mı? AI/pencere tetikleri bunu kontrol eder. */
    var visible: Boolean by mutableStateOf(false)

    private var nextZ = 1
    private var seq = 0

    fun windowId(kind: String, target: String): String = "$kind:" + (target.ifBlank { "_" })

    /** Pencere açar; aynı tür+hedef varsa öne getirir ve küçültüldüyse geri açar. */
    @Synchronized
    fun open(kind: String, target: String = "", title: String): Window? {
        if (kind !in KINDS) return null
        val id = windowId(kind, target)
        val existing = _windows.value.firstOrNull { it.id == id }
        if (existing != null) {
            val raised = existing.copy(z = nextZ++, minimized = false)
            _windows.value = _windows.value.map { if (it.id == id) raised else it }
            return raised
        }
        if (_windows.value.size >= MAX_WINDOWS) {
            // en arkadaki (z en küçük) pencereyi kaldır
            val victim = _windows.value.minByOrNull { it.z } ?: return null
            _windows.value = _windows.value.filter { it.id != victim.id }
        }
        val n = seq++
        val cascade = (n % 4) * 0.04f
        val w = Window(
            id = id, kind = kind, target = target, title = title.take(40),
            x = (0.06f + cascade).coerceAtMost(0.22f),
            y = (0.12f + cascade).coerceAtMost(0.30f),
            z = nextZ++,
        )
        _windows.value = _windows.value + w
        return w
    }

    @Synchronized
    fun close(id: String): Boolean {
        val had = _windows.value.any { it.id == id }
        _windows.value = _windows.value.filter { it.id != id }
        return had
    }

    @Synchronized
    fun closeAll() {
        _windows.value = emptyList()
    }

    @Synchronized
    fun minimize(id: String, minimized: Boolean = true): Boolean {
        if (_windows.value.none { it.id == id }) return false
        _windows.value = _windows.value.map { if (it.id == id) it.copy(minimized = minimized) else it }
        return true
    }

    @Synchronized
    fun focus(id: String): Boolean {
        if (_windows.value.none { it.id == id }) return false
        _windows.value = _windows.value.map { if (it.id == id) it.copy(z = nextZ++, minimized = false) else it }
        return true
    }

    /** Sürükleme: pencereyi normalize (0..1) konuma taşır, kenarlardan taşmayı kırpar. */
    @Synchronized
    fun move(id: String, dx: Float, dy: Float): Boolean {
        val w = _windows.value.firstOrNull { it.id == id } ?: return false
        val nx = clamp(w.x + dx, 0f, 1f - w.w)
        val ny = clamp(w.y + dy, 0f, 1f - w.h)
        _windows.value = _windows.value.map { if (it.id == id) it.copy(x = nx, y = ny, z = nextZ++) else it }
        return true
    }

    /** [T-desktop-window-resize] Pencere boyutunu normalize aralıkta günceller. */
    @Synchronized
    fun resize(id: String, w: Float, h: Float): Boolean {
        val cur = _windows.value.firstOrNull { it.id == id } ?: return false
        if (cur.maximized) return false
        val cw = w.coerceIn(0.3f, 1f)
        val ch = h.coerceIn(0.2f, 1f)
        _windows.value = _windows.value.map {
            if (it.id == id) it.copy(w = cw, h = ch, x = clamp(it.x, 0f, 1f - cw), y = clamp(it.y, 0f, 1f - ch), z = nextZ++) else it
        }
        return true
    }

    /** [T-desktop-window-max] Büyüt/küçült; eski geometri restore* alanlarında saklanır. */
    @Synchronized
    fun maximize(id: String, on: Boolean): Boolean {
        val cur = _windows.value.firstOrNull { it.id == id } ?: return false
        if (cur.maximized == on) return true
        _windows.value = _windows.value.map {
            if (it.id != id) it else if (on) {
                it.copy(
                    maximized = true, x = 0f, y = 0f, w = 1f, h = 1f, z = nextZ++,
                    restoreX = it.x, restoreY = it.y, restoreW = it.w, restoreH = it.h,
                )
            } else {
                it.copy(
                    maximized = false, x = it.restoreX, y = it.restoreY, w = it.restoreW, h = it.restoreH, z = nextZ++,
                )
            }
        }
        return true
    }

    /** [T-desktop-window-lock] Kilitli pencerede AI eylemleri reddedilir. */
    @Synchronized
    fun setLocked(id: String, locked: Boolean): Boolean {
        if (_windows.value.none { it.id == id }) return false
        _windows.value = _windows.value.map { if (it.id == id) it.copy(locked = locked) else it }
        return true
    }

    /** [T-desktop-window-lock] AI eyleminin kapı denetimi: kilitliyse neden döner. */
    fun aiBlockReason(id: String): String? {
        val w = _windows.value.firstOrNull { it.id == id } ?: return "pencere yok: $id"
        return if (w.locked) "E_LOCKED: pencere kilitli: $id" else null
    }

    /** Koordinat/ boyut değerlerini aralığa sıkıştırır (AI'dan gelen isteklerde). */
    fun clampWindow(x: Float, y: Float, w: Float, h: Float): Window {
        val cw = w.coerceIn(0.3f, 1f)
        val ch = h.coerceIn(0.2f, 1f)
        return Window(
            id = "", kind = "", title = "",
            x = clamp(x, 0f, 1f - cw), y = clamp(y, 0f, 1f - ch), w = cw, h = ch,
        )
    }

    private fun clamp(v: Float, lo: Float, hi: Float): Float = if (v < lo) lo else if (v > hi) hi else v

    /** En üstteki (görünür, küçültülmemiş) pencere. */
    fun top(): Window? = _windows.value.filter { !it.minimized }.maxByOrNull { it.z }

    fun toJson(): JSONArray {
        val a = JSONArray()
        _windows.value.sortedBy { it.z }.forEach { w ->
            a.put(JSONObject().put("id", w.id).put("kind", w.kind).put("target", w.target)
                .put("title", w.title).put("x", w.x).put("y", w.y).put("w", w.w).put("h", w.h)
                .put("z", w.z).put("minimized", w.minimized)
                .put("locked", w.locked).put("maximized", w.maximized)
                .put("restoreX", w.restoreX).put("restoreY", w.restoreY)
                .put("restoreW", w.restoreW).put("restoreH", w.restoreH))
        }
        return a
    }

    internal fun resetForTest() {
        _windows.value = emptyList()
        nextZ = 1; seq = 0; visible = false
    }

    const val MAX_WINDOWS = 6
}

/**
 * [T-miniapp-platform] Pencere türü → hedef eylem çözümleyici.
 *
 * Masaüstü ekranından ve AI'nın `desktop.open` çağrısından aynı sözleşmeyle
 * kullanılır: `miniapp` → MiniApp görüntüleyici, `linux` → PRoot terminali
 * çalıştır komutu, `terminal` → boş terminal, `chat`/`apps`/`production` → rota.
 */
object DesktopWindowRouter {
    /** Yalnız harf/rakam/tire/altçizgi — nokta da reddedilir (yol kaçışı imkânsız). */
    private fun safe(t: String) = t.filter { it.isLetterOrDigit() || it == '-' || it == '_' }

    data class Target(val kind: String, val title: String, val route: String?, val command: String?)

    fun resolve(kind: String, target: String, label: String): Target? = when (kind) {
        "miniapp" -> if (target.isBlank()) null else Target(kind, label.ifBlank { target }, com.openminis.app.navigation.Routes.miniAppViewer(target), null)
        "linux" -> if (safe(target).isBlank()) null else Target(kind, label.ifBlank { target }, null,
            "bash /var/minis/shared/linux-apps/" + safe(target) + "/run.sh")
        "terminal" -> Target(kind, label.ifBlank { "Terminal" }, com.openminis.app.navigation.Routes.terminal(), null)
        "chat" -> Target(kind, label.ifBlank { "Sohbet" }, com.openminis.app.navigation.Routes.chat("__new__" + java.util.UUID.randomUUID()), null)
        "apps" -> Target(kind, label.ifBlank { "Uygulamalarım" }, com.openminis.app.navigation.Routes.MINIAPP_HUB, null)
        // [FIX-miniapp-single-entry] tek giriş: Hub (Üret bölümü içinde)
        "production" -> Target(kind, label.ifBlank { "Üretim" }, com.openminis.app.navigation.Routes.MINIAPP_HUB, null)
        else -> null
    }
}
