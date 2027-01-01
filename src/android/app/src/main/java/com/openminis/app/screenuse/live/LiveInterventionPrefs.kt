package com.openminis.app.screenuse.live

import android.content.Context

/**
 * [T-live-intervention-v2] Canlı Müdahale ayarları (kalıcı).
 * Ayarlar ekranındaki bölüm bu değerleri okur/yazar.
 */
object LiveInterventionPrefs {
    private const val PREFS = "live_intervention_prefs"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_VOICE = "voice_name"
    private const val KEY_SCALE = "frame_scale"
    private const val KEY_MODEL_OVERRIDE = "model_override"
    private const val KEY_INTERVAL = "frame_interval_ms"
    private const val KEY_JPEG_QUALITY = "jpeg_quality"

    const val DEFAULT_VOICE = "Puck"
    const val DEFAULT_SCALE = 0.45f
    private const val KEY_PIPELINE = "prefer_pipeline"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun enabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)
    fun setEnabled(context: Context, on: Boolean) =
        prefs(context).edit().putBoolean(KEY_ENABLED, on).apply()

    fun voiceName(context: Context): String =
        prefs(context).getString(KEY_VOICE, DEFAULT_VOICE) ?: DEFAULT_VOICE
    fun setVoiceName(context: Context, name: String) =
        prefs(context).edit().putString(KEY_VOICE, name).apply()

    fun frameScale(context: Context): Float =
        prefs(context).getFloat(KEY_SCALE, DEFAULT_SCALE).coerceIn(0.2f, 1.0f)
    fun setFrameScale(context: Context, scale: Float) =
        prefs(context).edit().putFloat(KEY_SCALE, scale.coerceIn(0.2f, 1.0f)).apply()

    /** Görgülü model hattını (ekran karesi → model → ses) native Gemini Live'a tercih et. */
    fun preferPipeline(context: Context): Boolean = prefs(context).getBoolean(KEY_PIPELINE, true)
    fun setPreferPipeline(context: Context, on: Boolean) =
        prefs(context).edit().putBoolean(KEY_PIPELINE, on).apply()

    /** [T-canli-ekran-01-akis] Kare aralığı (ms): 100–1000, varsayılan 250. */
    fun frameIntervalMs(context: Context): Long =
        prefs(context).getLong(KEY_INTERVAL, LiveFrameContract.DEFAULT_INTERVAL_MS)
            .coerceIn(LiveFrameContract.MIN_INTERVAL_MS, LiveFrameContract.MAX_INTERVAL_MS)

    fun setFrameIntervalMs(context: Context, ms: Long) =
        prefs(context).edit().putLong(
            KEY_INTERVAL,
            ms.coerceIn(LiveFrameContract.MIN_INTERVAL_MS, LiveFrameContract.MAX_INTERVAL_MS),
        ).apply()

    /** [T-canli-ekran-01-akis] JPEG kalite: 40–90, varsayılan 70. */
    fun jpegQuality(context: Context): Int =
        prefs(context).getInt(KEY_JPEG_QUALITY, LiveFrameContract.DEFAULT_JPEG_QUALITY)
            .coerceIn(LiveFrameContract.MIN_JPEG_QUALITY, LiveFrameContract.MAX_JPEG_QUALITY)

    fun setJpegQuality(context: Context, q: Int) =
        prefs(context).edit().putInt(
            KEY_JPEG_QUALITY,
            q.coerceIn(LiveFrameContract.MIN_JPEG_QUALITY, LiveFrameContract.MAX_JPEG_QUALITY),
        ).apply()

    /** Tercihlerden kare sözleşmesi. */
    fun frameContract(context: Context): LiveFrameContract = LiveFrameContract.fromPrefs(
        frameIntervalMs(context), frameScale(context), jpegQuality(context),
    )

    fun modelOverride(context: Context): String =
        prefs(context).getString(KEY_MODEL_OVERRIDE, "") ?: ""
    fun setModelOverride(context: Context, model: String) =
        prefs(context).edit().putString(KEY_MODEL_OVERRIDE, model.trim()).apply()
}
