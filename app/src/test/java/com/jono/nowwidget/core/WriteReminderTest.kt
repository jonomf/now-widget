package com.jono.nowwidget.core

import com.jono.nowwidget.core.WriteReminder.DAY
import com.jono.nowwidget.core.WriteReminder.Due
import com.jono.nowwidget.core.WriteReminder.Item
import com.jono.nowwidget.core.WriteReminder.Settings
import com.jono.nowwidget.core.WriteReminder.State
import com.jono.nowwidget.core.WriteReminder.WEEK
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class WriteReminderTest {
    private val la = TimeZone.getTimeZone("America/Los_Angeles")
    private val ny = TimeZone.getTimeZone("America/New_York")
    private val m = 60_000L
    private val on = Settings()
    private val dayOnly = Settings(weekOn = false)

    private fun t(d: Int, h: Int, min: Int = 0, tz: TimeZone = la, month: Int = 12, y: Int = 2026): Long =
        Calendar.getInstance(tz).apply { clear(); set(y, month - 1, d, h, min, 0) }.timeInMillis

    private fun decide(now: Long, st: State = State(), s: Settings = on, dinner: Long? = null, tz: TimeZone = la) = WriteReminder.decide(now, s, st, dinner, tz)

    // 2026-12-21 is a Monday; the 20th a Sunday of week 51.

    @Test
    fun onceEveryEvening() {
        val before = decide(t(21, 18))
        assertEquals(emptyList<Item>(), before.show)
        assertEquals(t(21, 21, 30), before.next)
        val at = decide(t(21, 21, 34))
        assertEquals(listOf(Item(DAY, "2026-12-21")), at.show)
        assertTrue(at.alert)
        assertEquals(t(22, 21, 30), at.next)
        // Looked at again the same evening (a restart, the app opened, a time zone broadcast): nothing.
        val again = decide(t(21, 21, 50), at.state)
        assertEquals(emptyList<Item>(), again.show)
        assertEquals(t(22, 21, 30), again.next)
    }

    @Test
    fun missedByALotWaitsForTomorrow() {
        assertEquals(1, decide(t(21, 23, 20)).show.size)
        val late = decide(t(21, 23, 40))
        assertEquals(emptyList<Item>(), late.show)
        assertEquals(t(22, 21, 30), late.next)
    }

    @Test
    fun aTimeAfterMidnightBelongsToTheDayBefore() {
        val s = Settings(dayMinute = 30, weekOn = false)
        assertEquals(t(22, 0, 30), decide(t(21, 22), s = s).next)
        val at = decide(t(22, 0, 31), s = s)
        assertEquals(listOf(Item(DAY, "2026-12-21")), at.show)
        assertEquals(t(23, 0, 30), at.next)
    }

    @Test
    fun obsidiansTodayIsUsedOnlyWhenItsTheSameDay() {
        assertTrue(WriteReminder.isToday("2026-12-21", t(21, 21, 30), la))
        assertTrue(WriteReminder.isToday("2026-12-21", t(21, 23, 59), la))
        assertFalse(WriteReminder.isToday("2026-12-21", t(22, 0, 1), la))
        assertFalse(WriteReminder.isToday("2026-12-21", t(22, 3, 59), la))
        assertTrue(WriteReminder.isToday("2026-1-5", t(5, 12, month = 1), la))
    }

    @Test
    fun laterIsAnHourAndSkipIsTheEndOfIt() {
        val shown = decide(t(21, 21, 30)).state
        val later = WriteReminder.later(t(21, 21, 35), shown)
        assertEquals(emptyList<Item>(), later.showing)
        val wait = decide(t(21, 21, 40), later)
        assertEquals(emptyList<Item>(), wait.show)
        assertEquals(t(21, 22, 35), wait.next)
        val back = decide(t(21, 22, 36), later)
        assertEquals(listOf(Item(DAY, "2026-12-21")), back.show)
        assertTrue(back.alert)
        assertEquals(emptyList<Due>(), back.state.later)
        assertEquals(t(22, 21, 30), back.next)
        // Past midnight and past 4am it's still about the same day.
        val night = WriteReminder.later(t(22, 3, 30), back.state)
        assertEquals("2026-12-21", decide(t(22, 4, 31), night).show.single().key)
        val skipped = decide(t(21, 22), WriteReminder.skip(shown))
        assertEquals(emptyList<Item>(), skipped.show)
        assertEquals(t(22, 21, 30), skipped.next)
    }

    // --- Sunday ---

    @Test
    fun theWeekComesAtEightWithoutDinner() {
        assertEquals(t(20, 20), decide(t(20, 12)).next)
        val at = decide(t(20, 20, 1))
        assertEquals(listOf(Item(WEEK, "2026-W51")), at.show)
        assertEquals(t(20, 21, 30), at.next)
        val day = decide(t(20, 21, 31), at.state)
        assertEquals(listOf(Item(DAY, "2026-12-20")), day.show)
        assertTrue(day.alert)
        // Next: Monday's, and the week's next Sunday.
        assertEquals(t(21, 21, 30), day.next)
        assertEquals(t(27, 20), WriteReminder.weekDue(t(21, 9), on, day.state, null, la).at)
    }

    @Test
    fun theWeekComesAfterDinnerOnce() {
        val dinner = t(20, 18, 40)
        assertEquals(t(20, 18, 42), decide(t(20, 18, 41), dinner = dinner).next)
        val at = decide(t(20, 18, 43), dinner = dinner)
        assertEquals(listOf(Item(WEEK, "2026-W51")), at.show)
        assertEquals(emptyList<Item>(), decide(t(20, 20, 5), at.state, dinner = dinner).show)
        // Dinner still going at 8: it comes then, and not again when dinner ends.
        val eight = decide(t(20, 20, 0))
        assertEquals(1, eight.show.size)
        assertEquals(emptyList<Item>(), decide(t(20, 20, 50), eight.state, dinner = t(20, 20, 45)).show)
        // The phone was off since dinner: 8pm's still counts.
        assertEquals(1, decide(t(20, 23, 10), State(doneDay = "2026-12-20"), dinner = dinner).show.size)
    }

    @Test
    fun closeTogetherIsOneNotification() {
        val s = Settings(weekMinute = 21 * 60 + 10)
        val at = decide(t(20, 21, 10), s = s)
        assertEquals(listOf(Item(DAY, "2026-12-20"), Item(WEEK, "2026-W51")), at.show)
        assertEquals("Write about today and your week", WriteReminder.title(at.show))
        assertEquals(t(21, 21, 30), at.next)
        assertEquals(emptyList<Item>(), decide(t(20, 21, 31), at.state, s).show)
        // Dinner ends just after the day's came: the week joins it, quietly.
        val late = Settings(weekMinute = 23 * 60)
        val day = decide(t(20, 21, 30), s = late).state
        val both = decide(t(20, 21, 43), day, late, dinner = t(20, 21, 40))
        assertEquals(2, both.show.size)
        assertFalse(both.alert)
        // Unless the day's was dealt with already.
        val alone = decide(t(20, 21, 43), WriteReminder.skip(day), late, dinner = t(20, 21, 40))
        assertEquals(listOf(WEEK), alone.show.map { it.what })
        assertTrue(alone.alert)
        // More than half an hour apart: two.
        assertEquals(1, decide(t(20, 20, 59), s = Settings(weekMinute = 20 * 60 + 59)).show.size)
        // Writing one leaves the other.
        assertEquals(listOf(WEEK), WriteReminder.wrote(Item(DAY, "2026-12-20"), at.state).showing.map { it.what })
    }

    @Test
    fun sundayRunsUntilFourAm() {
        val s = Settings(dayOn = false, weekMinute = 60)
        val at = decide(t(21, 1, 5), s = s)
        assertEquals(listOf(Item(WEEK, "2026-W51")), at.show)
        assertTrue(WriteReminder.watching(t(20, 17), on, State(), la))
        assertTrue(WriteReminder.watching(t(21, 3), on, State(), la))
        assertFalse(WriteReminder.watching(t(20, 16, 59), on, State(), la))
        assertFalse(WriteReminder.watching(t(21, 18), on, State(), la))
        assertFalse(WriteReminder.watching(t(20, 18), on, State(doneWeek = "2026-W51"), la))
        assertFalse(WriteReminder.watching(t(20, 18), dayOnly, State(), la))
    }

    @Test
    fun dinnerIsTheFirstEveningMealThatEnded() {
        val day = DiaryDay.start(t(20, 12), la)
        val eat = setOf(2L, 5L)
        fun e(id: Long, act: Long, at: Long, extras: Set<Long> = emptySet()) = Entry(id, act, at, extras = extras)
        fun end(vararg x: Entry) = WriteReminder.dinnerEnd(x.toList(), eat, day, la)
        assertNull(end(e(1, 2, t(20, 12)), e(2, 1, t(20, 13))))
        assertNull(end(e(1, 2, t(20, 18)))) // still eating
        assertEquals(t(20, 19), end(e(1, 2, t(20, 18)), e(2, 0, t(20, 19)), e(3, 2, t(20, 20)), e(4, 1, t(20, 21))))
        // Dessert straight after, and "Family + Eat", are the same dinner.
        assertEquals(t(20, 19, 30), end(e(1, 2, t(20, 18)), e(2, 5, t(20, 19)), e(3, 7, t(20, 19, 10), setOf(2)), e(4, 1, t(20, 19, 30))))
        // Began before 5: not the evening's.
        assertNull(end(e(1, 2, t(20, 16, 50)), e(2, 1, t(20, 17, 30))))
    }

    // --- Clocks that change ---

    @Test
    fun travellingNeverRepeatsOrLosesADay() {
        // Shown at 9:30pm in New York; landed in Los Angeles, it's 9:30pm again.
        val shown = decide(t(21, 21, 30, ny), s = dayOnly, tz = ny).state
        val la2 = decide(t(21, 21, 30, la), shown, dayOnly, tz = la)
        assertEquals(emptyList<Item>(), la2.show)
        assertEquals(t(22, 21, 30, la), la2.next)
        // Eastward: set for 9:30pm in Los Angeles, now in New York: it comes at 9:30pm there.
        val now = t(21, 17, 0, la)
        assertEquals(t(21, 21, 30, ny), decide(now, s = dayOnly, tz = ny).next)
        // Landing just after 9:30pm there: right away.
        assertEquals(1, decide(t(21, 22, 15, ny), State(doneDay = "2026-12-20"), dayOnly, tz = ny).show.size)
    }

    @Test
    fun theClockChangeKeepsTheSetTime() {
        // Clocks go forward on 2027-03-14 at 2am and back on 2027-11-07.
        val spring = decide(t(13, 21, 30, month = 3, y = 2027), s = dayOnly)
        assertEquals(t(14, 21, 30, month = 3, y = 2027), spring.next)
        assertEquals(23 * 60 * m, spring.next!! - t(13, 21, 30, month = 3, y = 2027))
        val autumn = decide(t(6, 21, 30, month = 11, y = 2027), s = dayOnly)
        assertEquals(25 * 60 * m, autumn.next!! - t(6, 21, 30, month = 11, y = 2027))
        // A time that doesn't exist that night (2:30am) still comes once.
        val gap = Settings(dayMinute = 150, weekOn = false)
        val n = decide(t(13, 22, month = 3, y = 2027), s = gap).next!!
        assertEquals(listOf(Item(DAY, "2027-3-13")), decide(n, s = gap).show)
    }

    // --- Settings and state ---

    @Test
    fun changingTheTimeToOnePassedWaitsForTomorrow() {
        val s = Settings(dayMinute = 20 * 60)
        val st = WriteReminder.settle(t(21, 21), s, State(), null, la)
        assertEquals("2026-12-21", st.doneDay)
        assertEquals(t(22, 20), decide(t(21, 21), st, s).next)
        // One still to come is untouched.
        assertEquals(State(), WriteReminder.settle(t(21, 19), s, State(), null, la))
    }

    @Test
    fun offIsOff() {
        assertNull(decide(t(20, 22), s = Settings(dayOn = false, weekOn = false)).next)
        assertEquals(listOf(DAY), decide(t(20, 21, 30), s = dayOnly).show.map { it.what })
        assertEquals(listOf(WEEK), decide(t(20, 21, 30), s = Settings(dayOn = false)).show.map { it.what })
    }

    @Test
    fun stateSurvivesARestart() {
        val st = State("2026-12-20", "2026-W51", listOf(Due(Item(DAY, "2026-12-20"), 5L)), listOf(Item(WEEK, "2026-W51")), 9L)
        assertEquals(st, State.decode(st.encode()))
        assertEquals(State(), State.decode(null))
        assertEquals(State(), State.decode("junk"))
    }

    @Test
    fun theHintIsCountsOnly() {
        fun gap(a: Long, open: Boolean = false) = RecapRow.Gap(a, a + 1, null, open)
        fun r(vararg rows: RecapRow) = DayRecap(0, 1, rows.toList(), true, 0, true)
        assertEquals("", WriteReminder.hint(r()))
        assertEquals("", WriteReminder.hint(r(gap(1, open = true))))
        assertEquals("1 gap to fill first", WriteReminder.hint(r(gap(1))))
        assertEquals("2 gaps and 1 unlabelled to fill first", WriteReminder.hint(r(gap(1), gap(5), RecapRow.Unlabelled(Entry(1, 1, 1), 1, 2, true, false))))
    }
}
