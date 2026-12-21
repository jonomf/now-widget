package com.jono.nowwidget.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlanFollowTest {
    private val m = 60_000L
    private val t0 = 1_800_000_000_000L
    private val self = "ph-abc123"
    private val gid = HubRecords.stepId("p1", "a")

    private fun rec(status: String, v: Long = t0, dev: String = "pc-def456", follow: Any? = true, started: Long? = t0 - 5 * m, ended: Long? = null) =
        mapOf<String, Any?>(
            "k" to "step", "id" to gid, "plan" to "p1", "step" to "a", "status" to status,
            "started" to started, "ended" to ended, "entry" to null, "v" to v, "dev" to dev,
        ) + (if (follow == null) emptyMap() else mapOf("follow" to follow))

    private fun state(r: Map<String, Any?>) = PlanSteps.state(r) { null }!!
    private fun asks(r: Map<String, Any?>, had: StepState? = null, acted: Set<String> = emptySet(), now: Long = t0 + m) =
        PlanFollow.asks(r, self, state(r), had, acted, now)

    @Test
    fun onlyAFreshFollowFromAnotherDeviceThatChangesSomethingAsks() {
        assertTrue(asks(rec("doing")))
        assertFalse("no follow", asks(rec("doing", follow = null)))
        assertFalse("follow false", asks(rec("doing", follow = false)))
        assertFalse("not a boolean", asks(rec("doing", follow = "true")))
        assertFalse("this phone's own", asks(rec("doing", dev = self)))
        assertFalse("no device", asks(rec("doing", dev = "")))
        assertTrue("30 minutes old still acts", asks(rec("doing"), now = t0 + 30 * m))
        assertFalse("older never acts", asks(rec("doing"), now = t0 + 30 * m + 1))
        val doing = StepState("p1", "a", StepStatus.DOING, t0 - 5 * m)
        assertFalse("same status as the phone's copy", asks(rec("doing"), had = doing))
        assertTrue(asks(rec("done"), had = doing))
        assertFalse("todo with no copy is no change", asks(rec("todo")))
    }

    @Test
    fun aRecordActsOnceOnly() {
        val r = rec("doing")
        val key = PlanFollow.key(gid, t0, "pc-def456")
        assertFalse(asks(r, acted = setOf(key)))
        assertTrue("a newer version of the same step is another record", asks(rec("doing", v = t0 + 1), acted = setOf(key)))
        val kept = PlanFollow.remember((1..PlanFollow.REMEMBER).map { "k$it" }, listOf("k3", key))
        assertEquals(PlanFollow.REMEMBER, kept.size)
        assertEquals(listOf("k3", key), kept.takeLast(2))
        assertFalse("the oldest goes", "k1" in kept)
    }

    @Test
    fun doingStartsTheStepsEntryUnlessItsOn() {
        val now = t0 + m
        val other = Entry(7, 3, t0 - 60 * m)
        assertEquals(PlanFollow.Start("p1/a", t0 - 5 * m), PlanFollow.decide(state(rec("doing")), other, now))
        assertEquals("not before what's on started", PlanFollow.Start("p1/a", t0 - 2 * m),
            PlanFollow.decide(state(rec("doing")), Entry(7, 3, t0 - 2 * m), now))
        assertEquals("never in the future", PlanFollow.Start("p1/a", now), PlanFollow.decide(state(rec("doing", started = t0 + 9 * m)), other, now))
        assertEquals("no start: now", PlanFollow.Start("p1/a", now), PlanFollow.decide(state(rec("doing", started = null)), other, now))
        assertEquals("nothing on at all", PlanFollow.Start("p1/a", t0 - 5 * m), PlanFollow.decide(state(rec("doing")), null, now))
        assertNull("already its entry", PlanFollow.decide(state(rec("doing")), Entry(8, 3, t0 - 5 * m, plan = "p1/a"), now))
        assertNull("paused: nothing", PlanFollow.decide(state(rec("paused")), Entry(8, 3, t0, plan = "p1/a"), now))
        assertNull("todo: nothing", PlanFollow.decide(state(rec("todo")), other, now))
    }

    @Test
    fun doneOrSkippedEndsItsEntryOnlyWhenItsOn() {
        val now = t0 + 10 * m
        val on = Entry(8, 3, t0 - 5 * m, plan = "p1/a")
        assertEquals(PlanFollow.End("p1/a", t0), PlanFollow.decide(state(rec("done", ended = t0)), on, now))
        assertEquals(PlanFollow.End("p1/a", t0), PlanFollow.decide(state(rec("skipped", ended = t0)), on, now))
        assertEquals("not before its start", PlanFollow.End("p1/a", t0 - 5 * m), PlanFollow.decide(state(rec("done", ended = t0 - 9 * m)), on, now))
        assertEquals("never in the future", PlanFollow.End("p1/a", now), PlanFollow.decide(state(rec("done", ended = now + m)), on, now))
        assertEquals("no end: now", PlanFollow.End("p1/a", now), PlanFollow.decide(state(rec("done", ended = null)), on, now))
        assertNull("something else is on", PlanFollow.decide(state(rec("done", ended = t0)), Entry(9, 3, t0 - 2 * m, plan = "p1/b"), now))
        assertNull("idle", PlanFollow.decide(state(rec("done", ended = t0)), Entry(9, IDLE, t0 - 2 * m), now))
        assertNull("nothing", PlanFollow.decide(state(rec("done", ended = t0)), null, now))
    }

    @Test
    fun thePhonesOwnStepRecordsNeverSayFollow() {
        val r = HubRecords.step(StepState("p1", "a", StepStatus.DOING, t0, null, 5), "ph-abc123:e:5")
        assertFalse(r.containsKey("follow"))
        // Taken in with follow and sent back: still none.
        val back = HubRecords.step(state(rec("doing")), null)
        assertFalse(back.containsKey("follow"))
    }

    private fun step(key: String, from: Long, to: Long, kind: String = "task", who: List<String> = listOf("me")) =
        PlanStep(key, "Do $key", t0 + from * m, t0 + to * m, kind, who)

    private val plan = Plan("p1", "Trip", "", t0 + 300 * m, true, listOf(
        step("a", 100, 130), step("x", 130, 200, "buffer"), step("w", 200, 230, who = listOf("sam")), step("b", 260, 280),
    ))

    @Test
    fun pullsFastOnlyWhileAPlanIsLive() {
        fun fast(at: Long, states: Map<String, StepState> = emptyMap(), plans: List<Plan> = listOf(plan)) = PlanFollow.fast(plans, states, t0 + at * m)
        assertFalse("more than an hour ahead", fast(39))
        assertTrue("within the hour", fast(40))
        assertTrue("due now", fast(120))
        val done = mapOf("p1/a" to StepState("p1", "a", StepStatus.DONE, ended = t0 + 120 * m))
        assertFalse("done", fast(120, done))
        assertFalse("over and not marked: not due", fast(131))
        assertFalse("a buffer or someone else's step doesn't count", fast(195))
        assertTrue("the next one is within the hour", fast(200))
        assertTrue("being done, even past its time", fast(170, mapOf("p1/a" to StepState("p1", "a", StepStatus.DOING, t0 + 100 * m))))
        assertFalse("not active", fast(120, plans = listOf(plan.copy(active = false))))
        assertFalse("stale", fast(300 + 12 * 60, mapOf("p1/b" to StepState("p1", "b", StepStatus.DOING, t0))))
        assertFalse("no plans", fast(120, plans = emptyList()))
    }
}
