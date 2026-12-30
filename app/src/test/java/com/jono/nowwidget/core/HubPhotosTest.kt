package com.jono.nowwidget.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class HubPhotosTest {
    private val utc = TimeZone.getTimeZone("UTC")
    private val now = 1_781_100_000_000L // 2026-06-10 14:00 UTC
    private fun webp(size: Int = 0) = "RIFF0000WEBP".toByteArray() + ByteArray(size)

    @Test
    fun theBiggestSmallCopyFitsACell() {
        val r = HubPhotos.small("0f0f", now, 480, 360, "é".repeat(400), webp(HubPhotos.SMALL_BYTES - 12))!!
        assertTrue(HubJson.write(r + mapOf("v" to now, "dev" to "ph-000000")).length < 49_000)
        assertNull(HubPhotos.small("0f0f", now, 480, 360, "", webp(HubPhotos.SMALL_BYTES)))
        assertNull(HubPhotos.small("0f0f", now, 1, 1, "", "<svg".toByteArray()))
    }

    @Test
    fun wordsAreLeftOutWhenThereAreNone() {
        assertFalse((HubPhotos.small("a", now, 4, 3, "  ", webp())!!["c"] as Map<*, *>).containsKey("t"))
    }

    @Test
    fun theFullOneIsARecordOfItsOwn() {
        assertEquals("jonodash:doc:photos/a/full", HubPhotos.full("a", now, "file1")["id"])
        assertEquals(mapOf("ts" to now, "f" to "file1"), HubPhotos.full("a", now, "file1")["c"])
    }

    @Test
    fun takenFromThePhotosOwnTime() {
        val at = HubPhotos.takenAt("2026:06:10 11:45:00", null, now, utc)!!
        assertEquals(135 * 60_000L, now - at)
        assertEquals("its own offset wins", at - 2 * 3_600_000L, HubPhotos.takenAt("2026:06:10 11:45:00", "+02:00", now, utc))
        for (bad in listOf(null, "", "0000:00:00 00:00:00", "2026:13:40 11:45:00", "2026-06-10", "2027:06:10 11:45:00", "1970:01:01 00:00:00")) {
            assertNull(bad, HubPhotos.takenAt(bad, null, now, utc))
        }
    }

    @Test
    fun fileNamesAreSafeAndTheirOwn() {
        assertEquals("2026-06-10 14.00 📺 A B 01234567.jpg", HubPhotos.fileName("0123456789", now, "📺 A/B", utc))
        assertEquals("2026-06-10 14.00 01234567.jpg", HubPhotos.fileName("0123456789", now, " ", utc))
    }

    @Test
    fun fittingNeverEnlarges() {
        assertEquals(480 to 360, HubPhotos.fit(4000, 3000, 480))
        assertEquals(300 to 200, HubPhotos.fit(300, 200, 480))
        assertEquals(480 to 1, HubPhotos.fit(9000, 5, 480))
    }
}
