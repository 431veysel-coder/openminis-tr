package com.openminis.app.data

/**
 * [T-model-connection] "Model ve Bağlantı" bölümünün sağlık panosu mantığı.
 *
 * Sağlayıcı başına gecikme/başarı özeti, geçerlilik (endpoint + anahtar)
 * kontrolü, anahtar maskeleme ve bağlantı sıralaması; UI yalnız gösterir.
 */
data class ConnectionProbe(
    val providerId: String,
    val ok: Boolean,
    val latencyMs: Long,
    val atMs: Long,
    val error: String = "",
)

data class ConnectionHealth(
    val providerId: String,
    val total: Int = 0,
    val okCount: Int = 0,
    val avgLatencyMs: Long = 0L,
    val lastOkAtMs: Long = 0L,
    val lastError: String = "",
) {
    fun okRate(): Double = if (total <= 0) 0.0 else okCount.toDouble() / total

    /** Sağlık düzeyi: ok≥%90 & büyük gecikme yok → GOOD, <50 → BAD, arası WARN. */
    fun level(): HealthLevel {
        if (total <= 0) return HealthLevel.UNKNOWN
        val rate = okRate()
        val slow = avgLatencyMs > 4000
        return when {
            rate >= 0.9 && !slow -> HealthLevel.GOOD
            rate < 0.5 -> HealthLevel.BAD
            else -> HealthLevel.WARN
        }
    }
}

enum class HealthLevel(val label: String) { GOOD("İyi"), WARN("Dikkat"), BAD("Kötü"), UNKNOWN("Bilinmiyor") }

/** Sağlayıcı ayarının bağlantı için yeterliliği. */
data class ConnectionCheck(val ok: Boolean, val problems: List<String>)

data class ProviderEndpoint(
    val baseUrl: String = "",
    val apiKey: String = "",
    val models: List<String> = emptyList(),
    val concurrentLimit: Int = 0,
) {
    fun maskedKey(): String = ModelConnection.maskApiKey(apiKey)
}

object ModelConnection {
    /** API anahtarı maskeleme: ilk 3 + son 2 açık, ortası •; kısa anahtar tümü. */
    fun maskApiKey(key: String): String {
        val k = key.trim()
        if (k.isEmpty()) return "—"
        if (k.length <= 8) return "•".repeat(k.length)
        return k.take(3) + "•".repeat(4) + k.takeLast(2)
    }

    /** Endpoint + anahtar geçerliliği; problem listesi kullanıcıya gösterilir. */
    fun checkEndpoint(baseUrl: String, apiKey: String, requiresKey: Boolean = true): ConnectionCheck {
        val problems = ArrayList<String>()
        val url = baseUrl.trim()
        if (url.isEmpty()) problems += "Base URL yok"
        else if (!Regex("^https?://[^\\s/]+(:\\d+)?(/.*)?$").matches(url)) problems += "Base URL geçersiz (http/https olmalı)"
        if (requiresKey && apiKey.trim().isEmpty()) problems += "API anahtarı yok"
        if (requiresKey && apiKey.trim().isNotEmpty() && apiKey.trim().any { it.isWhitespace() }) problems += "API anahtarı boşluk içeriyor"
        if (url.startsWith("http://") && !url.contains("localhost") && !url.contains("127.0.0.1") && !url.contains("10.0.2.2")) {
            problems += "Şifrelenmemiş http — anahtar yolda görünür"
        }
        return ConnectionCheck(problems.isEmpty(), problems)
    }

    /** Test sırası: başarısız provider önce, sonra yavaşlar, sonra ad. */
    fun probeOrder(health: List<ConnectionHealth>): List<String> =
        health.sortedWith(
            compareBy<ConnectionHealth> {
                when (it.level()) { HealthLevel.BAD -> 0; HealthLevel.UNKNOWN -> 1; HealthLevel.WARN -> 2 else -> 3 }
            }.thenByDescending { it.avgLatencyMs }.thenBy { it.providerId },
        ).map { it.providerId }

    /** Kayan pencere özeti (son [window] deneme). */
    fun summarize(providerId: String, probes: List<ConnectionProbe>, window: Int = 10): ConnectionHealth {
        val list = if (window > 0) probes.filter { it.providerId == providerId }.takeLast(window) else probes.filter { it.providerId == providerId }
        if (list.isEmpty()) return ConnectionHealth(providerId)
        val ok = list.filter { it.ok }
        return ConnectionHealth(
            providerId = providerId,
            total = list.size,
            okCount = ok.size,
            avgLatencyMs = list.map { it.latencyMs }.average().toLong(),
            lastOkAtMs = ok.maxOfOrNull { it.atMs } ?: 0L,
            lastError = list.lastOrNull { !it.ok }?.error.orEmpty(),
        )
    }

    /** Gecikme metni: "120 ms" / "1,2 sn". */
    fun formatLatency(ms: Long): String =
        if (ms < 1000) "$ms ms" else String.format(java.util.Locale.US, "%.1f sn", ms / 1000.0).replace('.', ',')

    /** Birden çok sağlayıcı için özet satır "3/5 iyi". */
    fun summarizeAll(byProvider: List<ConnectionHealth>): String {
        val good = byProvider.count { it.level() == HealthLevel.GOOD }
        val bad = byProvider.count { it.level() == HealthLevel.BAD }
        return if (byProvider.isEmpty()) "Bağlantı yok" else "$good/${byProvider.size} iyi" + if (bad > 0) ", $bad kötü" else ""
    }

    /** Model listesini tuş/kırpma ile süzme (panodaki arama kutusu). */
    fun filterModels(models: List<String>, query: String): List<String> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return models.sortedBy { it.lowercase() }
        return models.filter { it.lowercase().contains(q) }.sortedWith(
            compareByDescending<String> { it.lowercase().startsWith(q) }.thenBy { it.lowercase() },
        )
    }
}
