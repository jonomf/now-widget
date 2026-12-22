package com.jono.nowwidget.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MommaTickTest {
    private val m = 60_000L
    private val t0 = 1_800_000_000_000L

    private fun step(key: String, title: String, who: List<String> = listOf("me", "mom"), from: Long = 0, to: Long = 30) =
        PlanStep(key, title, t0 + from * m, t0 + to * m, "task", who)

    private val plan = Plan("p1", "Morning", "", t0 + 120 * m, true, listOf(
        step("sh", "Shower Momma", from = 0, to = 30),
        step("mine", "Shower", who = listOf("me"), from = 30, to = 40),
        step("w", "Walk with Mom", from = 40, to = 70),
        step("b", "Momma's bath", who = listOf("me", "Momma"), from = 70, to = 80),
        step("d", "Dress Momma", from = 80, to = 90),
        step("x", "Sidewalk chalk", from = 90, to = 100),
    ))

    private fun done(key: String, at: Long, before: String? = null) =
        PlanSteps.Change(before?.let { StepState("p1", key, it) }, StepState("p1", key, StepStatus.DONE, ended = at))

    @Test
    fun onlyHerShowerBathOrWalk() {
        val k = plan.steps.associate { it.key to MommaTick.kind(it) }
        assertEquals(MommaTick.Kind.SHOWER, k["sh"])
        assertNull("his own shower logs only him", k["mine"])
        assertEquals(MommaTick.Kind.WALK, k["w"])
        assertEquals(MommaTick.Kind.SHOWER, k["b"])
        assertNull(k["d"])
        assertNull("a word inside another isn't a walk", k["x"])
        assertTrue(MommaTick.withMom(plan.steps[0]))
        assertFalse(MommaTick.withMom(plan.steps[1]))
    }

    @Test
    fun doneOffersItSkippedOrAlreadyDoneDoesNot() {
        val now = t0 + 31 * m
        val t = MommaTick.from(listOf(plan), listOf(done("sh", t0 + 29 * m)), now)!!
        assertEquals("p1/sh", t.ref)
        assertEquals(MommaTick.Kind.SHOWER, t.kind)
        assertEquals(t0 + 29 * m, t.at)
        assertEquals(now, t.shown)
        assertNull(MommaTick.from(listOf(plan), listOf(done("sh", now, before = StepStatus.DONE)), now))
        assertNull(MommaTick.from(listOf(plan), listOf(PlanSteps.Change(null, StepState("p1", "sh", StepStatus.SKIPPED, ended = now))), now))
        assertNull(MommaTick.from(listOf(plan), listOf(done("mine", now)), now))
        assertNull(MommaTick.from(listOf(plan), listOf(done("gone", now)), now))
        // No time on the record: when it was marked.
        assertEquals(now, MommaTick.from(listOf(plan), listOf(PlanSteps.Change(null, StepState("p1", "w", StepStatus.DONE))), now)!!.at)
        // Starting the next step finishes the walk before it: that one is offered (the pause of another isn't).
        val start = PlanSteps.start(listOf(plan), mapOf("p1/w" to StepState("p1", "w", StepStatus.DOING, started = t0)), "p1/d", now)
        assertEquals("p1/w", MommaTick.from(listOf(plan), start.map { PlanSteps.Change(StepState("p1", it.step, StepStatus.DOING), it) }, now)!!.ref)
    }

    @Test
    fun aFewMinutesAndOnTheOfferRightAfterItsMainButton() {
        val now = t0 + 31 * m
        val t = MommaTick.Tick("p1/sh", MommaTick.Kind.SHOWER, "Shower Momma", t0 + 29 * m, now)
        assertTrue(MommaTick.live(t, now + MommaTick.SHOW_MS - 1))
        assertFalse(MommaTick.live(t, now + MommaTick.SHOW_MS))
        assertFalse(MommaTick.live(t, now - 1))
        assertFalse(MommaTick.live(null, now))

        val alone = MommaTick.withTick(null, t, now)!!
        assertEquals("✓ Shower Momma", alone.title)
        assertEquals(PlanSteps.Phase.FINISHED, alone.phase)
        assertEquals(listOf(PlanSteps.Tap.TICK), alone.buttons.map { it.tap })
        assertTrue(alone.buttons[0].main)
        assertEquals("Log Momma's shower", alone.buttons[0].label)

        val o = PlanSteps.Offer("p1/sh", "✓ Shower Momma", "", PlanSteps.Phase.FINISHED, listOf(
            PlanSteps.Button(PlanSteps.Tap.DO, "p1/d", "Next: Dress Momma", "Next", main = true),
            PlanSteps.Button(PlanSteps.Tap.UNDO, "p1/sh", "Undo", "Undo"),
        ))
        val with = MommaTick.withTick(o, t, now)!!
        assertEquals(listOf(PlanSteps.Tap.DO, PlanSteps.Tap.TICK, PlanSteps.Tap.UNDO), with.buttons.map { it.tap })
        assertEquals(with, MommaTick.withTick(with, t, now))
        assertEquals(o, MommaTick.withTick(o, t, now + MommaTick.SHOW_MS))
        assertNull(MommaTick.withTick(null, null, now))
    }

    @Test
    fun neverOnTheLockScreen() {
        val alone = MommaTick.withTick(null, MommaTick.Tick("p1/w", MommaTick.Kind.WALK, "Walk with Mom", t0, t0), t0)!!
        assertNull(PlanSteps.generic(alone, "Planned step"))
        val o = PlanSteps.Offer("p1/w", "x", "", PlanSteps.Phase.FINISHED, listOf(
            PlanSteps.Button(PlanSteps.Tap.DO, "p1/d", "Next: Dress", "Next", main = true), MommaTick.button(alone.let { MommaTick.Tick("p1/w", MommaTick.Kind.WALK, "", t0, t0) }),
        ))
        assertEquals(listOf(PlanSteps.Tap.DO), PlanSteps.generic(o, "Planned step")!!.buttons.map { it.tap })
    }

    @Test
    fun undoingTheDoneTakesItBack() {
        val t = MommaTick.Tick("p1/sh", MommaTick.Kind.SHOWER, "Shower Momma", t0, t0)
        assertNull(MommaTick.afterUndo(t, listOf(StepState("p1", "sh", StepStatus.TODO))))
        assertEquals(t, MommaTick.afterUndo(t, listOf(StepState("p1", "w", StepStatus.TODO))))
        assertEquals(t, MommaTick.afterUndo(t, emptyList()))
        assertNull(MommaTick.afterUndo(null, emptyList()))
    }

    @Test
    fun keptAsJson() {
        val t = MommaTick.Tick("p1/sh", MommaTick.Kind.WALK, "Walk \"Mom\"", 5L, 6L)
        assertEquals(t, MommaTick.Tick.decode(t.encode()))
        assertNull(MommaTick.Tick.decode(null))
        assertNull(MommaTick.Tick.decode("{"))
        assertNull(MommaTick.Tick.decode("{\"kind\":\"nap\",\"ref\":\"a\",\"at\":1,\"shown\":1}"))
    }
}
