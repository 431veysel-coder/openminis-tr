package com.openminis.app.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [T-team-activity-keys] Aynı milisaniyede gelen olaylar (ör. çoklu sub-agent
 * Spawned) aynı runId+atMs'ye sahip olabilir; anahtar liste konumunu içermezse
 * LazyColumn "Key ... was already used" ile çöker.
 */
class TeamActivityKeyTest {

    @Test
    fun `same millisecond events get distinct keys by position`() {
        val runId = "693b69c6-9107-4daa-b22f-110fb20ad376"
        val atMs = 1798302694529L
        val keys = (0 until 4).map { teamActivityItemKey(it, runId, atMs) }
        assertEquals("konum olmadan dört olay aynı anahtarı üretirdi", 4, keys.toSet().size)
        assertEquals("$runId:$atMs:0", keys.first())
        assertTrue(keys.all { it.startsWith(runId) })
    }

    @Test
    fun `different runs or times never collide`() {
        assertEquals(
            "farklı runId aynı konumda ayrışmalı",
            false,
            teamActivityItemKey(0, "a", 1L) == teamActivityItemKey(0, "b", 1L),
        )
        assertTrue(teamActivityItemKey(1, "a", 1L) != teamActivityItemKey(1, "a", 2L))
    }
}
