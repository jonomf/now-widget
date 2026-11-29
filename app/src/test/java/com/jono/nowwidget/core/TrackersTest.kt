package com.jono.nowwidget.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class TrackersTest {
    private val exercise = Tracker(3, "Exercise", "🏃", TrackerKind.PICK, listOf("🚶 Walk", "🏃 Run", "Other"), "min", 2, false, TrackerPreset.EXERCISE)
    private val woke = Tracker(2, "Woke", "😴", TrackerKind.TIME, emptyList(), "", 1, false, TrackerPreset.WOKE)
    private val weight = Tracker(5, "Weight", "⚖️", TrackerKind.NUMBER, emptyList(), "kg", 3, false)
    private val meds = Tracker(6, "Meds", "💊", TrackerKind.TOGGLE, emptyList(), "", 4, false)
    private val book = Tracker(7, "Reading", "📖", TrackerKind.TEXT, emptyList(), "", 5, false)
    private val swim = Tracker(8, "Sport", "", TrackerKind.PICK, listOf("Swim"), "", 6, false)

    @Test
    fun labelsReadLikeHisDiary() {
        assertEquals("😴 Woke", Trackers.label(woke, "", null))
        assertEquals("🚶 Walk · 30 min", Trackers.label(exercise, "🚶 Walk", 30.0))
        assertEquals("🚶 Walk", Trackers.label(exercise, "🚶 Walk", null))
        assertEquals("🏃 Exercise · Other · 1.5 min", Trackers.label(exercise, "Other", 1.5))
        assertEquals("Sport · Swim", Trackers.label(swim, "Swim", null))
        assertEquals("a stored amount still shows after the unit is gone", "Sport · Swim · 20", Trackers.label(swim, "Swim", 20.0))
        assertEquals("⚖️ Weight · 72.5 kg", Trackers.label(weight, "", 72.5))
        assertEquals("💊 Meds", Trackers.label(meds, "1", null))
        assertEquals("📖 Reading · Dune", Trackers.label(book, "Dune\nPart 1", null).substringBefore(" Part"))
        assertEquals("a removed tracker still reads", "Tracker · Walk · 30", Trackers.label(null, "Walk", 30.0))
    }

    @Test
    fun valuesAndAmountsAreSavedOnlyWhereTheyBelong() {
        assertEquals("1", Trackers.valueFor(meds, "anything"))
        assertEquals("", Trackers.valueFor(woke, "x"))
        assertEquals("", Trackers.valueFor(weight, "x"))
        assertEquals("Dune", Trackers.valueFor(book, "  Dune "))
        assertEquals(30.0, Trackers.amountFor(exercise, 30.0)!!, 0.0)
        assertNull("a pick without a unit has no amount", Trackers.amountFor(swim, 30.0))
        assertNull(Trackers.amountFor(woke, 3.0))
        assertTrue(Trackers.valid(meds, "", null))
        assertTrue(Trackers.valid(woke, "", null))
        assertFalse(Trackers.valid(exercise, "", 30.0))
        assertFalse(Trackers.valid(weight, "", null))
        assertFalse(Trackers.valid(book, "  ", null))
    }

    @Test
    fun anEditKeepsWhatTheKindDoesntUse() {
        assertEquals("🏃 Run" to 20.0, Trackers.edited(exercise, "🚶 Walk", 30.0, "🏃 Run", 20.0))
        assertEquals("a pick with no unit keeps its old amount", "Swim" to 15.0, Trackers.edited(swim, "Old", 15.0, "Swim", null))
        assertEquals("a time keeps its value and amount", "x" to 2.0, Trackers.edited(woke, "x", 2.0, "", null))
        assertEquals("a number keeps its words", "w" to 70.0, Trackers.edited(weight, "w", 72.0, "", 70.0))
        assertEquals("a removed tracker: nothing changes", "Walk" to 30.0, Trackers.edited(null, "Walk", 30.0, "", null))
    }

    @Test
    fun numbersParseAndPrintPlainly() {
        assertEquals(2.5, Trackers.parseAmount(" 2,5 ")!!, 0.0)
        assertNull(Trackers.parseAmount("abc"))
        assertNull(Trackers.parseAmount(""))
        assertNull(Trackers.parseAmount("NaN"))
        assertEquals("30", Trackers.number(30.0))
        assertEquals("0.33", Trackers.number(1.0 / 3))
        assertEquals("72.5 kg", Trackers.amountText(72.5, "kg"))
        assertEquals(0.0, Trackers.step(0.0, -5, min = 0.0), 0.0)
        assertEquals(35.0, Trackers.step(30.0, 5), 0.0)
        assertEquals(5.0, Trackers.step(null, 5), 0.0)
    }

    @Test
    fun optionsAreOnePerLineWithoutRepeats() {
        assertEquals("first spelling wins", listOf("Walk", "run", "Gym"), Trackers.parseOptions(" Walk\n\nrun\r\nRun\nwalk\nGym "))
        assertEquals("Walk\nRun", Trackers.optionsText(listOf("Walk", "Run")))
        assertEquals(listOf("Walk"), Trackers.parseOptions(Trackers.optionsText(listOf("Walk"))))
    }

    @Test
    fun shownIsTheLiveOnesInOrder() {
        val all = listOf(meds, exercise.copy(archived = true), woke, weight.copy(pos = 0, id = 1))
        assertEquals(listOf(1L, 2L, 6L), Trackers.shown(all).map { it.id })
    }

    @Test
    fun aPickedTimeIsNeverInTheFuture() {
        val tz = TimeZone.getTimeZone("America/Los_Angeles")
        val now = DiaryDay.at(DiaryDay.startOf(2026, 11, 26, tz), 8, 0, tz) // 8am
        assertEquals(DiaryDay.at(DiaryDay.startOf(2026, 11, 26, tz), 7, 10, tz), Trackers.pickedTime(now, 7, 10, tz))
        // 11:40pm is last night, not tonight.
        assertEquals(now - (8 * 60 + 20) * 60_000L, Trackers.pickedTime(now, 23, 40, tz))
        assertEquals(listOf(now, now - 900_000L, now - 1_800_000L), Trackers.timeChoices(now).map { it.second })
    }

    // --- Sleep ---

    private val h = 3_600_000L
    private val m = 60_000L
    private val day = 1_000L * h // a diary day's 4am start, as plain arithmetic

    @Test
    fun theSleepActivityIsTheNight() {
        // Slept 11:40p (4h20 before the 4am start) to 7:10a.
        val run = (day - 4 * h - 20 * m) to (day + 3 * h + 10 * m)
        val s = Sleep.forDay(day, listOf(run), emptyList(), emptyList())!!
        assertEquals(run.first, s.bed)
        assertEquals(run.second, s.woke)
        assertTrue(s.fromEntry)
        assertEquals(7 * h + 30 * m, s.ms)
        assertEquals("7h30", Sleep.duration(s.ms!!))
    }

    @Test
    fun readingsCorrectTheRunAndFillInWithoutIt() {
        val run = (day - 5 * h) to (day + 5 * h) // tapped Sleep at 11p, tapped away at 9a
        val woke = day + 3 * h + 10 * m           // but woke 7:10
        val bed = day - 4 * h - 20 * m            // and went to bed 11:40
        val s = Sleep.forDay(day, listOf(run), listOf(bed), listOf(woke))!!
        assertEquals(bed, s.bed)
        assertEquals(woke, s.woke)
        // No Sleep run: the readings alone.
        val r = Sleep.forDay(day, emptyList(), listOf(bed), listOf(woke))!!
        assertEquals(bed, r.bed)
        assertEquals(woke, r.woke)
        assertFalse(r.fromEntry)
        // Only Woke: no length.
        val w = Sleep.forDay(day, emptyList(), emptyList(), listOf(woke))!!
        assertNull(w.bed)
        assertNull(w.ms)
        // A Bed reading from two nights ago isn't this night's.
        assertNull(Sleep.forDay(day, emptyList(), listOf(woke - 17 * h), listOf(woke))!!.bed)
    }

    @Test
    fun bedLoggedThenSleepTappedLater() {
        val run = (day - 4 * h) to (day + 3 * h)   // tapped Sleep at midnight
        val bed = run.first - 30 * m                // logged Bed at 11:30p
        assertEquals(bed, Sleep.forDay(day, listOf(run), listOf(bed), emptyList())!!.bed)
        // Two Bed readings: the latest counts.
        assertEquals(bed, Sleep.forDay(day, listOf(run), listOf(bed - 90 * m, bed), emptyList())!!.bed)
        // One from long before the run isn't this night's.
        assertEquals(run.first, Sleep.forDay(day, listOf(run), listOf(run.first - 4 * h), emptyList())!!.bed)
    }

    @Test
    fun aNapOrTheEveningIsNotTheNight() {
        val nap = (day + 10 * h) to (day + 11 * h)           // 2p–3p
        assertNull(Sleep.forDay(day, listOf(nap), emptyList(), emptyList()))
        val tonight = (day + 19 * h) to (day + 27 * h)       // 11p tonight: tomorrow's night
        assertNull(Sleep.forDay(day, listOf(tonight), emptyList(), emptyList()))
        assertEquals(tonight.second, Sleep.forDay(day + 24 * h, listOf(tonight), emptyList(), emptyList())?.woke)
        assertNull("a woke reading in the evening isn't the morning", Sleep.forDay(day, emptyList(), emptyList(), listOf(day + 13 * h)))
        assertNull(Sleep.forDay(day, emptyList(), emptyList(), emptyList()))
    }

    @Test
    fun backToBackSleepSpansAreOneRun() {
        val runs = Sleep.runs(listOf((day + 2 * h) to (day + 5 * h), (day - 3 * h) to (day + 2 * h), (day + 9 * h) to (day + 10 * h)))
        assertEquals(listOf((day - 3 * h) to (day + 5 * h), (day + 9 * h) to (day + 10 * h)), runs)
    }

    @Test
    fun sleepTextAndAverage() {
        val tz = TimeZone.getTimeZone("UTC")
        val bed = 23 * h + 40 * m
        val line = SleepLine(bed, bed + 7 * h + 30 * m, true)
        assertEquals("😴 11:40p–7:10a · 7h30", Sleep.text(line, tz))
        assertEquals("😴 woke 7:10a", Sleep.text(SleepLine(null, line.woke, false), tz))
        assertEquals("45m", Sleep.duration(45 * m))
        assertEquals("8h00", Sleep.duration(8 * h))
        assertEquals(7 * h, Sleep.average(listOf(SleepLine(0, 6 * h, true), SleepLine(0, 8 * h, true), SleepLine(null, 5 * h, false))))
        assertNull(Sleep.average(listOf(SleepLine(null, 5 * h, false))))
    }

    // --- Exercise ---

    @Test
    fun exerciseCountsMoveAndReadingsOnce() {
        val move = listOf((day + 2 * h) to (day + 2 * h + 45 * m))
        assertEquals(45 * m, Exercise.ms(move, emptyList()))
        // A walk logged during the Move span describes it: not counted twice.
        assertEquals(45 * m, Exercise.ms(move, listOf((day + 2 * h + 40 * m) to 30.0)))
        // One at another time adds its minutes; one with no minutes adds nothing but still counts as a day.
        assertEquals(75 * m, Exercise.ms(move, listOf((day + 8 * h) to 30.0, (day + 9 * h) to null)))
        assertTrue(Exercise.did(emptyList(), listOf((day + 9 * h) to null)))
        assertFalse(Exercise.did(emptyList(), emptyList()))
        assertEquals("4 of 7 days", Exercise.daysText(4, 7))
        assertEquals("1 of 1 day", Exercise.daysText(1, 1))
        assertEquals("12 of 30 days · 2.8 a week", Exercise.daysText(12, 30))
    }
}
