package com.openminis.app.miniapp.platform

/**
 * [T-miniapp-limits] Tek sabit kaynağı — tüm kota/sınır değerleri burada.
 *
 * v2 sözleşmesi (`atolye/04-depolama/01-kalicilik.md` + `02-sozlesme/01-api-v2.md`)
 * bu sayıları belgeliyor; köprü, depolama, paket ve ajan aracı aynı değerleri
 * okur. Sihirli sayı eklemek yerine buraya eklenir.
 */
object MiniAppLimits {
    // --- anahtar-değer ---
    const val KV_KEYS = 500
    const val KV_VALUE_BYTES = 64 * 1024
    const val KV_TOTAL_BYTES = 256 * 1024

    // --- dosya ---
    const val READ_BYTES = 512 * 1024
    const val WRITE_BYTES = 512 * 1024
    const val CACHE_BYTES = 1024 * 1024
    const val APP_CODE_BYTES = 20L * 1024 * 1024
    const val APP_DATA_BYTES = 50L * 1024 * 1024
    const val APP_DATA_BYTES_MAX = 200L * 1024 * 1024

    // --- sürüm ---
    const val SNAPSHOTS = 5

    // --- günlük ---
    const val LOG_LINES = 2000
    const val LOG_RETENTION_DAYS = 7

    // --- manifest ---
    const val SETTINGS_KEYS = 32
    const val SETTINGS_STRING_MAX = 256
    const val ALLOWED_HOSTS = 16
    const val DEPENDENCIES = 8
    const val PERMISSIONS = 64
    const val DESCRIPTION_MAX = 500
    const val TESTS_MAX = 50
    const val I18N_LANGS_MAX = 20
    const val TRIGGERS_MAX = 8

    // --- ağ ---
    const val NET_BODY_BYTES = 2 * 1024 * 1024
    const val NET_REDIRECTS = 3
    const val NET_TIMEOUT_MAX_MS = 30_000
    const val NET_CALLS_PER_MINUTE = 30

    // --- zamanlayıcı / arka plan ---
    const val TIMERS_ACTIVE = 20
    const val BACKGROUND_MIN_MINUTES = 15
    const val BACKGROUND_MAX_MINUTES = 1440
    const val BACKGROUND_TICKS_PER_DAY = 24

    const val API_VERSION = "2.0.0"
}
