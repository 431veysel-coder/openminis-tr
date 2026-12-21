package com.openminis.app.ui.canvas

/**
 * [T-live-canvas] Tuvalin UI'dan bağımsız, JVM'de test edilebilir durumu.
 *
 * Tutar: mod, giriş dosyası, anotasyon listesi + geri al / yinele yığınları,
 * kalem aracı/rengi/kalınlığı ve yerel ses komutlarının çözümü.
 * Compose/WebView bilmez — [CanvasScreen] bunu `remember` ile tutar ve UI'ya
 * `snapshotVersion` akışıyla haber verir.
 */
class CanvasController(
    initialMode: CanvasMode = CanvasMode.DESIGN,
    initialEntry: String = CanvasPathGuard.designerEntry(),
    private val maxHistory: Int = 30,
) {
    var mode: CanvasMode = initialMode
        private set
    var entryRelative: String = initialEntry
        private set

    /** Değişiklik sayacı — Compose `mutableIntStateOf` ile dinlenir. */
    var version: Int = 0
        private set

    private val current = ArrayList<CanvasAnnotation>()
    private val undoStack = ArrayDeque<List<CanvasAnnotation>>()
    private val redoStack = ArrayDeque<List<CanvasAnnotation>>()
    private var seq = 0

    var tool: CanvasTool = CanvasTool.PEN
    var color: Long = 0xFF00E5FF
    var width: Float = 0.008f

    val annotations: List<CanvasAnnotation> get() = current.toList()
    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    fun setEntry(relative: String): Boolean {
        val n = CanvasPathGuard.normalizeRelative(relative) ?: return false
        if (n == entryRelative) return false
        entryRelative = n
        mode = if (n.startsWith("${CanvasPathGuard.SITES_DIR}/")) CanvasMode.WEB else CanvasMode.DESIGN
        bump()
        return true
    }

    fun switchMode(m: CanvasMode) {
        if (mode == m) return
        mode = m
        entryRelative = if (m == CanvasMode.DESIGN) CanvasPathGuard.designerEntry() else entryRelative
        bump()
    }

    private fun snapshot() {
        undoStack.addLast(current.toList())
        while (undoStack.size > maxHistory) undoStack.removeFirst()
        redoStack.clear()
    }

    private fun bump() {
        version++
    }

    fun addAnnotation(a: CanvasAnnotation) {
        snapshot()
        current.add(a)
        bump()
    }

    /** Nokta notu / metin notu gibi tek hamlelik işaret. */
    fun addNote(x: Float, y: Float, text: String) {
        if (text.isBlank()) return
        seq++
        addAnnotation(
            CanvasAnnotation(
                id = "n$seq",
                tool = CanvasTool.NOTE,
                color = color,
                width = width,
                points = listOf(CanvasPoint(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f))),
                text = text,
            )
        )
    }

    fun undo(): Boolean {
        val prev = undoStack.removeLastOrNull() ?: return false
        redoStack.addLast(current.toList())
        current.clear()
        current.addAll(prev)
        bump()
        return true
    }

    fun redo(): Boolean {
        val next = redoStack.removeLastOrNull() ?: return false
        undoStack.addLast(current.toList())
        current.clear()
        current.addAll(next)
        bump()
        return true
    }

    fun clearAll(): Boolean {
        if (current.isEmpty()) return false
        snapshot()
        current.clear()
        bump()
        return true
    }

    /** Ajan istemine eklenecek işaret satırları. */
    fun agentLines(): List<String> = CanvasAnnotationCodec.toAgentLines(current)

    fun exportJson(): String = CanvasAnnotationCodec.encode(current)

    fun restore(json: String) {
        current.clear()
        current.addAll(CanvasAnnotationCodec.decode(json))
        bump()
    }

    companion object {
        /** Bir çizim hareketinin asgari nokta sayısı (tek nokta = nokta notu). */
        const val MIN_STROKE_POINTS = 2
    }
}

/** Yerel ses komutları: ajan çağrılmadan tuvalin kendi üzerinde çalışan komutlar. */
enum class CanvasLocalCommand { UNDO, REDO, CLEAR, REFRESH, SAVE, NONE }

object CanvasLocalCommands {
    /**
     * Kısa, tek cümlelik sesli komutları çözer. Amaç: "geri al" der demez
     * model çağrısı beklemeden çizimi geri almak. Uzun cümleler ve "… geri
     * al" içeren talimatlar (ör. "butonu geri al") NONE döner — onlar ajana gider.
     */
    fun parse(transcript: String): CanvasLocalCommand {
        val t = transcript.trim().lowercase()
            .trimEnd('.', '!', '?', ',')
        if (t.isEmpty() || t.length > 28) return CanvasLocalCommand.NONE
        return when {
            t in setOf("geri al", "undo") -> CanvasLocalCommand.UNDO
            t in setOf("yinele", "ileri al", "redo", "geri getir") -> CanvasLocalCommand.REDO
            t in setOf("temizle", "tümünü sil", "tumunu sil", "clear", "clear all") -> CanvasLocalCommand.CLEAR
            t in setOf("yenile", "yenile ekranı", "reload", "refresh") -> CanvasLocalCommand.REFRESH
            t in setOf("kaydet", "save") -> CanvasLocalCommand.SAVE
            else -> CanvasLocalCommand.NONE
        }
    }
}

/**
 * Dosya değişikliği yağmurunu (editörün tek dosyaya 8 ayrı inotify olayı
 * üretmesi) tek bir yenilemeye indirger: ilk olay hemen, ondan sonra en
 * erken `windowMs` içinde en fazla bir kez; sürekli değişimde bile
 * `maxDelayMs`'i aşmaz.
 */
class CanvasRefreshGate(
    private val windowMs: Long = 350,
    private val maxDelayMs: Long = 1500,
) {
    private var lastFireAt = Long.MIN_VALUE
    private var firstPendingAt = -1L

    /** true → şimdi yenile. */
    fun onEvent(nowMs: Long): Boolean {
        if (lastFireAt == Long.MIN_VALUE) {
            lastFireAt = nowMs
            return true
        }
        if (firstPendingAt < 0L) firstPendingAt = nowMs
        val due = nowMs - lastFireAt >= windowMs || nowMs - firstPendingAt >= maxDelayMs
        return if (due) {
            lastFireAt = nowMs
            firstPendingAt = -1L
            true
        } else {
            false
        }
    }

    fun reset() {
        lastFireAt = Long.MIN_VALUE
        firstPendingAt = -1L
    }
}
