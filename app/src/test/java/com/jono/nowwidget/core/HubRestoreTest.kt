package com.jono.nowwidget.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HubRestoreTest {
    private val old = "ph-3f9a1c"
    private val self = "ph-77aa00"
    private val pc = "pc-1a2b3c"

    private fun rec(id: String, k: String, v: Long, dev: String = HubRestore.deviceOf(id)!!, del: Boolean = false, extra: Map<String, Any?> = emptyMap()): Map<String, Any?> =
        mapOf("id" to id, "k" to k, "v" to v, "dev" to dev) + (if (del) mapOf("del" to true) else emptyMap()) + extra

    // --- Listing devices ---

    @Test fun listsPhoneInstallsWithCountsNewestFirst() {
        val records = listOf(
            rec("$old:a:1", "act", 10, extra = mapOf("name" to "Sleep")),
            rec("$old:e:5", "entry", 20, extra = mapOf("start" to 1000L)),
            rec("$old:e:6", "entry", 21, extra = mapOf("start" to 3000L)),
            rec("$old:e:6", "entry", 25, extra = mapOf("start" to 2000L)), // a newer version: still one entry
            rec("$old:n:9", "moment", 30),
            rec("$old:e:7", "entry", 40, del = true), // deleted: not counted
            rec("$old:d:2026-12-1", "day", 50), // a rendered note: not counted, but it is activity
            rec("ph-older1:a:1", "act", 5),
            rec("$pc:e:1", "entry", 60), // the PC: never listed
            rec("$self:a:1", "act", 70), // this install: never listed
            rec("$old:e:5", "entry", 80, dev = pc, extra = mapOf("start" to 1000L)), // the PC edited it: not the old phone writing
        )
        val list = HubRestore.devices(records, self)
        assertEquals(listOf(old, "ph-older1"), list.map { it.dev })
        val d = list[0]
        assertEquals(2, d.entries)
        assertEquals(1, d.moments)
        assertEquals(1, d.definitions)
        assertEquals(4, d.records)
        assertEquals(1000L, d.firstEntry)
        assertEquals(2000L, d.lastEntry)
        assertEquals(50L, d.lastWrite)
        assertEquals(5L, list[1].lastWrite)
    }

    @Test fun aDeviceWithOnlyDeletionsOrNotesIsNotListed() {
        val records = listOf(rec("$old:e:1", "entry", 1, del = true), rec("$old:d:2026-1-1", "day", 2))
        assertTrue(HubRestore.devices(records, self).isEmpty())
    }

    @Test fun activeMeansWroteInTheLastDay() {
        val now = 10L * HubRestore.ACTIVE_MS
        fun d(last: Long) = HubRestore.Device(old, 1, 0, 0, null, null, last)
        assertTrue(HubRestore.active(d(now - 60_000L), now))
        assertTrue(HubRestore.active(d(now + 60_000L), now)) // a clock ahead
        assertFalse(HubRestore.active(d(now - HubRestore.ACTIVE_MS), now))
        assertFalse(HubRestore.active(d(0L), now))
    }

    @Test fun offeredOnlyForAnEmptyLogWithAHub() {
        assertTrue(HubRestore.offered(true, 0, 0, false))
        assertFalse(HubRestore.offered(false, 0, 0, false))
        assertFalse(HubRestore.offered(true, 1, 0, false))
        assertFalse(HubRestore.offered(true, 0, 3, false))
        assertTrue(HubRestore.offered(true, 5, 5, true)) // one under way keeps showing
        assertFalse(HubRestore.offered(false, 5, 5, true))
    }

    @Test fun deviceIds() {
        assertTrue(HubRestore.isPhone("ph-3f9a1c"))
        assertFalse(HubRestore.isPhone("pc-3f9a1c"))
        assertFalse(HubRestore.isPhone("ph-"))
        assertFalse(HubRestore.isPhone("ph-a:b"))
        assertEquals("ph-3f9a1c", HubRestore.deviceOf("ph-3f9a1c:e:812"))
        assertNull(HubRestore.deviceOf("idle"))
    }

    // --- Order ---

    @Test fun orderPutsDefinitionsFirstNewestOnlyAndSkipsDays() {
        val records = listOf(
            rec("$old:n:1", "moment", 1),
            rec("$old:e:1", "entry", 1),
            rec("$old:d:2026-1-1", "day", 1),
            rec("$old:a:1", "act", 1, extra = mapOf("name" to "A")),
            rec("$old:a:1", "act", 2, extra = mapOf("name" to "B")),
            rec("$old:k:1", "tracker", 1),
            rec("$old:x:1", "mystery", 1),
            rec("$pc:l:1", "link", 1),
        )
        val out = HubRestore.order(records)
        assertEquals(listOf("act", "link", "tracker", "entry", "moment"), out.map { it["k"] })
        assertEquals("B", out[0]["name"])
    }

    // --- Seeds and ids ---

    private val seeds = listOf(HubRestore.Local(1, "Sleep"), HubRestore.Local(2, "Eat"), HubRestore.Local(3, "Move"))

    @Test fun seedsLandOnTheOldInstallsRecordsByName() {
        val remotes = listOf(
            HubRestore.Remote("$old:a:1", "sleep"), // any case
            HubRestore.Remote("$old:a:2", "Eat"),
            HubRestore.Remote("$old:a:3", "Move"),
            HubRestore.Remote("$old:a:20", "Guitar"),
        )
        val p = HubRestore.planDefs(old, 'a', seeds, remotes)
        assertEquals(HubRestore.Target.Existing(1), p.targets["$old:a:1"])
        assertEquals(HubRestore.Target.Existing(2), p.targets["$old:a:2"])
        assertEquals(HubRestore.Target.Existing(3), p.targets["$old:a:3"])
        assertEquals(HubRestore.Target.New(20), p.targets["$old:a:20"])
        assertTrue(p.reserved.isEmpty())
        assertEquals(20L, p.maxId)
    }

    @Test fun nameWinsOverIdWhenTheOldInstallMovedThings() {
        // The old install: 2 is "Lunch" (renamed Eat) and "Eat" was made again as 9.
        val remotes = listOf(
            HubRestore.Remote("$old:a:1", "Sleep"),
            HubRestore.Remote("$old:a:2", "Lunch"),
            HubRestore.Remote("$old:a:3", "Move"),
            HubRestore.Remote("$old:a:9", "Eat"),
        )
        val p = HubRestore.planDefs(old, 'a', seeds, remotes)
        assertEquals(HubRestore.Target.Existing(2), p.targets["$old:a:9"])
        // Its own id 2 is taken here (by the Eat seed it isn't), so "Lunch" is a new row above all ids.
        assertEquals(HubRestore.Target.New(10), p.targets["$old:a:2"])
        assertTrue(p.reserved.isEmpty())
    }

    @Test fun aRenamedSeedLandsOnItsOwnIdAndADeletedOneIsArchived() {
        val remotes = listOf(
            HubRestore.Remote("$old:a:1", "Sleep"),
            HubRestore.Remote("$old:a:2", "Food"), // renamed on the old phone
            HubRestore.Remote("$old:a:3", "", deleted = true), // gone on the old phone
        )
        val p = HubRestore.planDefs(old, 'a', seeds, remotes)
        assertEquals(HubRestore.Target.Existing(2), p.targets["$old:a:2"])
        assertEquals(HubRestore.Target.Existing(3), p.targets["$old:a:3"])
    }

    @Test fun linksAndWordsAreNeverMatchedById() {
        // A link the vault scan made here (id 3, Sam) and the old install's link 3 (Dana).
        val locals = listOf(HubRestore.Local(3, "Sam", "person"), HubRestore.Local(4, "Home", "place"))
        val remotes = listOf(
            HubRestore.Remote("$old:l:3", "Dana", "person"),
            HubRestore.Remote("$old:l:7", "home", "place"),
            HubRestore.Remote("$old:l:8", "Sam", "place"), // same title, other kind: not Sam
        )
        val p = HubRestore.planDefs(old, 'l', locals, remotes)
        assertEquals(HubRestore.Target.Existing(4), p.targets["$old:l:7"])
        assertEquals(HubRestore.Target.New(9), p.targets["$old:l:3"])
        assertEquals(HubRestore.Target.New(8), p.targets["$old:l:8"])
        // Sam here would be sent as $old:l:3, which is Dana's id in the hub: it gets a fresh one.
        assertEquals(mapOf(3L to "$old:l:10"), p.reserved)
        assertEquals(10L, p.maxId)
    }

    @Test fun aStaleSeedIsNeverSentOverAHubRecord() {
        // The old install deleted "Move" long ago and has no record by id 3 or by name; 3 is unused.
        val remotes = listOf(HubRestore.Remote("$old:a:1", "Sleep"), HubRestore.Remote("$old:a:2", "Eat"))
        val p = HubRestore.planDefs(old, 'a', seeds, remotes)
        assertTrue(p.reserved.isEmpty()) // Move goes out as $old:a:3, which the hub doesn't have: no clash
        // But when 3 is used by another kind of thing the old install moved there…
        val p2 = HubRestore.planDefs(old, 'a', seeds + HubRestore.Local(4, "Rest"), remotes + HubRestore.Remote("$old:a:4", "Gym"), identity = false)
        assertEquals(HubRestore.Target.New(5), p2.targets["$old:a:4"])
        assertEquals(mapOf(4L to "$old:a:6"), p2.reserved)
    }

    @Test fun aResumedRestoreKeepsWhatItMappedAndDoesntRemapClaimedRows() {
        val locals = seeds + HubRestore.Local(20, "Guitar")
        val remotes = listOf(
            HubRestore.Remote("$old:a:1", "Sleep"),
            HubRestore.Remote("$old:a:2", "Eat"),
            HubRestore.Remote("$old:a:20", "Guitar"),
            HubRestore.Remote("$old:a:21", "", deleted = true),
        )
        val mapped = mapOf("$old:a:20" to 20L, "$old:a:21" to 0L)
        // Row 3 (Move) is the PC's record now: never used for the old install's.
        val p = HubRestore.planDefs(old, 'a', locals, remotes + HubRestore.Remote("$old:a:3", "Move"), mapped, claimed = setOf(3L))
        assertEquals(HubRestore.Target.Existing(20), p.targets["$old:a:20"])
        assertEquals(HubRestore.Target.Gone, p.targets["$old:a:21"])
        assertEquals(HubRestore.Target.Existing(1), p.targets["$old:a:1"])
        assertEquals(HubRestore.Target.New(22), p.targets["$old:a:3"])
        assertTrue(p.reserved.isEmpty()) // 3 is named by the PC's record
    }

    @Test fun aDeletionWithNothingHereIsGoneAndAFreshInstallOfAnEmptyHubPlansNothing() {
        val p = HubRestore.planDefs(old, 'm', emptyList(), listOf(HubRestore.Remote("$old:m:9", "", deleted = true)))
        assertEquals(HubRestore.Target.Gone, p.targets["$old:m:9"])
        val q = HubRestore.planDefs(old, 'm', listOf(HubRestore.Local(1, "rad")), emptyList())
        assertTrue(q.targets.isEmpty())
        assertTrue(q.reserved.isEmpty())
        assertEquals(1L, q.maxId)
    }

    @Test fun duplicateNamesEachGetARow() {
        val locals = listOf(HubRestore.Local(1, "Read"))
        val remotes = listOf(HubRestore.Remote("$old:a:1", "Read"), HubRestore.Remote("$old:a:5", "Read"))
        val p = HubRestore.planDefs(old, 'a', locals, remotes)
        assertEquals(HubRestore.Target.Existing(1), p.targets["$old:a:1"])
        assertEquals(HubRestore.Target.New(5), p.targets["$old:a:5"])
    }

    @Test fun maxOwnIdAndState() {
        assertEquals(812L, HubRestore.maxOwnId(old, 'e', listOf("$old:e:3", "$old:e:812", "$old:n:900", "$pc:e:5000", "$old:e:x")))
        assertEquals(0L, HubRestore.maxOwnId(old, 'e', emptyList()))
        val s = HubRestore.State(old, self)
        assertEquals(s, HubRestore.State.decode(s.encode()))
        assertNull(HubRestore.State.decode(null))
        assertNull(HubRestore.State.decode("pc-1|x"))
    }

    // --- Review: resume, own-first, counters, notes, finishing ---

    @Test fun aResumeNeverHandsAMappedRowToAnotherRecord() {
        // Row 2 was given to $old:a:9 ("Eat") earlier; that record isn't in this read (say, the hub
        // was read part way): row 2 still mustn't be matched by name to $old:a:2.
        val remotes = listOf(HubRestore.Remote("$old:a:1", "Sleep"), HubRestore.Remote("$old:a:2", "Eat"))
        val p = HubRestore.planDefs(old, 'a', seeds, remotes, mapped = mapOf("$old:a:9" to 2L))
        assertEquals(HubRestore.Target.Existing(1), p.targets["$old:a:1"])
        assertEquals(HubRestore.Target.New(10), p.targets["$old:a:2"])
        assertTrue(p.reserved.isEmpty()) // row 2 is named (by $old:a:9)
    }

    @Test fun ownRecordsComeFirstWithinEachKind() {
        val records = listOf(
            rec("$pc:a:1", "act", 1),
            rec("$old:e:1", "entry", 1),
            rec("$old:a:1", "act", 1),
            rec("$pc:e:1", "entry", 1),
            rec("ph-older1:n:1", "moment", 1),
            rec("$old:n:1", "moment", 1),
        )
        assertEquals(
            listOf("$old:a:1", "$pc:a:1", "$old:e:1", "$pc:e:1", "$old:n:1", "ph-older1:n:1"),
            HubRestore.order(records, old).map { it["id"] },
        )
    }

    @Test fun countersGoFarAboveEveryIdInUse() {
        assertEquals(1_000_812L, HubRestore.counter(812L))
        assertEquals(HubRestore.ID_GAP, HubRestore.counter(0L))
        assertEquals(HubRestore.ID_GAP, HubRestore.counter(-5L))
    }

    @Test fun theOldInstallsNotesAreRememberedSoTheyArentResent() {
        val records = listOf(
            rec("$old:d:2026-12-1", "day", 10, extra = mapOf("day" to "2026-12-1", "hash" to "aa")),
            rec("$old:d:2026-12-1", "day", 20, extra = mapOf("day" to "2026-12-1", "hash" to "bb")),
            rec("$old:d:2026-12-2", "day", 30, del = true),
            rec("$old:d:2026-12-3", "day", 40, extra = mapOf("day" to "2026-12-4", "hash" to "cc")), // day doesn't match its id
            rec("ph-older1:d:2026-12-1", "day", 50, extra = mapOf("day" to "2026-12-1", "hash" to "dd")),
        )
        assertEquals(listOf(HubDayNotes.Sent("2026-12-1", "$old:d:2026-12-1", "bb", 20)), HubRestore.dayNotes(records, old))
    }

    @Test fun dayRowsAreKeptWithoutTheirText() {
        val day = rec("$old:d:2026-12-1", "day", 10, extra = mapOf("day" to "2026-12-1", "hash" to "aa", "text" to "long note", "prev" to "x"))
        assertEquals(setOf("k", "id", "v", "dev", "day", "hash"), HubRestore.slim(day).keys)
        val entry = rec("$old:e:1", "entry", 1, extra = mapOf("title" to "t"))
        assertEquals(entry, HubRestore.slim(entry))
    }

    @Test fun finishesOnlyWhenEveryOwnRecordIsIn() {
        assertTrue(HubRestore.finished(0))
        assertFalse(HubRestore.finished(1))
    }

    @Test fun plannedRowsAreNeverSent() {
        assertFalse(HubRestore.sendable(HubRestore.PLANNED))
        assertTrue(HubRestore.sendable(""))
        assertTrue(HubRestore.sendable("2026-12-1"))
    }
}
