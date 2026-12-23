package com.openminis.app.service

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * [T-turn-resilience] Aktif tur günlüğü: süreç turun ortasında ölürse (temiz
 * kapanış yok) kaydın diskte kalması ve sonraki açılışta "yarım kalan görev"
 * olarak raporlanması gerekir. Temiz biten tur kaydı kaldırmalıdır.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class ActiveTurnJournalTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        ActiveTurnJournal.clear(context)
    }

    @Test
    fun activeTurnWithoutInactiveIsLeftover() {
        val now = 1_000_000L
        ActiveTurnJournal.markActive(context, "s-abandon", nowMs = now)
        val left = ActiveTurnJournal.leftover(context, nowMs = now + 60_000L)
        assertEquals(setOf("s-abandon"), left.keys)
        assertEquals(now, left["s-abandon"])
    }

    @Test
    fun finishedTurnIsNotALeftover() {
        val now = 1_000_000L
        ActiveTurnJournal.markActive(context, "s-closed", nowMs = now)
        ActiveTurnJournal.markInactive(context, "s-closed")
        assertTrue(ActiveTurnJournal.leftover(context, nowMs = now + 1000L).isEmpty())
        assertFalse(ActiveTurnJournal.leftover(context, nowMs = now + 1000L).containsKey("s-closed"))
    }

    @Test
    fun twoConcurrentTurnsTrackedIndependently() {
        val now = 1_000_000L
        ActiveTurnJournal.markActive(context, "s-a", nowMs = now)
        ActiveTurnJournal.markActive(context, "s-b", nowMs = now + 500L)
        ActiveTurnJournal.markInactive(context, "s-a")
        val left = ActiveTurnJournal.leftover(context, nowMs = now + 1000L)
        assertEquals(setOf("s-b"), left.keys)
    }

    @Test
    fun staleEntriesAreDropped() {
        val now = 1_000_000L
        ActiveTurnJournal.markActive(context, "s-old", nowMs = now)
        val later = now + ActiveTurnJournal.STALE_AFTER_MS + 1
        assertTrue(ActiveTurnJournal.leftover(context, nowMs = later).isEmpty())
    }

    @Test
    fun notifyLeftoversReportsCountAndClearsJournal() {
        val now = 1_000_000L
        ActiveTurnJournal.markActive(context, "s-a", nowMs = now)
        ActiveTurnJournal.markActive(context, "s-b", nowMs = now)
        val count = ActiveTurnJournal.notifyLeftovers(context, nowMs = now + 1000L)
        assertEquals(2, count)
        // Bildirimden sonra günlük temizlenmiş olmalı — aynı artık ikinci kez bildirilmez.
        assertTrue(ActiveTurnJournal.leftover(context, nowMs = now + 2000L).isEmpty())
        assertEquals(0, ActiveTurnJournal.notifyLeftovers(context, nowMs = now + 3000L))
    }

    @Test
    fun blankSessionIdIsIgnored() {
        ActiveTurnJournal.markActive(context, "  ")
        assertTrue(ActiveTurnJournal.leftover(context).isEmpty())
    }
}
