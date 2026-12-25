package com.openminis.app.ui.canvas

import com.openminis.app.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class TeamCanvasStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun load_returnsNullWhenManifestMissing() {
        assertNull(TeamCanvasStore.load(tmp.root))
    }

    @Test
    fun load_parsesTasksAndSketches() {
        val dir = tmp.root
        val f = File(dir, TeamCanvasStore.PATH)
        f.parentFile!!.mkdirs()
        f.writeText(
            """
            {"version":1,"task":"mobil ekran","playbook":"mobile-feature","entry":"designer/index.html",
             "tasks":[{"id":"T1","title":"tasarım","role":"Arayüz Tasarımcısı","stage":"designer","status":"active","output":"","file":"designer/index.html"}],
             "sketches":[{"role":"Arayüz Tasarımcısı","note":"kart düzeni","file":"designer/sketch.html","ts":1}]}
            """.trimIndent(),
        )
        val m = TeamCanvasStore.load(dir)
        assertNotNull(m)
        assertEquals("mobile-feature", m!!.playbook)
        assertEquals(1, m.tasks.size)
        assertEquals("Arayüz Tasarımcısı", m.tasks[0].role)
        assertEquals("kart düzeni", m.sketches[0].note)
    }

    @Test
    fun statusLabel_mapsKanbanStatuses() {
        assertEquals(R.string.team_kanban_todo, TeamCanvasStore.statusLabel("pending"))
        assertEquals(R.string.team_kanban_doing, TeamCanvasStore.statusLabel("active"))
        assertEquals(R.string.team_task_review, TeamCanvasStore.statusLabel("review"))
        assertEquals(R.string.team_kanban_done, TeamCanvasStore.statusLabel("done"))
    }
}
