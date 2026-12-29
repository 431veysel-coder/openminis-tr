package com.openminis.app.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM testleri: [BrowserVirtualDisplayPool] davranışı — tembel tahsis, en çok
 * 2 canlı, LRU boşaltma, serbest bırakma, sızıntı tespiti ve hata izolasyonu.
 */
class BrowserVirtualDisplayPoolTest {

    /** Sahte ekran: serbest bırakma sayısı ve isteğe bağlı istisna. */
    private class FakeHandle(override val displayId: Int, val throwOnRelease: Boolean = false) :
        BrowserVirtualDisplayPool.Handle {
        var released = 0
        override fun release() {
            released += 1
            if (throwOnRelease) throw IllegalStateException("release patladı")
        }
    }

    /** Sahte tahsisçi: artan id, istek kaydı, hata enjeksiyonu. */
    private class FakeAllocator(private val failWith: Exception? = null) :
        BrowserVirtualDisplayPool.Allocator {
        var nextId = 100
        val handles = mutableListOf<FakeHandle>()
        val requests = mutableListOf<BrowserVirtualDisplayPool.Request>()
        var returnNull = false
        var throwRelease = false

        override fun allocate(request: BrowserVirtualDisplayPool.Request): BrowserVirtualDisplayPool.Handle? {
            requests += request
            failWith?.let { throw it }
            if (returnNull) return null
            return FakeHandle(nextId++, throwRelease).also { handles += it }
        }
    }

    private fun pool(
        allocator: FakeAllocator,
        clock: () -> Long = { 1_000L },
    ) = BrowserVirtualDisplayPool(allocator = allocator, clock = clock)

    @Test
    fun `tembel - acquire cagrilmadan hicbir ekran tahsis edilmez`() {
        val alloc = FakeAllocator()
        val p = pool(alloc)
        assertEquals(0, p.liveCount)
        assertTrue(alloc.requests.isEmpty())
        assertTrue(p.liveSessionIds().isEmpty())
    }

    @Test
    fun `en fazla 2 canli ekran - ucuncu tahsis LRU oturumu bosaltir`() {
        var now = 100L
        val alloc = FakeAllocator()
        val p = pool(alloc) { now }

        val a = p.acquire("s1") as BrowserVirtualDisplayPool.Outcome.Acquired
        now = 200L
        val b = p.acquire("s2") as BrowserVirtualDisplayPool.Outcome.Acquired
        assertTrue(a.created && b.created)
        assertEquals(2, p.liveCount)

        // s1 en eski -> LRU kurbanı.
        now = 300L
        val c = p.acquire("s3") as BrowserVirtualDisplayPool.Outcome.Acquired
        assertEquals("s1", c.evictedSessionId)
        assertTrue(c.created)
        assertEquals(2, p.liveCount)
        assertEquals(listOf("s2", "s3"), p.liveSessionIds())
        // Kurbanın tutamacı gerçekten serbest bırakıldı.
        assertEquals(1, alloc.handles.first { it.displayId == a.slot.displayId }.released)
    }

    @Test
    fun `LRU dokunulan oturumu korur`() {
        var now = 100L
        val alloc = FakeAllocator()
        val p = pool(alloc) { now }
        val a = p.acquire("s1") as BrowserVirtualDisplayPool.Outcome.Acquired
        now = 200L
        p.acquire("s2")
        now = 250L
        assertTrue(p.touch("s1")) // s1 artık s2'den yeni
        now = 300L
        val c = p.acquire("s3") as BrowserVirtualDisplayPool.Outcome.Acquired
        assertEquals("s2", c.evictedSessionId)
        assertNotNull(p.slotOf("s1"))
        assertEquals(a.slot.displayId, p.slotOf("s1")!!.displayId)
    }

    @Test
    fun `ayni oturum mevcut ekrani yeniden kullanir - yeni tahsis yok`() {
        val alloc = FakeAllocator()
        val p = pool(alloc)
        val first = p.acquire("s1") as BrowserVirtualDisplayPool.Outcome.Acquired
        val second = p.acquire("s1") as BrowserVirtualDisplayPool.Outcome.Acquired
        assertTrue(first.created)
        assertFalse(second.created)
        assertEquals(first.slot.displayId, second.slot.displayId)
        assertEquals(1, p.liveCount)
        assertEquals(1, alloc.requests.size)
    }

    @Test
    fun `release bosaltir ve tekrar acquire yeni ekran acar`() {
        val alloc = FakeAllocator()
        val p = pool(alloc)
        val a = p.acquire("s1") as BrowserVirtualDisplayPool.Outcome.Acquired
        assertTrue(p.release("s1"))
        assertFalse(p.release("s1")) // ikinci kez serbest bırakma yok
        assertEquals(0, p.liveCount)
        assertEquals(1, alloc.handles.first { it.displayId == a.slot.displayId }.released)
        assertEquals(1, p.releasedTotal)

        val again = p.acquire("s1") as BrowserVirtualDisplayPool.Outcome.Acquired
        assertTrue(again.created)
        assertTrue(again.slot.displayId != a.slot.displayId)
    }

    @Test
    fun `varsayilan istek 1080x1920@320`() {
        val alloc = FakeAllocator()
        val p = pool(alloc)
        p.acquire("s1")
        val req = alloc.requests.single()
        assertEquals(1080, req.width)
        assertEquals(1920, req.height)
        assertEquals(320, req.dpi)
    }

    @Test
    fun `uygulama arka plana atilinca tum ekranlar kapanir`() {
        val alloc = FakeAllocator()
        val p = pool(alloc)
        p.acquire("s1")
        p.acquire("s2")
        assertEquals(2, p.onAppBackgrounded())
        assertEquals(0, p.liveCount)
        assertTrue(alloc.handles.all { it.released == 1 })
    }

    @Test
    fun `sizinti - idle ekran detectLeaks ile bulunur sweepIdle kapatir`() {
        var now = 0L
        val alloc = FakeAllocator()
        val p = pool(alloc) { now }
        p.acquire("aktif")
        now = 10_000L
        p.acquire("sessiz")

        // "aktif" sonradan dokunulur; "sessiz" dokunulmadan bekler.
        now = 15_000L
        p.touch("aktif")

        now = 10_000L + BrowserVirtualDisplayPool.DEFAULT_IDLE_TIMEOUT_MS
        val leaks = p.detectLeaks()
        assertEquals(listOf("sessiz"), leaks.map { it.sessionId })
        assertTrue(leaks.single().idleMs >= BrowserVirtualDisplayPool.DEFAULT_IDLE_TIMEOUT_MS)
        // Tespit kapatmaz.
        assertEquals(2, p.liveCount)

        val swept = p.sweepIdle(nowMs = now)
        assertEquals(listOf("sessiz"), swept)
        assertEquals(1, p.liveCount)
        assertNotNull(p.slotOf("aktif"))
        assertEquals(listOf("aktif"), p.liveSessionIds())
    }

    @Test
    fun `sizinti - zaman asimindan once uyari yok ve sweepIdle hicbir sey kapatmaz`() {
        val alloc = FakeAllocator()
        val p = BrowserVirtualDisplayPool(allocator = alloc, clock = { 0L })
        p.acquire("s1")
        assertTrue(p.detectLeaks(nowMs = 100L).isEmpty())
        assertTrue(p.sweepIdle(nowMs = 100L).isEmpty())
        assertEquals(1, p.liveCount)
    }

    @Test
    fun `sizinti - sweep sonrasi havuz yeniden tahsis edebilir ve sayaclar tutarli`() {
        val alloc = FakeAllocator()
        val p = BrowserVirtualDisplayPool(allocator = alloc, clock = { 0L })
        p.acquire("s1")
        p.acquire("s2")
        assertEquals(2, p.sweepIdle(nowMs = BrowserVirtualDisplayPool.DEFAULT_IDLE_TIMEOUT_MS).size)
        assertEquals(0, p.liveCount)
        assertEquals(2, p.allocatedTotal)
        assertEquals(2, p.releasedTotal)
        val fresh = p.acquire("s3") as BrowserVirtualDisplayPool.Outcome.Acquired
        assertTrue(fresh.created)
        assertEquals(1, p.liveCount)
        assertEquals(3, p.allocatedTotal)
    }

    @Test
    fun `tahsis null donunce yapisal hata - neden ve ne yapmali, havuz temiz`() {
        val alloc = FakeAllocator().apply { returnNull = true }
        val p = pool(alloc)
        val out = p.acquire("s1")
        assertTrue(out is BrowserVirtualDisplayPool.Outcome.Failed)
        val f = out as BrowserVirtualDisplayPool.Outcome.Failed
        assertTrue(f.reason.isNotBlank())
        assertTrue(f.guidance.isNotBlank())
        assertEquals(0, p.liveCount)
        assertTrue(p.liveSessionIds().isEmpty())
        assertEquals(0, p.allocatedTotal)
    }

    @Test
    fun `tahsis istisna atarsa izole edilir ve havuz calismaya devam eder`() {
        val alloc = FakeAllocator(failWith = IllegalStateException("display yok"))
        val p = pool(alloc)
        val out = p.acquire("s1")
        assertTrue(out is BrowserVirtualDisplayPool.Outcome.Failed)
        assertEquals(0, p.liveCount)
        // Sonraki deneme (hata kalkınca) başarılı.
        val okAlloc = FakeAllocator()
        val p2 = pool(okAlloc)
        assertTrue(p2.acquire("s2") is BrowserVirtualDisplayPool.Outcome.Acquired)
    }

    @Test
    fun `release istisnasi havuzu cokertmez - slot dusulur ve sayac artar`() {
        val alloc = FakeAllocator().apply { throwRelease = true }
        val p = pool(alloc)
        p.acquire("s1")
        assertTrue(p.release("s1"))
        assertEquals(0, p.liveCount)
        assertEquals(1, p.releaseFailureCount)
        assertEquals(0, p.releasedTotal)
        // Havuz yeniden kullanılabilir.
        assertTrue(p.acquire("s2") is BrowserVirtualDisplayPool.Outcome.Acquired)
        assertEquals(1, p.liveCount)
    }

    @Test
    fun `maxLive 1 - ikinci oturum tek oturumu bosaltir`() {
        val alloc = FakeAllocator()
        val p = BrowserVirtualDisplayPool(allocator = alloc, maxLive = 1)
        p.acquire("s1")
        val out = p.acquire("s2") as BrowserVirtualDisplayPool.Outcome.Acquired
        assertEquals("s1", out.evictedSessionId)
        assertEquals(1, p.liveCount)
    }

    @Test
    fun `gecersiz maxLive reddedilir`() {
        val alloc = FakeAllocator()
        for (bad in listOf(0, -1, 3)) {
            val failed = runCatching { BrowserVirtualDisplayPool(allocator = alloc, maxLive = bad) }
            assertTrue("maxLive=$bad reddedilmeli", failed.isFailure)
        }
    }
}
