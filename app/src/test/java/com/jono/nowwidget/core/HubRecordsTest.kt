package com.jono.nowwidget.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HubRecordsTest {
    @Test
    fun ownIdsRoundTripAndOtherDevicesDontMatch() {
        val gid = HubRecords.ownId("ph-3f9a1c", HubRecords.ENTRY, 812)
        assertEquals("ph-3f9a1c:e:812", gid)
        assertEquals(812L, HubRecords.ownLocal("ph-3f9a1c", HubRecords.ENTRY, gid))
        assertNull("another kind", HubRecords.ownLocal("ph-3f9a1c", HubRecords.MOMENT, gid))
        assertNull("another device", HubRecords.ownLocal("ph-000000", HubRecords.ENTRY, gid))
        assertNull("a PC id", HubRecords.ownLocal("ph-3f9a1c", HubRecords.ENTRY, "pc-1a2b3c:e:5f2e9d"))
    }

    @Test
    fun newestWinsAndTiesGoToTheHigherDevice() {
        assertTrue(HubRecords.wins(2, "pc-a", 1, "ph-z"))
        assertFalse(HubRecords.wins(1, "ph-z", 2, "pc-a"))
        assertTrue(HubRecords.wins(5, "ph-b", 5, "pc-a"))
        assertFalse(HubRecords.wins(5, "pc-a", 5, "ph-b"))
    }

    @Test
    fun theHashIgnoresVersionAndDeviceAndKeyOrder() {
        val a = HubRecords.entry("x:e:1", 1000L, "x:a:2", listOf("x:l:9", "x:l:3"), null, null, listOf("x:a:4"))
        val b = HubRecords.entry("x:e:1", 1000L, "x:a:2", listOf("x:l:3", "x:l:9", "x:l:3"), null, null, listOf("x:a:4", "x:a:2"))
        assertEquals("links sorted and distinct, the primary never an extra", HubRecords.hash(a), HubRecords.hash(b))
        assertEquals(HubRecords.hash(a), HubRecords.hash(a + mapOf("v" to 99L, "dev" to "pc-1", "seq" to 4L)))
        assertNotEquals(HubRecords.hash(a), HubRecords.hash(a + mapOf("start" to 1001L)))
    }

    @Test
    fun jsonIsCanonicalAndReadsBack() {
        val rec = HubRecords.moment(
            "ph-1:n:7", 5L, "note", "", "line \"one\"\nand\ttwo \\ ☕", null, "ph-1:e:3",
            listOf("ph-1:t:2"), listOf("link" to "ph-1:l:5", "activity" to "ph-1:a:1"), null,
        )
        val text = HubJson.write(rec)
        assertTrue(text.startsWith("{\"entry\":"))
        @Suppress("UNCHECKED_CAST")
        val back = Json.parse(text) as Map<String, Any?>
        assertEquals(rec["text"], back["text"])
        assertEquals(listOf("activity" to "ph-1:a:1", "link" to "ph-1:l:5"), HubRecords.refs(back))
        assertEquals(listOf("ph-1:t:2"), HubRecords.ids(back, "tags"))
        assertEquals(5L, HubRecords.long(back, "ts"))
        assertNull(HubRecords.str(back, "mood"))
        assertEquals(text, HubJson.write(back))
    }

    @Test
    fun aPcEntryReadsAsTheProtocolSays() {
        val pc = "{\"k\":\"entry\",\"id\":\"pc-1a2b3c:e:5f\",\"v\":1732650000123,\"dev\":\"pc-1a2b3c\",\"act\":\"ph-3f9a1c:a:4\"," +
            "\"start\":1732650000000,\"links\":[\"ph-3f9a1c:l:2\"],\"ctx\":null,\"title\":null,\"extras\":[]}"
        @Suppress("UNCHECKED_CAST")
        val r = Json.parse(pc) as Map<String, Any?>
        assertEquals("entry", HubRecords.str(r, "k"))
        assertEquals(HubRecords.ENTRY, HubRecords.letterOf("entry"))
        assertEquals(1732650000123L, HubRecords.long(r, "v"))
        assertEquals(4L, HubRecords.ownLocal("ph-3f9a1c", HubRecords.ACT, HubRecords.str(r, "act")!!))
        assertEquals(listOf("ph-3f9a1c:l:2"), HubRecords.ids(r, "links"))
        assertFalse(HubRecords.bool(r, "del"))
        assertTrue(HubRecords.bool(Json.parse("{\"del\":true}") as Map<String, Any?>, "del"))
    }

    @Test
    fun idleIsItsOwnId() {
        val e = HubRecords.entry("ph-1:e:1", 0L, HubRecords.IDLE, emptyList(), null, null, emptyList())
        assertEquals("idle", e["act"])
    }

    @Test
    fun aNoteOrFeelingRecordIsWhatItWasBeforeTrackers() {
        val rec = HubRecords.moment("ph-1:n:7", 5L, "note", "", "hi", null, null, emptyList(), emptyList(), null)
        assertFalse(rec.containsKey("tracker"))
        assertFalse(rec.containsKey("value"))
        assertFalse(rec.containsKey("amount"))
        // The exact text a build before trackers sent, so no moment is sent again after the update.
        assertEquals(
            "{\"entry\":null,\"id\":\"ph-1:n:7\",\"k\":\"moment\",\"kind\":\"note\",\"mood\":null,\"refs\":[],\"src\":null,\"tags\":[],\"text\":\"hi\",\"title\":\"\",\"ts\":5}",
            HubJson.write(rec),
        )
    }

    @Test
    fun aReadingCarriesItsTrackerValueAndAmountAndReadsBack() {
        val rec = HubRecords.moment("ph-1:n:8", 9L, "tracker", "", "", null, "ph-1:e:3", emptyList(), emptyList(), null,
            tracker = "ph-1:k:3", value = "🚶 Walk", amount = 30.0)
        @Suppress("UNCHECKED_CAST")
        val back = Json.parse(HubJson.write(rec)) as Map<String, Any?>
        assertEquals("ph-1:k:3", HubRecords.str(back, "tracker"))
        assertEquals("🚶 Walk", HubRecords.str(back, "value"))
        assertEquals(30.0, HubRecords.double(back, "amount")!!, 0.0)
        assertEquals("same hash after the round trip", HubRecords.hash(rec), HubRecords.hash(back))
        val half = HubRecords.moment("ph-1:n:9", 9L, "tracker", "", "", null, null, emptyList(), emptyList(), null,
            tracker = "ph-1:k:4", value = "", amount = 2.5)
        @Suppress("UNCHECKED_CAST")
        val back2 = Json.parse(HubJson.write(half)) as Map<String, Any?>
        assertEquals(2.5, HubRecords.double(back2, "amount")!!, 0.0)
        val none = HubRecords.moment("ph-1:n:10", 9L, "tracker", "", "", null, null, emptyList(), emptyList(), null,
            tracker = "ph-1:k:2")
        @Suppress("UNCHECKED_CAST")
        val back3 = Json.parse(HubJson.write(none)) as Map<String, Any?>
        assertNull(HubRecords.double(back3, "amount"))
        assertTrue(back3.containsKey("amount"))
    }

    @Test
    fun trackerRecordsHaveTheirOwnLetterAndKind() {
        assertEquals("tracker", HubRecords.kindOf(HubRecords.TRACKER))
        assertEquals(HubRecords.TRACKER, HubRecords.letterOf("tracker"))
        val letters = listOf(HubRecords.ACT, HubRecords.LINK, HubRecords.MOOD, HubRecords.TAG, HubRecords.ENTRY, HubRecords.MOMENT, HubRecords.TRACKER)
        assertEquals("every letter is different", letters.size, letters.toSet().size)
        val t = Tracker(3, "Exercise", "🏃", TrackerKind.PICK, listOf("🚶 Walk", "Other"), "min", 2, false, TrackerPreset.EXERCISE)
        val r = HubRecords.tracker("ph-1:k:3", t)
        assertEquals("tracker", r["k"])
        assertEquals("🚶 Walk\nOther", r["options"])
        assertEquals("exercise", r["preset"])
        assertEquals(HubRecords.hash(r), HubRecords.hash(HubRecords.tracker("ph-1:k:3", t.copy())))
        assertNotEquals(HubRecords.hash(r), HubRecords.hash(HubRecords.tracker("ph-1:k:3", t.copy(archived = true))))
    }

    @Test
    fun aDayNoteIsItsOwnKindWithTheTextAndItsHash() {
        assertEquals("day", HubRecords.kindOf(HubRecords.DAY))
        assertEquals(HubRecords.DAY, HubRecords.letterOf("day"))
        val letters = listOf(HubRecords.ACT, HubRecords.LINK, HubRecords.MOOD, HubRecords.TAG, HubRecords.ENTRY, HubRecords.MOMENT, HubRecords.TRACKER, HubRecords.DAY)
        assertEquals("every letter is different", letters.size, letters.toSet().size)
        val gid = HubRecords.dayId("ph-3f9a1c", "2026-11-9")
        assertEquals("ph-3f9a1c:d:2026-11-9", gid)
        val text = "#log-now\nAt [[The Loft]] w [[Sam]]\n\n- 9a–10:40a 🎨 Hobby \"x\"\n\t- 9:15a ☕ Caffeine · Coffee\n"
        val rec = HubRecords.dayNote(gid, "2026-11-9", text)
        assertEquals(setOf("k", "id", "day", "text", "hash", "prev"), rec.keys)
        assertEquals("", rec["prev"])
        assertEquals("abc", HubRecords.dayNote(gid, "2026-11-9", text, prev = "abc")["prev"])
        assertEquals("day", rec["k"])
        assertEquals(ObsidianDay.hash(text), rec["hash"])
        assertEquals(64, (rec["hash"] as String).length)
        // The text survives the JSON exactly (tabs, quotes, emoji, the final newline), so the PC can write the same bytes.
        @Suppress("UNCHECKED_CAST")
        val back = Json.parse(HubJson.write(rec + mapOf("v" to 5L, "dev" to "ph-3f9a1c"))) as Map<String, Any?>
        assertEquals(text, HubRecords.str(back, "text"))
        assertEquals(ObsidianDay.hash(HubRecords.str(back, "text")!!), HubRecords.str(back, "hash"))
        assertEquals("2026-11-9", HubRecords.str(back, "day"))
        assertEquals(
            "{\"day\":\"2026-11-9\",\"hash\":\"" + ObsidianDay.hash("#log-now\n") + "\",\"id\":\"ph-1:d:2026-11-9\",\"k\":\"day\",\"prev\":\"\",\"text\":\"#log-now\\n\"}",
            HubJson.write(HubRecords.dayNote("ph-1:d:2026-11-9", "2026-11-9", "#log-now\n")),
        )
    }

    @Test
    fun onlyUnpaddedDayKeysMakeADayNote() {
        listOf("2026-11-9", "2026-1-31", "2025-12-1").forEach { assertTrue(it, HubRecords.isDayKey(it)) }
        listOf("2026-11-09", "2026-13-1", "2026-0-1", "2026-1-0", "2026-1-32", "26-1-1", "2026-1-1 (now)", "../2026-1-1", "").forEach {
            assertFalse(it, HubRecords.isDayKey(it))
        }
        try {
            HubRecords.dayNote("ph-1:d:x", "2026-01-01", "#log-now\n")
            throw AssertionError("a padded day must be refused")
        } catch (e: IllegalArgumentException) {
            // refused
        }
    }

    /**
     * The exact text and hash every existing kind's record had before the day-note kind was added:
     * if any of these change, every installed phone would send its whole log again.
     */
    @Test
    fun existingKindsAreByteForByteWhatTheyWere() {
        val act = HubRecords.act("ph-1:a:2", Act(2, "Work", "💼", -10777105, 4, true, "Work", false))
        val link = HubRecords.link("ph-1:l:3", Link(3, "The Loft", LinkKind.PLACE, "", 2, false, pinned = true))
        val mood = HubRecords.mood("ph-1:m:1", Mood(1, "rad", 1, "😄", 0, false))
        val tag = HubRecords.tag("ph-1:t:4", FeelingTag(4, "calm", "🍃", 1, false))
        val tracker = HubRecords.tracker("ph-1:k:3", Tracker(3, "Exercise", "🏃", TrackerKind.PICK, listOf("🚶 Walk", "Other"), "min", 2, false, TrackerPreset.EXERCISE))
        val entry = HubRecords.entry("ph-1:e:9", 1000L, "ph-1:a:2", listOf("ph-1:l:3"), null, "fixing the bike", listOf("ph-1:a:5"))
        val moment = HubRecords.moment("ph-1:n:7", 5L, "feeling", "", "hi", "ph-1:m:1", "ph-1:e:9", listOf("ph-1:t:4"), listOf("link" to "ph-1:l:3"), null)
        val reading = HubRecords.moment("ph-1:n:8", 9L, "tracker", "", "", null, "ph-1:e:9", emptyList(), emptyList(), null,
            tracker = "ph-1:k:3", value = "🚶 Walk", amount = 30.0)
        val got = listOf(act, link, mood, tag, tracker, entry, moment, reading).map { HubJson.write(it) + " " + HubRecords.hash(it) }
        GOLDEN.zip(got).forEachIndexed { i, (want, have) -> assertEquals("record $i", want, have) }
        assertEquals(GOLDEN.size, got.size)
    }

    /**
     * Categories add `parents` to an activity only when it has some: one with none (every activity
     * already on the hub) is byte for byte the golden record, and one with some is pinned here.
     */
    @Test
    fun anActivitysParentsAreAddedOnlyWhenItHasSome() {
        val work = Act(2, "Work", "💼", -10777105, 4, true, "Work", false)
        assertEquals(GOLDEN[0], HubJson.write(HubRecords.act("ph-1:a:2", work)).let { it + " " + HubRecords.hash(HubRecords.act("ph-1:a:2", work)) })
        assertEquals("an empty list is no key", HubRecords.act("ph-1:a:2", work), HubRecords.act("ph-1:a:2", work, emptyList()))
        assertEquals("itself and idle are never parents", HubRecords.act("ph-1:a:2", work), HubRecords.act("ph-1:a:2", work, listOf("ph-1:a:2", HubRecords.IDLE, "")))
        val bike = Act(7, "Bike", "🚴", -1, 9, true, "Body", false)
        val rec = HubRecords.act("ph-1:a:7", bike, listOf("pc-9:a:x", "ph-1:a:10", "ph-1:a:10"))
        assertEquals(listOf("pc-9:a:x", "ph-1:a:10"), rec["parents"])
        assertEquals(
            "{\"archived\":false,\"color\":-1,\"emoji\":\"🚴\",\"group\":\"Body\",\"id\":\"ph-1:a:7\",\"k\":\"act\",\"name\":\"Bike\",\"parents\":[\"pc-9:a:x\",\"ph-1:a:10\"],\"pos\":9,\"show\":true} $BIKE_HASH",
            HubJson.write(rec) + " " + HubRecords.hash(rec),
        )
        // A category-only name: no button, as before ("show": false).
        assertEquals(false, HubRecords.act("ph-1:a:10", Act(10, "Exercise", "🏃", -1, 10, false, "Body", false))["show"])
    }

    private companion object {
        const val BIKE_HASH = "7222c8e7ea8d1afc4c8ef4b0c1183e9a"

        // Made by the code before the day-note kind (commit 40214a5), not by this build.
        val GOLDEN = listOf<String>(
            "{\"archived\":false,\"color\":-10777105,\"emoji\":\"💼\",\"group\":\"Work\",\"id\":\"ph-1:a:2\",\"k\":\"act\",\"name\":\"Work\",\"pos\":4,\"show\":true} b7c6249d79478e50d274faa679bb35f1",
            "{\"archived\":false,\"emoji\":\"\",\"id\":\"ph-1:l:3\",\"k\":\"link\",\"kind\":\"place\",\"pinned\":true,\"pos\":2,\"title\":\"The Loft\"} ba1608f8cacc9d218564027834ad9f46",
            "{\"archived\":false,\"emoji\":\"😄\",\"id\":\"ph-1:m:1\",\"k\":\"mood\",\"level\":1,\"name\":\"rad\",\"pos\":0} 5d8e40d87d75984b2b41afc6f2089b3d",
            "{\"archived\":false,\"emoji\":\"🍃\",\"id\":\"ph-1:t:4\",\"k\":\"tag\",\"name\":\"calm\",\"pos\":1} e8690d2395e8998a06864a3ea53f8cfd",
            "{\"archived\":false,\"emoji\":\"🏃\",\"id\":\"ph-1:k:3\",\"k\":\"tracker\",\"kind\":\"pick\",\"name\":\"Exercise\",\"options\":\"🚶 Walk\\nOther\",\"pos\":2,\"preset\":\"exercise\",\"unit\":\"min\"} 26c9d55ee57dcedc2e5d9d3d3aa1263b",
            "{\"act\":\"ph-1:a:2\",\"ctx\":null,\"extras\":[\"ph-1:a:5\"],\"id\":\"ph-1:e:9\",\"k\":\"entry\",\"links\":[\"ph-1:l:3\"],\"start\":1000,\"title\":\"fixing the bike\"} a56cbdd30a67a1dea3282834f9ef229b",
            "{\"entry\":\"ph-1:e:9\",\"id\":\"ph-1:n:7\",\"k\":\"moment\",\"kind\":\"feeling\",\"mood\":\"ph-1:m:1\",\"refs\":[[\"link\",\"ph-1:l:3\"]],\"src\":null,\"tags\":[\"ph-1:t:4\"],\"text\":\"hi\",\"title\":\"\",\"ts\":5} 28c8d66d9fcb140982ce7e2fc89460b0",
            "{\"amount\":30,\"entry\":\"ph-1:e:9\",\"id\":\"ph-1:n:8\",\"k\":\"moment\",\"kind\":\"tracker\",\"mood\":null,\"refs\":[],\"src\":null,\"tags\":[],\"text\":\"\",\"title\":\"\",\"tracker\":\"ph-1:k:3\",\"ts\":9,\"value\":\"🚶 Walk\"} f711df94245b705f9faff8d18e3619e8",
        )
    }
}
