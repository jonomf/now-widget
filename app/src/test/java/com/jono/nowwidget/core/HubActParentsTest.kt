package com.jono.nowwidget.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HubActParentsTest {
    private val ph = "ph-3f9a1c"

    /** A phone in memory: activity rows, their parents, gid ↔ row, and the sync rows saved. */
    private class Fake(val dev: String) : HubActParents.Store {
        val acts = LinkedHashMap<Long, Act>()
        val graph = HashMap<Long, Set<Long>>()
        val gids = HashMap<String, Long>()
        val saved = LinkedHashMap<String, HubActParents.Row>()
        var sets = 0

        fun add(id: Long, name: String, gid: String? = null, vararg parents: Long) {
            acts[id] = Act(id, name, "", -1, id.toInt(), true, "", false)
            if (parents.isNotEmpty()) graph[id] = parents.toSet()
            gids[gid ?: "$dev:a:$id"] = id
        }

        /** As the phone sends a row: under its own id when it has one (an alias never names it). */
        private fun gidOf(id: Long) = "$dev:a:$id".takeIf { gids[it] == id } ?: gids.entries.filter { it.value == id }.map { it.key }.minOrNull()!!
        override fun act(id: Long) = acts[id]
        override fun known() = acts.keys.toSet()
        override fun parents(): Map<Long, Set<Long>> = HashMap(graph)
        override fun setParents(child: Long, ids: List<Long>) {
            sets++
            val ok = Categories.allowed(child, ids, graph)
            if (ok.isEmpty()) graph.remove(child) else graph[child] = ok.toSet()
        }
        override fun record(gid: String, id: Long) = HubRecords.act(gid, acts.getValue(id), graph[id].orEmpty().map { gidOf(it) })
        override fun save(row: HubActParents.Row) { saved[row.gid] = row }
        override fun resolve(gid: String) = gids[gid]
    }

    /** The PC's version of the phone's record [gid] for row [id], with [parents] (gids). */
    private fun pc(f: Fake, gid: String, id: Long, v: Long, vararg parents: String) =
        HubRecords.act(gid, f.acts.getValue(id), parents.toList()) + mapOf("v" to v, "dev" to "pc-1a2b3c")

    @Test
    fun aParentMadeInTheSameSyncIsFound() {
        val f = Fake(ph)
        f.add(1, "Bike")
        // Exercise is new from the PC: step 1 made row 2 for it before step 2 runs.
        f.add(2, "Exercise", "pc-1a2b3c:a:ex")
        val bike = HubActParents.Pending("$ph:a:1", 1, 10, false, pc(f, "$ph:a:1", 1, 10, "pc-1a2b3c:a:ex"))
        val ex = HubActParents.Pending("pc-1a2b3c:a:ex", 2, 9, false, pc(f, "pc-1a2b3c:a:ex", 2, 9))
        val res = HubActParents.finish(listOf(bike, ex), f)
        assertEquals(setOf(2L), f.graph[1])
        assertFalse("the phone has exactly the PC's records", res.resend)
        assertTrue(res.kept.isEmpty())
        assertEquals(10L, f.saved.getValue("$ph:a:1").v)
        assertEquals(HubRecords.hash(f.record("$ph:a:1", 1)), f.saved.getValue("$ph:a:1").hash)
    }

    @Test
    fun oldestFirstSoAMoveAcrossTheFamilyIsTaken() {
        // The phone has Exercise → Body. On the PC he took that off (v 5), then set Body → Exercise (v 6).
        for (bodyV in listOf(6L, 4L)) {
            val f = Fake(ph)
            f.add(1, "Exercise", null, 2)
            f.add(2, "Body")
            val ex = HubActParents.Pending("$ph:a:1", 1, 5, false, pc(f, "$ph:a:1", 1, 5))
            val body = HubActParents.Pending("$ph:a:2", 2, bodyV, false, pc(f, "$ph:a:2", 2, bodyV, "$ph:a:1"))
            // Either order in, either version order: Body waits until Exercise's change is in.
            val res = HubActParents.finish(listOf(body, ex), f)
            assertEquals("v $bodyV", null, f.graph[1])
            assertEquals("v $bodyV", setOf(1L), f.graph[2])
            assertFalse("v $bodyV", res.resend)
        }
    }

    @Test
    fun aSameNamedPhoneActivityTakesTheParentsOnItsRow() {
        // The PC's own "Commute" shares the phone's Commute (row 3; an alias): Train → it.
        val f = Fake(ph)
        f.add(3, "Commute")
        f.gids["pc-1a2b3c:a:cm"] = 3
        f.add(4, "Train")
        val train = HubActParents.Pending("$ph:a:4", 4, 7, false, pc(f, "$ph:a:4", 4, 7, "pc-1a2b3c:a:cm"))
        val cm = HubActParents.Pending("pc-1a2b3c:a:cm", 3, 6, true, HubRecords.act("pc-1a2b3c:a:cm", f.acts.getValue(3)) + mapOf("v" to 6L))
        val res = HubActParents.finish(listOf(train, cm), f)
        assertEquals(setOf(3L), f.graph[4])
        assertTrue("an alias row stays an alias", f.saved.getValue("pc-1a2b3c:a:cm").alias)
        // The phone names Commute by its first gid, so Train goes back with that one.
        assertTrue(res.resend)
        assertEquals("", f.saved.getValue("$ph:a:4").hash)
    }

    @Test
    fun aLoopIsRefusedAndThePhonesVersionGoesBack() {
        val f = Fake(ph)
        f.add(1, "Bike", null, 2)
        f.add(2, "Exercise")
        // Exercise → Bike, while Bike → Exercise stays: refused, nothing else in the batch undoes it.
        val ex = HubActParents.Pending("$ph:a:2", 2, 8, false, pc(f, "$ph:a:2", 2, 8, "$ph:a:1"))
        val res = HubActParents.finish(listOf(ex), f)
        assertEquals(null, f.graph[2])
        assertEquals(setOf(2L), f.graph[1])
        assertTrue(res.resend)
        assertTrue(res.kept.single(), res.kept.single().contains("loop"))
        assertEquals("", f.saved.getValue("$ph:a:2").hash)
        assertEquals(8L, f.saved.getValue("$ph:a:2").v)
        assertEquals("never set", 0, f.sets)
    }

    @Test
    fun aRunCutShortResendsNothingAndTakesTheRecordAgain() {
        val f = Fake(ph)
        f.add(1, "Bike")
        val phoneHash = HubRecords.hash(f.record("$ph:a:1", 1))
        val row = HubActParents.provisional("$ph:a:1", 1, false, phoneHash, 3L)
        // Next run: the phone's record hashes the same (nothing to send) …
        assertEquals(phoneHash, row.hash)
        assertEquals(HubRecords.hash(f.record("$ph:a:1", 1)), row.hash)
        // … and the PC's version (12) is still newer than what the row says it has (3), so it comes again.
        assertTrue(12L > row.v)
        assertEquals(0L, HubActParents.provisional("pc-1:a:x", 9, false, "h", 0L).v)
    }

    @Test
    fun goneRowsAreSkipped() {
        val f = Fake(ph)
        f.add(1, "Bike")
        val res = HubActParents.finish(listOf(HubActParents.Pending("$ph:a:5", 5, 1, false, mapOf("k" to "act", "id" to "$ph:a:5"))), f)
        assertFalse(res.resend)
        assertTrue(f.saved.isEmpty())
    }
}
