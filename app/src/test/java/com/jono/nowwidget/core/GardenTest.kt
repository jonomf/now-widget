package com.jono.nowwidget.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GardenTest {
    private val day = Garden.DAY
    private val min = 60_000L
    private val t0 = 1_800_000_000_000L
    private val tend = GardenTend(since = t0, textDays = 10, hangDays = 30)

    private fun at(days: Double) = t0 + (days * day).toLong()

    @Test
    fun aNewPersonStartsAsASprout() {
        val s = Garden.state(tend, emptyList(), at(1.0))
        assertEquals(Phase.GROW, s.phase)
        assertEquals(Cell.GROW, Garden.cell(s))
        assertNull(s.lastContact)
    }

    @Test
    fun growsToABudThenBloomsWhenAHangIsDue() {
        val touches = listOf(Touch(t0, Garden.HANG), Touch(at(25.0), Garden.TEXT))
        assertEquals(Phase.BUD, Garden.state(tend, touches, at(20.0)).phase)
        val due = Garden.state(tend, touches, at(31.0))
        assertEquals(Phase.BLOOM, due.phase)
        assertTrue(due.ready)
        assertEquals("hang out", Garden.verb(due))
        // A hang starts it over.
        assertEquals(Phase.GROW, Garden.state(tend, touches + Touch(at(31.0), Garden.HANG), at(32.0)).phase)
    }

    @Test
    fun aMissedTextMakesItThirstyAndAnyContactWaters() {
        val touches = listOf(Touch(t0, Garden.HANG))
        val dry = Garden.state(tend, touches, at(12.0))
        assertTrue(dry.thirsty)
        assertEquals(Cell.THIRSTY, Garden.cell(dry))
        assertFalse(Garden.state(tend, touches + Touch(at(11.0), Garden.CALL), at(12.0)).thirsty)
    }

    @Test
    fun fadesAfterTheBloomThenGoesDormantOnlyWithoutContact() {
        val hang = listOf(Touch(t0, Garden.HANG))
        // 1 + 0.6 bloom → fading from day 48.
        val fading = Garden.state(tend, hang + Touch(at(60.0), Garden.TEXT), at(63.0))
        assertEquals(Phase.WILT, fading.phase)
        assertTrue(fading.pw in 0.0..1.0)
        // Past bloom and fade (day 78) and no contact for 2× the texting rhythm: dormant.
        assertEquals(Phase.DORMANT, Garden.state(tend, hang, at(90.0)).phase)
        // One text brings it back from dormant.
        assertEquals(Phase.WILT, Garden.state(tend, hang + Touch(at(89.0), Garden.TEXT), at(90.0)).phase)
    }

    @Test
    fun restingPausesTheClocks() {
        val rested = tend.copy(rest = listOf(Rest(at(5.0), at(25.0))))
        val s = Garden.state(rested, listOf(Touch(t0, Garden.HANG)), at(31.0))
        assertEquals(Phase.GROW, s.phase) // 11 days counted, not 31
        assertEquals(1.1, s.w, 1e-9)
        val open = Garden.toggleRest(tend, at(3.0))
        assertTrue(Garden.state(open, emptyList(), at(10.0)).resting)
        assertEquals(Cell.REST, Garden.cell(Garden.state(open, emptyList(), at(10.0))))
        val closed = Garden.toggleRest(open, at(10.0))
        assertFalse(Garden.resting(closed.rest, at(11.0)))
        assertEquals(7 * day, Garden.restIn(closed.rest, t0, at(20.0)))
    }

    @Test
    fun aPlannedHangStopsTheNudgingAndAsksAfterwards() {
        val planned = tend.copy(plan = at(40.0))
        val touches = listOf(Touch(t0, Garden.HANG))
        val before = Garden.state(planned, touches, at(35.0))
        assertEquals(Cell.PLAN, Garden.cell(before))
        assertTrue(Garden.urgency(before) < 0)
        val after = Garden.state(planned, touches, at(42.0))
        assertEquals(at(40.0), after.passed)
        assertNull(after.plan)
        // A hang around then settles it.
        assertNull(Garden.state(planned, touches + Touch(at(40.0), Garden.HANG), at(42.0)).passed)
    }

    @Test
    fun timeWithSomeoneInNowCountsAsContactAndLongStretchesAsHangs() {
        val sam = 7L
        fun span(id: Long, act: Long, fromMin: Long, toMin: Long, links: Set<Long>) =
            Span(Entry(id, act, t0 + fromMin * min, links), t0 + fromMin * min, t0 + toMin * min)
        val spans = listOf(
            span(1, 2, 0, 20, setOf(sam)), // dinner with Sam…
            span(2, 3, 25, 45, setOf(sam)), // …then a walk: one 45-minute stretch, a hang
            span(3, IDLE, 45, 300, setOf(sam)), // idle never counts
            span(4, 4, 300, 310, setOf(sam)), // a short call later
            span(5, 4, 400, 500, setOf(99)),
        )
        assertEquals(listOf(Touch(t0, Garden.HANG), Touch(t0 + 300 * min, Garden.CALL)), Garden.fromSpans(spans, sam))
    }

    @Test
    fun urgencyPutsFadingFirstThenBlooms() {
        val hang = listOf(Touch(t0, Garden.HANG))
        val fading = Garden.state(tend, hang + Touch(at(60.0), Garden.TEXT), at(63.0))
        val bloom = Garden.state(tend, hang + Touch(at(30.0), Garden.TEXT), at(32.0))
        val thirsty = Garden.state(tend, hang, at(12.0))
        val fine = Garden.state(tend, hang, at(2.0))
        val order = listOf(fine, thirsty, bloom, fading).sortedByDescending { Garden.urgency(it) }
        assertEquals(listOf(fading, bloom, thirsty, fine), order)
        assertEquals("2 ready · 1 thirsty", Garden.summary(listOf(fading, bloom, thirsty, fine)))
        assertEquals("All tended", Garden.summary(listOf(fine)))
    }

    @Test
    fun theRecordRoundTrips() {
        val t = GardenTend(on = true, since = t0, textDays = 7, hangDays = 45, rest = listOf(Rest(at(1.0), at(2.0)), Rest(at(5.0), null)), plan = at(9.0))
        assertEquals(t, Garden.parse(Json.parse(Garden.write(t))))
        assertEquals(t, Garden.read(Garden.write(t)))
        assertNull(Garden.parse(mapOf("text" to 3L)))
        assertNull(Garden.read("not json"))
        // Silly rhythms are clamped, a bad rest dropped.
        val odd = Garden.parse(mapOf("since" to t0, "text" to 0L, "rest" to listOf(listOf(at(2.0), at(1.0)))))!!
        assertEquals(1, odd.textDays)
        assertTrue(odd.rest.isEmpty())
    }

    @Test
    fun theLinkRecordCarriesTheGardenOnlyWhenThere() {
        val link = Link(3, "Sam", LinkKind.PERSON, "", 0, false)
        assertFalse(HubRecords.link("ph-a:l:3", link).containsKey("garden"))
        val tended = link.copy(garden = tend)
        val rec = HubRecords.link("ph-a:l:3", tended)
        assertEquals(tend, Garden.parse(rec["garden"]))
        // Taken in from the hub: the record's garden; a record without the key keeps the phone's.
        assertEquals(tend, HubMerge.link(link, false, rec)!!.row.garden)
        assertEquals(tend, HubMerge.link(tended, false, rec - "garden")!!.row.garden)
        assertNull(HubMerge.link(link, false, rec - "garden")!!.row.garden)
        assertEquals("💬 Texted [[Sam]]", Garden.noteLine(Garden.valueOf(Garden.TEXT), listOf("[[Sam]]")))
        assertEquals("🌱 Contact", Garden.noteLine("", emptyList()))
    }

    @Test
    fun whatFlickGets() {
        val sam = Link(3, "Sam", LinkKind.PERSON, "", 0, false, garden = tend)
        val s = Garden.state(tend, listOf(Touch(t0, Garden.HANG)), at(31.0))
        val g = FlickGarden.build(at(31.0), List(30) { sam.copy(id = it + 1L) to s })
        assertEquals(30L, g["count"])
        val people = g["people"] as List<*>
        assertEquals(FlickGarden.MOST, people.size)
        assertEquals(
            mapOf("id" to 1L, "name" to "Sam", "emoji" to "", "state" to "BLOOM", "hue" to Garden.hue("Sam").toLong(), "grown" to 10L),
            people[0],
        )
        // A little later nothing looks different: nothing to send.
        val later = FlickGarden.build(at(31.1), List(30) { sam.copy(id = it + 1L) to Garden.state(tend, listOf(Touch(t0, Garden.HANG)), at(31.1)) })
        assertTrue(FlickRing.same(g, later))
        assertTrue(FlickRing.json(g).contains("\"BLOOM\""))
    }

    @Test
    fun contactValuesAndTheLadder() {
        assertEquals(Garden.HANG, Garden.kindOf(Garden.valueOf(Garden.HANG)))
        assertEquals(Garden.CALL, Garden.kindOf(Garden.valueOf(Garden.CALL)))
        assertEquals(Garden.TEXT, Garden.kindOf(Garden.valueOf(Garden.TEXT)))
        assertNull(Garden.kindOf("Coffee"))
        assertEquals(21, Garden.step(14, true))
        assertEquals(10, Garden.step(14, false))
        assertEquals(1, Garden.step(1, false))
        assertEquals(365, Garden.step(365, true))
        assertEquals(Garden.hue("Sam"), Garden.hue(" sam "))
    }
}
