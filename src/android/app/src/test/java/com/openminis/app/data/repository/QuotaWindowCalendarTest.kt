package com.openminis.app.data.repository

import java.util.Calendar
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [FIX-quota-calendar] Takvim tabanlı kota sıfırlama testleri.
 */
class QuotaWindowCalendarTest {

    private val utc = TimeZone.getTimeZone("UTC")

    private fun ms(y: Int, m: Int, d: Int, h: Int, min: Int): Long =
        Calendar.getInstance(utc).apply {
            set(y, m - 1, d, h, min, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    @Test
    fun `daily resets at next midnight`() {
        val now = ms(2027, 1, 2, 15, 30)
        val reset = calendarResetAt(now, "daily", utc)
        assertEquals(ms(2027, 1, 3, 0, 0), reset)
        assertTrue(reset > now)
    }

    @Test
    fun `weekly resets at next monday midnight`() {
        // 2027-01-02 cumartesi → sonraki pazartesi 2027-01-04 00:00
        val now = ms(2027, 1, 2, 9, 0)
        assertEquals(ms(2027, 1, 4, 0, 0), calendarResetAt(now, "weekly", utc))
        // Pazartesi günü ise bir sonraki pazartesi (7 gün sonra)
        val monday = ms(2027, 1, 4, 9, 0)
        assertEquals(ms(2027, 1, 11, 0, 0), calendarResetAt(monday, "weekly", utc))
    }

    @Test
    fun `monthly resets at first day of next month`() {
        val now = ms(2027, 1, 17, 22, 15)
        assertEquals(ms(2027, 2, 1, 0, 0), calendarResetAt(now, "monthly", utc))
    }

    @Test
    fun `unknown calendar returns now unchanged`() {
        val now = ms(2027, 1, 2, 15, 30)
        assertEquals(now, calendarResetAt(now, "serbest", utc))
    }
}
