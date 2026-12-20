package com.openminis.app.screenuse

import android.content.Context
import org.json.JSONObject

/**
 * [T-live-screen-perf] Canlı ekran akış ayarları: FPS (30/60), çözünürlük (720p/1080p/1280),
 * bit hızı (4M/8M/12M), kodek (h264/h265/av1), otomatik fallback ve profil.
 *
 * Ayarlar `live_screen_prefs` SharedPreferences içinde tutulur (anahtarlar: fps, max_size,
 * bitrate_mbps, codec, fallback_auto, profile). `action=config` (live_screen aracı) ve
 * `minis-live-screen config` bu değerleri okur/yazar.
 *
 * Profiller:
 *  - battery  : pil dostu  — 15 FPS, 720p, 4 Mbps
 *  - balanced : dengeli    — 30 FPS, 1280, 8 Mbps (varsayılan)
 *  - quality  : kalite     — 60 FPS, 1080p, 12 Mbps
 */
data class LiveScreenConfig(
    val fps: Int = 30,
    val maxSize: Int = 1280,
    val bitrateMbps: Int = 8,
    val codec: String = "h264",
    val fallbackAuto: Boolean = true,
    val profile: String = "balanced",
) {
    /** Çekim ölçeği: maxSize 1280 için 0.5, 1080p için 0.75, 720p için 0.35 (tahmini görüntü boyu). */
    fun scale(): Float = when {
        maxSize >= 1600 -> 0.75f
        maxSize >= 1280 -> 0.5f
        else -> 0.35f
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("fps", fps)
        put("max_size", maxSize)
        put("bitrate_mbps", bitrateMbps)
        put("codec", codec)
        put("fallback_auto", fallbackAuto)
        put("profile", profile)
        put("scale", scale().toDouble())
    }

    companion object {
        const val PREFS = "live_screen_prefs"
        const val KEY_FPS = "fps"
        const val KEY_MAX_SIZE = "max_size"
        const val KEY_BITRATE = "bitrate_mbps"
        const val KEY_CODEC = "codec"
        const val KEY_FALLBACK = "fallback_auto"
        const val KEY_PROFILE = "profile"

        val PROFILES: Map<String, LiveScreenConfig> = mapOf(
            "battery" to LiveScreenConfig(15, 720, 4, "h264", true, "battery"),
            "balanced" to LiveScreenConfig(30, 1280, 8, "h264", true, "balanced"),
            "quality" to LiveScreenConfig(60, 1600, 12, "h264", true, "quality"),
        )

        val CODECS = listOf("h264", "h265", "av1")
        val FPS_CHOICES = listOf(15, 30, 60)
        val SIZE_CHOICES = listOf(720, 1080, 1280, 1600)
        val BITRATE_CHOICES = listOf(4, 8, 12)

        fun load(context: Context): LiveScreenConfig {
            val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val profile = p.getString(KEY_PROFILE, "balanced") ?: "balanced"
            val base = PROFILES[profile] ?: LiveScreenConfig()
            return LiveScreenConfig(
                fps = p.getInt(KEY_FPS, base.fps).coerceIn(5, 60),
                maxSize = p.getInt(KEY_MAX_SIZE, base.maxSize).coerceIn(240, 2160),
                bitrateMbps = p.getInt(KEY_BITRATE, base.bitrateMbps).coerceIn(1, 40),
                codec = (p.getString(KEY_CODEC, base.codec) ?: base.codec).lowercase().let { if (it in CODECS) it else "h264" },
                fallbackAuto = p.getBoolean(KEY_FALLBACK, base.fallbackAuto),
                profile = if (profile in PROFILES) profile else "balanced",
            )
        }

        fun save(context: Context, cfg: LiveScreenConfig) {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putInt(KEY_FPS, cfg.fps.coerceIn(5, 60))
                .putInt(KEY_MAX_SIZE, cfg.maxSize.coerceIn(240, 2160))
                .putInt(KEY_BITRATE, cfg.bitrateMbps.coerceIn(1, 40))
                .putString(KEY_CODEC, if (cfg.codec in CODECS) cfg.codec else "h264")
                .putBoolean(KEY_FALLBACK, cfg.fallbackAuto)
                .putString(KEY_PROFILE, cfg.profile)
                .apply()
        }

        fun applyProfile(context: Context, name: String): LiveScreenConfig {
            val cfg = PROFILES[name] ?: PROFILES["balanced"]!!
            save(context, cfg)
            return cfg
        }

        /** JSON argümanlarından (fps/max_size/bitrate/codec/fallback_auto/profile) yeni config üretir. */
        fun updateFrom(context: Context, obj: JSONObject): LiveScreenConfig {
            var cfg = load(context)
            val prof = obj.optString("profile", "").trim().lowercase()
            if (prof.isNotEmpty() && prof in PROFILES) {
                cfg = PROFILES[prof]!!
            }
            if (obj.has("fps")) cfg = cfg.copy(fps = obj.optInt("fps", cfg.fps).coerceIn(5, 60))
            if (obj.has("max_size")) cfg = cfg.copy(maxSize = obj.optInt("max_size", cfg.maxSize).coerceIn(240, 2160))
            if (obj.has("bitrate_mbps")) cfg = cfg.copy(bitrateMbps = obj.optInt("bitrate_mbps", cfg.bitrateMbps).coerceIn(1, 40))
            if (obj.has("codec")) cfg = cfg.copy(codec = obj.optString("codec", cfg.codec).lowercase().let { if (it in CODECS) it else cfg.codec })
            if (obj.has("fallback_auto")) cfg = cfg.copy(fallbackAuto = obj.optBoolean("fallback_auto", cfg.fallbackAuto))
            if (prof.isNotEmpty() && prof in PROFILES) cfg = cfg.copy(profile = prof)
            save(context, cfg)
            return cfg
        }
    }
}
