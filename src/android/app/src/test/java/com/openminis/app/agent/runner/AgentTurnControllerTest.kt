package com.openminis.app.agent.runner

import org.junit.Assert.assertEquals
import org.junit.Test

/** [T-agent-runner-extract] Headless tur denetleyicisi davranışı. */
class AgentTurnControllerTest {

    @Test
    fun `continues until the step budget is spent`() {
        val c = AgentTurnController(maxSteps = 3, repeatLimit = 5)
        c.start()
        assertEquals(AgentTurnController.Action.CONTINUE, c.onToolCall("a", false))
        assertEquals(AgentTurnController.Action.CONTINUE, c.onToolCall("b", false))
        assertEquals(AgentTurnController.Action.CONTINUE, c.onToolCall("c", false))
        assertEquals(AgentTurnController.Action.STOP, c.onToolCall("d", false))
        assertEquals(3, c.onFinish())
    }

    @Test
    fun `same tool call three times in a row stops the loop`() {
        val c = AgentTurnController(maxSteps = 10, repeatLimit = 3)
        c.start()
        assertEquals(AgentTurnController.Action.CONTINUE, c.onToolCall("shell:ls", false))
        assertEquals(AgentTurnController.Action.CONTINUE, c.onToolCall("shell:ls", false))
        assertEquals(AgentTurnController.Action.STOP, c.onToolCall("shell:ls", false))
    }

    @Test
    fun `a different call breaks the repeat window`() {
        val c = AgentTurnController(maxSteps = 10, repeatLimit = 3)
        c.start()
        c.onToolCall("x", false)
        c.onToolCall("x", false)
        assertEquals(AgentTurnController.Action.CONTINUE, c.onToolCall("y", false))
        assertEquals(AgentTurnController.Action.CONTINUE, c.onToolCall("x", false))
    }

    @Test
    fun `context pressure asks for a compact pass`() {
        val c = AgentTurnController(maxSteps = 5, repeatLimit = 5)
        c.start()
        assertEquals(AgentTurnController.Action.COMPACT, c.onToolCall("a", true))
        assertEquals(AgentTurnController.Action.CONTINUE, c.onToolCall("b", false))
        assertEquals(1, c.toolCalls)
    }

    @Test
    fun `start resets counters`() {
        val c = AgentTurnController(maxSteps = 2, repeatLimit = 5)
        c.start()
        c.onToolCall("a", false)
        c.onToolCall("b", false)
        c.start()
        assertEquals(0, c.steps)
        assertEquals(AgentTurnController.Action.CONTINUE, c.onToolCall("a", false))
    }
}
