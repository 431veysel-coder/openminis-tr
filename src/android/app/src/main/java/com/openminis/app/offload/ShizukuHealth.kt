package com.openminis.app.offload

/**
 * [T-shizuku-health] Shizuku katmanı tanılama modeli — saf Kotlin.
 *
 * Yükseltme (root ↔ Shizuku ↔ yok) seçimi, izin durumu metni, düzeltme ipucu
 * ve denemeler boyunca başarı oranı burada; ekran sadece gösterir.
 */
enum class PrivilegeTier(val label: String) {
    ROOT("Root"),
    SHIZUKU("Shizuku"),
    NONE("Yok"),
}

/** Yükseltme sağlığı: hangi yol var, hangi yol daha iyi. */
data class PrivilegeSnapshot(
    val rootAvailable: Boolean = false,
    val shizukuInstalled: Boolean = false,
    val shizukuRunning: Boolean = false,
    val shizukuGranted: Boolean = false,
) {
    /**
     * Tercih sırası: root → Shizuku (çalışan+izinli) → Shizuku (çalışan) → yok.
     * Root kullanıcı zaten root ister; Shizuku yalnız açıkken sayılır.
     */
    fun bestTier(): PrivilegeTier = when {
        rootAvailable -> PrivilegeTier.ROOT
        shizukuInstalled && shizukuRunning && shizukuGranted -> PrivilegeTier.SHIZUKU
        else -> PrivilegeTier.NONE
    }

    /** Yükseltme olmadan da çalışan özellikler için tekil tavsiye. */
    fun hint(): String = when {
        rootAvailable -> "Root hazır — Shizuku gerekmez."
        !shizukuInstalled -> "Shizuku kurulu değil — yükseltmeli işler için Shizuku'yu kur."
        !shizukuRunning -> "Shizuku kurulu ama çalışmıyor — Shizuku uygulamasını açıp servisi başlat."
        !shizukuGranted -> "Shizuku çalışıyor, izin verilmemiş — bu uygulamaya izni aç."
        else -> "Shizuku hazır."
    }

    /** Başka bir katmanda bulunan sır/benzeri hataları maskeleyen kısa durum. */
    val summary: String
        get() = buildString {
            append("root=").append(if (rootAvailable) "var" else "yok")
            append(" · shizuku=").append(
                when {
                    !shizukuInstalled -> "kurulu değil"
                    !shizukuRunning -> "durmuş"
                    !shizukuGranted -> "izinsiz"
                    else -> "hazır"
                }
            )
        }
}

/** Bir komut denemesinin sonucu — başarı oranı ve son hata ekranda görünür. */
data class PrivilegeAttempt(val ok: Boolean, val atMs: Long, val command: String = "", val error: String = "")

data class PrivilegeStats(
    val attempts: Int = 0,
    val successes: Int = 0,
    val lastError: String = "",
    val lastAtMs: Long = 0L,
) {
    /** Başarı oranı 0..1; deneme yoksa 0. */
    fun successRate(): Double = if (attempts <= 0) 0.0 else successes.toDouble() / attempts
}

/** Denemeleri kayan pencere ile özetler (son [window] deneme). */
fun summarizeAttempts(attempts: List<PrivilegeAttempt>, window: Int = 20): PrivilegeStats {
    val list = if (window > 0) attempts.takeLast(window) else attempts
    val last = list.lastOrNull()
    return PrivilegeStats(
        attempts = list.size,
        successes = list.count { it.ok },
        lastError = list.lastOrNull { !it.ok }?.error.orEmpty(),
        lastAtMs = last?.atMs ?: 0L,
    )
}

/**
 * Yükseltmeli komut reddi sebebini kullanıcıya çeviren eşleme: Shizuku
 * "permission denied" metinleri Android sürümlerine göre değişir.
 */
fun explainPrivilegeError(raw: String): String {
    val s = raw.lowercase()
    return when {
        s.isBlank() -> "Bilinmeyen yükseltme hatası"
        s.contains("permission denied") || s.contains("not allowed") -> "Shizuku izni verilmemiş"
        s.contains("not running") || s.contains("service not started") -> "Shizuku servisi çalışmıyor"
        s.contains("su: not found") || s.contains("no such file") && s.contains("su") -> "Root (su) bulunamadı"
        s.contains("timed out") || s.contains("timeout") -> "Komut zaman aşımına uğradı"
        s.contains("read-only") || s.contains("operation not permitted") -> "Hedef salt okunur"
        else -> raw.lineSequence().first().take(120)
    }
}
