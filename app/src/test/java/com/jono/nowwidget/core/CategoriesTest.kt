package com.jono.nowwidget.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class CategoriesTest {
    private val utc = TimeZone.getTimeZone("UTC")

    // Activities: Bike 1, Swim 2, Run 3, Train 4, Drive 5, Exercise 10 (no button), Commute 11, Body 20, Work 30.
    private val bike = 1L
    private val swim = 2L
    private val run = 3L
    private val train = 4L
    private val drive = 5L
    private val exercise = 10L
    private val commute = 11L
    private val body = 20L
    private val work = 30L

    private val graph: Map<Long, Set<Long>> = mapOf(
        bike to setOf(exercise),
        swim to setOf(exercise),
        run to setOf(exercise),
        train to setOf(commute),
        drive to setOf(commute),
        exercise to setOf(body),
    )

    private val m = 60_000L
    private fun p(from: Long, to: Long, vararg acts: Long) = Categories.Piece(from * m, to * m, acts.toList())

    @Test
    fun ancestorsFollowEveryStepAndSurviveALoop() {
        assertEquals(setOf(exercise, body), Categories.ancestors(bike, graph))
        assertEquals(setOf(body), Categories.ancestors(exercise, graph))
        assertEquals(emptySet<Long>(), Categories.ancestors(work, graph))
        // A loop that somehow got in (from an old build) never hangs.
        val loop = mapOf(1L to setOf(2L), 2L to setOf(3L), 3L to setOf(1L))
        assertEquals(setOf(2L, 3L), Categories.ancestors(1L, loop))
        assertEquals(setOf(2L, 3L), Categories.descendants(1L, loop))
    }

    @Test
    fun descendantsAreEverythingThatCountsToward() {
        assertEquals(setOf(bike, swim, run, exercise), Categories.descendants(body, graph))
        assertEquals(setOf(bike, swim, run), Categories.descendants(exercise, graph))
        assertEquals(emptySet<Long>(), Categories.descendants(bike, graph))
    }

    @Test
    fun loopsAreRefused() {
        assertTrue("itself", Categories.wouldCycle(bike, bike, graph))
        assertTrue("Body → Bike would loop through Exercise", Categories.wouldCycle(body, bike, graph))
        assertTrue(Categories.wouldCycle(exercise, bike, graph))
        assertFalse("Bike → Commute too is fine", Categories.wouldCycle(bike, commute, graph))
        assertFalse("Commute → Body is fine", Categories.wouldCycle(commute, body, graph))
    }

    @Test
    fun allowedKeepsOrderAndDropsOnlyTheLoopingOnes() {
        assertEquals(listOf(exercise, commute), Categories.allowed(bike, listOf(exercise, commute, exercise), graph))
        assertEquals(listOf(commute), Categories.allowed(body, listOf(bike, commute, body, IDLE), graph))
        // Replacing: Exercise's own parent (Body) isn't in the way of giving it another.
        assertEquals(listOf(work), Categories.allowed(exercise, listOf(work), graph))
        // Two new parents that would loop with each other: the first wins.
        val g = mapOf(7L to setOf(8L))
        assertEquals(listOf(9L), Categories.allowed(8L, listOf(9L, 7L), g))
    }

    @Test
    fun editorChoicesLeaveOutItselfAndWhatCountsTowardIt() {
        val all = listOf(bike, swim, run, train, drive, exercise, commute, body, work, IDLE)
        assertEquals(listOf(train, drive, commute, body, work), Categories.choices(exercise, all, graph))
        assertEquals(all - IDLE, Categories.choices(null, all, graph))
    }

    @Test
    fun categoriesAreTheOnesWithChildren() {
        assertEquals(setOf(exercise, commute, body), Categories.withChildren(graph))
    }

    @Test
    fun aPlainBikeCountsForBikeExerciseAndBodyOnly() {
        val t = Categories.totals(listOf(p(0, 30, bike)), graph, 0, 1000 * m)
        assertEquals(mapOf(bike to 30 * m, exercise to 30 * m, body to 30 * m), t)
    }

    @Test
    fun bikePlusCommuteCountsForBoth() {
        val t = Categories.totals(listOf(p(0, 30, bike, commute)), graph, 0, 1000 * m)
        assertEquals(30 * m, t[commute])
        assertEquals(30 * m, t[exercise])
        assertEquals(30 * m, t[bike])
    }

    @Test
    fun overlapsNeverCountTwiceWithinACategory() {
        val pieces = listOf(
            p(0, 60, bike),
            p(30, 90, swim), // overlaps the ride by 30
            p(100, 120, run, swim), // two exercises at once
            p(200, 230, train, drive), // two commutes at once
        )
        val t = Categories.totals(pieces, graph, 0, 1000 * m)
        assertEquals("0–90 and 100–120", 110 * m, t[exercise])
        assertEquals(110 * m, t[body])
        assertEquals(30 * m, t[commute])
        assertEquals(60 * m, t[bike])
        assertEquals(80 * m, t[swim])
    }

    @Test
    fun nestedCategoriesGatherTheirWholeFamily() {
        val g = graph + (work to setOf(body)) // say Work counted toward Body too
        val t = Categories.categoryTotals(listOf(p(0, 10, bike), p(10, 40, work), p(40, 50, exercise)), g, 0, 1000 * m)
        assertEquals(50 * m, t[body])
        assertEquals("Exercise itself counts toward Exercise", 20 * m, t[exercise])
        assertNull("Work has no children here", t[work])
    }

    @Test
    fun archivedParentsStillCount() {
        // Archiving keeps rows, so an archived Exercise still has its children's time, and passes it up.
        val t = Categories.categoryTotals(listOf(p(0, 45, run)), graph, 0, 1000 * m)
        assertEquals(45 * m, t[exercise])
        assertEquals(45 * m, t[body])
    }

    @Test
    fun idleNeverCounts() {
        val g = graph + (IDLE to setOf(exercise))
        val t = Categories.totals(listOf(p(0, 60, IDLE), p(60, 70, IDLE, bike)), g, 0, 1000 * m)
        assertEquals(10 * m, t[exercise])
        assertNull(t[IDLE])
        val idleEntry = Span(Entry(1, IDLE, 0, extras = setOf(bike)), 0, 60 * m)
        assertEquals(emptyMap<Long, Long>(), Categories.spanTotals(listOf(idleEntry), graph, 0, 1000 * m))
    }

    @Test
    fun spansUseThePrimaryAndTheExtras() {
        val s = Span(Entry(1, bike, 0, extras = setOf(commute)), 0, 20 * m)
        val t = Categories.spanTotals(listOf(s), graph, 0, 1000 * m, only = setOf(commute, exercise))
        assertEquals(mapOf(commute to 20 * m, exercise to 20 * m), t)
    }

    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int = 0): Long =
        Calendar.getInstance(utc).apply { clear(); set(y, mo - 1, d, h, mi, 0) }.timeInMillis

    @Test
    fun diaryDaysSplitAt4am() {
        val day1 = DiaryDay.startOf(2026, 12, 1, utc)
        val day2 = DiaryDay.add(day1, 1, utc)
        // A night swim 3am–5am on Dec 2: the first hour is Dec 1's diary day, the second Dec 2's.
        val pieces = listOf(Categories.Piece(at(2026, 12, 2, 3), at(2026, 12, 2, 5), listOf(swim)))
        val days = Categories.byDay(pieces, graph, listOf(day1, day2), utc)
        assertEquals(60 * m, days.getValue(day1)[exercise])
        assertEquals(60 * m, days.getValue(day2)[exercise])
        assertEquals(60 * m, days.getValue(day2)[body])
    }

    @Test
    fun theNoteLineIsMostTimeFirstAndLeavesOutLessThanAMinute() {
        val names = mapOf(exercise to "Exercise", commute to "Commute", body to "Body")
        assertEquals("Exercise 1h 20m · Commute 45m",
            Categories.line(mapOf(commute to 45 * m, exercise to 80 * m, body to 30_000L), names::get))
        assertEquals("ties by name", "Body 1h · Exercise 1h", Categories.line(mapOf(exercise to 60 * m, body to 60 * m), names::get))
        assertNull(Categories.line(emptyMap(), names::get))
        assertNull("unknown ids are left out", Categories.line(mapOf(99L to 60 * m), names::get))
        // Archived categories and the Move activity are hidden; their time still went to their parents.
        assertEquals("Body 1h 20m", Categories.line(mapOf(exercise to 80 * m, body to 80 * m, commute to 45 * m), names::get, hide = setOf(exercise, commute)))
    }

    @Test
    fun weeksStartMondayAndMonthsOnThe1stAt4am() {
        // Sat Dec 5 2026, 10am: the week began Mon Nov 30, the month Dec 1.
        val sat = DiaryDay.start(at(2026, 12, 5, 10), utc)
        assertEquals(DiaryDay.startOf(2026, 11, 30, utc), Categories.weekStart(sat, utc))
        assertEquals(DiaryDay.startOf(2026, 12, 1, utc), Categories.monthStart(sat, utc))
        // Monday Dec 7 at 2am still belongs to Sunday Dec 6, so to the week of Nov 30.
        val lateSun = DiaryDay.start(at(2026, 12, 7, 2), utc)
        assertEquals(DiaryDay.startOf(2026, 11, 30, utc), Categories.weekStart(lateSun, utc))
        // From 4am Monday it's a new week.
        val mon = DiaryDay.start(at(2026, 12, 7, 4), utc)
        assertEquals(DiaryDay.startOf(2026, 12, 7, utc), Categories.weekStart(mon, utc))
        // Nov 30 (a Monday) is its own week's start, and in November.
        val nov30 = DiaryDay.startOf(2026, 11, 30, utc)
        assertEquals(nov30, Categories.weekStart(nov30, utc))
        assertEquals(DiaryDay.startOf(2026, 11, 1, utc), Categories.monthStart(nov30, utc))
    }
}
