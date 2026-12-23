package com.openminis.app.fleet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** [T-agent-fleet] Saf JVM testleri: kalıcılık, kuyruk, bekçi ve uyarı olayları. */
class AgentFleetStoreTest {

    private fun tempDir(): File = Files.createTempDirectory("fleet-test").toFile()

    private fun newStore(): Pair<File, AgentFleetStore> {
        val dir = tempDir()
        return dir to AgentFleetStore(dir)
    }

    @Test
    fun `agent is created and model can be assigned from chat`() {
        val (_, store) = newStore()
        val a = store.addAgent("Araştırmacı", modelEntryId = "m1", nowMs = 1000L)
        assertEquals(AgentStatus.IDLE, a.status)
        assertEquals("m1", a.modelEntryId)

        val updated = store.setModel(a.id, "m2", nowMs = 2000L)
        assertEquals("m2", updated?.modelEntryId)
        assertEquals("m2", store.load().agents.single().modelEntryId)
    }

    @Test
    fun `enqueue survives reload and claimNext moves task to running`() {
        val (dir, store) = newStore()
        val a = store.addAgent("Kodlayıcı", nowMs = 1000L)
        val t = store.enqueue(a.id, "fix the bug", originSessionId = "ses-1", nowMs = 1100L)!!
        assertEquals(TaskStatus.QUEUED, t.status)

        // Yeni store örneği diskten okur — sohbet kapansa da görev duruyor.
        val reloaded = AgentFleetStore(dir)
        assertEquals(1, reloaded.load().tasks.size)
        assertEquals("fix the bug", reloaded.load().tasks.single().prompt)
        assertEquals("ses-1", reloaded.load().tasks.single().originSessionId)

        val claimed = reloaded.claimNext(a.id, nowMs = 1200L)!!
        assertEquals(TaskStatus.RUNNING, claimed.status)
        assertEquals(1, claimed.attempts)
        assertEquals(AgentStatus.RUNNING, reloaded.load().agents.single().status)
        assertEquals(claimed.id, reloaded.load().agents.single().currentTaskId)
    }

    @Test
    fun `complete emits done event and frees the agent`() {
        val (_, store) = newStore()
        val a = store.addAgent("Analist", nowMs = 1000L)
        store.enqueue(a.id, "summarize", nowMs = 1100L)
        val claimed = store.claimNext(a.id, 1200L)!!
        val ev = store.complete(claimed.id, "özet hazır", nowMs = 1500L)

        assertEquals(AgentFleetStore.EVENT_TASK_DONE, ev?.kind)
        assertEquals(AgentStatus.IDLE, store.load().agents.single().status)
        assertEquals(TaskStatus.DONE, store.load().tasks.single().status)
        assertEquals("özet hazır", store.load().tasks.single().resultSummary)
        assertEquals(1, store.events().size)
    }

    @Test
    fun `failure retries with backoff and preserves attempts`() {
        val (_, store) = newStore()
        val a = store.addAgent(
            "Testçi",
            guardian = GuardianConfig(retry = RetryPolicy(maxRetries = 2, backoffMs = 1000L)),
            nowMs = 1000L,
        )
        store.enqueue(a.id, "run tests", nowMs = 1100L)
        val first = store.claimNext(a.id, nowMs = 1200L)!!
        assertEquals(1, first.attempts)

        val d1 = store.fail(first.id, "network timeout", nowMs = 1300L)!!
        assertEquals(FleetGuardian.Verdict.RETRY, d1.verdict)
        assertEquals(2300L, d1.nextRetryAtMs)
        // Yeniden deneme zamanı gelmeden claim edilemez.
        assertNull(store.claimNext(a.id, nowMs = 2000L))
        val second = store.claimNext(a.id, nowMs = 2400L)!!
        assertEquals(2, second.attempts)
        assertEquals(TaskStatus.RUNNING, second.status)

        // Deneme hakkı bitti → GIVE_UP, görev FAILED ama silinmiyor.
        val d2 = store.fail(second.id, "still failing", nowMs = 2500L)!!
        assertEquals(FleetGuardian.Verdict.GIVE_UP, d2.verdict)
        val st = store.load()
        assertEquals(TaskStatus.FAILED, st.tasks.single().status)
        assertEquals(AgentStatus.ERROR, st.agents.single().status)
        assertEquals(2, st.tasks.single().attempts)
        assertEquals("still failing", st.tasks.single().lastError)
    }

    @Test
    fun `resume continues a failed task without losing attempts`() {
        val (_, store) = newStore()
        val a = store.addAgent(
            "Yardımcı",
            guardian = GuardianConfig(autoResume = false, retry = RetryPolicy(maxRetries = 1)),
            nowMs = 1000L,
        )
        store.enqueue(a.id, "build", nowMs = 1100L)
        val claimed = store.claimNext(a.id, nowMs = 1200L)!!
        store.fail(claimed.id, "boom", nowMs = 1300L)
        assertEquals(TaskStatus.FAILED, store.load().tasks.single().status)

        val resumed = store.resume(claimed.id, nowMs = 5000L)!!
        assertEquals(TaskStatus.QUEUED, resumed.status)
        assertEquals(1, resumed.attempts)
        val next = store.claimNext(a.id, nowMs = 5100L)!!
        assertEquals(2, next.attempts)
    }

    @Test
    fun `guardian tick catches stale running tasks`() {
        val (_, store) = newStore()
        val a = store.addAgent(
            "Uzun görev",
            guardian = GuardianConfig(
                maxRuntimeMinutes = 1,
                retry = RetryPolicy(maxRetries = 2),
            ),
            nowMs = 1000L,
        )
        store.enqueue(a.id, "slow job", nowMs = 1100L)
        val claimed = store.claimNext(a.id, nowMs = 1200L)!!

        // 1 dakika dolmadı → kesilmez.
        assertTrue(store.tick(nowMs = 1200L + 30_000L).isEmpty())
        // 1 dakika + 1 sn → stale.
        val events = store.tick(nowMs = 1200L + 61_000L)
        assertEquals(1, events.size)
        assertEquals(AgentFleetStore.EVENT_TASK_RETRY, events.single().kind)

        val st = store.load()
        assertEquals(TaskStatus.QUEUED, st.tasks.single().status)
        assertEquals("timeout", st.tasks.single().lastError)
        assertNotNull(st.tasks.single().nextRetryAtMs)
        assertEquals(claimed.id, events.single().taskId)
    }

    @Test
    fun `cancel frees the agent and marks the task cancelled`() {
        val (_, store) = newStore()
        val a = store.addAgent("İşçi", nowMs = 1000L)
        store.enqueue(a.id, "work", nowMs = 1100L)
        val claimed = store.claimNext(a.id, nowMs = 1200L)!!
        store.cancel(claimed.id, nowMs = 1300L)
        val st = store.load()
        assertEquals(TaskStatus.CANCELLED, st.tasks.single().status)
        assertEquals(AgentStatus.IDLE, st.agents.single().status)
        assertNull(st.agents.single().currentTaskId)
    }

    @Test
    fun `events are capped and newest first`() {
        val (_, store) = newStore()
        val a = store.addAgent("Olay", nowMs = 1000L)
        repeat(3) { i ->
            store.appendEvent(
                FleetEvent(
                    atMs = 1000L + i,
                    kind = AgentFleetStore.EVENT_TASK_DONE,
                    agentId = a.id,
                    taskId = null,
                    message = "m$i",
                )
            )
        }
        val evs = store.events(limit = 2)
        assertEquals(2, evs.size)
        assertEquals("m2", evs.first().message)
    }

    @Test
    fun `guardian backoff is exponential and capped`() {
        val p = RetryPolicy(maxRetries = 5, backoffMs = 1000L, maxBackoffMs = 5000L)
        assertEquals(1000L, FleetGuardian.backoffMs(p, 1))
        assertEquals(2000L, FleetGuardian.backoffMs(p, 2))
        assertEquals(4000L, FleetGuardian.backoffMs(p, 3))
        assertEquals(5000L, FleetGuardian.backoffMs(p, 4))
        assertEquals(5000L, FleetGuardian.backoffMs(p, 10))
    }
    @Test
    fun `interrupted running task is requeued on startup recovery`() {
        val (dir, store) = newStore()
        val a = store.addAgent("Kodlayıcı", nowMs = 1000L)
        store.enqueue(a.id, "refactor", nowMs = 1100L)
        val claimed = store.claimNext(a.id, nowMs = 1200L)!!
        assertEquals(TaskStatus.RUNNING, claimed.status)

        // Süreç öldü: yeni store örneği diskten okur, RUNNING görev duruyor.
        val reloaded = AgentFleetStore(dir)
        assertEquals(1, reloaded.recoverInterrupted(nowMs = 1500L))
        val st = reloaded.load()
        assertEquals(TaskStatus.QUEUED, st.tasks.single().status)
        assertEquals(1, st.tasks.single().attempts)
        assertEquals("process restarted while running", st.tasks.single().lastError)
        assertEquals(AgentStatus.QUEUED, st.agents.single().status)

        // İkinci çağrı (claim'den önce): artık RUNNING yok, kuyruğa alacak bir şey yok.
        assertEquals(0, reloaded.recoverInterrupted(nowMs = 1600L))
        val next = reloaded.claimNext(a.id, nowMs = 1700L)!!
        assertEquals(2, next.attempts)
    }

}
