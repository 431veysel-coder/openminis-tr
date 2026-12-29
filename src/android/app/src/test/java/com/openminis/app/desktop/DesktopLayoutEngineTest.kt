package com.openminis.app.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** [T-desktop-layout] Izgara yerleşimi: ilk boş hücre, snap, takas, sayfa sığdırma. */
class DesktopLayoutEngineTest {

    private val grid = GridSpec(cols = 4, rows = 5)

    private fun item(id: String, col: Int, row: Int, page: Int = 0, dock: Boolean = false) =
        DesktopItem(id = id, title = id.uppercase(), page = page, col = col, row = row, dock = dock)

    @Test
    fun first_free_cell_walks_grid_then_returns_null() {
        assertEquals(0 to 0, DesktopLayoutEngine.firstFreeCell(emptyList(), 0, grid))
        val items = listOf(item("a", 0, 0), item("b", 1, 0))
        assertEquals(2 to 0, DesktopLayoutEngine.firstFreeCell(items, 0, grid))
        val full = (0 until grid.rows).flatMap { r -> (0 until grid.cols).map { c -> item("$c-$r", c, r, page = 1) } }
        assertNull(DesktopLayoutEngine.firstFreeCell(full, 1, grid))
    }

    @Test
    fun place_new_spills_to_next_page_when_full() {
        val full = (0 until grid.rows).flatMap { r -> (0 until grid.cols).map { c -> item("$c-$r", c, r) } }
        val placed = DesktopLayoutEngine.placeNew(full, "yeni", "Yeni", 0, grid)
        assertEquals(1, placed.page)
        assertEquals(0 to 0, placed.col to placed.row)
        val first = DesktopLayoutEngine.placeNew(emptyList(), "a", "A", 0, grid)
        assertEquals(0 to 0, first.col to first.row)
    }

    @Test
    fun snap_clamps_into_grid() {
        assertEquals(0 to 0, DesktopLayoutEngine.snap(-3, -1, grid))
        assertEquals(3 to 4, DesktopLayoutEngine.snap(99, 99, grid))
        assertEquals(2 to 1, DesktopLayoutEngine.snap(2, 1, grid))
    }

    @Test
    fun move_swaps_when_target_occupied() {
        val items = listOf(item("a", 0, 0), item("b", 1, 0))
        val moved = DesktopLayoutEngine.moveItem(items, "a", 1, 0, grid)
        assertEquals(1 to 0, moved.first { it.id == "a" }.let { it.col to it.row })
        assertEquals(0 to 0, moved.first { it.id == "b" }.let { it.col to it.row })
        val free = DesktopLayoutEngine.moveItem(items, "a", 2, 2, grid)
        assertEquals(2 to 2, free.first { it.id == "a" }.let { it.col to it.row })
        assertEquals(1 to 0, free.first { it.id == "b" }.let { it.col to it.row })
    }

    @Test
    fun dock_items_are_ignored_by_grid_and_sorted() {
        val items = listOf(
            item("d1", 0, 0, dock = true),
            item("d2", 0, 0, dock = true).copy(lastUsedAtMs = 50),
            item("d3", 0, 0, dock = true).copy(pinned = true),
        )
        assertEquals(listOf("d3", "d2", "d1"), DesktopLayoutEngine.dockOrder(items).map { it.id })
        assertEquals(0 to 0, DesktopLayoutEngine.firstFreeCell(items, 0, grid))
    }

    @Test
    fun compact_pages_and_counts() {
        val items = listOf(item("a", 0, 0, page = 2), item("b", 0, 0, page = 5), item("x", 0, 0, dock = true))
        val compacted = DesktopLayoutEngine.compactPages(items)
        assertEquals(setOf(0, 1), compacted.filter { !it.dock }.map { it.page }.toSet())
        assertEquals(6, DesktopLayoutEngine.pageCount(items))
        assertEquals(1, DesktopLayoutEngine.pageCount(emptyList()))
        assertEquals(1, DesktopLayoutEngine.requiredPages(0, grid))
        assertEquals(2, DesktopLayoutEngine.requiredPages(21, grid))
    }

    @Test
    fun widget_span_respects_grid() {
        assertEquals(4 to 2, DesktopLayoutEngine.widgetSpan("wide", grid))
        assertEquals(1 to 1, DesktopLayoutEngine.widgetSpan("wide", GridSpec(2, 2)))
        assertEquals(2 to 1, DesktopLayoutEngine.widgetSpan("medium", grid))
        assertTrue(DesktopLayoutEngine.widgetSpan("küçük", grid) == (1 to 1))
    }
}
