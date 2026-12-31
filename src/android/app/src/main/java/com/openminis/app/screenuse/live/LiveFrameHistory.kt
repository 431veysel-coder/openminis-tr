package com.openminis.app.screenuse.live

import org.json.JSONArray
import org.json.JSONObject
import java.util.ArrayDeque

/**
 * [T-canli-ekran-09-faz3-kalan] Kare geçmişi — **yalnız bellek**, disk yok.
 *
 * Son [CAPACITY] karenin hafif özetini tutar: ne zaman, kaç bayt, imza özeti
 * (kısa sha benzeri), güvenli pencere bayrağı ve ön plan paketi. "Az önce
 * ekranda ne vardı / hangi uygulamadaydım" sorusunu yanıtlamak ve `live_screen
 * action=history` ile denetim için. Görüntü verisi SAKLANMAZ (yalnız özet).
 */
object LiveFrameHistory {

    const val CAPACITY = 200

    data class Entry(
        val atMs: Long,
        val bytes: Int,
        val sigHash: String,
        val secure: Boolean,
        val pkg: String?,
    )

    private val ring = ArrayDeque<Entry>()

    @Synchronized
    fun record(atMs: Long, bytes: Int, signature: IntArray?, secure: Boolean = false, pkg: String? = null) {
        ring.addLast(Entry(atMs, bytes, hashOf(signature), secure, pkg?.take(80)))
        while (ring.size > CAPACITY) ring.removeFirst()
    }

    @Synchronized
    fun recent(n: Int = 20): List<Entry> =
        ring.toList().takeLast(n.coerceIn(1, CAPACITY))

    @Synchronized
    fun last(): Entry? = ring.peekLast()

    @Synchronized
    fun size(): Int = ring.size

    @Synchronized
    fun clear() = ring.clear()

    /** "Az önce ekranda ne vardı?" için tek satır özet. */
    @Synchronized
    fun describe(): String {
        val l = ring.peekLast() ?: return "kare geçmişi boş"
        val secAgo = ((System.currentTimeMillis() - l.atMs) / 1000L).coerceAtLeast(0L)
        val app = l.pkg?.ifBlank { null } ?: "?"
        return "son kare ${secAgo} sn önce · ${l.bytes} bayt · paket=$app" +
            (if (l.secure) " · güvenli pencere" else "")
    }

    @Synchronized
    fun toJson(n: Int = 20): JSONObject {
        val arr = JSONArray()
        recent(n).forEach { e ->
            arr.put(
                JSONObject().put("atMs", e.atMs).put("bytes", e.bytes)
                    .put("sig", e.sigHash).put("secure", e.secure)
                    .put("pkg", e.pkg ?: JSONObject.NULL),
            )
        }
        return JSONObject().put("capacity", CAPACITY).put("size", ring.size)
            .put("summary", describe()).put("frames", arr)
    }

    /** 32x32 gri ızgara imzası (IntArray) → 12 hex çeker özet (kare karşılaştırma; görüntü geri gelmez). */
    internal fun hashOf(signature: IntArray?): String {
        if (signature == null || signature.isEmpty()) return "-"
        var h = 1_125_899_906_853_193L
        for (v in signature) {
            h = (h xor (v.toLong() and 0xFFFFFFFFL)) * 1_099_511_628_211L
        }
        return java.lang.Long.toHexString(h).take(12)
    }
}
