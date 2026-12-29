package com.openminis.app.browser

/**
 * Ajan tarayıcısı için sanal ekran tahsis havuzu (saf Kotlin, Android bağımsız).
 *
 * Kurallar:
 *  - Tembel tahsis: ekran yalnız [acquire] çağrılınca ayrılır; oturum yoksa
 *    hiçbir kaynak tutulmaz.
 *  - Sert üst sınır [MAX_LIVE] (=2) canlı ekran; aşılırsa LRU oturum boşaltılır
 *    ([VirtualScreenManager.MAX_SCREENS] ile aynı üst sınır).
 *  - Bir oturum aynı ekranı [acquire] ile tekrar kullanır; [release] ile bırakır.
 *  - Oturum sonu / uygulama arka plana atılması: [releaseAll] /
 *    [onAppBackgrounded] tüm ekranları serbest bırakır.
 *  - Sızıntı tespiti: [detectLeaks] boşta kalan canlı ekranları bildirir;
 *    [sweepIdle] bunları otomatik kapatır. Boşaltma hataları yutulmaz, sayılır
 *    ([releaseFailureCount]) ve havuzu çökertmez.
 *
 * Gerçek tahsis [Allocator] + [Handle] dikişleriyle dışarıdan verilir; testte
 * sahte uygulama, üretimde VirtualScreenManager / VirtualDisplayRuntime sarmalayıcısı.
 */
class BrowserVirtualDisplayPool(
    private val allocator: Allocator,
    val maxLive: Int = MAX_LIVE,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val idleTimeoutMs: Long = DEFAULT_IDLE_TIMEOUT_MS,
) {
    companion object {
        /** En fazla 2 canlı sanal ekran — VirtualScreenManager.MAX_SCREENS ile aynı. */
        const val MAX_LIVE = 2
        const val DEFAULT_WIDTH = 1080
        const val DEFAULT_HEIGHT = 1920
        const val DEFAULT_DPI = 320
        /** İşsiz kalan ekran oturumu bu süre sonra sızıntı sayılır. */
        const val DEFAULT_IDLE_TIMEOUT_MS = 15 * 60 * 1000L
    }

    /** Ekran tahsis dikişi. null = kaynak yok; istisna havuzca izole edilir. */
    fun interface Allocator {
        fun allocate(request: Request): Handle?
    }

    /** Canlı sanal ekran tutamacı. */
    interface Handle {
        val displayId: Int
        fun release()
    }

    data class Request(
        val sessionId: String,
        val width: Int = DEFAULT_WIDTH,
        val height: Int = DEFAULT_HEIGHT,
        val dpi: Int = DEFAULT_DPI,
    )

    /** Havuzdaki bir oturumun canlı ekranı. */
    class Slot(
        val sessionId: String,
        val request: Request,
        val handle: Handle,
        val allocatedAtMs: Long,
        @Volatile var lastUsedAtMs: Long,
    ) {
        val displayId: Int get() = handle.displayId
    }

    /** Tahsis sonucu: başarıda slot, hatada neden + ne yapmalı. */
    sealed class Outcome {
        data class Acquired(
            val slot: Slot,
            /** true = yeni ekran açıldı, false = mevcut oturum ekranı yeniden kullanıldı. */
            val created: Boolean,
            /** LRU ile boşaltılan oturum (varsa). */
            val evictedSessionId: String? = null,
        ) : Outcome()

        data class Failed(
            val reason: String,
            val guidance: String,
            val evictedSessionId: String? = null,
        ) : Outcome()
    }

    /** Sızıntı adayı: hâlâ canlı duran, eşiği aşmış oturum. */
    data class Leak(val sessionId: String, val displayId: Int, val idleMs: Long)

    private val slots = LinkedHashMap<String, Slot>()

    var allocatedTotal: Int = 0
        private set
    var releasedTotal: Int = 0
        private set
    /** Handle.release() istisna fırlattığında artar; slot yine de düşülür. */
    var releaseFailureCount: Int = 0
        private set

    init {
        require(maxLive in 1..MAX_LIVE) { "maxLive 1..$MAX_LIVE olmalı: $maxLive" }
        require(idleTimeoutMs > 0L) { "idleTimeoutMs pozitif olmalı: $idleTimeoutMs" }
    }

    val liveCount: Int
        @Synchronized get() = slots.size

    fun liveSessionIds(): List<String> = synchronized(this) { slots.keys.toList() }

    fun slotOf(sessionId: String): Slot? = synchronized(this) { slots[sessionId] }

    /**
     * Oturum için sanal ekran al (tembel). Aynı oturum varsa dokunup döndürür;
     * yoksa gerekirse LRU boşaltıp yeni ekran tahsis eder.
     */
    @Synchronized
    fun acquire(
        sessionId: String,
        width: Int = DEFAULT_WIDTH,
        height: Int = DEFAULT_HEIGHT,
        dpi: Int = DEFAULT_DPI,
    ): Outcome {
        val now = clock()
        slots[sessionId]?.let { existing ->
            existing.lastUsedAtMs = now
            return Outcome.Acquired(slot = existing, created = false)
        }
        val request = Request(sessionId, width, height, dpi)
        var evicted: String? = null
        if (slots.size >= maxLive) {
            val victim = slots.values.minByOrNull { it.lastUsedAtMs } ?: return Outcome.Failed(
                reason = "Sanal ekran havuzu dolu ama boşaltılacak oturum bulunamadı.",
                guidance = "Önce mevcut oturumlardan birini release(sessionId) ile kapatın.",
            )
            evicted = victim.sessionId
            dropSlot(victim.sessionId)
        }
        val handle = try {
            allocator.allocate(request)
        } catch (e: Exception) {
            return Outcome.Failed(
                reason = "Sanal ekran tahsisi istisna attı: ${e.message ?: e.javaClass.simpleName}",
                guidance = "Sanal ekran desteğini (VirtualScreenManager / ROM desteği) kontrol edip " +
                    "yeniden deneyin; erişilebilirlik yolu (ui_read/ui_action) yedek yoldur.",
                evictedSessionId = evicted,
            )
        }
        if (handle == null) {
            return Outcome.Failed(
                reason = "Sanal ekran sağlayıcısı tahsis için null döndü (kaynak veya ROM desteği yok).",
                guidance = "Sanal ekran sağlayıcısının hazır olduğunu doğrulayın ya da erişilebilirlik " +
                    "yoluna (ui_read/ui_action) dönün; ekran açılmadı.",
                evictedSessionId = evicted,
            )
        }
        val slot = Slot(
            sessionId = sessionId,
            request = request,
            handle = handle,
            allocatedAtMs = now,
            lastUsedAtMs = now,
        )
        slots[sessionId] = slot
        allocatedTotal += 1
        return Outcome.Acquired(slot = slot, created = true, evictedSessionId = evicted)
    }

    /** Son kullanım zamanını güncelle (girdi/ekran görüntüsü işlemlerinde). */
    @Synchronized
    fun touch(sessionId: String): Boolean {
        val slot = slots[sessionId] ?: return false
        slot.lastUsedAtMs = clock()
        return true
    }

    /** Oturumun ekranını bırak. true = bir ekran serbest kaldı. */
    @Synchronized
    fun release(sessionId: String): Boolean {
        if (!slots.containsKey(sessionId)) return false
        dropSlot(sessionId)
        return true
    }

    /** Görev sonu / kapanış: tüm ekranları sırayla bırak. Serbest kalan sayısını döndürür. */
    @Synchronized
    fun releaseAll(reason: String = "release_all"): Int {
        val ids = slots.keys.toList()
        var released = 0
        for (id in ids) {
            if (release(id)) released += 1
        }
        return released
    }

    /** Uygulama arka plana atıldığında (onStop) tüm ekranları kapat. */
    fun onAppBackgrounded(): Int = releaseAll("app_backgrounded")

    /**
     * Boşta kalan (sızıntı) oturumları kapat ve kimliklerini döndür.
     * Eşik: [timeoutMs] (verilmezse yapılandırılmış [idleTimeoutMs]).
     */
    fun sweepIdle(nowMs: Long = clock(), timeoutMs: Long = idleTimeoutMs): List<String> = synchronized(this) {
        val leaked = slots.values.filter { nowMs - it.lastUsedAtMs >= timeoutMs }.map { it.sessionId }
        for (id in leaked) dropSlot(id)
        leaked
    }

    /** Sızıntı raporu: eşiği aşan hâlâ canlı oturumlar (kapatmaz). */
    fun detectLeaks(nowMs: Long = clock(), timeoutMs: Long = idleTimeoutMs): List<Leak> = synchronized(this) {
        slots.values
            .filter { nowMs - it.lastUsedAtMs >= timeoutMs }
            .map { Leak(it.sessionId, it.handle.displayId, nowMs - it.lastUsedAtMs) }
    }

    // Slot'u düşür ve tutamacı izole biçimde bırak; hata havuzu çökertmez.
    private fun dropSlot(sessionId: String) {
        val slot = slots.remove(sessionId) ?: return
        try {
            slot.handle.release()
            releasedTotal += 1
        } catch (_: Exception) {
            releaseFailureCount += 1
            // Sızıntı sayacına eklenir; slot yine de havuzdan çıkarıldı.
        }
    }
}
