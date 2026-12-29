package com.jono.nowwidget.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DayStoryTest {
    private val min = 60_000L
    private fun act(id: Long, name: String, emoji: String) = Act(id, name, emoji, 0, 0, true, "", false)
    private val acts = listOf(act(1, "Chores", "🧹"), act(2, "Family", "🏡")).associateBy { it.id }
    private fun link(id: Long, title: String, kind: String) = Link(id, title, kind, "", 0, false)
    private val links = listOf(link(1, "Ana", LinkKind.PERSON), link(2, "Home", LinkKind.PLACE), link(3, "Trip", LinkKind.CONTEXT)).associateBy { it.id }
    private val words = DayStory.Words(
        mapOf(5L to Mood(5, "good", 2, "", 0, false)), mapOf(7L to FeelingTag(7, "calm", "🌊", 0, false)), emptyMap(),
    )
    private fun moment(id: Long, ts: Long, text: String = "", mood: Long? = null, entry: Long? = null, tags: List<Long> = emptyList()) =
        Moment(id, ts, if (mood != null) MomentKind.FEELING else MomentKind.NOTE, "", text, mood, entry, tags)
    private fun rows(spans: List<Span>, moments: List<Moment> = emptyList(), running: Long? = null) =
        DayStory.rows(spans, running, moments, acts, links, words)

    @Test fun whatWhoWhere() {
        val e = Entry(10, 1, 0, setOf(1, 2), 3, null, setOf(2))
        val r = rows(listOf(Span(e, 0, 30 * min)), running = 10).single()
        assertEquals(listOf("🧹", "🏡"), r.acts.map { it.emoji })
        assertEquals("Chores", r.name)
        assertEquals(listOf("Ana"), r.people.map { it.title })
        assertEquals("Home", r.place!!.title)
        assertEquals("Trip", r.context!!.title)
        assertTrue(r.running)
    }

    @Test fun momentsGoWithTheirEntryThenTheTime() {
        val a = Span(Entry(10, 1, 0), 0, 30 * min)
        val b = Span(Entry(11, 2, 30 * min), 30 * min, 60 * min)
        val got = rows(listOf(b, a), listOf(
            moment(1, 40 * min, "about the chores", entry = 10), // noted later, on the first one
            moment(2, 35 * min, mood = 5, tags = listOf(7)),
            moment(3, 90 * min, "by itself"),
            moment(4, 45 * min, "its entry is on another day", entry = 99),
        ))
        assertEquals(listOf(10L, 11L, null), got.map { it.entry?.id })
        assertEquals(listOf("about the chores"), got[0].marks.map { it.note })
        assertEquals(listOf(35 * min, 45 * min), got[1].marks.map { it.ts })
        assertEquals("good, 🌊 calm", got[1].felt!!.words)
        assertEquals("🙂", got[1].felt!!.emoji)
        assertNull(got[0].felt)
        assertEquals("by itself", got[2].marks.single().note)
    }

    @Test fun anEventSaysWhatAndWhoAndChangesNothing() {
        val a = Span(Entry(10, 1, 0), 0, 30 * min)
        val ev = Moment(4, 10 * min, MomentKind.EVENT, "", "about the trip", null, 10, refs = Events.refs(2, listOf(1)))
        val got = rows(listOf(a), listOf(ev)).single()
        assertEquals(30 * min, got.ms)
        val m = got.marks.single()
        assertEquals(listOf("🏡", "Family · Ana", "about the trip"), listOf(m.emoji, m.words, m.note))
        assertEquals(listOf("Ana"), m.people.map { it.title })
        assertEquals(4L, m.event)
        assertNull(got.felt)
    }

    @Test fun quietStretches() {
        val short = Span(Entry(10, IDLE, 0), 0, 5 * min)
        val noted = Span(Entry(11, IDLE, 0), 5 * min, 9 * min)
        val long = Span(Entry(12, IDLE, 0), 9 * min, 60 * min)
        val got = rows(listOf(short, noted, long), listOf(moment(1, 6 * min, "a note")))
        assertEquals(listOf(11L, 12L), got.map { it.entry!!.id })
        assertTrue(got.all { it.quiet })
        assertEquals(0L, DayStory.logged(got))
    }

    @Test fun heights() {
        assertEquals(0, DayStory.extraHeight(0))
        assertTrue(DayStory.extraHeight(120 * min) > DayStory.extraHeight(20 * min))
        assertEquals(54, DayStory.extraHeight(20 * 60 * min))
    }

    @Test fun faces() {
        assertEquals("Ana Lopez", Faces.match("ana", listOf("Ana Lopez", "Ben")))
        assertNull(Faces.match("Ana", listOf("Ana Lopez", "Ana Ruiz")))
        assertEquals("AL", Faces.initials("ana lopez"))
    }
}
