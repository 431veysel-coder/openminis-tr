package com.openminis.app.desktop

/**
 * [T-desktop-layout] Masaüstü ızgara yerleşimi — saf aritmetik, Android'siz.
 *
 * Sayfa/karo hesabı, en yakın boş hücreye yerleştirme (snap), dock sıralaması
 * ve taşma davranışı. DesktopScreen yalnız çizim yapar.
 */
data class DesktopItem(
    val id: String,
    val title: String,
    val page: Int = 0,
    val col: Int = 0,
    val row: Int = 0,
    val dock: Boolean = false,
    val pinned: Boolean = false,
    val lastUsedAtMs: Long = 0L,
)

data class GridSpec(val cols: Int = 4, val rows: Int = 5) {
    val pageCells: Int get() = cols * rows
}

object DesktopLayoutEngine {

    /** Bir sayfadaki hücre doluluğu: (col,row) → item id. */
    fun occupancy(items: List<DesktopItem>, page: Int): Map<Pair<Int, Int>, String> =
        items.filter { !it.dock && it.page == page }
            .associate { (it.col to it.row) to it.id }

    /** İlk boş hücre (soldan sağa, yukarıdan aşağıya); sayfa doluysa null. */
    fun firstFreeCell(items: List<DesktopItem>, page: Int, grid: GridSpec = GridSpec()): Pair<Int, Int>? {
        val occ = occupancy(items, page)
        for (r in 0 until grid.rows) for (c in 0 until grid.cols) {
            if ((c to r) !in occ) return c to r
        }
        return null
    }

    /** Yeni öğe için hedef: geçerli sayfada boş hücre, yoksa sonraki sayfa. */
    fun placeNew(items: List<DesktopItem>, id: String, title: String, page: Int = 0, grid: GridSpec = GridSpec()): DesktopItem {
        firstFreeCell(items, page, grid)?.let { (c, r) -> return DesktopItem(id, title, page, c, r) }
        val next = page + 1
        val c = firstFreeCell(items, next, grid) ?: (0 to 0)
        return DesktopItem(id, title, next, c.first, c.second)
    }

    /** Sürüklenen öğeyi ızgara sınırına kırpar (snap). */
    fun snap(col: Int, row: Int, grid: GridSpec = GridSpec()): Pair<Int, Int> =
        col.coerceIn(0, grid.cols - 1) to row.coerceIn(0, grid.rows - 1)

    /** Hedef hücre doluysa iki öğenin yerini değiştirir; boşsa taşır. */
    fun moveItem(items: List<DesktopItem>, id: String, toCol: Int, toRow: Int, grid: GridSpec = GridSpec()): List<DesktopItem> {
        val moving = items.firstOrNull { it.id == id && !it.dock } ?: return items
        val (c, r) = snap(toCol, toRow, grid)
        if (moving.col == c && moving.row == r) return items
        val target = items.firstOrNull { !it.dock && it.page == moving.page && it.col == c && it.row == r }
        return items.map { it ->
            when {
                it.id == id -> it.copy(col = c, row = r)
                target != null && it.id == target.id -> it.copy(col = moving.col, row = moving.row)
                else -> it
            }
        }
    }

    /** Sayfa taşımada boşalan sayfaları atla: sayfa numaralarını 0..n-1'e sıkıştır. */
    fun compactPages(items: List<DesktopItem>): List<DesktopItem> {
        val pages = items.filter { !it.dock }.map { it.page }.distinct().sorted()
        val map = pages.withIndex().associate { (i, p) -> p to i }
        return items.map { it -> if (it.dock) it else it.copy(page = map[it.page] ?: it.page) }
    }

    /** Dock sırası: sabitlenenler önce, sonra son kullanım, sonra ad. */
    fun dockOrder(items: List<DesktopItem>): List<DesktopItem> =
        items.filter { it.dock }
            .sortedWith(
                compareByDescending<DesktopItem> { it.pinned }
                    .thenByDescending { it.lastUsedAtMs }
                    .thenBy { it.title.lowercase() },
            )

    /** Sayfa sayısı: en az 1, en büyük sayfa + 1. */
    fun pageCount(items: List<DesktopItem>): Int = (items.filter { !it.dock }.maxOfOrNull { it.page } ?: 0) + 1

    /** Sığdırma kararı: öğeler kaç sayfaya sığar (donanım ızgarası değişince). */
    fun requiredPages(count: Int, grid: GridSpec = GridSpec()): Int =
        if (count <= 0) 1 else (count + grid.pageCells - 1) / grid.pageCells

    /** Widget boyutu: küçük=1×1, orta=2×1, geniş=4×2; ızgaraya sığmıyorsa küçük. */
    fun widgetSpan(kind: String, grid: GridSpec = GridSpec()): Pair<Int, Int> = when (kind) {
        "wide" -> if (grid.cols >= 4 && grid.rows >= 2) 4 to 2 else 1 to 1
        "medium" -> if (grid.cols >= 2) 2 to 1 else 1 to 1
        else -> 1 to 1
    }
}
