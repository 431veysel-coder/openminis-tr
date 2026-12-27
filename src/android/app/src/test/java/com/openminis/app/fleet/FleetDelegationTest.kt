package com.openminis.app.fleet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** [T-fleet-leader-delegation] Lider planı ayrıştırma ve üye eşleştirme testleri. */
class FleetDelegationTest {

    private val agents = listOf(
        FleetAgent(id = "a1", name = "Araştırmacı", role = "araştırma"),
        FleetAgent(id = "a2", name = "Kodlayıcı", role = "kod"),
    )

    @Test
    fun parsesJsonInsideProseAndCodeFences() {
        val raw = """
            İşte plan:
            ```json
            [{"agent":"Araştırmacı","prompt":"API dokümanını özetle"},
             {"agent":"Kodlayıcı","prompt":"Özeti koda dök"}]
            ```
        """.trimIndent()
        val plan = FleetDelegation.parsePlan(raw)
        assertEquals(2, plan.size)
        assertEquals("Araştırmacı" to "API dokümanını özetle", plan[0])
    }

    @Test
    fun parsePlanToleratesEmptyOrBroken() {
        assertTrue(FleetDelegation.parsePlan("").isEmpty())
        assertTrue(FleetDelegation.parsePlan("[]").isEmpty())
        assertTrue(FleetDelegation.parsePlan("[not json]").isEmpty())
        assertTrue(FleetDelegation.parsePlan("""[{"agent":"","prompt":"x"}]""").isEmpty())
    }

    @Test
    fun resolveMatchesByNameIdAndPrefixCaseInsensitive() {
        assertEquals("a1", FleetDelegation.resolve(agents, "araştırmacı")?.id)
        assertEquals("a2", FleetDelegation.resolve(agents, "A2")?.id)
        assertEquals("a2", FleetDelegation.resolve(agents, "kod")?.id)
        assertNull(FleetDelegation.resolve(agents, "bilinmeyen"))
    }

    @Test
    fun toAssignmentsSeparatesUnknownMembers() {
        val plan = listOf("Kodlayıcı" to "x", "Hayalet" to "y")
        val (ok, unknown) = FleetDelegation.toAssignments(plan, agents)
        assertEquals(listOf("a2"), ok.map { it.agentId })
        assertEquals(listOf("Hayalet"), unknown)
    }

    @Test
    fun leaderPromptListsMembersAndForbidsProse() {
        val p = FleetDelegation.leaderPrompt("Uygulamayı test et", agents)
        assertTrue(p.contains("Araştırmacı"))
        assertTrue(p.contains("Kodlayıcı (kod)"))
        assertTrue(p.contains("Uygulamayı test et"))
        assertTrue(p.contains("YALNIZCA JSON"))
    }
}
