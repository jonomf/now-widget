package com.jono.nowwidget.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class HubFacesTest {
    private fun webp(vararg more: Int, size: Int = 0) = "RIFF0000WEBP".toByteArray() + ByteArray(more.size) { more[it].toByte() } + ByteArray(size)
    private fun sent(out: List<HubFaces.Out>, v: Long = 1L) = out.associate { it.id to HubFaces.Sent(it.hash, v) }

    @Test
    fun onlyPeopleInTheLogAreSentByTheirNameThere() {
        val got = HubFaces.pick(listOf("Ana Pretend", "Bo", "ana pretend "), mapOf("ana pretend" to webp(1), "Cy" to webp(2)))
        assertEquals(setOf("Ana Pretend"), got.keys)
    }

    @Test
    fun onlyRealSmallPictures() {
        val got = HubFaces.pick(listOf("A", "B", "C"), mapOf("A" to webp(1), "B" to "<svg".toByteArray(), "C" to webp(size = HubFaces.MAX_BYTES)))
        assertEquals(setOf("A"), got.keys)
        assertNull(HubFaces.type(ByteArray(0)))
    }

    @Test
    fun theRecordHoldsThePictureAndNotTheNameInItsId() {
        val o = HubFaces.plan(mapOf("Ana" to webp(7)), emptyMap()).single()
        assertTrue(o.id.startsWith("jonodash:doc:faces/"))
        assertFalse(o.id.contains("ana", ignoreCase = true))
        assertEquals("doc", o.rec["k"])
        val c = o.rec["c"] as Map<*, *>
        assertEquals("Ana", c["n"])
        assertEquals("webp", c["m"])
        assertArrayEquals(webp(7), Base64.getDecoder().decode(c["p"] as String))
        assertTrue(HubJson.write(o.rec).length < 50_000)
    }

    @Test
    fun sentOnceThenOnlyWhenItChanges() {
        val first = HubFaces.plan(mapOf("Ana" to webp(1)), emptyMap())
        assertTrue(HubFaces.plan(mapOf("Ana" to webp(1)), sent(first)).isEmpty())
        assertEquals(1, HubFaces.plan(mapOf("Ana" to webp(2)), sent(first)).size)
    }

    @Test
    fun goneIsDeletedOnceAndCanComeBack() {
        val first = sent(HubFaces.plan(mapOf("Ana" to webp(1), "Bo" to webp(2)), emptyMap()))
        val gone = HubFaces.plan(mapOf("Bo" to webp(2)), first)
        assertEquals(listOf(HubFaces.id("ana")), gone.map { it.id })
        assertEquals(true, gone.single().rec["del"])
        assertNull(gone.single().rec["c"])
        val after = first + sent(gone, 2L)
        assertTrue(HubFaces.plan(mapOf("Bo" to webp(2)), after).isEmpty())
        assertEquals(1, HubFaces.plan(mapOf("Ana" to webp(1), "Bo" to webp(2)), after).size)
    }
}
