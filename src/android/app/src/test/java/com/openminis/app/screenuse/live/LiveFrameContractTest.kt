package com.openminis.app.screenuse.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [T-canli-ekran-01-akis] Hız sözleşmesi: sınırlama, kalite basamakları, varsayılanlar.
 */
class LiveFrameContractTest {

    @Test
    fun `defaults follow the contract`() {
        val c = LiveFrameContract()
        assertEquals(250L, c.intervalMs)
        assertEquals(0.45f, c.scale, 0.0001f)
        assertEquals(70, c.jpegQuality)
        assertEquals(5_000L, c.heartbeatMs)
        assertEquals(160 * 1024, c.maxFrameBytes)
    }

    @Test
    fun `fromPrefs clamps every field into range`() {
        val low = LiveFrameContract.fromPrefs(intervalMs = 1, scale = 0.01f, jpegQuality = 1)
        assertEquals(100L, low.intervalMs)
        assertEquals(0.2f, low.scale, 0.0001f)
        assertEquals(40, low.jpegQuality)

        val high = LiveFrameContract.fromPrefs(intervalMs = 99_999, scale = 9f, jpegQuality = 999)
        assertEquals(1000L, high.intervalMs)
        assertEquals(1.0f, high.scale, 0.0001f)
        assertEquals(90, high.jpegQuality)
    }

    @Test
    fun `quality steps down but never below the floor`() {
        val c = LiveFrameContract(jpegQuality = 70)
        assertEquals(70, c.qualityFor(0))
        assertEquals(55, c.qualityFor(1))
        assertEquals(40, c.qualityFor(2))
        assertTrue(c.qualityFor(3) >= LiveFrameContract.MIN_JPEG_QUALITY)
        assertEquals(40, c.qualityFor(10))
    }
}
