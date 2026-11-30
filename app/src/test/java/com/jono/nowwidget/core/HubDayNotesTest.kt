package com.jono.nowwidget.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HubDayNotesTest {
    private val dev = "ph-3f9a1c"
    private val day = "2026-11-9"
    private val text = "#log-now\n- 9a–10a 🎨 Hobby\n"
    private val hash = ObsidianDay.hash(text)

    @Test
    fun aDayNeverSentButAlreadyWrittenHereIsOnlyRemembered() {
        val step = HubDayNotes.decide(dev, day, text, row = null, written = hash)
        assertEquals(HubDayNotes.Step.Settle(HubDayNotes.Sent(day, "$dev:d:$day", hash, 0L)), step)
    }

    @Test
    fun aNewDayIsSentWithWhatThePhoneWroteAsPrev() {
        val mine = ObsidianDay.hash("#log-now\nolder\n")
        val step = HubDayNotes.decide(dev, day, text, row = null, written = mine) as HubDayNotes.Step.Send
        assertEquals("$dev:d:$day", step.gid)
        assertEquals(hash, step.hash)
        assertEquals(0L, step.had)
        assertEquals(mine, step.rec["prev"])
        assertEquals(text, step.rec["text"])
        assertEquals("day", step.rec["k"])
        // Nothing ever written or sent: prev is empty.
        assertEquals("", (HubDayNotes.decide(dev, day, text, null, null) as HubDayNotes.Step.Send).rec["prev"])
        assertEquals("", (HubDayNotes.decide(dev, day, text, null, "") as HubDayNotes.Step.Send).rec["prev"])
    }

    @Test
    fun aChangedDayGoesAgainOnTheSameIdWithTheLastSentAsPrevAndANewerVersion() {
        val row = HubDayNotes.Sent(day, "ph-old000:d:$day", "lastsent", 1_000L)
        val step = HubDayNotes.decide(dev, day, text, row, written = "phonehash") as HubDayNotes.Step.Send
        assertEquals("keeps the record's id", "ph-old000:d:$day", step.gid)
        assertEquals("the last sent wins over the phone's own", "lastsent", step.rec["prev"])
        assertEquals(1_000L, step.had)
        assertEquals(1_001L, HubDayNotes.version(now = 500L, had = step.had))
        assertEquals(5_000L, HubDayNotes.version(now = 5_000L, had = step.had))
    }

    @Test
    fun theSameTextOrNothingIsSkipped() {
        assertEquals(HubDayNotes.Step.Skip, HubDayNotes.decide(dev, day, text, HubDayNotes.Sent(day, "g", hash, 9L), null))
        assertEquals(HubDayNotes.Step.Skip, HubDayNotes.decide(dev, day, null, null, null))
        assertEquals("not a day key", HubDayNotes.Step.Skip, HubDayNotes.decide(dev, "2026-11-09", text, null, null))
    }

    @Test
    fun aNoteTooLongForTheHubIsNotSent() {
        val long = "#log-now\n" + "x".repeat(HubDayNotes.MAX_JSON)
        assertEquals(HubDayNotes.Step.TooLong(day), HubDayNotes.decide(dev, day, long, null, null))
    }

    @Test
    fun switchingBackRetiresEveryNoteThePcHad() {
        val rows = listOf(HubDayNotes.Sent("2026-11-9", "$dev:d:2026-11-9", "h1", 7L), HubDayNotes.Sent("2026-11-8", "$dev:d:2026-11-8", "h2", 3L))
        val out = HubDayNotes.retire(rows)
        assertEquals(listOf("$dev:d:2026-11-8", "$dev:d:2026-11-9"), out.map { it.first })
        out.forEach { (gid, rec, _) -> assertEquals(mapOf("k" to "day", "id" to gid, "del" to true), rec) }
        assertEquals("versions to beat", listOf(3L, 7L), out.map { it.third })
        assertTrue("already retired (no id) aren't sent again", HubDayNotes.retire(listOf(HubDayNotes.Sent("2026-11-7", "", "h", 1L))).isEmpty())
    }
}
