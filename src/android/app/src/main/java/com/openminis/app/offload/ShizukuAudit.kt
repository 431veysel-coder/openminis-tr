package com.openminis.app.offload

/**
 * [T-shizuku-audit] Yükseltilmiş komutların denetim kaydı (son 200 işlem,
 * sırlar maskeli), komut kararı (ALLOW / CONFIRM / DENY) ve hız sınırı.
 *
 * Saf Kotlin — Android bağımlılığı yok; yürütme katmanı karar verirken
 * buradaki fonksiyonları çağırır.
 */
enum class ShizukuDecision { ALLOW, CONFIRM, DENY }

data class ShizukuAuditEntry(
    val atMs: Long,
    val command: String,
    val decision: ShizukuDecision,
    val ok: Boolean = false,
    val durationMs: Long = 0L,
)

object ShizukuAudit {
    const val MAX_ENTRIES = 200

    /** Sır eşleşmeleri: password=, token=, Bearer …, sk-…, ghp_…, uzun hex. */
    private val SECRET_RULES: List<Pair<Regex, String>> = listOf(
        Regex("(?i)(password|passwd|pwd|token|secret|apikey|api_key)=([^\\s\"']+)") to "$1=***",
        Regex("(?i)bearer\\s+[A-Za-z0-9._-]{8,}") to "Bearer ***",
        Regex("\\b(sk|pk|rk)-[A-Za-z0-9]{8,}") to "***",
        Regex("\\bgh[pousr]_[A-Za-z0-9]{8,}") to "***",
        Regex("\\b[0-9a-fA-F]{32,}\\b") to "***",
        Regex("://[^/@\\s]+@") to "://***@",
    )

    /** Komut metnindeki sırları `***` yapar; satır uzunluğu 400'de kırpılır. */
    fun mask(command: String): String {
        var out = command.take(400)
        SECRET_RULES.forEach { (re, repl) -> out = re.replace(out, repl) }
        return out
    }

    /** FIFO: en yeni sonda, 200'ü aşınca baştan düşer. */
    fun append(entries: List<ShizukuAuditEntry>, e: ShizukuAuditEntry): List<ShizukuAuditEntry> =
        (entries + e).takeLast(MAX_ENTRIES)

    /**
     * Karar: kabuk operatörü içeren komut DENY; yıkıcı desenler CONFIRM; diğerleri ALLOW.
     */
    fun decide(command: String, requiresConfirm: Boolean = false): ShizukuDecision {
        if (ShizukuCapabilityMatrix.validateCommand(command) != null) return ShizukuDecision.DENY
        if (requiresConfirm || isDestructive(command)) return ShizukuDecision.CONFIRM
        return ShizukuDecision.ALLOW
    }

    /** Yıkıcı komut desenleri: silme, kaldırma, yeniden başlatma, ayar yazma. */
    fun isDestructive(command: String): Boolean {
        val c = command.trim().lowercase()
        val patterns = listOf(
            "rm -rf", "rm -r", "pm uninstall", "pm clear", "reboot", "settings put",
            "appops set", "am force-stop", "input text", "killall", "svc power",
        )
        return patterns.any { c.contains(it) }
    }

    /** Son [n] kayıt (en yeni sonda). */
    fun tail(entries: List<ShizukuAuditEntry>, n: Int): List<ShizukuAuditEntry> =
        if (n <= 0) emptyList() else entries.takeLast(n)
}

/** [T-shizuku-rate-limit] Kayan pencere hız sınırı: son [windowMs] içinde en çok [max] komut. */
class ShizukuRateLimiter(
    private val max: Int = 30,
    private val windowMs: Long = 60_000L,
) {
    private val stamps = ArrayDeque<Long>()

    /** Kayıt yapmadan denetler: izin varsa true. */
    fun allow(nowMs: Long): Boolean {
        prune(nowMs)
        return stamps.size < max
    }

    /** İzin varsa damgayı ekler ve true döner. */
    fun record(nowMs: Long): Boolean {
        prune(nowMs)
        if (stamps.size >= max) return false
        stamps.addLast(nowMs)
        return true
    }

    /** Sınır aşıldıysa kaç ms sonra açılacağını döner; açıksa 0. */
    fun retryAfterMs(nowMs: Long): Long {
        prune(nowMs)
        if (stamps.size < max) return 0L
        val oldest = stamps.firstOrNull() ?: return 0L
        return (oldest + windowMs - nowMs).coerceAtLeast(0L)
    }

    private fun prune(nowMs: Long) {
        while (stamps.isNotEmpty() && nowMs - stamps.first() > windowMs) stamps.removeFirst()
    }
}
