package com.openminis.app.ui.chat

import com.openminis.app.data.model.ThinkingLevel
import com.openminis.app.tools.SubAgentKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [P1-18] Rewritten against [parseSubAgentBatch] after the zero-caller
 * convenience wrapper [parseSubAgentSpawn] was removed: every former
 * single-spawn assertion is expressed as a one-element batch.
 */
class ChatSubAgentSpawnTest {

    @Test
    fun missingPromptOrBadJsonIsEmpty() {
        assertTrue(parseSubAgentBatch("{}", 12).isEmpty())
        assertTrue(parseSubAgentBatch("not-json", 12).isEmpty())
    }

    @Test
    fun parsesKindAndClampsTurns() {
        val spawn = parseSubAgentBatch(
            """{"prompt":"look at Foo","kind":"explore","max_turns":99,"role":"search"}""",
            defaultCap = 12,
        ).single()
        assertEquals(SubAgentKind.EXPLORE, spawn.kind)
        assertEquals(12, spawn.maxTurns)
        assertEquals("search", spawn.role)
    }

    @Test
    fun parsesTasksArrayInParallel() {
        val batch = parseSubAgentBatch(
            """
            {"tasks":[
              {"prompt":"look at Foo.kt","kind":"explore"},
              {"prompt":"implement Bar","kind":"worker","write_paths":["/var/minis/app"]},
              {"prompt":"design the API","kind":"plan"},
              {"prompt":"whatever leftover","kind":"general-purpose"}
            ]}
            """.trimIndent(),
            defaultCap = 60,
        )
        assertEquals(4, batch.size)
        assertEquals(SubAgentKind.EXPLORE, batch[0].kind)
        assertEquals(10, batch[0].maxTurns)
        assertEquals(SubAgentKind.WORKER, batch[1].kind)
        assertEquals(listOf("/var/minis/app"), batch[1].writePaths)
        assertEquals(40, batch[1].maxTurns)
        assertEquals(SubAgentKind.PLAN, batch[2].kind)
        assertEquals(SubAgentKind.GENERAL, batch[3].kind)
    }

    @Test
    fun parsesStringifiedTasksArray() {
        val batch = parseSubAgentBatch(
            """{"tasks":"[{\"prompt\":\"find crash\",\"kind\":\"explore\"}]"}""",
            defaultCap = 60,
        )
        assertEquals(1, batch.size)
        assertEquals(SubAgentKind.EXPLORE, batch[0].kind)
        assertEquals(10, batch[0].maxTurns)
    }

    @Test
    fun thinkingDefaultsToModelResolutionAndAcceptsExplicitOff() {
        assertNull(parseSubAgentBatch("{\"prompt\":\"inspect\"}", 20).single().thinkingLevel)
        assertEquals(
            ThinkingLevel.OFF,
            parseSubAgentBatch("{\"prompt\":\"inspect\",\"thinking_level\":\"off\"}", 20).single().thinkingLevel,
        )
        assertNull(
            parseSubAgentBatch("{\"prompt\":\"inspect\",\"thinking_level\":\"supreme\"}", 20).single().thinkingLevel,
        )
    }

    @Test
    fun friendlyTitleCoversSpawnAlias() {
        assertEquals("Sub-agent", friendlyToolTitle("run_subagent"))
        assertEquals("Sub-agent", friendlyToolTitle("spawn_agent"))
    }

    @Test
    fun teamRoleExpandsIntoOneSpawnPerMember() {
        // [T-team-call] Bir ekip adı role olarak verilince ekibin her üyesi
        // ayrı bir alt ajan dilimi olarak açılır.
        val batch = parseSubAgentBatch(
            """{"prompt":"Bu kararı değerlendir","role":"Konsey Ekibi","kind":"worker"}""",
            defaultCap = 60,
        )
        assertEquals(8, batch.size)
        assertTrue(batch.any { it.role == "Konsey Başkanı" })
        assertTrue(batch.any { it.role == "Finans Danışmanı" })
        assertTrue(batch.all { it.prompt == "Bu kararı değerlendir" })

        val debate = parseSubAgentBatch(
            """{"prompt":"İddia: X daha iyi","team":"Tartışma Ekibi","kind":"worker"}""",
            defaultCap = 60,
        )
        assertEquals(8, debate.size)
        assertTrue(debate.any { it.role == "Savunucu" })
        assertTrue(debate.any { it.role == "Karşı Görüş Savunucusu" })
    }

    @Test
    fun singleRoleSpawnIsNotExpanded() {
        val one = parseSubAgentBatch(
            """{"prompt":"Bak","role":"Konsey Başkanı","kind":"worker"}""",
            defaultCap = 60,
        )
        assertEquals(1, one.size)
        assertEquals("Konsey Başkanı", one.single().role)
    }
}
