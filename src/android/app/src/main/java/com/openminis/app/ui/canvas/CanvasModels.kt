package com.openminis.app.ui.canvas

import org.json.JSONArray
import org.json.JSONObject

/**
 * [T-live-canvas] Canlı Tuval veri modeli.
 *
 * Anotasyonlar KONUŞMA GÖRELİ koordinatlarla (0..1) saklanır: ekran boyutu,
 * yön değişimi ya da yoğunluk farkı ne olursa olsun aynı çizim aynı yeri
 * gösterir ve ajan istemine yazılan yüzdeler cihazdan bağımsız kalır.
 */
data class CanvasPoint(val x: Float, val y: Float)

enum class CanvasTool { PEN, HIGHLIGHTER, ERASER, ARROW, RECT, NOTE, TEXT }

/**
 * Tek bir çizim/işaret. [points] eraser için silinen bölgenin yolu, ARROW için
 * başlangıç→uç, RECT için sol-üst→sağ-alt, NOTE/TEXT için tek nokta + [text].
 */
data class CanvasAnnotation(
    val id: String,
    val tool: CanvasTool,
    val color: Long,
    val width: Float,
    val points: List<CanvasPoint>,
    val text: String? = null,
)

/** Tuvalin iki kullanım modu (tek ekran). */
enum class CanvasMode { DESIGN, WEB }

/** Bir işaretin ajan istemine dökülen tek satırlık özeti (dil-bağımsız yol). */
object CanvasAnnotationCodec {

    fun encode(items: List<CanvasAnnotation>): String {
        val arr = JSONArray()
        for (a in items) {
            val o = JSONObject()
            o.put("id", a.id)
            o.put("tool", a.tool.name.lowercase())
            o.put("color", a.color)
            o.put("width", a.width.toDouble())
            val pts = JSONArray()
            for (p in a.points) {
                pts.put(JSONArray().put(p.x.toDouble()).put(p.y.toDouble()))
            }
            o.put("points", pts)
            if (a.text != null) o.put("text", a.text)
            arr.put(o)
        }
        return arr.toString()
    }

    fun decode(json: String): List<CanvasAnnotation> {
        if (json.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(json)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val tool = CanvasTool.entries.firstOrNull {
                        it.name.equals(o.optString("tool"), ignoreCase = true)
                    } ?: CanvasTool.PEN
                    val pts = ArrayList<CanvasPoint>()
                    o.optJSONArray("points")?.let { pa ->
                        for (j in 0 until pa.length()) {
                            val p = pa.optJSONArray(j) ?: continue
                            if (p.length() >= 2) pts.add(CanvasPoint(p.optDouble(0).toFloat(), p.optDouble(1).toFloat()))
                        }
                    }
                    add(
                        CanvasAnnotation(
                            id = o.optString("id", "a$i"),
                            tool = tool,
                            color = o.optLong("color", 0xFF00E5FF),
                            width = o.optDouble("width", 0.01).toFloat(),
                            points = pts,
                            text = o.optString("text").takeIf { o.has("text") },
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** Sıfır-tabanlı yüzde gösterimi: 0.42 → %42. */
    private fun pct(v: Float): String = "${(v.coerceIn(0f, 1f) * 100).toInt()}%"

    private fun bboxLine(a: CanvasAnnotation): String {
        val xs = a.points.map { it.x }
        val ys = a.points.map { it.y }
        if (xs.isEmpty()) return "x=0%-0% y=0%-0%"
        return "x=${pct(xs.min())}-${pct(xs.max())} y=${pct(ys.min())}-${pct(ys.max())}"
    }

    /**
     * Markaları ajanın okuyacağı KISA, sıralı satırlara çevirir. Dil-bağımsız
     * İngilizce kalır (ajan girdisi, UI metni değil).
     */
    fun toAgentLines(items: List<CanvasAnnotation>): List<String> {
        if (items.isEmpty()) return emptyList()
        return items.mapIndexed { i, a ->
            val box = bboxLine(a)
            when (a.tool) {
                CanvasTool.ARROW -> {
                    val from = a.points.firstOrNull() ?: CanvasPoint(0f, 0f)
                    val to = a.points.lastOrNull() ?: from
                    "#${i + 1} arrow ${pct(from.x)},${pct(from.y)} -> ${pct(to.x)},${pct(to.y)}"
                }
                CanvasTool.RECT -> "#${i + 1} rectangle $box"
                CanvasTool.NOTE, CanvasTool.TEXT -> {
                    val p = a.points.firstOrNull() ?: CanvasPoint(0f, 0f)
                    "#${i + 1} ${a.tool.name.lowercase()} at ${pct(p.x)},${pct(p.y)}: ${a.text.orEmpty()}"
                }
                CanvasTool.ERASER -> "#${i + 1} erased area $box"
                CanvasTool.HIGHLIGHTER -> "#${i + 1} highlight $box"
                CanvasTool.PEN -> "#${i + 1} pen stroke $box"
            }
        }
    }
}
