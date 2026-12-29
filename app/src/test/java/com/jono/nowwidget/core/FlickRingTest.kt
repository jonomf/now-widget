package com.jono.nowwidget.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FlickRingTest {
    private fun act(id: Long, name: String, group: String, pos: Int, show: Boolean = true, archived: Boolean = false) =
        Act(id, name, "e$id", 0, pos, show, group, archived)

    private val acts = listOf(
        act(3, "Eat", "Body", 2), act(1, "Work", "Work", 0), act(2, "Sleep", "Body", 1),
        act(4, "Read", "", 3), act(5, "Old", "Body", 4, archived = true), act(6, "Exercise", "Body", 5, show = false),
    )

    private fun b(tap: PlanSteps.Tap, ref: String, main: Boolean = false) = PlanSteps.Button(tap, ref, tap.name, tap.name, main)
    private fun offer(phase: PlanSteps.Phase, vararg bs: PlanSteps.Button, ref: String = "p/a", time: String = "until 5:20") =
        PlanSteps.Offer(ref, "Pack bags", time, phase, bs.toList())

    @Test
    fun groupsInNowsOrderOnlyShownAtMostFive() {
        val g = FlickRing.groups(acts)
        assertEquals(listOf("Work", "Body", "Ungrouped"), g.map { it.first })
        assertEquals(listOf("Sleep", "Eat"), g[1].second.map { it.name })
        val many = (1..8L).map { act(it, "A$it", "G$it", it.toInt()) }
        val m = FlickRing.groups(many)
        assertEquals(5, m.size)
        assertEquals(listOf("G1", "G2", "G3", "G4", "More"), m.map { it.first })
        assertEquals(listOf("A5", "A6", "A7", "A8"), m[4].second.map { it.name })
        assertEquals(emptyList<Pair<String, List<Act>>>(), FlickRing.groups(emptyList()))
    }

    @Test
    fun upTapsAreNowsMainButton() {
        assertEquals("DO", FlickRing.tapOf(offer(PlanSteps.Phase.CURRENT, b(PlanSteps.Tap.DO, "p/a", true), b(PlanSteps.Tap.ELSE, "p/a"))))
        assertEquals("DO", FlickRing.tapOf(offer(PlanSteps.Phase.LATE, b(PlanSteps.Tap.DO, "p/a", true))))
        assertEquals("DO", FlickRing.tapOf(offer(PlanSteps.Phase.NEXT, b(PlanSteps.Tap.DO, "p/a", true))))
        assertEquals("RESUME", FlickRing.tapOf(offer(PlanSteps.Phase.PAUSED, b(PlanSteps.Tap.DO, "p/a", true))))
        assertEquals("DONE", FlickRing.tapOf(offer(PlanSteps.Phase.DOING, b(PlanSteps.Tap.DONE, "p/a", true))))
        assertEquals("NEXT", FlickRing.tapOf(offer(PlanSteps.Phase.FINISHED, b(PlanSteps.Tap.DO, "p/b", true), b(PlanSteps.Tap.UNDO, "p/a"))))
        assertNull(FlickRing.tapOf(offer(PlanSteps.Phase.FINISHED, b(PlanSteps.Tap.UNDO, "p/a"))))
        // Mom's tick is never Up.
        assertNull(FlickRing.up(offer(PlanSteps.Phase.FINISHED, b(PlanSteps.Tap.TICK, "p/a", true)), true, "Planned step"))
    }

    @Test
    fun aloneOnlyWhenSaidAndTheLastPlaceOnlyWhenNoneIsSet() {
        val home = Link(1, "Home", LinkKind.PLACE, "", 0, false)
        val cafe = Link(2, "Cafe", LinkKind.PLACE, "", 1, false)
        val ana = Link(3, "Ana", LinkKind.PERSON, "", 2, false)
        val on = FlickRing.On(acts[0], null, 100L, forStep = false)
        @Suppress("UNCHECKED_CAST") fun alone(o: FlickRing.On) = (FlickRing.build(1L, o, null, true, acts, "x")["on"] as Map<String, Any?>)["alone"]
        assertEquals(false, alone(on))
        assertEquals(true, alone(on.copy(alone = true)))
        assertEquals(false, alone(on.copy(alone = true, with = listOf(ana))))
        val spans = listOf(Entry(1, 1, 0, setOf(1L)), Entry(2, 1, 10, setOf(2L, 3L)), Entry(3, 1, 20, setOf(3L))).map { Span(it, it.start, it.start + 10) }
        assertEquals(cafe, FlickRing.lastPlace(spans, listOf(home, cafe, ana)))
        assertNull(FlickRing.lastPlace(spans.takeLast(1), listOf(home, cafe, ana)))
        fun last(o: FlickRing.On?) = FlickRing.build(1L, o, null, true, acts, "x", lastPlace = cafe)["lastPlace"]
        assertEquals(mapOf("name" to "Cafe", "emoji" to ""), last(null))
        assertEquals(mapOf("name" to "Cafe", "emoji" to ""), last(on))
        assertNull(last(on.copy(place = home)))
    }

    @Test
    fun theRingAsTheContractSaysAndTitlesOnlyWhenAllowed() {
        val o = offer(PlanSteps.Phase.DOING, b(PlanSteps.Tap.DONE, "p/a", true), b(PlanSteps.Tap.TICK, "p/x"), b(PlanSteps.Tap.UNDO, "p/a"))
        val on = FlickRing.On(acts[0], "Pack bags", 100L, forStep = true)
        val r = FlickRing.build(500L, on, o, true, acts, "Planned step")
        assertEquals(1L, r["v"])
        assertEquals(500L, r["at"])
        assertEquals(
            mapOf(
                "act" to 3L, "name" to "Eat", "emoji" to "e3", "title" to "Pack bags", "ask" to null, "since" to 100L,
                "also" to emptyList<Any>(), "with" to emptyList<Any>(), "alone" to false, "place" to null, "context" to null,
            ),
            r["on"],
        )
        assertEquals(mapOf("ref" to "p/a", "title" to "Pack bags", "line" to "until 5:20", "phase" to "DOING", "tap" to "DONE"), r["up"])
        assertEquals(true, r["lock"])
        assertEquals(listOf("NOTHING", "NOTE"), r["spare"])
        @Suppress("UNCHECKED_CAST") val g = r["groups"] as List<Map<String, Any?>>
        assertEquals(mapOf("name" to "Work", "acts" to listOf(mapOf("id" to 1L, "name" to "Work", "emoji" to "e1"))), g[0])

        val hid = FlickRing.build(500L, on, o, false, acts, "Planned step")
        @Suppress("UNCHECKED_CAST") val hOn = hid["on"] as Map<String, Any?>
        assertNull(hOn["title"])
        @Suppress("UNCHECKED_CAST") val hUp = hid["up"] as Map<String, Any?>
        assertEquals("Planned step", hUp["title"])
        assertEquals("", hUp["line"])
        assertEquals("DONE", hUp["tap"])
        // His own words on an entry that's no step show as they do on the lock screen.
        @Suppress("UNCHECKED_CAST") val free = FlickRing.build(1L, on.copy(forStep = false, title = "fixing the bike"), null, false, acts, "x")["on"] as Map<String, Any?>
        assertEquals("fixing the bike", free["title"])
        assertEquals("Which one?", free["ask"])
        val idle = FlickRing.build(1L, null, null, false, acts, "x")
        assertNull(idle["on"])
        assertNull(idle["up"])
        assertTrue(idle.containsKey("on") && idle.containsKey("up"))

        val json = FlickRing.json(r)
        @Suppress("UNCHECKED_CAST") val back = Json.parse(json) as Map<String, Any?>
        assertEquals(r["up"], back["up"])
        assertEquals(r["groups"], back["groups"])
    }

    @Test
    fun whatElseIsOnAndWho() {
        fun link(id: Long, name: String, kind: String, emoji: String) = Link(id, name, kind, emoji, 0, false)
        val on = FlickRing.On(
            acts[0], null, 100L, false, also = listOf(acts[1]),
            with = listOf(link(1, "Ana", LinkKind.PERSON, ""), link(2, "Ben", LinkKind.PERSON, "🦊")),
            place = link(3, "Home", LinkKind.PLACE, "🏠"),
        )
        @Suppress("UNCHECKED_CAST") val o = FlickRing.build(1L, on, null, true, acts, "x", idleSince = 50L)["on"] as Map<String, Any?>
        assertEquals(listOf(mapOf("name" to "Work", "emoji" to "e1")), o["also"])
        assertEquals(listOf(mapOf("name" to "Ana", "emoji" to ""), mapOf("name" to "Ben", "emoji" to "🦊")), o["with"])
        assertEquals(mapOf("name" to "Home", "emoji" to "🏠"), o["place"])
        assertNull(FlickRing.build(1L, on, null, true, acts, "x", idleSince = 50L)["idle"])
        assertEquals(50L, FlickRing.build(1L, null, null, true, acts, "x", idleSince = 50L)["idle"])
        // Someone joining is a change worth sending.
        assertFalse(FlickRing.same(FlickRing.build(1L, on, null, true, acts, "x"), FlickRing.build(1L, on.copy(with = emptyList()), null, true, acts, "x")))
    }

    @Test
    fun theDaySoFar() {
        val ana = Link(1, "Ana", LinkKind.PERSON, "", 0, false)
        val home = Link(3, "Home", LinkKind.PLACE, "🏠", 0, false)
        val spans = listOf(
            Span(Entry(1, 3, 10, links = setOf(1, 3), extras = setOf(1)), 10, 20),
            Span(Entry(2, IDLE, 20), 20, 30),
            Span(Entry(3, 2, 30), 30, 40),
        )
        val moods = listOf(Mood(1, "good", 2, "🙂", 0, false))
        val felt = listOf(Moment(1, 15, MomentKind.FEELING, "", "", 1, 1))
        val d = FlickRing.day(spans, 3L, acts, listOf(ana, home), felt, moods)
        assertEquals(2, d.size)
        assertEquals(
            mapOf(
                "at" to 10L, "to" to 20L,
                "acts" to listOf(mapOf("name" to "Eat", "emoji" to "e3"), mapOf("name" to "Work", "emoji" to "e1")),
                "with" to listOf(mapOf("name" to "Ana", "emoji" to "")), "mood" to mapOf("face" to 4, "emoji" to "🙂"),
            ),
            d[0],
        )
        assertNull("going on: no end", d[1]["to"])
        assertNull(d[1]["mood"])
        val later = FlickRing.day(spans.dropLast(1) + Span(spans[2].entry, 30, 90), 3L, acts, listOf(ana, home), felt, moods)
        assertEquals("time passing isn't news", d, later)
    }

    @Test
    fun sameIgnoresWhenItWasBuilt() {
        val a = FlickRing.build(1L, null, null, true, acts, "x")
        assertTrue(FlickRing.same(a, FlickRing.build(2L, null, null, true, acts, "x")))
        assertFalse(FlickRing.same(a, FlickRing.build(2L, null, null, false, acts, "x")))
        assertFalse(FlickRing.same(null, a))
    }

    @Test
    fun answersAreReadAndUpOnlyActsOnTheOfferFlickShowed() {
        assertEquals(FlickRing.Pick.Up("p/a", "DO"), FlickRing.pick("UP", null, "p/a", "DO", null))
        assertNull(FlickRing.pick("UP", null, null, "DO", null))
        assertEquals(FlickRing.Pick.Activity(3), FlickRing.pick("ACT", 3L, null, null, null))
        assertNull(FlickRing.pick("ACT", null, null, null, null))
        assertNull(FlickRing.pick("ACT", IDLE, null, null, null))
        assertEquals(FlickRing.Pick.Nothing, FlickRing.pick("NOTHING", null, null, null, null))
        assertNull("NOTE is an activity, not a broadcast", FlickRing.pick("NOTE", null, null, null, null))
        assertEquals("smile is Now's best level", FlickRing.Pick.Feel(1), FlickRing.pick("FEEL", null, null, null, 5))
        assertEquals("frown is Now's worst level", FlickRing.Pick.Feel(5), FlickRing.pick("FEEL", null, null, null, 1))
        assertNull(FlickRing.pick("FEEL", null, null, null, 6))
        assertNull(FlickRing.pick("APP", null, null, null, null))
        assertNull(FlickRing.pick(null, null, null, null, null))

        val o = offer(PlanSteps.Phase.FINISHED, b(PlanSteps.Tap.DO, "p/b", true), b(PlanSteps.Tap.UNDO, "p/a"))
        assertEquals(b(PlanSteps.Tap.DO, "p/b", true), FlickRing.upButton(o, "p/a", "NEXT"))
        assertNull("the offer changed meanwhile", FlickRing.upButton(o, "p/a", "DO"))
        assertNull(FlickRing.upButton(o, "p/z", "NEXT"))
        assertNull(FlickRing.upButton(null, "p/a", "NEXT"))

        assertEquals(3L, FlickRing.pickable(3, acts)?.id)
        assertNull(FlickRing.pickable(5, acts))
        assertNull(FlickRing.pickable(6, acts))
        assertNull(FlickRing.pickable(99, acts))
    }

    @Test
    fun feelingsByLevelAndTime() {
        val moods = listOf(Mood(1, "rad", 5, "", 1, false), Mood(2, "great", 5, "", 0, false), Mood(3, "meh", 3, "", 2, true))
        assertEquals(2L, FlickRing.mood(5, moods)?.id)
        assertNull(FlickRing.mood(3, moods))
        assertEquals(990L, FlickRing.feltAt(990L, 1000L))
        assertEquals(1000L, FlickRing.feltAt(2000L, 1000L))
        assertEquals(1_000_000L, FlickRing.feltAt(1L, 1_000_000L))
        assertEquals(1000L, FlickRing.feltAt(null, 1000L))
    }

    @Test fun lastFeelingAsAFace() {
        val moods = listOf(Mood(1, "rad", 1, "", 0, false), Mood(4, "bad", 4, "", 3, false))
        fun m(id: Long, ts: Long, mood: Long?, kind: String = MomentKind.FEELING) = Moment(id, ts, kind, "", "", mood, null)
        val felt = FlickRing.lastFelt(listOf(m(1, 10, 4), m(2, 30, 1), m(3, 40, null), m(4, 50, 4, MomentKind.NOTE)), moods)!!
        assertEquals(30L, felt.at)
        @Suppress("UNCHECKED_CAST") val sent = FlickRing.build(1L, null, null, false, acts, "x", felt)["mood"] as Map<String, Any?>
        assertEquals("best mood, biggest smile", 5, sent["face"])
        assertEquals(2, FlickRing.face(4))
        assertNull(FlickRing.lastFelt(emptyList(), moods))
        assertNull(FlickRing.build(1L, null, null, false, acts, "x")["mood"])
    }
}
