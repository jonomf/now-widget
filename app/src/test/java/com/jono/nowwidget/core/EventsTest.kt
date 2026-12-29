package com.jono.nowwidget.core

import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EventsTest {
    private val phone = Act(4, "Phone", "📱", 0, 0, true, "Life", false)
    private val chores = Act(5, "Chores", "🧹", 0, 1, true, "Life", false)
    private val sam = Link(1, "Sam", LinkKind.PERSON, "", 0, false)
    private val ana = Link(2, "Ana", LinkKind.PERSON, "🦊", 1, false)
    private val contact = Tracker(9, "Contact", "🌱", TrackerKind.PICK, Garden.OPTIONS, "", 0, false, TrackerPreset.CONTACT)

    private fun event(id: Long, ts: Long, act: Long?, who: List<Long>, text: String = "", entry: Long? = 7) =
        Moment(id, ts, MomentKind.EVENT, "", text, null, entry, refs = Events.refs(act, who))

    @Test
    fun whatAndWho() {
        val m = event(1, 10, 4, listOf(2, 1, 2))
        assertEquals(4L, m.actId)
        assertEquals(listOf(2L, 1L), m.linkIds)
        assertEquals("doing nothing isn't something that happened", emptyList<Any>(), Events.refs(IDLE, emptyList()))
        assertEquals("📱 Phone w Sam and Ana", Events.label(phone, listOf("Sam", "Ana")))
        assertEquals("w Sam", Events.label(null, listOf("Sam")))
        assertEquals("", Events.label(null, emptyList()))
        assertFalse(Events.hasContent(null, emptyList(), " \n"))
        assertTrue(Events.hasContent(null, listOf(1), ""))
    }

    @Test
    fun theDaysEventsWithTheGardensContacts() {
        val texted = Moment(3, 5, MomentKind.TRACKER, "", "", null, null, trackerId = 9, value = "💬 Texted", refs = listOf("link" to 2L))
        val water = Moment(4, 6, MomentKind.TRACKER, "", "", null, null, trackerId = 8, amount = 1.0)
        val note = Moment(5, 7, MomentKind.NOTE, "", "hi", null, 7)
        val s = Events.shown(listOf(event(1, 10, 4, listOf(1), " her new number "), texted, water, note, event(2, 20, null, emptyList(), "x")), listOf(phone), listOf(sam, ana), listOf(contact))
        assertEquals(listOf(3L, 1L, 2L), s.map { it.momentId })
        val ring = FlickRing.events(s)
        assertEquals(mapOf("at" to 5L, "act" to mapOf("name" to "Texted", "emoji" to "💬"), "with" to listOf(mapOf("name" to "Ana", "emoji" to "🦊")), "note" to null), ring[0])
        assertEquals(mapOf("at" to 10L, "act" to mapOf("name" to "Phone", "emoji" to "📱"), "with" to listOf(mapOf("name" to "Sam", "emoji" to "")), "note" to "her new number"), ring[1])
        assertNull("only words", ring[2]["act"])
        assertEquals(emptyList<Any>(), FlickRing.build(1, null, null, true, listOf(phone), "x")["events"])
    }

    /** An event is never the entry's description, and never turned into a feeling. */
    @Test
    fun itDoesntDescribeWhatsOn() {
        val e = event(1, 10, 4, listOf(1), "her new number")
        assertFalse(EntryNote.isPlain(e))
        assertNull(EntryNote.main(listOf(e), 7, null))
        assertEquals(emptyList<Moment>(), EntryNote.earlier(listOf(e), 7, null))
        assertNull(PanelSections.latestCheckIn(listOf(e), 7, null))
        assertNull(PanelSections.latestFeeling(listOf(e), 7, null))
        assertTrue("words are only deleted by him", EntryNote.guarded(MomentKind.EVENT, "x", false))
        assertNull(TogglDay.momentPart(DayMoment(10, MomentKind.EVENT, 7, text = "x", event = "📱 Phone"), notes = true, checkIns = true))
    }

    @Test
    fun inTheDayNoteUnderWhatWasOn() {
        val utc = TimeZone.getTimeZone("UTC")
        val nine = 9 * 3_600_000L
        val d = DayData(
            1970, 1, 1,
            listOf(DaySpan(7, 5, "Chores", "🧹", "Life", nine, nine + 3_600_000L)),
            listOf(DayMoment(nine + 600_000L, MomentKind.EVENT, 7, text = "her new number", event = "📱 Phone w [[Sam]]")), utc,
        )
        val text = ObsidianDay.render(d)
        assertTrue(text, text.contains("- 9a–10a 🧹 Chores\n\t- 9:10a 📱 Phone w [[Sam]] — her new number\n"))
        assertTrue("no time of its own", text.contains("- Life 1h"))
    }

    @Test
    fun mostUsedFirstAndTheChosenAlwaysThere() {
        val acts = listOf(chores, phone, chores.copy(id = 6), chores.copy(id = 8))
        fun ids(on: Long?, max: Int) = Events.offered(acts, { if (it.id == 4L) 3 else 0 }, { it.id == on }, max).map { it.id }
        assertEquals(listOf(4L, 5L, 6L, 8L), ids(null, 9))
        assertEquals(listOf(4L, 5L), ids(null, 2))
        assertEquals(listOf(4L, 5L, 8L), ids(8, 2))
        assertTrue(Events.likely(phone) && Events.likely(phone.copy(name = "Email + texts")))
        assertFalse(Events.likely(chores) || Events.likely(chores.copy(name = "Context")))
    }
}
