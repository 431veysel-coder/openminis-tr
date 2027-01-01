package com.openminis.app.screenuse.live

import android.content.Context
import org.json.JSONObject

/**
 * [T-canli-ekran-03-model] Sağlayıcı başına canlı ekran politikası.
 *
 * Tek kaynak: `assets/default_mount/usr/local/share/minis/provider_live.json`.
 * Hat kararı sağlayıcı adına gömülü değil, bu dosyaya bakar:
 *  - `native` satırı doluysa (ör. gemini) → gerçek zamanlı oturum adayı;
 *  - değilse `pipelineModel` (görüntülü model) → PIPELINE hattı.
 * `"*"` bilinmeyen/gelecekteki sağlayıcıyı temsil eder (NVIDIA vb.).
 *
 * Saf JVM: JSON yükleme dışında Android bağımlılığı yok.
 */
object ProviderLivePolicy {

    data class NativeSpec(
        val models: List<String>,
        val voice: String = "Puck",
        val audioIn: Boolean = true,
        val audioOut: Boolean = true,
        /** [T-canli-ekran-08-faz3-native] tel protokolü: `gemini` | `openai_realtime`. */
        val protocol: String = "gemini",
        /** openai_realtime için taban URL (varsayılan OpenAI). */
        val baseUrl: String = "",
    )

    data class FrameSpec(val intervalMs: Long = 400L, val scale: Float = 0.45f, val jpegQuality: Int = 70)

    data class ProviderSpec(
        val key: String,
        val native: NativeSpec? = null,
        val pipelineModel: String = "auto:image",
        val frame: FrameSpec = FrameSpec(),
    )

    private val FALLBACK = ProviderSpec(key = "*", pipelineModel = "auto:image")


    private val DEFAULTS: Map<String, ProviderSpec> = linkedMapOf(
        "gemini" to ProviderSpec(
            key = "gemini",
            native = NativeSpec(listOf("gemini-2.5-flash-native-audio"), "Puck", true, true),
            pipelineModel = "auto:image",
            frame = FrameSpec(250L, 0.45f, 70),
        ),
        "openAI" to ProviderSpec(
            key = "openAI",
            native = NativeSpec(
                listOf("gpt-4o-realtime-preview"), "alloy", true, true,
                protocol = "openai_realtime", baseUrl = "wss://api.openai.com/v1/realtime",
            ),
            pipelineModel = "auto:image",
        ),
        "openAIResponses" to ProviderSpec(key = "openAIResponses", pipelineModel = "auto:image"),
        "anthropic" to ProviderSpec(key = "anthropic", pipelineModel = "auto:image"),
        "openRouter" to ProviderSpec(key = "openRouter", pipelineModel = "auto:image"),
        "xAI" to ProviderSpec(
            key = "xAI",
            native = NativeSpec(
                listOf("grok-2-audio-preview"), "alloy", true, true,
                protocol = "openai_realtime", baseUrl = "wss://api.x.ai/v1/realtime",
            ),
            pipelineModel = "auto:image",
        ),
        "kimiCode" to ProviderSpec(key = "kimiCode", pipelineModel = "auto:image"),
        "*" to FALLBACK,
    )

    @Volatile private var table: Map<String, ProviderSpec> = DEFAULTS

    /** Dosya yolu (assets köküne göre). */
    private const val ASSET = "default_mount/usr/local/share/minis/provider_live.json"

    /** Context varsa assets'ten tazele; yoksa mevcut tablo (varsayılan). */
    fun load(ctx: Context?) {
        if (ctx == null) return
        val parsed = runCatching {
            val raw = ctx.applicationContext.assets.open(ASSET).bufferedReader(Charsets.UTF_8).use { it.readText() }
            parse(raw)
        }.getOrNull() ?: return
        if (parsed.isNotEmpty()) table = parsed
    }

    /** Test/derleme için JSON'dan tablo üret. */
    fun parse(raw: String): Map<String, ProviderSpec> {
        val root = JSONObject(raw)
        val provs = root.optJSONObject("providers") ?: return emptyMap()
        val out = linkedMapOf<String, ProviderSpec>()
        provs.keys().forEach { key ->
            val o = provs.optJSONObject(key) ?: return@forEach
            val nativeObj = o.optJSONObject("native")
            val native = nativeObj?.let { n ->
                val arr = n.optJSONArray("models")
                val models = if (arr != null) (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() } else emptyList()
                if (models.isEmpty()) null
                else NativeSpec(
                    models = models,
                    voice = n.optString("voice", "Puck").ifBlank { "Puck" },
                    audioIn = n.optBoolean("audioIn", true),
                    audioOut = n.optBoolean("audioOut", true),
                    protocol = n.optString("protocol", "gemini").ifBlank { "gemini" },
                    baseUrl = n.optString("baseUrl", ""),
                )
            }
            val frameObj = o.optJSONObject("frame")
            val frame = FrameSpec(
                intervalMs = frameObj?.optLong("intervalMs", 400L) ?: 400L,
                scale = (frameObj?.optDouble("scale", 0.45) ?: 0.45).toFloat(),
                jpegQuality = frameObj?.optInt("jpegQuality", 70) ?: 70,
            )
            out[key] = ProviderSpec(
                key = key,
                native = native,
                pipelineModel = o.optString("pipelineModel", "auto:image").ifBlank { "auto:image" },
                frame = frame,
            )
        }
        return out
    }

    /** Tür satırı; yoksa `"*"`; o da yoksa gömülü varsayılan. */
    fun provider(providerType: String): ProviderSpec {
        val t = providerType.trim()
        return table[t] ?: table["*"] ?: FALLBACK
    }

    fun hasNative(providerType: String): Boolean = provider(providerType).native != null

    fun nativeModel(providerType: String): String? = provider(providerType).native?.models?.firstOrNull()

    fun voice(providerType: String): String = provider(providerType).native?.voice ?: "Puck"

    /** [T-canli-ekran-08-faz3-native] native tel protokolü (`gemini` | `openai_realtime`). */
    fun protocol(providerType: String): String? = provider(providerType).native?.protocol

    fun baseUrl(providerType: String): String = provider(providerType).native?.baseUrl.orEmpty()

    fun frame(providerType: String): FrameSpec = provider(providerType).frame

    fun pipelineModel(providerType: String): String = provider(providerType).pipelineModel

    /** Testler için gömülü varsayılana dön. */
    internal fun resetForTest() { table = DEFAULTS }

    /** Testler için tabloyu doğrudan kur. */
    internal fun installForTest(t: Map<String, ProviderSpec>) { table = t }
}
