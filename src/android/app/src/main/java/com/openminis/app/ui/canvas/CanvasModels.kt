package com.openminis.app.ui.canvas

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * [T-live-canvas] Canlı Tuval veri modeli.
 *
 * Anotasyonlar KONUŞMA GÖRELİ koordinatlarla (0..1) saklanır: ekran boyutu,
 * yön değişimi ya da yoğunluk farkı ne olursa olsun aynı çizim aynı yeri
 * gösterir ve ajan istemine yazılan yüzdeler cihazdan bağımsız kalır.
 */
@Serializable
data class CanvasPoint(val x: Float, val y: Float)

enum class CanvasTool { PEN, HIGHLIGHTER, ERASER, ARROW, RECT, NOTE, TEXT, SELECT }

/**
 * [T-canvas-deepening] Tuval katmanları. HTML içerik WebView katmanıdır
 * (anotasyon listesinde saklanmaz); çizimler, notlar ve ajanın eklediği
 * işaretler ayrı katmanlarda tutulur ve tek tek gizlenebilir.
 */
enum class CanvasLayer(val storageOrder: Int) {
    HTML(0),
    DRAWING(1),
    NOTES(2),
    AGENT(3);

    companion object {
        /** Anotasyon taşıyabilen katmanlar (HTML hariç). */
        val annotationLayers: List<CanvasLayer> = listOf(DRAWING, NOTES, AGENT)
    }
}

/**
 * Tek bir çizim/işaret. [points] eraser için silinen bölgenin yolu, ARROW için
 * başlangıç→uç, RECT için sol-üst→sağ-alt, NOTE/TEXT için tek nokta + [text].
 *
 * [layer] eski kayıtlarda bulunmaz: varsayılan DRAWING'dir, fakat NOTE/TEXT
 * kayıtları [CanvasAnnotationCodec.decode] sırasında NOTES katmanına taşınır.
 * [rotationDeg] öğenin kendi bbox merkezi etrafındaki dönüşü; [highlighted]
 * ajanın vurguladığı öğeleri işaretler.
 */
@Serializable
data class CanvasAnnotation(
    val id: String,
    val tool: CanvasTool,
    val color: Long,
    val width: Float,
    val points: List<CanvasPoint>,
    val text: String? = null,
    val layer: CanvasLayer = CanvasLayer.DRAWING,
    val rotationDeg: Float = 0f,
    val highlighted: Boolean = false,
)

/** Tuvalin iki kullanım modu (tek ekran). */
enum class CanvasMode { DESIGN, WEB }

/** JSON codec using kotlinx.serialization (replaces hand-written org.json). */
object CanvasAnnotationCodec {

    private val json = Json {
        ignoreUnknownKeys = true
        allowStructuredMapKeys = true
    }

    fun encode(items: List<CanvasAnnotation>): String = json.encodeToString(items)

    fun decode(jsonStr: String): List<CanvasAnnotation> =
        if (jsonStr.isBlank()) emptyList()
        else try {
            json.decodeFromString<List<CanvasAnnotation>>(jsonStr)
                .filter { it.tool != CanvasTool.SELECT }
                .map(::migrateLayer)
        } catch (_: Exception) { emptyList() }

    /** Eski kayıtlarda layer alanı yoktu: notlar NOTES, çizimler DRAWING. */
    private fun migrateLayer(a: CanvasAnnotation): CanvasAnnotation {
        val expected = defaultLayerFor(a.tool)
        return if (a.layer == CanvasLayer.DRAWING && expected != CanvasLayer.DRAWING) a.copy(layer = expected) else a
    }

    fun defaultLayerFor(tool: CanvasTool): CanvasLayer = when (tool) {
        CanvasTool.NOTE, CanvasTool.TEXT -> CanvasLayer.NOTES
        CanvasTool.PEN, CanvasTool.HIGHLIGHTER, CanvasTool.ERASER,
        CanvasTool.ARROW, CanvasTool.RECT -> CanvasLayer.DRAWING
        CanvasTool.SELECT -> CanvasLayer.DRAWING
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
     * İngilizce kalır (ajan girdisi, UI metni değil). Her satır katmanı taşır
     * ve ajanın `canvas_edit` aracında kullanabileceği kimliği (`#id`) verir.
     */
    fun toAgentLines(items: List<CanvasAnnotation>): List<String> {
        if (items.isEmpty()) return emptyList()
        return items.mapIndexedNotNull { i, a ->
            if (a.tool == CanvasTool.SELECT) return@mapIndexedNotNull null
            val box = bboxLine(a)
            val layerTag = a.layer.name.lowercase()
            val hl = if (a.highlighted) " [highlighted]" else ""
            val rot = if (a.rotationDeg != 0f) " rot=${a.rotationDeg.toInt()}" else ""
            // Sondaki `| id=… layer=…` ajanın canvas_edit aracında hedef
            // seçebilmesi içindir; öndeki biçim eski testlerle uyumlu kalır.
            val meta = " | id=${a.id} layer=$layerTag"
            val body = when (a.tool) {
                CanvasTool.ARROW -> {
                    val from = a.points.firstOrNull() ?: CanvasPoint(0f, 0f)
                    val to = a.points.lastOrNull() ?: from
                    "#${i + 1} arrow ${pct(from.x)},${pct(from.y)} -> ${pct(to.x)},${pct(to.y)}$rot$hl$meta"
                }
                CanvasTool.RECT -> "#${i + 1} rectangle $box$rot$hl$meta"
                CanvasTool.NOTE, CanvasTool.TEXT -> {
                    val p = a.points.firstOrNull() ?: CanvasPoint(0f, 0f)
                    "#${i + 1} ${a.tool.name.lowercase()} at ${pct(p.x)},${pct(p.y)}: ${a.text.orEmpty()}$hl$meta"
                }
                CanvasTool.ERASER -> "#${i + 1} erased area $box$meta"
                CanvasTool.HIGHLIGHTER -> "#${i + 1} highlight $box$rot$hl$meta"
                CanvasTool.PEN -> "#${i + 1} pen stroke $box$rot$hl$meta"
                CanvasTool.SELECT -> ""
            }
            body
        }
    }
}
