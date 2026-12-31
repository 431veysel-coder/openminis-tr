package com.openminis.app.screenuse.live

import android.content.Context
import org.json.JSONObject
import java.util.Locale

/**
 * [T-canli-ekran-02-arac] Doğal dil yönlendirici — Türkçe komut kalıpları.
 *
 * Kullanıcı komut listesi ezberlemez: "aşağı kaydır", "WhatsApp'a gir",
 * "ana ekran", "şunu ara: market" gibi **doğal cümleler** söyler.
 * Bu sınıf cümleyi [LiveIntent]'e çevirir (saf JVM, Android bağımlılığı yok).
 *
 * Kalıplar `assets/live_commands_tr.json` dosyasından gelir (tek kaynak);
 * dosya yoksa gömülü varsayılan. Kalıp eşleşmezse [LiveIntent.Kind.CHAT]
 * döner — model serbest yorumlar (kalıp bir hızlandırıcıdır, zorunluluk değil).
 */
object LiveCommandParser {

    enum class Kind {
        SWIPE, TAP, HOME, BACK, RECENTS, LAUNCH, TEXT, NOTIFICATIONS,
        STOP, PAUSE, RESUME, READ, DELEGATE, CHAT,
    }

    /** Yönlendirici çıktısı. [arg] ana parametre (yön, uygulama, metin), [goal] çok adımlı istek. */
    data class LiveIntent(
        val kind: Kind,
        val arg: String = "",
        val goal: String = "",
    )

    data class Table(
        val intents: Map<String, List<String>>,
        val multiStepMarkers: List<String>,
        val launchAliases: Map<String, String>,
    )

    private val DEFAULT_TABLE = Table(
        intents = mapOf(
            "swipe_down" to listOf("aşağı kaydır", "aşağı kay", "aşağı in", "altını göster", "sayfayı aşağı"),
            "swipe_up" to listOf("yukarı kaydır", "yukarı kay", "yukarı çık", "üstünü göster", "sayfayı yukarı"),
            "swipe_left" to listOf("sola kaydır", "sola kay", "sonraki sayfa"),
            "swipe_right" to listOf("sağa kaydır", "sağa kay", "önceki sayfa"),
            "tap" to listOf("dokun", "tıkla", "bas", "seç"),
            "home" to listOf("ana ekran", "ana ekrana dön", "ana menü", "home", "ana sayfa"),
            "back" to listOf("geri", "geri gel", "geri dön", "vazgeç"),
            "recents" to listOf("son uygulamalar", "arka plan", "son kullanılanlar"),
            "launch" to listOf("aç", "gir", "başlat"),
            "text" to listOf("yaz", "ara", "not et"),
            "notifications" to listOf("bildirimler", "bildirimleri göster"),
            "stop" to listOf("durdur", "kapat", "bitir", "kes", "sus"),
            "pause" to listOf("duraklat", "bekle"),
            "resume" to listOf("devam et", "devam"),
            "read" to listOf("ekranda ne var", "ne görüyorsun", "bu ne", "oku", "neredeyim"),
        ),
        multiStepMarkers = listOf("sonra", "ardından", "daha sonra", ", ve ", " ve "),
        launchAliases = mapOf(
            "whatsapp" to "com.whatsapp",
            "instagram" to "com.instagram.android",
            "youtube" to "com.google.android.youtube",
            "spotify" to "com.spotify.music",
            "telegram" to "org.telegram.messenger",
            "chrome" to "com.android.chrome",
            "ayarlar" to "com.android.settings",
        ),
    )

    /** `assets/live_commands_tr.json` yükle; dosya yoksa/bozuksa gömülü varsayılan. */
    fun load(ctx: Context?): Table {
        if (ctx == null) return DEFAULT_TABLE
        return runCatching {
            val raw = ctx.applicationContext.assets.open("live_commands_tr.json")
                .bufferedReader(Charsets.UTF_8).use { it.readText() }
            val o = JSONObject(raw)
            val intents = LinkedHashMap<String, List<String>>()
            o.optJSONObject("intents")?.keys()?.forEach { k ->
                val arr = o.optJSONObject("intents")?.optJSONArray(k)
                if (arr != null) {
                    intents[k] = (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
                }
            }
            val markers = o.optJSONArray("multi_step_markers")?.let { a ->
                (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() }
            } ?: DEFAULT_TABLE.multiStepMarkers
            val aliases = LinkedHashMap<String, String>()
            o.optJSONObject("launch_aliases")?.keys()?.forEach { k ->
                o.optJSONObject("launch_aliases")?.optString(k)?.let { if (it.isNotBlank()) aliases[k] = it }
            }
            if (intents.isEmpty()) DEFAULT_TABLE
            else Table(intents, markers, aliases.ifEmpty { DEFAULT_TABLE.launchAliases })
        }.getOrDefault(DEFAULT_TABLE)
    }

    /** Küçük harf + Türkçe I/İ eşleştirmesi için normalleştir. */
    internal fun norm(s: String): String =
        s.lowercase(Locale.forLanguageTag("tr")).replace('’', '\'').replace(Regex("\\s+"), " ").trim()

    /**
     * Cümleyi niyete çevir. Çok adımlı görünüyorsa (birden çok niyet kalıbı
     * eşleşiyorsa ya da "sonra / ve" bağlacı varsa) [Kind.DELEGATE] döner.
     */
    fun parse(utterance: String, table: Table = DEFAULT_TABLE): LiveIntent {
        val raw = utterance.trim()
        if (raw.isEmpty()) return LiveIntent(Kind.CHAT)
        val t = norm(raw)

        // 1) Kaç farklı niyet kalıbı eşleşiyor? >1 → çok adımlı görev
        val matchedKinds = table.intents.filterValues { pats -> pats.any { t.contains(it) } }.keys
        val hasMarker = table.multiStepMarkers.any { t.contains(it) }
        if (matchedKinds.size > 1 || (hasMarker && matchedKinds.isNotEmpty())) {
            return LiveIntent(Kind.DELEGATE, goal = raw)
        }

        // 2) Metin çıkarma ("yaz: x" / "x yaz" / "şunu ara: x")
        extractText(t)?.let { return LiveIntent(Kind.TEXT, arg = it) }
        extractLaunch(t, table)?.let { return LiveIntent(Kind.LAUNCH, arg = it) }

        // 3) Tekil kalıp: en uzun eşleşen kalıp kazanır
        val best = table.intents.entries
            .flatMap { (k, pats) -> pats.map { it to k } }
            .filter { t.contains(it.first) }
            .maxByOrNull { it.first.length }
            ?: return LiveIntent(Kind.CHAT)
        return when (best.second) {
            "swipe_down" -> LiveIntent(Kind.SWIPE, "down")
            "swipe_up" -> LiveIntent(Kind.SWIPE, "up")
            "swipe_left" -> LiveIntent(Kind.SWIPE, "left")
            "swipe_right" -> LiveIntent(Kind.SWIPE, "right")
            "tap" -> LiveIntent(Kind.TAP)
            "home" -> LiveIntent(Kind.HOME)
            "back" -> LiveIntent(Kind.BACK)
            "recents" -> LiveIntent(Kind.RECENTS)
            "notifications" -> LiveIntent(Kind.NOTIFICATIONS)
            "stop" -> LiveIntent(Kind.STOP)
            "pause" -> LiveIntent(Kind.PAUSE)
            "resume" -> LiveIntent(Kind.RESUME)
            "read" -> LiveIntent(Kind.READ)
            "launch" -> LiveIntent(Kind.LAUNCH, arg = "")
            "text" -> LiveIntent(Kind.TEXT, arg = "")
            else -> LiveIntent(Kind.CHAT)
        }
    }

    /** "yaz: merhaba" · "merhaba yaz" · "şunu ara: market" · "market ara" */
    internal fun extractText(t: String): String? {
        val colon = Regex("(?:^|\\s)(?:yaz|ara|not et|şunu ara|şunu yaz)\\s*:\\s*(.+)$").find(t)
        if (colon != null) return colon.groupValues[1].trim().ifEmpty { null }
        val suffix = Regex("^(.+?)\\s+(?:yaz|ara|not et)$").find(t)
        if (suffix != null) {
            val body = suffix.groupValues[1].trim()
            if (body.isNotEmpty() && body !in setOf("şunu", "bunu", "onu")) return body
        }
        return null
    }

    /** "WhatsApp'a gir" · "aç YouTube" · "Instagram'ı aç" → paket ya da ad. */
    internal fun extractLaunch(t: String, table: Table): String? {
        val m1 = Regex("^(.+?)(?:'[a-zçğıöşü]+)?\\s+(?:gir|aç|başlat)$").find(t)
        val m2 = Regex("^(?:aç|başlat)\\s+(.+?)(?:'[a-zçğıöşü]+)?$").find(t)
        val raw = (m2?.groupValues?.get(1) ?: m1?.groupValues?.get(1))?.trim() ?: return null
        if (raw.isEmpty()) return null
        val name = raw
        val alias = table.launchAliases.entries.firstOrNull { name == it.key || name.contains(it.key) }
        return alias?.value ?: name
    }
}
