package com.openminis.app.screenuse.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * [T-canli-ekran-04-gorev] Görev defteri: kuyruk → çalışıyor → bitti/durdu,
 * "ne yapıyordun" özeti, geçmiş tavanı.
 */
class LiveTaskLedgerTest {

    @Before
    fun setUp() {
        LiveTaskLedger.resetForTest()
    }

    @Test
    fun `enqueue then begin then finish walks the statuses`() {
        val t = LiveTaskLedger.enqueue("YouTube'a gir şu müziği aç", 1_000L)
        assertEquals(LiveTaskLedger.Status.QUEUED, t.status)
        assertEquals("sırada: YouTube'a gir şu müziği aç", LiveTaskLedger.describe())

        val run = LiveTaskLedger.begin(t.id, "sess-1", 2_000L)!!
        assertEquals(LiveTaskLedger.Status.RUNNING, run.status)
        assertEquals("sess-1", run.sessionId)
        assertTrue(LiveTaskLedger.describe().contains("şu anda yapıyorum"))

        val done = LiveTaskLedger.finish(t.id, true, "müzik açıldı", 3_000L)!!
        assertEquals(LiveTaskLedger.Status.DONE, done.status)
        assertEquals("müzik açıldı", done.summary)
        assertNull(LiveTaskLedger.current())
        assertTrue(LiveTaskLedger.describe().startsWith("bitti:"))
    }

    @Test
    fun `failure and cancel are described honestly`() {
        val t = LiveTaskLedger.enqueue("WhatsApp'ta Ali'yi ara", 1L)
        LiveTaskLedger.begin(t.id, "s2", 2L)
        LiveTaskLedger.finish(t.id, false, "zaman aşımı", 3L)
        assertTrue(LiveTaskLedger.describe().startsWith("başarısız:"))

        val t2 = LiveTaskLedger.enqueue("bir görev", 4L)
        assertEquals(1, LiveTaskLedger.cancelRunning(5L))
        assertEquals(LiveTaskLedger.Status.CANCELLED, LiveTaskLedger.all().last().status)
        assertTrue(LiveTaskLedger.describe().startsWith("durduruldu:"))
    }

    @Test
    fun `empty ledger describes idly`() {
        assertEquals("henüz görev yok", LiveTaskLedger.describe())
        assertNull(LiveTaskLedger.current())
    }

    @Test
    fun `history is bounded and current picks the newest active task`() {
        for (i in 1..14) {
            val t = LiveTaskLedger.enqueue("görev $i", i.toLong())
            LiveTaskLedger.finish(t.id, true, "ok", i.toLong())
        }
        assertTrue(LiveTaskLedger.all().size <= 10)

        val a = LiveTaskLedger.enqueue("uzun görev", 100L)
        val b = LiveTaskLedger.enqueue("ikinci", 101L)
        assertEquals(b.id, LiveTaskLedger.current()?.id)
        LiveTaskLedger.begin(a.id, "s", 102L)
        // en yeni aktif: kuyruktaki b (lastOrNull semantiği)
        assertEquals(b.id, LiveTaskLedger.current()?.id)
    }
}
