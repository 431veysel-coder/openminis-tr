package com.openminis.app.screenuse.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

/**
 * [T-canli-ekran-09-faz3-kalan] Kare geçmişi (bellek halkası) + zamanlanmış
 * canlı oturum saf kararları (saat eşlemesi, tekrar modu).
 */
class LiveFrameHistoryTest {

    @Before
    fun setUp() {
        LiveFrameHistory.clear()
    }

    @Test
    fun `records summaries and caps the ring`() {
        val sig = IntArray(16) { it * 7 }
        for (i in 1..(LiveFrameHistory.CAPACITY + 25)) {
            LiveFrameHistory.record(i.toLong(), 1000 + i, sig, secure = false, pkg = "com.example.app")
        }
        assertEquals(LiveFrameHistory.CAPACITY, LiveFrameHistory.size())
        val last = LiveFrameHistory.last()
        assertNotNull(last)
        assertEquals(1000 + LiveFrameHistory.CAPACITY + 25, last!!.bytes)
        assertEquals("com.example.app", last.pkg)
        // en eski 25 kayıt düşmüş: ilk kaydın baytı 1026 olmalı
        assertEquals(1026, LiveFrameHistory.recent(LiveFrameHistory.CAPACITY).first().bytes)
    }

    @Test
    fun `empty history describes honestly and toJson carries the summary`() {
        assertEquals("kare geçmişi boş", LiveFrameHistory.describe())
        val j = LiveFrameHistory.toJson(5)
        assertEquals(200, j.getInt("capacity"))
        assertEquals(0, j.getInt("size"))
    }

    @Test
    fun `secure flag and signature hash are kept`() {
        LiveFrameHistory.record(5L, 42, IntArray(4) { 1 }, secure = true, pkg = null)
        val e = LiveFrameHistory.last()!!
        assertTrue(e.secure)
        assertNull(e.pkg)
        assertTrue(e.sigHash.length in 1..12)
        assertTrue(LiveFrameHistory.describe().contains("güvenli pencere"))
    }

    @Test
    fun `signature hash is stable and distinguishes frames`() {
        val a = LiveFrameHistory.hashOf(IntArray(8) { it })
        val b = LiveFrameHistory.hashOf(IntArray(8) { it })
        val c = LiveFrameHistory.hashOf(IntArray(8) { it + 1 })
        assertEquals(a, b)
        assertTrue(a != c)
        assertEquals("-", LiveFrameHistory.hashOf(null))
    }

    // ---- LiveSchedule saf karar ----

    private val zone = TimeZone.getTimeZone("Europe/Istanbul")

    private fun at(hour: Int, minute: Int, dayOfMonth: Int = 15): Long {
        val c = Calendar.getInstance(zone)
        c.set(2026, Calendar.DECEMBER, dayOfMonth, hour, minute, 0)
        c.set(Calendar.MILLISECOND, 0)
        return c.timeInMillis
    }

    @Test
    fun `daily schedule fires today if still ahead else tomorrow`() {
        val e = LiveSchedule.Entry("1", "sabah", 9, 0, LiveSchedule.Repeat.DAILY, 300)
        val before = at(8, 0)
        val due1 = LiveSchedule.nextDueMs(e, before, zone)!!
        assertEquals(at(9, 0), due1)
        val after = at(10, 0)
        val due2 = LiveSchedule.nextDueMs(e, after, zone)!!
        assertTrue(due2 > after)
        val c = Calendar.getInstance(zone).apply { timeInMillis = due2 }
        assertEquals(9, c.get(Calendar.HOUR_OF_DAY))
        assertEquals(0, c.get(Calendar.MINUTE))
    }

    @Test
    fun `weekdays skip the weekend and disabled entries never fire`() {
        val e = LiveSchedule.Entry("2", "hafta içi", 9, 0, LiveSchedule.Repeat.WEEKDAYS, 300)
        // 12 Aralık 2026 = Cumartesi; sonraki hafta içi Pazartesi 14 Aralık
        val saturday = at(10, 0, dayOfMonth = 10)
        val due = LiveSchedule.nextDueMs(e, saturday, zone)!!
        val c = Calendar.getInstance(zone).apply { timeInMillis = due }
        assertTrue(c.get(Calendar.DAY_OF_WEEK) in 2..6)

        val off = e.copy(enabled = false)
        assertNull(LiveSchedule.nextDueMs(off, saturday, zone))
    }

    @Test
    fun `once fires at the next matching moment`() {
        val e = LiveSchedule.Entry("3", "tek", 7, 30, LiveSchedule.Repeat.ONCE, 120)
        assertEquals(at(7, 30), LiveSchedule.nextDueMs(e, at(7, 0), zone))
        // 07:30 geçtiyse yarın 07:30
        val next = LiveSchedule.nextDueMs(e, at(8, 0), zone)!!
        val c = Calendar.getInstance(zone).apply { timeInMillis = next }
        assertEquals(7, c.get(Calendar.HOUR_OF_DAY))
        assertEquals(30, c.get(Calendar.MINUTE))
    }

    @Test
    fun `entry json round-trips and clamps the ttl`() {
        val e = LiveSchedule.Entry("x", "deneme", 22, 15, LiveSchedule.Repeat.WEEKDAYS, 99999)
        val back = LiveSchedule.Entry.fromJson(e.toJson())
        assertEquals("deneme", back.label)
        assertEquals(22, back.hour)
        assertEquals(LiveSchedule.Repeat.WEEKDAYS, back.repeat)
        assertTrue(back.ttlSec <= 900)
    }
}
