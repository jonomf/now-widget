package com.jono.nowwidget.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HubMergeTest {
    private val gid = "ph-3f9a1c:a:4"
    private val work = Act(4, "Work", "💼", -10711617, 0, true, "Work", false)

    /** A record as the PC's Edit view writes it: the latest version copied, some fields changed. */
    private fun edited(rec: Map<String, Any?>, vararg changes: Pair<String, Any?>) = rec + changes.toMap() + mapOf("v" to 99L, "dev" to "pc-1a2b3c")

    @Test
    fun anActivityRenameIsTakenWithEverythingElseKept() {
        val r = edited(HubRecords.act(gid, work), "name" to "Deep work", "emoji" to "🧠")
        val m = HubMerge.act(work, r)!!
        assertEquals(work.copy(name = "Deep work", emoji = "🧠"), m.row)
        assertTrue(m.kept.isEmpty())
        assertTrue("the phone then has exactly the record: nothing to send back", HubMerge.same(HubRecords.act(gid, m.row), r))
    }

    @Test
    fun aDeletionOnlyArchivesAndOfNothingIsNothing() {
        val m = HubMerge.act(work, HubRecords.tombstone(gid, "act"))!!
        assertEquals(work.copy(archived = true), m.row)
        assertNull(HubMerge.act(null, HubRecords.tombstone(gid, "act")))
        val link = Link(7, "Sam", LinkKind.PERSON, "", 1, false)
        assertEquals(link.copy(archived = true), HubMerge.link(link, false, HubRecords.tombstone("x:l:7", "link"))!!.row)
        val t = Tracker(3, "Water", "💧", TrackerKind.NUMBER, emptyList(), "glasses", 2, false, TrackerPreset.WATER)
        assertEquals(t.copy(archived = true), HubMerge.tracker(t, 40, emptySet(), HubRecords.tombstone("x:k:3", "tracker"))!!.row)
    }

    @Test
    fun aBlankNameKeepsTheOldOneAndANewOneNeedsAName() {
        val m = HubMerge.act(work, edited(HubRecords.act(gid, work), "name" to "  "))!!
        assertEquals("Work", m.row.name)
        assertEquals(1, m.kept.size)
        assertFalse(HubMerge.same(HubRecords.act(gid, m.row), edited(HubRecords.act(gid, work), "name" to "  ")))
        assertNull(HubMerge.act(null, mapOf("k" to "act", "id" to "pc-1:a:x", "name" to "")))
    }

    @Test
    fun aNewActivityTakesTheFieldsItHasAndDefaultsTheRest() {
        val m = HubMerge.act(null, mapOf("k" to "act", "id" to "pc-1:a:x", "name" to " Reading ", "emoji" to "📖", "pos" to 12L), newColor = PALETTE[3])!!
        assertEquals(Act(0, "Reading", "📖", PALETTE[3], 12, true, "", false), m.row)
    }

    @Test
    fun aVaultNoteKeepsItsTitleButTakesTheRest() {
        val sam = Link(7, "Sam", LinkKind.PERSON, "", 1, false, pinned = false, inVault = true)
        val r = edited(HubRecords.link("x:l:7", sam), "title" to "Samuel", "emoji" to "🎸", "pinned" to true)
        val m = HubMerge.link(sam, vaultBound = true, r = r)!!
        assertEquals("Sam", m.row.title)
        assertEquals("🎸", m.row.emoji)
        assertTrue(m.row.pinned)
        assertTrue(m.kept.single().contains("vault"))
        assertFalse("sent back so the PC gets the note's name again", HubMerge.same(HubRecords.link("x:l:7", m.row), r))
        // Not bound to a note: renamed.
        assertEquals("Samuel", HubMerge.link(sam.copy(inVault = false), vaultBound = false, r = r)!!.row.title)
    }

    @Test
    fun aLinkKindMustBeOneOfTheKinds() {
        val home = Link(2, "Home", LinkKind.PLACE, "🏠", 0, false)
        val m = HubMerge.link(home, false, edited(HubRecords.link("x:l:2", home), "kind" to "planet"))!!
        assertEquals(LinkKind.PLACE, m.row.kind)
        assertEquals(1, m.kept.size)
        assertNull(HubMerge.link(null, false, mapOf("k" to "link", "id" to "pc:l:1", "title" to "Mars", "kind" to "planet")))
        val made = HubMerge.link(null, false, mapOf("k" to "link", "id" to "pc:l:1", "title" to "Mars", "kind" to "place", "pinned" to true))!!
        assertEquals(Link(0, "Mars", LinkKind.PLACE, "", 0, false, pinned = true), made.row)
    }

    @Test
    fun aTrackerWithReadingsKeepsItsKindAndUnit() {
        val water = Tracker(3, "Water", "💧", TrackerKind.NUMBER, emptyList(), "glasses", 2, false, TrackerPreset.WATER)
        val r = edited(HubRecords.tracker("x:k:3", water), "kind" to TrackerKind.PICK, "unit" to "cups", "options" to "Tap\nBottle", "name" to "H2O")
        val m = HubMerge.tracker(water, readings = 12, presetsHere = emptySet(), r = r)!!
        assertEquals(TrackerKind.NUMBER, m.row.kind)
        assertEquals("glasses", m.row.unit)
        assertEquals("H2O", m.row.name)
        assertEquals("no choices on a number", emptyList<String>(), m.row.options)
        assertEquals(TrackerPreset.WATER, m.row.preset)
        assertTrue(m.kept.single().contains("12 readings"))
        // No readings yet: it may change.
        val free = HubMerge.tracker(water, readings = 0, presetsHere = emptySet(), r = r)!!
        assertEquals(TrackerKind.PICK, free.row.kind)
        assertEquals("cups", free.row.unit)
        assertEquals(listOf("Tap", "Bottle"), free.row.options)
        assertTrue(free.kept.isEmpty())
        assertTrue(HubMerge.same(HubRecords.tracker("x:k:3", free.row), r))
    }

    @Test
    fun aTrackersPresetIsThePhonesAndANewOneGetsOnlyAFreeOne() {
        val t = Tracker(5, "Meds", "💊", TrackerKind.TOGGLE, emptyList(), "", 4, false, TrackerPreset.MEDS)
        assertEquals(TrackerPreset.MEDS, HubMerge.tracker(t, 0, emptySet(), edited(HubRecords.tracker("x:k:5", t), "preset" to null))!!.row.preset)
        val newRec = mapOf("k" to "tracker", "id" to "pc:k:1", "name" to "Pills", "kind" to TrackerKind.TOGGLE, "preset" to TrackerPreset.MEDS)
        assertNull(HubMerge.tracker(null, 0, setOf(TrackerPreset.MEDS), newRec)!!.row.preset)
        assertEquals(TrackerPreset.MEDS, HubMerge.tracker(null, 0, emptySet(), newRec)!!.row.preset)
    }

    @Test
    fun aNewTrackerIsTidiedAsThePhonesEditorSavesIt() {
        val m = HubMerge.tracker(null, 0, emptySet(), mapOf(
            "k" to "tracker", "id" to "pc:k:1", "name" to "Mood check", "emoji" to "", "kind" to TrackerKind.TOGGLE,
            "options" to "a\nb", "unit" to "min", "pos" to 9L, "archived" to false, "preset" to null,
        ))!!
        assertEquals(Tracker(0, "Mood check", "", TrackerKind.TOGGLE, emptyList(), "", 9, false, null), m.row)
        assertNull(HubMerge.tracker(null, 0, emptySet(), mapOf("k" to "tracker", "id" to "pc:k:2", "name" to "X", "kind" to "dial")))
        val pick = HubMerge.tracker(null, 0, emptySet(), mapOf("k" to "tracker", "id" to "pc:k:3", "name" to "Walk", "kind" to "pick", "options" to " Short \n\nlong\nLong\r\n", "unit" to " min "))!!
        assertEquals(listOf("Short", "long"), pick.row.options)
        assertEquals("min", pick.row.unit)
    }

    @Test
    fun anUnclaimedLinkByThatNameIsTheOneButNotAClaimedOne() {
        val links = listOf(
            Link(1, "Sam", LinkKind.PERSON, "", 0, false, fromVault = true),
            Link(2, "sam", LinkKind.PLACE, "", 0, false),
            Link(3, "Ana", LinkKind.PERSON, "", 0, true),
        )
        assertEquals(1L, HubMerge.unclaimed(links, " SAM", LinkKind.PERSON) { false }?.id)
        assertNull("already on the hub", HubMerge.unclaimed(links, "Sam", LinkKind.PERSON) { it == 1L })
        assertEquals(3L, HubMerge.unclaimed(links, "ana", LinkKind.PERSON) { false }?.id)
        assertNull(HubMerge.unclaimed(links, "Bo", LinkKind.PERSON) { false })
    }

    @Test
    fun recordEncodingsAreUnchanged() {
        // The pinned shapes the hub already holds (HubRecordsTest has the golden texts): merging reads them as they are.
        val rec = HubRecords.act(gid, work)
        assertEquals(work, HubMerge.act(work, rec + mapOf("v" to 1L, "dev" to "pc-1"))!!.row)
        assertEquals(work.copy(id = 0), HubMerge.act(null, rec)!!.row)
    }

    @Test
    fun onlyThisInstallsOwnAndThePcsAreTakenIn() {
        assertTrue(HubMerge.takes("ph-3f9a1c", "ph-3f9a1c:a:4"))
        assertTrue(HubMerge.takes("ph-3f9a1c", "pc-1a2b3c:a:5f2e"))
        assertFalse("an old phone install's history", HubMerge.takes("ph-3f9a1c", "ph-000000:a:4"))
        assertFalse("a prefix isn't enough", HubMerge.takes("ph-3f9a1c", "ph-3f9a1cx:a:4"))
        assertEquals(HubMerge.NewRow.Skip, HubMerge.newRow("ph-3f9a1c", "ph-000000:a:4", null, false))
    }

    @Test
    fun aPcRecordByAnExistingNameSharesThatRow() {
        val dev = "ph-3f9a1c"
        assertEquals(HubMerge.NewRow.Create, HubMerge.newRow(dev, "pc-1:a:x", null, false))
        assertEquals("an unclaimed row becomes the PC record's", HubMerge.NewRow.Use(7, alias = false), HubMerge.newRow(dev, "pc-1:l:x", 7, false))
        assertEquals("a named one is shared", HubMerge.NewRow.Use(7, alias = true), HubMerge.newRow(dev, "pc-1:a:x", 7, true))
        assertEquals(HubMerge.NewRow.Skip, HubMerge.newRow(dev, "$dev:a:99", 7, true))
    }

    @Test
    fun anAliasNeverTakesARowsName() {
        val c = HubMerge.claims(listOf(
            HubMerge.Claim("pc-1:a:z", "a:7", alias = true),
            HubMerge.Claim("ph-3f9a1c:a:7", "a:7", alias = false),
            HubMerge.Claim("pc-1:a:b", "a:8", alias = true),
            HubMerge.Claim("pc-1:a:a", "a:8", alias = true),
            HubMerge.Claim("pc-1:k:q", "k:2", alias = false),
        ))
        assertEquals("ph-3f9a1c:a:7", c["a:7"])
        assertEquals("only aliases: the first by id, every time", "pc-1:a:a", c["a:8"])
        assertEquals("pc-1:k:q", c["k:2"])
    }

    // --- Moods and feeling words (the PC's Edit view) ---

    private val good = Mood(2, "good", 2, "🙂", 1, false)
    private val calm = FeelingTag(4, "calm", "🍃", 3, false)

    @Test
    fun aMoodRenameEmojiAndLevelAreTaken() {
        val r = edited(HubRecords.mood("ph-3f9a1c:m:2", good), "name" to "Fine", "emoji" to "🙃", "level" to 3L)
        val m = HubMerge.mood(good, r)!!
        assertEquals("a new level is taken: old feelings show at it", good.copy(name = "Fine", emoji = "🙃", level = 3), m.row)
        assertTrue(m.kept.isEmpty())
        assertTrue(HubMerge.same(HubRecords.mood("ph-3f9a1c:m:2", m.row), r))
    }

    @Test
    fun aMoodLevelOutside1To5KeepsThePhonesAndANewOneGetsTheMiddle() {
        val bad = HubMerge.mood(good, edited(HubRecords.mood("ph-3f9a1c:m:2", good), "level" to 9L))!!
        assertEquals(2, bad.row.level)
        assertEquals(1, bad.kept.size)
        assertFalse("then the phone's version goes back", HubMerge.same(HubRecords.mood("ph-3f9a1c:m:2", bad.row), edited(HubRecords.mood("ph-3f9a1c:m:2", good), "level" to 9L)))
        assertEquals(2, HubMerge.mood(good, edited(HubRecords.mood("ph-3f9a1c:m:2", good), "level" to 0L))!!.row.level)
        val fresh = HubMerge.mood(null, mapOf("k" to "mood", "id" to "pc-1:m:x", "name" to "Up and Down"))!!
        assertEquals(Mood(0, "Up and Down", 3, "", 0, false), fresh.row)
        assertEquals("said, so it's sent back with its level", 1, fresh.kept.size)
        assertEquals(5, HubMerge.mood(null, HubRecords.mood("pc-1:m:y", Mood(0, "awful", 5, "", 9, false)))!!.row.level)
    }

    @Test
    fun aMoodOrWordDeletionOnlyArchivesAndOfNothingIsNothing() {
        assertEquals(good.copy(archived = true), HubMerge.mood(good, HubRecords.tombstone("pc-1:m:x", "mood"))!!.row)
        assertNull(HubMerge.mood(null, HubRecords.tombstone("pc-1:m:x", "mood")))
        assertEquals(calm.copy(archived = true), HubMerge.tag(calm, HubRecords.tombstone("pc-1:t:x", "tag"))!!.row)
        assertNull(HubMerge.tag(null, HubRecords.tombstone("pc-1:t:x", "tag")))
    }

    @Test
    fun aBlankMoodOrWordNameKeepsTheOldOneAndANewOneNeedsAName() {
        val m = HubMerge.mood(good, edited(HubRecords.mood("ph-3f9a1c:m:2", good), "name" to " "))!!
        assertEquals("good", m.row.name)
        assertEquals(1, m.kept.size)
        assertNull(HubMerge.mood(null, mapOf("k" to "mood", "id" to "pc-1:m:x", "level" to 2L)))
        val t = HubMerge.tag(calm, edited(HubRecords.tag("ph-3f9a1c:t:4", calm), "name" to ""))!!
        assertEquals("calm", t.row.name)
        assertEquals(1, t.kept.size)
        assertNull(HubMerge.tag(null, mapOf("k" to "tag", "id" to "pc-1:t:x", "emoji" to "🍃")))
    }

    @Test
    fun aWordRenameArchiveAndUnarchiveAreTaken() {
        val r = edited(HubRecords.tag("ph-3f9a1c:t:4", calm), "name" to "peaceful", "emoji" to "", "archived" to true)
        val m = HubMerge.tag(calm, r)!!
        assertEquals(calm.copy(name = "peaceful", emoji = "", archived = true), m.row)
        assertTrue(HubMerge.same(HubRecords.tag("ph-3f9a1c:t:4", m.row), r))
        assertFalse(HubMerge.tag(m.row, edited(HubRecords.tag("ph-3f9a1c:t:4", m.row), "archived" to false))!!.row.archived)
        val fresh = HubMerge.tag(null, HubRecords.tag("pc-1:t:x", FeelingTag(0, " tired ", "😴", 7, false)))!!
        assertEquals(FeelingTag(0, "tired", "😴", 7, false), fresh.row)
    }

    @Test
    fun moodAndWordEncodingsAreUnchanged() {
        // Merging reads the pinned shapes (HubRecordsTest's golden texts) as they are, with nothing kept back.
        val m = HubMerge.mood(good, HubRecords.mood("ph-3f9a1c:m:2", good) + mapOf("v" to 1L, "dev" to "pc-1"))!!
        assertEquals(good, m.row)
        assertTrue(m.kept.isEmpty())
        assertEquals(calm, HubMerge.tag(calm, HubRecords.tag("ph-3f9a1c:t:4", calm))!!.row)
    }

    @Test
    fun aNewMoodOrWordByANameHereIsThatRow() {
        val rows = listOf(
            HubMerge.Named(1, "Tired", true),
            HubMerge.Named(2, "tired ", false),
            HubMerge.Named(3, "TIRED", false),
            HubMerge.Named(4, "calm", false),
        )
        assertEquals("in use over archived, then oldest", 2L, HubMerge.sameName(rows, " tired") { false }?.id)
        assertEquals("one no record names yet first", 3L, HubMerge.sameName(rows, "tired") { it == 2L }?.id)
        assertEquals("all named: still the one, shared", 2L, HubMerge.sameName(rows, "tired") { true }?.id)
        assertNull(HubMerge.sameName(rows, "happy") { false })
        assertNull(HubMerge.sameName(rows, "  ") { false })
        // Then newRow decides: the PC's new "tired" uses row 2, shared when another record already names it.
        assertEquals(HubMerge.NewRow.Use(2, alias = true), HubMerge.newRow("ph-3f9a1c", "pc-1:t:x", 2, true))
        assertEquals(HubMerge.NewRow.Skip, HubMerge.newRow("ph-3f9a1c", "ph-000000:m:2", null, false))
    }

    @Test
    fun aNewMoodMatchedByNameKeepsThePhonesLevel() {
        val r = HubRecords.mood("pc-1:m:x", Mood(0, "Good", 4, "🙂", 9, false))
        val m = HubMerge.mood(good, r, byName = true)!!
        assertEquals("the feelings here were rated on its level", 2, m.row.level)
        assertEquals("Good", m.row.name)
        assertEquals("said, and the phone's version goes back", 1, m.kept.size)
        assertEquals("the same level: nothing kept", emptyList<String>(), HubMerge.mood(good, HubRecords.mood("pc-1:m:x", good.copy(id = 0)), byName = true)!!.kept)
        assertEquals("its own row: a new level is taken", 4, HubMerge.mood(good, r)!!.row.level)
    }

    private val moodRows = mapOf("ph-3f9a1c:m:2" to 2L, "pc-1:m:x" to 7L)
    private val tagRows = mapOf("ph-3f9a1c:t:4" to 4L, "pc-1:t:y" to 8L)

    private fun feeling(mood: String?, vararg tags: String) =
        HubRecords.moment("pc-1:n:z", 5, MomentKind.FEELING, "", "", mood, null, tags.toList(), emptyList(), null)

    @Test
    fun aMomentWithAMoodOrWordNotHereIsNotTakenIn() {
        assertNull("its mood isn't here (yet)", HubMerge.momentRefs(feeling("pc-1:m:new"), { moodRows[it] }, { tagRows[it] }))
        assertNull("one of its words isn't here", HubMerge.momentRefs(feeling("pc-1:m:x", "pc-1:t:y", "pc-1:t:gone"), { moodRows[it] }, { tagRows[it] }))
        assertEquals(HubMerge.MomentRefs(7L, listOf(4L, 8L)), HubMerge.momentRefs(feeling("pc-1:m:x", "pc-1:t:y", "ph-3f9a1c:t:4"), { moodRows[it] }, { tagRows[it] })
            ?.let { it.copy(tags = it.tags.sorted()) })
        assertEquals("a note: no mood, no words", HubMerge.MomentRefs(null, emptyList()), HubMerge.momentRefs(feeling(null), { null }, { null }))
    }

    @Test
    fun theRereadFillsOnlyWhatsMissingOnAnUntouchedMoment() {
        assertTrue(HubMerge.refills(10, 10, "abc", "abc"))
        assertFalse("the phone edited it since", HubMerge.refills(10, 10, "abc", "def"))
        assertFalse("another version", HubMerge.refills(9, 10, "abc", "abc"))
        assertFalse("not taken in", HubMerge.refills(10, 10, "-", "-"))
        assertFalse(HubMerge.refills(10, 10, "", ""))
        val refs = HubMerge.MomentRefs(7L, listOf(4L, 8L))
        assertEquals(HubMerge.Fill(7L, listOf(4L, 8L)), HubMerge.fill(null, emptyList(), refs))
        assertEquals("a mood it has is never replaced", HubMerge.Fill(null, listOf(8L)), HubMerge.fill(2L, listOf(4L), refs))
        assertNull("nothing missing", HubMerge.fill(2L, listOf(4L, 8L), refs))
    }

    // --- What an activity counts toward (parents) ---

    private val ids = mapOf("ph-3f9a1c:a:1" to 1L, "ph-3f9a1c:a:10" to 10L, "pc-1a2b3c:a:x" to 11L, "ph-3f9a1c:a:20" to 20L)
    private val graph = mapOf(1L to setOf(10L), 10L to setOf(20L))

    @Test
    fun parentsAreTakenByTheirLocalRows() {
        val r = edited(HubRecords.act(gid, work), "parents" to listOf("pc-1a2b3c:a:x", "ph-3f9a1c:a:20"))
        val p = HubMerge.parents(4L, "Work", emptySet(), r, ids::get, graph)
        assertEquals(listOf(11L, 20L), p.ids)
        assertTrue(p.kept.isEmpty())
    }

    @Test
    fun noParentsKeyMeansNone() {
        val p = HubMerge.parents(1L, "Bike", setOf(10L), edited(HubRecords.act("ph-3f9a1c:a:1", work.copy(id = 1))), ids::get, graph)
        assertEquals(emptyList<Long>(), p.ids)
        assertTrue(p.kept.isEmpty())
    }

    @Test
    fun unknownParentsAreLeftOutAndSaid() {
        val r = edited(HubRecords.act(gid, work), "parents" to listOf("pc-1a2b3c:a:gone", "ph-3f9a1c:a:10"))
        val p = HubMerge.parents(4L, "Work", emptySet(), r, ids::get, graph)
        assertEquals(listOf(10L), p.ids)
        assertEquals(1, p.kept.size)
        assertTrue(p.kept[0], p.kept[0].contains("Work"))
    }

    @Test
    fun aLoopKeepsWhatThePhoneHas() {
        // Body (20) → Bike (1) would loop: Bike → Exercise → Body.
        val r = edited(HubRecords.act("ph-3f9a1c:a:20", work.copy(id = 20, name = "Body")), "parents" to listOf("ph-3f9a1c:a:1"))
        val p = HubMerge.parents(20L, "Body", setOf(11L), r, ids::get, graph)
        assertEquals(listOf(11L), p.ids)
        assertTrue(p.kept.single(), p.kept.single().contains("loop"))
        // Itself as its own parent is quietly dropped (never sent by the phone or the PC).
        assertEquals(emptyList<Long>(), HubMerge.parents(10L, "Exercise", emptySet(),
            edited(HubRecords.act("ph-3f9a1c:a:10", work.copy(id = 10)), "parents" to listOf("ph-3f9a1c:a:10")), ids::get, graph).ids)
    }

    @Test
    fun aDeletionLeavesTheParentsAlone() {
        val p = HubMerge.parents(1L, "Bike", setOf(10L), HubRecords.tombstone("ph-3f9a1c:a:1", "act"), ids::get, graph)
        assertEquals(listOf(10L), p.ids)
    }

    @Test
    fun sameComparesParentsEvenWhenThePhoneHasNone() {
        val mine = HubRecords.act(gid, work)
        assertTrue(HubMerge.same(mine, edited(mine)))
        assertFalse("the PC's parents weren't taken: send the phone's back", HubMerge.same(mine, edited(mine, "parents" to listOf("pc-1a2b3c:a:x"))))
        val withParents = HubRecords.act(gid, work, listOf("ph-3f9a1c:a:10"))
        assertTrue(HubMerge.same(withParents, edited(withParents)))
        assertFalse(HubMerge.same(withParents, edited(mine)))
        // An old build's fields it doesn't know (anything else) are still not compared.
        assertTrue(HubMerge.same(mine, edited(mine, "future" to 1L)))
    }
}
