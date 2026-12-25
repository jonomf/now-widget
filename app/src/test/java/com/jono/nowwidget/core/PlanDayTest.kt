package com.jono.nowwidget.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

/** Closing the day: planned against actual, by the rules of Backplan's actuals.ts. Invented data only. */
class PlanDayTest {
    private val la = TimeZone.getTimeZone("America/Los_Angeles")
    private val m = 60_000L

    /** Dec [d], 2026 at [h]:[min] in [tz]. */
    private fun t(d: Int, h: Int, min: Int = 0, tz: TimeZone = la): Long = Calendar.getInstance(tz).apply {
        clear()
        set(2026, Calendar.DECEMBER, d, h, min, 0)
    }.timeInMillis

    private fun step(key: String, from: Long, to: Long, kind: String = "task", who: List<String> = listOf("me")) =
        PlanStep(key, "Step $key", from, to, kind, who)

    private fun plan(vararg steps: PlanStep, id: String = "p1", active: Boolean = true, tz: String = "America/Los_Angeles") =
        Plan(id, "Errands", tz, steps.maxOf { it.end }, active, steps.toList())

    private fun st(key: String, status: String, started: Long? = null, ended: Long? = null, entry: Long? = null, plan: String = "p1") =
        StepState(plan, key, status, started, ended, entry)

    private fun map(vararg s: StepState) = s.associateBy { it.ref }
    private val none: (StepState) -> Long? = { null }

    private fun went(p: Plan, states: Map<String, StepState>, now: Long, entryStart: (StepState) -> Long? = none, latest: Entry? = null) =
        PlanDay.howItWent(p, states, entryStart, latest, now)

    @Test
    fun plannedAgainstActualLikeActualsTs() {
        val p = plan(step("a", t(20, 9), t(20, 9, 30)), step("b", t(20, 9, 30), t(20, 10)), step("c", t(20, 10), t(20, 10, 15)))
        val states = map(
            st("a", StepStatus.DONE, started = t(20, 9, 5), ended = t(20, 9, 47), entry = 7L),
            st("b", StepStatus.SKIPPED, ended = t(20, 9, 50)),
        )
        // The entry the step was logged as knows best when it started.
        val out = went(p, states, t(20, 12), entryStart = { if (it.entryId == 7L) t(20, 9, 11) else null })
        assertEquals(listOf("a", "b", "c"), out.map { it.key })
        val a = out[0]
        assertEquals(PlanDay.Went.DONE, a.went)
        assertEquals(30, a.plannedMin)
        assertEquals(t(20, 9, 11), a.start)
        assertEquals(36, a.actualMin)
        assertEquals(6, a.diffMin)
        assertEquals(11, a.startDiffMin)
        // Skipped: no end, so no length and no difference.
        assertEquals(PlanDay.Went.SKIPPED, out[1].went)
        assertNull(out[1].end)
        assertNull(out[1].actualMin)
        assertNull(out[1].diffMin)
        // Never started, its time is over: unmarked, never assumed done.
        assertEquals(PlanDay.Went.UNMARKED, out[2].went)
        assertNull(out[2].start)
        assertTrue(out[2].went.open)
    }

    @Test
    fun actualStartFallsBackToTheRecordsStarted() {
        val p = plan(step("a", t(20, 9), t(20, 9, 30)))
        val out = went(p, map(st("a", StepStatus.DONE, started = t(20, 9, 2), ended = t(20, 9, 32))), t(20, 12))
        assertEquals(t(20, 9, 2), out[0].start)
        assertEquals(30, out[0].actualMin)
        assertEquals(0, out[0].diffMin)
        // Ended before it started (a clock or a bad record): no length.
        val odd = went(p, map(st("a", StepStatus.DONE, started = t(20, 9, 40), ended = t(20, 9, 32))), t(20, 12))
        assertNull(odd[0].actualMin)
        // Rounded to the nearest minute, half up, as Math.round does in JavaScript.
        val half = went(p, map(st("a", StepStatus.DONE, started = t(20, 9), ended = t(20, 9, 10) + 30_000L)), t(20, 12))
        assertEquals(11, half[0].actualMin)
    }

    @Test
    fun stepsNotYetDueOrNotMineAreLeftOutUnlessMarked() {
        val p = plan(
            step("a", t(20, 9), t(20, 9, 30)), step("x", t(20, 9, 30), t(20, 9, 40), kind = "buffer"),
            step("w", t(20, 9, 40), t(20, 10), who = listOf("sam")), step("later", t(20, 18), t(20, 19)),
        )
        assertEquals(listOf("a"), went(p, emptyMap(), t(20, 12)).map { it.key })
        // A todo record (an undone tap) is the same as none.
        assertEquals(listOf("a"), went(p, map(st("later", StepStatus.TODO)), t(20, 12)).map { it.key })
        // Marked, it's listed whatever it is and whenever it's due.
        assertEquals(listOf("a", "w", "later"), went(p, map(st("w", StepStatus.DONE, ended = t(20, 10)), st("later", StepStatus.SKIPPED)), t(20, 12)).map { it.key })
    }

    @Test
    fun underWayOnlyWhileItsOnAndPausedStillNeedsAMark() {
        val p = plan(step("a", t(20, 9), t(20, 9, 30)))
        val doing = map(st("a", StepStatus.DOING, started = t(20, 9), entry = 5L))
        val its = Entry(5L, 1L, t(20, 9), plan = "p1/a")
        val other = Entry(6L, 2L, t(20, 9, 20))
        assertEquals(PlanDay.Went.DOING, went(p, doing, t(20, 9, 25), latest = its)[0].went)
        assertFalse(PlanDay.Went.DOING.open)
        assertEquals(PlanDay.Went.STARTED, went(p, doing, t(20, 9, 25), latest = other)[0].went)
        val paused = went(p, map(st("a", StepStatus.PAUSED, started = t(20, 9))), t(20, 12), latest = other)[0]
        assertEquals(PlanDay.Went.STARTED, paused.went)
        assertEquals(t(20, 9), paused.start)
        assertNull(paused.end)
        assertTrue(paused.went.open)
    }

    @Test
    fun theDayRunsFromFourAmAndAPlanCanCrossMidnight() {
        val p = plan(
            step("eve", t(20, 23, 30), t(21, 0, 15)), step("night", t(21, 0, 15), t(21, 3, 50)), step("morning", t(21, 4), t(21, 4, 30)),
        )
        val now = t(21, 12)
        fun day(d: Int) = PlanDay.ofDay(listOf(p), emptyMap(), none, null, DiaryDay.startOf(2026, 12, d, la), DiaryDay.startOf(2026, 12, d + 1, la), now)
        assertEquals(listOf("eve", "night"), day(20).single().steps.map { it.key })
        assertEquals(listOf("morning"), day(21).single().steps.map { it.key })
        val text = PlanDay.section(day(20), la).joinToString("\n")
        assertTrue(text, text.contains("Step eve · planned 11:30p–12:15a (45m)"))
        assertTrue(text, text.contains("Step night · planned 12:15a–3:50a (3h 35m)"))
    }

    @Test
    fun aPlanThatNeverRanIsLeftOutUnlessItsActive() {
        val closed = plan(step("a", t(20, 9), t(20, 9, 30)), active = false)
        val from = DiaryDay.startOf(2026, 12, 20, la)
        val to = DiaryDay.startOf(2026, 12, 21, la)
        assertTrue(PlanDay.ofDay(listOf(closed), emptyMap(), none, null, from, to, t(20, 12)).isEmpty())
        assertEquals(1, PlanDay.ofDay(listOf(closed), map(st("a", StepStatus.TODO)), none, null, from, to, t(20, 12)).size)
        assertEquals(1, PlanDay.ofDay(listOf(closed.copy(active = true)), emptyMap(), none, null, from, to, t(20, 12)).size)
        // Another plan's records don't count.
        assertTrue(PlanDay.ofDay(listOf(closed), map(st("a", StepStatus.DONE, plan = "p2")), none, null, from, to, t(20, 12)).isEmpty())
    }

    @Test
    fun timesAreThePhonesUnlessThePlansZoneDiffers() {
        val ny = TimeZone.getTimeZone("America/New_York")
        val p = plan(step("a", t(20, 12, tz = ny), t(20, 12, 30, tz = ny)), tz = "America/New_York")
        val day = listOf(PlanDay.PlanWent(p, went(p, emptyMap(), t(20, 23))))
        val east = PlanDay.section(day, la).joinToString("\n")
        assertTrue(east, east.contains("- Errands: 1 unmarked (times in EST)"))
        assertTrue(east, east.contains("planned 12p–12:30p"))
        // In New York, they're the phone's own: no zone said.
        val there = PlanDay.section(day, ny).joinToString("\n")
        assertFalse(there, there.contains("times in"))
        assertTrue(there, there.contains("planned 12p–12:30p"))
        // An unknown zone is never taken for GMT.
        val odd = PlanDay.section(listOf(PlanDay.PlanWent(p.copy(tz = "Mars/Base"), day[0].steps)), la).joinToString("\n")
        assertTrue(odd, odd.contains("planned 9a–9:30a"))
        assertFalse(odd.contains("times in"))
    }

    @Test
    fun theNotesSectionIsListsOnlyWithUnmarkedClearlyShown() {
        val p = Plan("backplan-7f3a", "Dentist trip", "America/Los_Angeles", t(20, 12), true, listOf(
            PlanStep("shower", "Shower", t(20, 9), t(20, 9, 30), "task", listOf("me")),
            PlanStep("drive-2", "Drive to the dentist", t(20, 9, 30), t(20, 9, 55), "leg", listOf("me")),
            PlanStep("snacks", "Pack snacks", t(20, 9, 55), t(20, 10, 5), "task", listOf("me")),
            PlanStep("pharmacy", "Pick up prescription", t(20, 11), t(20, 11, 15), "task", listOf("me")),
        ))
        val states = map(
            st("shower", StepStatus.DONE, started = t(20, 9, 11), ended = t(20, 9, 53), plan = p.id),
            st("drive-2", StepStatus.DONE, started = t(20, 9, 53), ended = t(20, 10, 13), plan = p.id),
            st("snacks", StepStatus.SKIPPED, ended = t(20, 10, 13), plan = p.id),
        )
        val day = PlanDay.ofDay(listOf(p), states, none, null, DiaryDay.startOf(2026, 12, 20, la), DiaryDay.startOf(2026, 12, 21, la), t(20, 21, 30))
        val lines = PlanDay.section(day, la)
        assertEquals(listOf(
            "",
            "## plans",
            "- Dentist trip: 2 done · 1 skipped · 1 unmarked",
            "\t- Shower · planned 9a–9:30a (30m) · actual 9:11a–9:53a (42m) · 12m over · done",
            "\t- Drive to the dentist · planned 9:30a–9:55a (25m) · actual 9:53a–10:13a (20m) · 5m under · done",
            "\t- Pack snacks · planned 9:55a–10:05a (10m) · skipped",
            "\t- Pick up prescription · planned 11a–11:15a (15m) · **unmarked**",
        ), lines)
        // No ids or keys anywhere.
        val text = lines.joinToString("\n")
        listOf(p.id, "drive-2", "pharmacy", "{", "backplan").forEach { assertFalse(it, text.contains(it)) }
        assertEquals(listOf("Pick up prescription"), PlanDay.unmarked(day).map { it.second.title })
    }

    @Test
    fun theDaysNoteHasTheSectionBeforeTotals() {
        val p = plan(step("a", t(20, 9), t(20, 9, 30)))
        val pw = PlanDay.PlanWent(p, went(p, emptyMap(), t(20, 12)))
        val span = DaySpan(1, 1, "Chores", "", "", t(20, 9), t(20, 10))
        val text = ObsidianDay.render(DayData(2026, 12, 20, listOf(span), emptyList(), la, plans = listOf(pw)))
        assertTrue(text.startsWith(ObsidianDay.FIRST_LINE + "\n"))
        assertTrue(text, text.indexOf("## plans") in 1 until text.indexOf("## totals"))
        assertTrue(text, text.contains("\t- Step a · planned 9a–9:30a (30m) · **unmarked**"))
        // Only a plan that day: still written, so the unmarked steps are there to see.
        val only = DayData(2026, 12, 20, emptyList(), emptyList(), la, plans = listOf(pw))
        assertTrue(ObsidianDay.hasContent(only))
        assertEquals(ObsidianDay.FIRST_LINE + "\n\n## plans\n- Errands: 1 unmarked\n\t- Step a · planned 9a–9:30a (30m) · **unmarked**\n", ObsidianDay.render(only))
        // No plans: the note is exactly what it was.
        assertFalse(ObsidianDay.render(DayData(2026, 12, 20, listOf(span), emptyList(), la)).contains("plans"))
    }

    @Test
    fun theWeekHasOneLinePerPlan() {
        val p = plan(step("a", t(19, 22), t(19, 23)), step("b", t(20, 9), t(20, 9, 30)), step("c", t(20, 10), t(20, 10, 30)))
        val q = plan(step("z", t(20, 15), t(20, 15, 20)), id = "p2").copy(name = "Walk")
        val states = map(
            st("a", StepStatus.DONE, started = t(19, 22), ended = t(19, 23, 20)),
            st("b", StepStatus.DONE, started = t(20, 9, 10), ended = t(20, 9, 30)),
            st("z", StepStatus.SKIPPED, plan = "p2"),
        )
        fun day(d: Int) = PlanDay.ofDay(listOf(p, q), states, none, null, DiaryDay.startOf(2026, 12, d, la), DiaryDay.startOf(2026, 12, d + 1, la), t(21, 12))
        fun data(d: Int) = WeekDay(DayData(2026, 12, d, emptyList(), emptyList(), la, plans = day(d)), "2026-12-$d")
        val lines = PlanDay.weekLines(listOf(Triple("Sat", "2026-12-19", day(19)), Triple("Sun", "2026-12-20", day(20))))
        assertEquals(listOf(
            "Sat [[2026-12-19]] Errands: 2 done · 1 unmarked · 10m over in all",
            "Sun [[2026-12-20]] Walk: 1 skipped",
        ), lines)
        val week = WeekNote.render(WeekData(listOf(data(19), data(20))))
        assertTrue(week, week.contains("## plans\n- Sat [[2026-12-19]] Errands: 2 done · 1 unmarked · 10m over in all\n- Sun [[2026-12-20]] Walk: 1 skipped"))
        assertFalse(WeekNote.render(WeekData(listOf(WeekDay(DayData(2026, 12, 19, emptyList(), emptyList(), la), "2026-12-19")))).contains("plans"))
    }

    @Test
    fun theReminderSaysHowManyStepsAreUnmarked() {
        assertEquals("", WriteReminder.hint(null))
        assertEquals("1 step unmarked", WriteReminder.hint(null, 1))
        assertEquals("2 steps unmarked", WriteReminder.hint(DayRecap(0, 1, emptyList(), true, 0, true), 2))
        val gap = RecapRow.Gap(1, 2, null, false)
        assertEquals("2 steps unmarked · 1 gap to fill first", WriteReminder.hint(DayRecap(0, 1, listOf(gap), true, 0, true), 2))
        assertEquals("1 gap to fill first", WriteReminder.hint(DayRecap(0, 1, listOf(gap), true, 0, true)))
    }
}
