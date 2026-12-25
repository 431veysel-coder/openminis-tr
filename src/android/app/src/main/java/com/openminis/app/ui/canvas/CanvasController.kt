package com.openminis.app.ui.canvas

import com.openminis.app.canvas.CanvasAgentEdit

/**
 * [T-live-canvas] Tuvalin UI'dan bağımsız, JVM'de test edilebilir durumu.
 *
 * Tutar: mod, giriş dosyası, katmanlı anotasyon listesi + geri al / yinele
 * yığınları, seçim ve dönüşümler (taşı / boyutlandır / döndür / sil), katman
 * görünürlüğü, ajan düzenlemeleri ve yerel ses komutlarının çözümü.
 * Compose/WebView bilmez — [CanvasScreen] bunu `remember` ile tutar ve UI'ya
 * `version` akışıyla haber verir.
 *
 * Geri alma yığını yalnızca anotasyonları değil katman görünürlüğünü ve
 * seçimi de taşır; ajanın `canvas_edit` ile yaptığı değişiklikler
 * [applyAgentEdit] üzerinden aynı yığına girer, yani kullanıcı geri alabilir.
 */
class CanvasController(
    initialMode: CanvasMode = CanvasMode.DESIGN,
    initialEntry: String = CanvasPathGuard.designerEntry(),
    private val maxHistory: Int = 40,
) {
    private data class Snapshot(
        val annotations: List<CanvasAnnotation>,
        val hiddenLayers: Set<CanvasLayer>,
        val entryRelative: String,
        val mode: CanvasMode,
        val selectedId: String?,
    )

    var mode: CanvasMode = initialMode
        private set
    var entryRelative: String = initialEntry
        private set

    /** Değişiklik sayacı — Compose `mutableIntStateOf` ile dinlenir. */
    var version: Int = 0
        private set

    private val current = ArrayList<CanvasAnnotation>()
    private val undoStack = ArrayDeque<Snapshot>()
    private val redoStack = ArrayDeque<Snapshot>()
    private val hidden = LinkedHashSet<CanvasLayer>()
    private var seq = 0
    private var inTransform = false

    var selectedId: String? = null
        private set

    var tool: CanvasTool = CanvasTool.PEN
    var color: Long = 0xFF00E5FF
    var width: Float = 0.008f

    val annotations: List<CanvasAnnotation> get() = current.toList()
    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()
    val selected: CanvasAnnotation? get() = selectedId?.let { id -> current.firstOrNull { it.id == id } }
    val hiddenLayers: Set<CanvasLayer> get() = hidden.toSet()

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

    // ── Katmanlar ──────────────────────────────────────────────────────────

    fun isLayerVisible(layer: CanvasLayer): Boolean = layer !in hidden

    fun setLayerVisible(layer: CanvasLayer, visible: Boolean) {
        val changed = if (visible) hidden.remove(layer) else hidden.add(layer)
        if (changed) bump()
    }

    /** Görünür katmanlardaki anotasyonlar, katman sırasına göre. */
    fun visibleAnnotations(): List<CanvasAnnotation> =
        current.filter { it.layer !in hidden }
            .sortedBy { it.layer.storageOrder }

    private fun snapshot() {
        undoStack.addLast(Snapshot(current.toList(), hidden.toSet(), entryRelative, mode, selectedId))
        while (undoStack.size > maxHistory) undoStack.removeFirst()
        redoStack.clear()
    }

    private fun bump() {
        version++
    }

    private fun restoreSnapshot(s: Snapshot) {
        current.clear()
        current.addAll(s.annotations)
        hidden.clear()
        hidden.addAll(s.hiddenLayers)
        entryRelative = s.entryRelative
        mode = s.mode
        selectedId = s.selectedId
        bump()
    }

    fun addAnnotation(a: CanvasAnnotation) {
        if (a.tool == CanvasTool.SELECT) return
        snapshot()
        val layer = if (a.layer == CanvasLayer.DRAWING) {
            // Çağıran katman belirtmediyse araç türüne göre doğru katman.
            CanvasAnnotationCodec.defaultLayerFor(a.tool)
        } else a.layer
        current.add(a.copy(layer = layer))
        bump()
    }

    /** Nokta notu / metin notu gibi tek hamlelik işaret (NOTES katmanı). */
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
                layer = CanvasLayer.NOTES,
            )
        )
    }

    fun addFreeText(x: Float, y: Float, text: String) {
        if (text.isBlank()) return
        seq++
        addAnnotation(
            CanvasAnnotation(
                id = "t$seq",
                tool = CanvasTool.TEXT,
                color = color,
                width = width,
                points = listOf(CanvasPoint(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f))),
                text = text,
                layer = CanvasLayer.NOTES,
            )
        )
    }

    // ── Seçim ve dönüşüm ───────────────────────────────────────────────────

    fun select(id: String?): Boolean {
        if (id != null && current.none { it.id == id }) return false
        if (selectedId == id) return false
        selectedId = id
        bump()
        return true
    }

    fun clearSelection(): Boolean {
        if (selectedId == null) return false
        selectedId = null
        bump()
        return true
    }

    /** Görünür katmanlarda (x,y) noktasındaki en üst öğeyi seçer. */
    fun selectAt(x: Float, y: Float, tolerance: Float = 0.03f): CanvasAnnotation? {
        val hit = CanvasSelection.hitTest(current, x, y, tolerance, hidden)
        selectedId = hit?.id
        bump()
        return hit
    }

    private inline fun mutateSelected(transform: (CanvasAnnotation) -> CanvasAnnotation): Boolean {
        val id = selectedId ?: return false
        val idx = current.indexOfFirst { it.id == id }
        if (idx < 0) return false
        current[idx] = transform(current[idx])
        bump()
        return true
    }

    /** Bir sürükleme hareketi için tek bir geri alma noktası açar. */
    fun beginTransform() {
        if (inTransform) return
        snapshot()
        inTransform = true
    }

    fun endTransform() {
        inTransform = false
    }

    fun moveSelectedBy(dx: Float, dy: Float): Boolean = mutateSelected { CanvasSelection.move(it, dx, dy) }

    fun scaleSelectedBy(sx: Float, sy: Float): Boolean = mutateSelected { CanvasSelection.scale(it, sx, sy) }

    fun rotateSelectedBy(deg: Float): Boolean = mutateSelected { CanvasSelection.rotate(it, deg) }

    fun deleteSelected(): Boolean {
        val id = selectedId ?: return false
        val idx = current.indexOfFirst { it.id == id }
        if (idx < 0) return false
        snapshot()
        current.removeAt(idx)
        selectedId = null
        bump()
        return true
    }

    // ── Ajan düzenlemeleri (geri alınabilir) ───────────────────────────────

    /**
     * Ajanın tuval düzenlemesini uygular ve tek bir geri alma adımı olarak
     * kaydeder. Eylem: note, highlight, update_region, delete.
     * Oluşan/güncellenen öğeyi döndürür; uygulanamazsa null.
     */
    fun applyAgentEdit(edit: CanvasAgentEdit): CanvasAnnotation? {
        val e = CanvasAgentEdit.sanitize(edit) ?: return null
        val target = e.targetId?.let { id -> current.firstOrNull { it.id == id } }
        when (e.action) {
            CanvasAgentEdit.ACTION_NOTE -> {
                val x = e.x ?: target?.let { CanvasSelection.bbox(it).cx } ?: return null
                val y = e.y ?: target?.let { CanvasSelection.bbox(it).cy } ?: return null
                val note = newAgentAnnotation(
                    tool = CanvasTool.NOTE,
                    x = x, y = y,
                    color = e.color ?: AGENT_NOTE_COLOR,
                    text = e.text,
                )
                snapshot()
                current.add(note)
                bump()
                return note
            }
            CanvasAgentEdit.ACTION_HIGHLIGHT -> {
                if (target != null) {
                    snapshot()
                    val idx = current.indexOfFirst { it.id == target.id }
                    current[idx] = target.copy(highlighted = true)
                    bump()
                    return current[idx]
                }
                val x = e.x ?: return null
                val y = e.y ?: return null
                val w = e.w ?: return null
                val h = e.h ?: return null
                val rect = CanvasAnnotation(
                    id = nextId("h"),
                    tool = CanvasTool.RECT,
                    color = e.color ?: AGENT_HIGHLIGHT_COLOR,
                    width = 0.014f,
                    points = listOf(
                        CanvasPoint(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f)),
                        CanvasPoint((x + w).coerceIn(0f, 1f), (y + h).coerceIn(0f, 1f)),
                    ),
                    text = e.text.takeIf { it.isNotBlank() },
                    layer = CanvasLayer.AGENT,
                    highlighted = true,
                )
                snapshot()
                current.add(rect)
                bump()
                return rect
            }
            CanvasAgentEdit.ACTION_UPDATE_REGION -> {
                val hit = target ?: regionTarget(e)
                if (hit != null) {
                    snapshot()
                    val idx = current.indexOfFirst { it.id == hit.id }
                    val updated = hit.copy(
                        text = e.text.ifBlank { hit.text },
                        highlighted = true,
                    )
                    current[idx] = updated
                    bump()
                    return updated
                }
                // Bölgede öğe yoksa ajana not ekle (sessizce kaybolmasın).
                val x = e.x ?: return null
                val y = e.y ?: return null
                val note = newAgentAnnotation(
                    tool = CanvasTool.NOTE,
                    x = (x + (e.w ?: 0f) / 2f), y = (y + (e.h ?: 0f) / 2f),
                    color = e.color ?: AGENT_NOTE_COLOR,
                    text = e.text.takeIf { it.isNotBlank() } ?: return null,
                )
                snapshot()
                current.add(note)
                bump()
                return note
            }
            CanvasAgentEdit.ACTION_DELETE -> {
                val victims = if (target != null) listOf(target)
                else if (e.x != null && e.y != null) {
                    val x0 = e.x
                    val y0 = e.y
                    val x1 = x0 + (e.w ?: 0f)
                    val y1 = y0 + (e.h ?: 0f)
                    current.filter { a ->
                        val b = CanvasSelection.bbox(a)
                        b.minX >= x0 && b.maxX <= x1 && b.minY >= y0 && b.maxY <= y1
                    }
                } else emptyList()
                if (victims.isEmpty()) return null
                snapshot()
                val ids = victims.map { it.id }.toSet()
                current.removeAll { it.id in ids }
                if (selectedId in ids) selectedId = null
                bump()
                return victims.first()
            }
            else -> return null
        }
    }

    private fun regionTarget(e: CanvasAgentEdit): CanvasAnnotation? {
        val x = e.x ?: return null
        val y = e.y ?: return null
        val x1 = x + (e.w ?: 0f)
        val y1 = y + (e.h ?: 0f)
        return current.lastOrNull { a ->
            val b = CanvasSelection.bbox(a)
            b.cx in x..x1 && b.cy in y..y1
        }
    }

    private fun newAgentAnnotation(tool: CanvasTool, x: Float, y: Float, color: Long, text: String?): CanvasAnnotation =
        CanvasAnnotation(
            id = nextId(if (tool == CanvasTool.NOTE) "an" else "at"),
            tool = tool,
            color = color,
            width = 0.01f,
            points = listOf(CanvasPoint(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f))),
            text = text,
            layer = CanvasLayer.AGENT,
        )

    private fun nextId(prefix: String): String {
        seq++
        return "$prefix$seq"
    }

    // ── Geri al / yinele / temizle / dışa aktar ────────────────────────────

    fun undo(): Boolean {
        val prev = undoStack.removeLastOrNull() ?: return false
        redoStack.addLast(Snapshot(current.toList(), hidden.toSet(), entryRelative, mode, selectedId))
        restoreSnapshot(prev)
        return true
    }

    fun redo(): Boolean {
        val next = redoStack.removeLastOrNull() ?: return false
        undoStack.addLast(Snapshot(current.toList(), hidden.toSet(), entryRelative, mode, selectedId))
        restoreSnapshot(next)
        return true
    }

    fun clearAll(): Boolean {
        if (current.isEmpty()) return false
        snapshot()
        current.clear()
        selectedId = null
        bump()
        return true
    }

    /** Ajan istemine eklenecek işaret satırları. */
    fun agentLines(): List<String> = CanvasAnnotationCodec.toAgentLines(visibleAnnotations())

    fun exportJson(): String = CanvasAnnotationCodec.encode(current)

    fun restore(json: String) {
        snapshot()
        current.clear()
        current.addAll(CanvasAnnotationCodec.decode(json))
        selectedId = null
        bump()
    }

    /** Kalıcılık / checkpoint için tam durum. */
    fun exportState(): CanvasState = CanvasState(
        annotations = current.toList(),
        hiddenLayers = hidden.toList(),
        entryRelative = entryRelative,
        mode = mode,
        selectedId = selectedId,
        savedAt = System.currentTimeMillis(),
    )

    /** Kayıtlı durumu yükler. `undoable` true ise geri alınabilir. */
    fun restoreState(state: CanvasState, undoable: Boolean = true) {
        val safe = state.copy(
            annotations = CanvasAnnotationCodec.decode(CanvasAnnotationCodec.encode(state.annotations))
                .filter { it.tool != CanvasTool.SELECT },
            hiddenLayers = state.hiddenLayers.filter { it != CanvasLayer.HTML },
        )
        val normalizedEntry = CanvasPathGuard.normalizeRelative(safe.entryRelative) ?: CanvasPathGuard.designerEntry()
        val clean = safe.copy(
            entryRelative = normalizedEntry,
            selectedId = safe.selectedId?.takeIf { id -> safe.annotations.any { it.id == id } },
        )
        if (undoable) snapshot()
        current.clear()
        current.addAll(clean.annotations)
        hidden.clear()
        hidden.addAll(clean.hiddenLayers)
        entryRelative = clean.entryRelative
        mode = clean.mode
        selectedId = clean.selectedId
        inTransform = false
        bump()
    }

    companion object {
        /** Bir çizim hareketinin asgari nokta sayısı (tek nokta = nokta notu). */
        const val MIN_STROKE_POINTS = 2
        const val AGENT_NOTE_COLOR: Long = 0xFFFFC107
        const val AGENT_HIGHLIGHT_COLOR: Long = 0xFFFF6D00
    }
}

/** Yerel ses komutları: ajan çağrılmadan tuvalin kendi üzerinde çalışan komutlar. */
enum class CanvasLocalCommand { UNDO, REDO, CLEAR, REFRESH, SAVE, CHECKPOINT, NONE }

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
            t in setOf("checkpoint", "kontrol noktası", "kontrol noktasi") -> CanvasLocalCommand.CHECKPOINT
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
    private var lastFireAt: Long = Long.MIN_VALUE
    private var firstPendingAt: Long = -1L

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
