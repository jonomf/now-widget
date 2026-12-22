package com.jono.nowwidget.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class PlanStepsTest {
    private val m = 60_000L
    private val h = 60 * m
    private val t0 = 1_800_000_000_000L

    private fun step(key: String, from: Long, to: Long, kind: String = "task", who: List<String> = listOf("me"), title: String = "Do $key") =
        PlanStep(key, title, t0 + from * m, t0 + to * m, kind, who)

    /** a 0–30, b 30–60, buffer 60–70, w (someone else's) 70–80, c 80–100 (leg). */
    private val plan = Plan("p1", "Trip", "America/Los_Angeles", t0 + 2 * h, true, listOf(
        step("a", 0, 30), step("b", 30, 60), step("x", 60, 70, "buffer"), step("w", 70, 80, who = listOf("sam")), step("c", 80, 100, "leg"),
    ))

    private fun st(key: String, status: String, started: Long? = null, entry: Long? = null, plan: String = "p1") =
        StepState(plan, key, status, started, null, entry)

    private fun map(vararg s: StepState) = s.associateBy { it.ref }
    private fun entry(id: Long, start: Long, plan: String? = null, act: Long = 1L) = Entry(id, act, start, plan = plan)
    private val clock = { ms: Long, _: String -> ((ms - t0) / m).toString() }

    private fun offer(at: Long, states: Map<String, StepState> = emptyMap(), latest: Entry? = null, undo: PlanSteps.Undo? = null, hushed: String? = null, plans: List<Plan> = listOf(plan)) =
        PlanSteps.offer(plans, states, latest, undo, hushed, t0 + at * m, clock)

    // --- Records ---

    private fun planRec(vararg over: Pair<String, Any?>): Map<String, Any?> = mapOf<String, Any?>(
        "k" to "plan", "id" to "backplan:p:p1", "name" to "Trip", "tz" to "America/New_York", "deadline" to 500L, "state" to "active",
        "steps" to listOf(
            mapOf("key" to "s2", "title" to "Drive", "start" to 200L, "end" to 300L, "kind" to "leg", "who" to listOf("me", "mom")),
            mapOf("key" to "s1", "title" to " Pack\nbags ", "start" to 100L, "end" to 200L, "kind" to "task", "who" to listOf("me")),
            mapOf("key" to "s1", "title" to "Twice", "start" to 1L, "end" to 2L),
            mapOf("title" to "No key", "start" to 1L, "end" to 2L),
            mapOf("key" to "bad", "title" to "Backwards", "start" to 5L, "end" to 2L),
            "not a step",
        ),
    ) + over

    @Test
    fun aPlanRecordIsReadAndNonsenseLeftOut() {
        val p = PlanSteps.plan(planRec())!!
        assertEquals("p1", p.id)
        assertEquals(listOf("s1", "s2"), p.steps.map { it.key })
        assertEquals("Pack bags", p.steps[0].title)
        assertEquals(listOf("me", "mom"), p.steps[1].who)
        assertTrue(p.active)
        assertFalse(PlanSteps.plan(planRec("state" to "closed"))!!.active)
        assertNull(PlanSteps.plan(planRec("id" to "ph-aaaaaa:e:1")))
        assertNull(PlanSteps.plan(planRec("deadline" to null)))
        assertEquals(emptyList<PlanStep>(), PlanSteps.plan(planRec("steps" to null))!!.steps)
    }

    @Test
    fun aPlanSurvivesTheHubsJson() {
        @Suppress("UNCHECKED_CAST") val back = Json.parse(HubJson.write(planRec())) as Map<String, Any?>
        assertEquals(PlanSteps.plan(planRec()), PlanSteps.plan(back))
    }

    @Test
    fun aStepRecordGoesOutAndComesBack() {
        val s = StepState("p1", "s1", StepStatus.DONE, 10L, 20L, 812L)
        val rec = HubRecords.step(s, "ph-aaaaaa:e:812")
        assertEquals("backplan:s:p1/s1", rec["id"])
        assertEquals(setOf("k", "id", "plan", "step", "status", "started", "ended", "entry"), rec.keys)
        assertEquals("step", HubRecords.kindOf(HubRecords.letterOf("step")!!))
        assertEquals("plan", HubRecords.kindOf(HubRecords.letterOf("plan")!!))
        @Suppress("UNCHECKED_CAST") val back = Json.parse(HubJson.write(rec)) as Map<String, Any?>
        val got = PlanSteps.state(back) { g -> if (g == "ph-aaaaaa:e:812") 812L else null }!!
        assertEquals(s.copy(entryGid = "ph-aaaaaa:e:812"), got)
        // An entry this phone doesn't have: only its global id is kept.
        assertNull(PlanSteps.state(back) { null }!!.entryId)
        assertNull(PlanSteps.state(back + ("status" to "later")) { null })
        assertNull(PlanSteps.state(back + ("step" to "s2")) { null })
    }

    @Test
    fun onlyEntriesForAStepCarryPlan() {
        val plain = HubRecords.entry("ph-aaaaaa:e:1", 5L, "idle", emptyList(), null, null, emptyList())
        assertFalse(plain.containsKey("plan"))
        assertEquals(plain, HubRecords.entry("ph-aaaaaa:e:1", 5L, "idle", emptyList(), null, null, emptyList(), plan = ""))
        val made = HubRecords.entry("ph-aaaaaa:e:1", 5L, "idle", emptyList(), null, null, emptyList(), plan = "p1/s1")
        assertEquals(plain + ("plan" to "p1/s1"), made)
        assertFalse(HubRecords.hash(plain) == HubRecords.hash(made))
    }

    @Test
    fun anEntryComingBackWithoutPlanKeepsIt() {
        assertEquals("p1/a", PlanSteps.entryPlan(mapOf("k" to "entry"), "p1/a"))
        assertEquals("p1/b", PlanSteps.entryPlan(mapOf("plan" to "p1/b"), "p1/a"))
        assertNull(PlanSteps.entryPlan(mapOf("plan" to null), "p1/a"))
        assertNull(PlanSteps.entryPlan(mapOf("k" to "entry"), null))
    }

    // --- What's offered ---

    @Test
    fun theCurrentStepIsOffered() {
        val o = offer(10)!!
        assertEquals("p1/a", o.ref)
        assertEquals("Do a, until 30", o.line)
        assertEquals(PlanSteps.Phase.CURRENT, o.phase)
        assertEquals(listOf("Doing it", "Something else", "Skip"), o.buttons.map { it.label })
        assertTrue(o.buttons.first().main)
        assertEquals(PlanSteps.Phase.NEXT, offer(-1)!!.phase)
        assertNull(offer(10, plans = emptyList()))
    }

    @Test
    fun aLateStepIsDueUntilTheNextOneStarts() {
        // Nothing of his is on during the buffer and the other person's step: b is late.
        val o = offer(65)!!
        assertEquals("p1/b", o.ref)
        assertEquals("Do b, due 60", o.line)
        assertEquals(PlanSteps.Phase.LATE, o.phase)
        assertEquals("p1/b", offer(75)!!.ref)
        assertEquals("p1/c", offer(85)!!.ref)
        assertEquals("Do c, due 100", offer(110)!!.line)
    }

    @Test
    fun buffersAndOtherPeoplesStepsAreNeverOffered() {
        val states = map(st("a", StepStatus.DONE), st("b", StepStatus.DONE))
        assertEquals("p1/c", offer(65, states)!!.ref)
        assertEquals("p1/c", offer(75, states)!!.ref)
        assertEquals("c", PlanSteps.next(plan, "b", states)!!.key)
    }

    @Test
    fun aStepBeforeOneAlreadyWorkedOnIsOver() {
        assertEquals("p1/c", offer(70, map(st("b", StepStatus.DONE)))!!.ref)
        // Skipping a later one doesn't say the earlier one is over.
        assertEquals("p1/a", offer(65, map(st("b", StepStatus.SKIPPED)))!!.ref)
    }

    @Test
    fun aPlanIsStaleTwelveHoursAfterItsDeadlineAndAClosedOneIsNotOffered() {
        assertNotNull(offer(2 * 60 + 12 * 60 - 1))
        assertNull(offer(2 * 60 + 12 * 60))
        assertNull(offer(10, plans = listOf(plan.copy(active = false))))
        // Nor a step being done in a stale plan.
        val doing = map(st("a", StepStatus.DOING, t0, 7))
        assertNull(offer(2 * 60 + 12 * 60, doing, entry(7, t0, "p1/a")))
    }

    @Test
    fun whileDoingItOffersDoneAndTheNextStep() {
        val o = offer(20, map(st("a", StepStatus.DOING, t0 + 5 * m, 7)), entry(7, t0 + 5 * m, "p1/a"))!!
        assertEquals(PlanSteps.Phase.DOING, o.phase)
        assertEquals(listOf("Done", "Next: Do b"), o.buttons.map { it.label })
        assertEquals("p1/b", o.buttons[1].ref)
        // Late, it's still what's being done, though b's time has come.
        assertEquals("Do a, due 30", offer(40, map(st("a", StepStatus.DOING, t0 + 5 * m, 7)), entry(7, t0 + 5 * m, "p1/a"))!!.line)
    }

    @Test
    fun aSwitchOnADeviceThatDoesntKnowPlansShowsAsPaused() {
        val doing = st("a", StepStatus.DOING, t0 + 5 * m, 7)
        assertTrue(PlanSteps.onIt(doing, entry(7, t0 + 5 * m, "p1/a")))
        assertFalse(PlanSteps.onIt(doing, entry(8, t0 + 9 * m)))
        val o = offer(20, map(doing), entry(8, t0 + 9 * m))!!
        assertEquals(PlanSteps.Phase.PAUSED, o.phase)
        assertEquals(listOf("Resume", "Done", "Skip"), o.buttons.map { it.label })
        // Started in Backplan (no entry): it's being done, whatever was logged before that.
        val there = doing.copy(entryId = null)
        assertTrue(PlanSteps.onIt(there, entry(3, t0)))
        assertFalse(PlanSteps.onIt(there, entry(8, t0 + 9 * m)))
        assertTrue(PlanSteps.onIt(there, null))
        // Its entry was deleted: what was on before runs on, and the step waits.
        assertFalse(PlanSteps.onIt(doing, entry(3, t0)))
    }

    @Test
    fun somethingElseHidesItUntilItsLate() {
        val key = offer(10)!!.hushKey
        assertNull(offer(10, hushed = key))
        assertEquals("p1/b", offer(35, hushed = key)!!.ref)
        val b = offer(35)!!.hushKey
        assertNull(offer(59, hushed = b))
        assertEquals(PlanSteps.Phase.LATE, offer(65, hushed = b)!!.phase)
    }

    @Test
    fun withNothingDueTheNextStepCanBeStartedEarly() {
        val o = offer(-240)!!
        assertEquals("p1/a", o.ref)
        assertEquals("Next: Do a, at 0", o.line)
        assertEquals(PlanSteps.Phase.NEXT, o.phase)
        assertEquals(listOf("Start now", "Not yet", "Skip"), o.buttons.map { it.label })
        assertNull(offer(-12 * 60 - 1))
        // Working ahead: the first two are done long before their time.
        val ahead = map(st("a", StepStatus.DONE), st("b", StepStatus.DONE))
        assertEquals("p1/c", offer(-200, ahead)!!.ref)
        // "Not yet" hides it until it's due.
        assertNull(offer(-240, hushed = o.hushKey))
        assertEquals(PlanSteps.Phase.CURRENT, offer(1, hushed = o.hushKey)!!.phase)
        // Something due comes before what's next.
        assertEquals("p1/a", offer(10)!!.ref)
        // All done: nothing.
        assertNull(offer(-200, map(st("a", StepStatus.DONE), st("b", StepStatus.DONE), st("c", StepStatus.DONE))))
        assertEquals("Planned step", PlanSteps.generic(o, "Planned step")!!.line)
    }

    @Test
    fun boundariesAreHisStepsAndTheStaleLimit() {
        assertEquals(t0 - 12 * h, PlanSteps.nextBoundary(listOf(plan), t0 - 13 * h))
        assertEquals(t0, PlanSteps.nextBoundary(listOf(plan), t0 - 1))
        assertEquals(t0 + 60 * m, PlanSteps.nextBoundary(listOf(plan), t0 + 30 * m))
        assertEquals(t0 + 80 * m, PlanSteps.nextBoundary(listOf(plan), t0 + 60 * m))
        assertEquals(t0 + 14 * h, PlanSteps.nextBoundary(listOf(plan), t0 + 100 * m))
        assertNull(PlanSteps.nextBoundary(listOf(plan), t0 + 14 * h))
    }

    // --- What taps write ---

    @Test
    fun startingALaterStepFinishesTheOneBefore() {
        val now = t0 + 32 * m
        val out = PlanSteps.start(listOf(plan), map(st("a", StepStatus.DOING, t0, 7)), "p1/b", now)
        assertEquals(listOf("p1/a", "p1/b"), out.map { it.ref })
        assertEquals(StepStatus.DONE, out[0].status)
        assertEquals(now, out[0].ended)
        assertEquals(t0, out[0].started)
        assertEquals(StepStatus.DOING, out[1].status)
        assertEquals(now, out[1].started)
        // A paused one before it too; a skipped or unmarked one stays.
        assertEquals(StepStatus.DONE, PlanSteps.start(listOf(plan), map(st("a", StepStatus.PAUSED, t0)), "p1/b", now)[0].status)
        assertEquals(1, PlanSteps.start(listOf(plan), map(st("a", StepStatus.SKIPPED)), "p1/b", now).size)
        assertEquals(1, PlanSteps.start(listOf(plan), emptyMap(), "p1/b", now).size)
        assertEquals(emptyList<StepState>(), PlanSteps.start(listOf(plan), emptyMap(), "p1/gone", now))
    }

    @Test
    fun onlyOneStepIsBeingDoneAcrossPlans() {
        val other = plan.copy(id = "p2")
        val states = map(st("a", StepStatus.DOING, t0, plan = "p2"), st("b", StepStatus.PAUSED, t0, plan = "p2"))
        val out = PlanSteps.start(listOf(plan, other), states, "p1/a", t0 + m)
        assertEquals(mapOf("p2/a" to StepStatus.PAUSED, "p1/a" to StepStatus.DOING), out.associate { it.ref to it.status })
        // Going back to an earlier step pauses the later one, never finishes it.
        val back = PlanSteps.start(listOf(plan), map(st("b", StepStatus.DOING, t0)), "p1/a", t0 + m)
        assertEquals(StepStatus.PAUSED, back.first { it.step == "b" }.status)
    }

    @Test
    fun pauseAndResumeKeepWhenItStarted() {
        val states = map(st("a", StepStatus.DOING, t0, 7))
        assertEquals(emptyList<StepState>(), PlanSteps.pauses(states, "p1/a"))
        val paused = PlanSteps.pauses(states, null).single()
        assertEquals(StepStatus.PAUSED, paused.status)
        assertEquals(t0, paused.started)
        assertNull(paused.ended)
        val resumed = PlanSteps.start(listOf(plan), map(paused), "p1/a", t0 + 9 * m).single()
        assertEquals(StepStatus.DOING, resumed.status)
        assertEquals(t0, resumed.started)
        // Doing one again that was done starts it afresh.
        val again = PlanSteps.start(listOf(plan), map(st("a", StepStatus.DONE, t0)), "p1/a", t0 + 9 * m).single()
        assertEquals(t0 + 9 * m, again.started)
    }

    @Test
    fun doneAndSkipHappenOnce() {
        val d = PlanSteps.done(listOf(plan), map(st("a", StepStatus.DOING, t0, 7)), "p1/a", t0 + m)!!
        assertEquals(StepStatus.DONE, d.status)
        assertEquals(t0 + m, d.ended)
        assertEquals(7L, d.entryId)
        assertNull(PlanSteps.done(listOf(plan), map(d), "p1/a", t0 + 2 * m))
        assertNull(PlanSteps.skip(listOf(plan), map(d), "p1/a", t0 + 2 * m))
        assertEquals(StepStatus.SKIPPED, PlanSteps.skip(listOf(plan), emptyMap(), "p1/a", t0)!!.status)
    }

    // --- Undo ---

    private fun undo(did: PlanSteps.Tap, ref: String, at: Long, entry: Long?, vararg c: PlanSteps.Change) = PlanSteps.Undo(did, ref, at, entry, setOf(3L), c.toList())

    @Test
    fun undoPutsBothRecordsBack() {
        val a = st("a", StepStatus.DOING, t0, 7)
        val now = t0 + 32 * m
        val wrote = PlanSteps.start(listOf(plan), map(a), "p1/b", now)
        val u = undo(PlanSteps.Tap.DO, "p1/b", now, 8, PlanSteps.Change(a, wrote[0]), PlanSteps.Change(null, wrote[1]))
        val back = PlanSteps.undone(u, wrote.associateBy { it.ref })
        assertEquals(listOf(a, StepState("p1", "b", StepStatus.TODO)), back)
        // One changed since (another device finished it) stays as it is.
        val changed = wrote.associateBy { it.ref } + ("p1/b" to wrote[1].copy(status = StepStatus.DONE))
        assertEquals(listOf(a), PlanSteps.undone(u, changed))
        assertEquals(u, PlanSteps.Undo.decode(u.encode()))
        assertNull(PlanSteps.Undo.decode(null))
        assertNull(PlanSteps.Undo.decode("nonsense"))
    }

    @Test
    fun undoIsForAMinuteAndOnlyWhileNothingElseStarted() {
        val u = undo(PlanSteps.Tap.DO, "p1/a", t0, 8)
        assertTrue(PlanSteps.undoLive(u, entry(8, t0, "p1/a"), t0 + 59_000))
        assertFalse(PlanSteps.undoLive(u, entry(8, t0, "p1/a"), t0 + 60_000))
        assertFalse(PlanSteps.undoLive(u, entry(9, t0 + 5_000), t0 + 10_000))
        val skip = undo(PlanSteps.Tap.SKIP, "p1/a", t0 + 5_000, null)
        assertTrue(PlanSteps.undoLive(skip, entry(3, t0), t0 + 10_000))
        assertFalse(PlanSteps.undoLive(skip, entry(3, t0 + 7_000), t0 + 10_000))
    }

    @Test
    fun rightAfterDoneTheNextStepAndUndoAreThere() {
        val done = st("a", StepStatus.DONE, t0, 7).copy(ended = t0 + 20 * m)
        val u = undo(PlanSteps.Tap.DONE, "p1/a", t0 + 20 * m, 9, PlanSteps.Change(st("a", StepStatus.DOING, t0, 7), done))
        val idle = entry(9, t0 + 20 * m, act = IDLE)
        val o = PlanSteps.offer(listOf(plan), map(done), idle, u, null, t0 + 20 * m + 5_000, clock)!!
        assertEquals(PlanSteps.Phase.FINISHED, o.phase)
        assertEquals("✓ Do a", o.line)
        assertEquals(listOf("Next: Do b", "Undo"), o.buttons.map { it.label })
        // A minute later there's nothing to do until b's time.
        assertEquals(PlanSteps.Phase.NEXT, offer(25, map(done), idle, u)!!.phase)
        // Skipped with nothing else due: what's next, and Undo.
        val skipped = st("a", StepStatus.SKIPPED)
        val us = undo(PlanSteps.Tap.SKIP, "p1/a", t0 + 20 * m, null, PlanSteps.Change(null, skipped))
        val os = PlanSteps.offer(listOf(plan), map(skipped), null, us, null, t0 + 20 * m + 5_000, clock)!!
        assertEquals(listOf("Start now", "Undo", "Skip"), os.buttons.map { it.label })
        // The last step skipped, with nothing after it: Undo alone.
        val last = Plan("p1", "Trip", "America/New_York", t0 + 2 * h, true, listOf(step("a", 0, 30)))
        val ol = PlanSteps.offer(listOf(last), map(skipped), null, us, null, t0 + 20 * m + 5_000, clock)!!
        assertEquals(listOf("Undo"), ol.buttons.map { it.label })
    }

    // --- The entry it makes ---

    private fun act(id: Long, name: String, archived: Boolean = false) = Act(id, name, "", 0, id.toInt(), true, "", archived)

    @Test
    fun theActivityComesFromTheTitleThenTheKind() {
        val acts = listOf(act(1, "Work"), act(2, "Chores"), act(3, "Commute"))
        assertEquals(1L, PlanSteps.activity(step("a", 0, 1), acts, 1L))
        assertEquals(2L, PlanSteps.activity(step("a", 0, 1), acts, null))
        assertEquals(2L, PlanSteps.activity(step("a", 0, 1, "checklist"), acts, null))
        assertEquals(3L, PlanSteps.activity(step("a", 0, 1, "leg"), acts, null))
        assertEquals(2L, PlanSteps.activity(step("a", 0, 1, "leg"), listOf(act(2, "Chores"), act(3, "Commute", archived = true)), null))
        assertNull(PlanSteps.activity(step("a", 0, 1, "wait"), acts, null))
        assertNull(PlanSteps.activity(step("a", 0, 1), listOf(act(1, "Work")), null))
    }

    @Test
    fun theMomLaneIsTheExistingPersonAndNeverANewOne() {
        fun l(id: Long, title: String, kind: String = LinkKind.PERSON, aliases: List<String> = emptyList(), uses: Int = 0, archived: Boolean = false) =
            LinkEntry(id, title, kind, aliases, uses, archived)
        val with = step("a", 0, 1, who = listOf("me", "mom"))
        assertEquals(2L, PlanSteps.momLink(with, listOf(l(1, "Sam"), l(2, " MOM "))))
        assertEquals(4L, PlanSteps.momLink(with, listOf(l(3, "Momma"), l(4, "Mom"))))
        assertEquals(3L, PlanSteps.momLink(with, listOf(l(3, "Momma"), l(5, "Robin", aliases = listOf("Mom")))))
        assertEquals(5L, PlanSteps.momLink(with, listOf(l(5, "Robin", aliases = listOf("momma")), l(6, "Mom", LinkKind.PLACE))))
        assertEquals(8L, PlanSteps.momLink(with, listOf(l(7, "Mom", uses = 1), l(8, "Mom", uses = 9))))
        assertNull(PlanSteps.momLink(with, listOf(l(2, "Mom", archived = true), l(1, "Sam"))))
        assertNull(PlanSteps.momLink(step("a", 0, 1), listOf(l(2, "Mom"))))
    }

    // --- The recap, the calendar, words ---

    @Test
    fun theRecapListsWhatNobodyMarked() {
        fun got(at: Long, states: Map<String, StepState> = emptyMap(), latest: Entry? = null, p: Plan = plan) =
            PlanSteps.unmarked(listOf(p), states, latest, t0 - h, t0 + 23 * h, t0 + at * m).map { it.second.key }
        assertEquals(listOf("a", "b", "c"), got(200))
        assertEquals(listOf("a"), got(45))
        assertEquals(listOf("c"), got(200, map(st("a", StepStatus.DONE), st("b", StepStatus.SKIPPED))))
        // Paused counts as not marked; the one being done doesn't.
        assertEquals(listOf("a", "c"), got(200, map(st("a", StepStatus.PAUSED), st("b", StepStatus.DOING, t0)), entry(7, t0, "p1/b")))
        // Stale is still that day's; closed isn't asked about.
        assertEquals(listOf("a", "b", "c"), got(15 * 60))
        assertEquals(emptyList<String>(), got(200, p = plan.copy(active = false)))
        assertEquals(emptyList<Any>(), PlanSteps.unmarked(listOf(plan), emptyMap(), null, t0 + 5 * h, t0 + 9 * h, t0 + 9 * h))
    }

    @Test
    fun aLivePlansCalendarEventsAreNotSuggestedTwice() {
        assertEquals("p1", PlanSteps.tagOf("Leave the house\n[backplan:p1]"))
        assertNull(PlanSteps.tagOf("no tag"))
        assertNull(PlanSteps.tagOf(null))
        val mine = PlannedEvent("Pack", 1, t0, t0 + h, plan = "p1")
        val other = PlannedEvent("Standup", 1, t0, t0 + h)
        val old = PlannedEvent("Old", 1, t0, t0 + h, plan = "p0")
        assertEquals(listOf(other, old), PlanSteps.forNudge(listOf(mine, other, old), listOf(plan), t0))
        assertEquals(listOf(mine, other, old), PlanSteps.forNudge(listOf(mine, other, old), listOf(plan.copy(active = false)), t0))
    }

    @Test
    fun timesAreInThePlansZone() {
        val la = TimeZone.getTimeZone("America/Los_Angeles")
        // 2026-12-21 5:20pm in Los Angeles.
        val ms = 1_797_902_400_000L
        assertEquals("5:20", PlanSteps.clock(ms, "America/Los_Angeles", false, la))
        assertEquals("17:20", PlanSteps.clock(ms, "America/Los_Angeles", true, la))
        assertEquals("8:20 EST", PlanSteps.clock(ms, "America/New_York", false, la))
        assertEquals("5:20", PlanSteps.clock(ms, "", false, la))
        assertEquals("5:20", PlanSteps.clock(ms, "Not/AZone", false, la))
    }

    @Test
    fun aRestoreTakesPlansAndStepsInLast() {
        val recs = listOf(
            mapOf("k" to "step", "id" to "backplan:s:p1/a", "v" to 2L, "dev" to "ph-bbbbbb"),
            mapOf("k" to "plan", "id" to "backplan:p:p1", "v" to 1L, "dev" to "bp-cccccc"),
            mapOf("k" to "entry", "id" to "ph-aaaaaa:e:1", "v" to 1L, "dev" to "ph-aaaaaa", "start" to 1L),
        )
        assertEquals(listOf("entry", "plan", "step"), HubRestore.order(recs, "ph-aaaaaa").map { it["k"] })
        // They're nobody's install.
        assertEquals(listOf("ph-aaaaaa"), HubRestore.devices(recs, "ph-dddddd").map { it.dev })
    }

    @Test fun aStepSentAgainKeepsItsVersion() {
        assertEquals(500L, PlanSteps.sendVersion(500, 100, 1))
        assertEquals(601L, PlanSteps.sendVersion(500, 600, 2)) // another clock was ahead
        assertEquals(100L, PlanSteps.sendVersion(500, 100, -1)) // the hub was forgotten: nothing new was marked
    }
}
