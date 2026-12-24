package com.jono.nowwidget.core

import java.util.TimeZone

/**
 * When the writing reminders come: "Write about today" every evening at a set time, and "Write about
 * your week" on Sunday after dinner (or at a set time). Each once per day or week, never both at
 * the same moment. Worked out from the clock, the settings and what was shown already, so it
 * comes out the same after a restart, a missed alarm or a change of time zone. No Android in here.
 */
object WriteReminder {
    const val DAY = "day"
    const val WEEK = "week"

    /** 9:30pm and 8:00pm, as minutes after midnight. */
    const val DEFAULT_DAY = 21 * 60 + 30
    const val DEFAULT_WEEK = 20 * 60

    const val LATER_MS = 60L * 60_000L
    /** Reminders this close come together, as one notification. */
    const val COMBINE_MS = 30L * 60_000L
    /** An evening's dinner counts from here; it's over a little after it ended (a mistaken tap is put right by then). */
    const val EVENING_HOUR = 17
    const val SETTLE_MS = 2L * 60_000L
    /** A reminder missed by this much (phone off) isn't shown any more. */
    const val DAY_CATCH_UP_MS = 2L * 60 * 60_000L
    const val WEEK_CATCH_UP_MS = 4L * 60 * 60_000L

    /** What to write about: [key] a diary day (`2026-12-21`) or an ISO week (`2026-W51`). */
    data class Item(val what: String, val key: String)
    data class Due(val item: Item, val at: Long)

    data class Settings(val dayOn: Boolean = true, val dayMinute: Int = DEFAULT_DAY, val weekOn: Boolean = true, val weekMinute: Int = DEFAULT_WEEK)

    /**
     * What's remembered. [doneDay]/[doneWeek]: the last day and week reminded about (never again by
     * itself). [later]: put off with Later. [showing]: on the notification now, since [shownAt].
     */
    data class State(
        val doneDay: String = "", val doneWeek: String = "", val later: List<Due> = emptyList(),
        val showing: List<Item> = emptyList(), val shownAt: Long = 0L,
    ) {
        fun encode(): String = HubJson.write(mapOf(
            "day" to doneDay, "week" to doneWeek, "at" to shownAt,
            "later" to later.map { listOf(it.item.what, it.item.key, it.at) }, "showing" to showing.map { listOf(it.what, it.key) },
        ))

        companion object {
            private fun item(l: List<*>?): Item? {
                val what = l?.getOrNull(0) as? String ?: return null
                return Item(what, l.getOrNull(1) as? String ?: return null)
            }

            fun decode(s: String?): State = try {
                @Suppress("UNCHECKED_CAST") val m = s?.let { Json.parse(it) } as? Map<String, Any?>
                if (m == null) State() else State(
                    HubRecords.str(m, "day") ?: "", HubRecords.str(m, "week") ?: "",
                    (m["later"] as? List<*>).orEmpty().mapNotNull { x -> (x as? List<*>).let { l -> item(l)?.let { i -> (l?.getOrNull(2) as? Long)?.let { Due(i, it) } } } },
                    (m["showing"] as? List<*>).orEmpty().mapNotNull { item(it as? List<*>) },
                    HubRecords.long(m, "at") ?: 0L,
                )
            } catch (e: IllegalArgumentException) {
                State()
            }
        }
    }

    private fun dayKey(dayStart: Long, tz: TimeZone): String = DiaryDay.date(dayStart, tz).let { (y, m, d) -> ObsidianDay.key(y, m, d) }
    private fun weekKey(dayStart: Long, tz: TimeZone): String = DiaryDay.date(dayStart, tz).let { (y, m, d) -> WeekNote.key(y, m, d) }
    private fun isSunday(dayStart: Long, tz: TimeZone): Boolean = DiaryDay.date(dayStart, tz).let { (y, m, d) -> WeekNote.isSunday(y, m, d) }
    private fun at(dayStart: Long, minute: Int, tz: TimeZone): Long = minute.coerceIn(0, 24 * 60 - 1).let { DiaryDay.at(dayStart, it / 60, it % 60, tz) }

    /** The next daily reminder: today's, unless it was shown or is long past; then tomorrow's. */
    fun dayDue(now: Long, s: Settings, st: State, tz: TimeZone): Due {
        var day = DiaryDay.start(now, tz)
        // Two steps are enough: today's, tomorrow's, and one more for a clock set back a day.
        repeat(3) {
            val t = at(day, s.dayMinute, tz)
            val key = dayKey(day, tz)
            if (key != st.doneDay && now - t < DAY_CATCH_UP_MS) return Due(Item(DAY, key), t)
            day = DiaryDay.add(day, 1, tz)
        }
        return Due(Item(DAY, dayKey(day, tz)), at(day, s.dayMinute, tz))
    }

    /**
     * The next weekly reminder: on Sunday (the diary day, 4am to 4am), when dinner ended ([dinnerEnd],
     * see [dinnerEnd]) or at the set time, whichever is first; else next Sunday's set time.
     */
    fun weekDue(now: Long, s: Settings, st: State, dinnerEnd: Long?, tz: TimeZone): Due {
        var day = DiaryDay.start(now, tz)
        val today = day
        repeat(15) {
            if (isSunday(day, tz)) {
                val set = at(day, s.weekMinute, tz)
                val t = if (day == today && dinnerEnd != null) minOf(set, dinnerEnd + SETTLE_MS) else set
                val key = weekKey(day, tz)
                // Late counts from the set time: with the phone off since dinner, 8pm's reminder still comes.
                if (key != st.doneWeek && now - maxOf(t, set) < WEEK_CATCH_UP_MS) return Due(Item(WEEK, key), t)
            }
            day = DiaryDay.add(day, 1, tz)
        }
        return Due(Item(WEEK, weekKey(day, tz)), at(day, s.weekMinute, tz)) // never reached: a Sunday comes every 7 days
    }

    /** What to do now. [show]: put these on the notification (empty: nothing new). [alert]: with its sound. [next]: look again then. */
    data class Step(val show: List<Item>, val alert: Boolean, val state: State, val next: Long?)

    fun decide(now: Long, s: Settings, st: State, dinnerEnd: Long?, tz: TimeZone = TimeZone.getDefault()): Step {
        fun dues(x: State) = listOfNotNull(
            if (s.dayOn) dayDue(now, s, x, tz) else null,
            if (s.weekOn) weekDue(now, s, x, dinnerEnd, tz) else null,
        ) + x.later
        val all = dues(st)
        if (all.none { it.at <= now }) return Step(emptyList(), false, st, all.minOfOrNull { it.at })
        // Close together: the ones coming within half an hour come now too, and one shown just before stays on with them.
        val fresh = all.filter { it.at <= now + COMBINE_MS }.map { it.item }
        val still = if (now - st.shownAt in 0..COMBINE_MS) st.showing else emptyList()
        val show = (still + fresh).distinct().sortedBy { if (it.what == DAY) 0 else 1 }
        val next = st.copy(
            doneDay = fresh.lastOrNull { it.what == DAY && st.later.none { l -> l.item == it } }?.key ?: st.doneDay,
            doneWeek = fresh.lastOrNull { it.what == WEEK && st.later.none { l -> l.item == it } }?.key ?: st.doneWeek,
            later = st.later.filter { it.item !in fresh }, showing = show, shownAt = now,
        )
        return Step(show, still.isEmpty(), next, dues(next).minOfOrNull { it.at })
    }

    /** Later: everything on the notification comes back in an hour. */
    fun later(now: Long, st: State): State =
        st.copy(later = st.later.filter { it.item !in st.showing } + st.showing.map { Due(it, now + LATER_MS) }, showing = emptyList())

    /** Skip, or swiped away: that was it for this day and week. */
    fun skip(st: State): State = st.copy(showing = emptyList())

    /** He's writing [item]: it's off the notification (and not coming back); another one on it stays. */
    fun wrote(item: Item, st: State): State = st.copy(showing = st.showing - item, later = st.later.filter { it.item != item })

    /** After a settings change (and the first time ever): a time already past today is for tomorrow, not right now. */
    fun settle(now: Long, s: Settings, st: State, dinnerEnd: Long?, tz: TimeZone = TimeZone.getDefault()): State {
        val d = dayDue(now, s, st, tz)
        val w = weekDue(now, s, st, dinnerEnd, tz)
        return st.copy(doneDay = if (d.at <= now) d.item.key else st.doneDay, doneWeek = if (w.at <= now) w.item.key else st.doneWeek)
    }

    /** Whether a change to the log can matter to the weekly reminder: Sunday evening, not shown yet. */
    fun watching(now: Long, s: Settings, st: State, tz: TimeZone = TimeZone.getDefault()): Boolean {
        if (!s.weekOn) return false
        val day = DiaryDay.start(now, tz)
        return isSunday(day, tz) && weekKey(day, tz) != st.doneWeek && now >= DiaryDay.at(day, EVENING_HOUR, 0, tz)
    }

    /**
     * When the evening's first meal ended: of [entries] (oldest first), the first one on an activity in
     * [eat] that started from 5pm on the diary day at [dayStart] and has ended (the next entry that
     * isn't eating too). Null: none yet.
     */
    fun dinnerEnd(entries: List<Entry>, eat: Set<Long>, dayStart: Long, tz: TimeZone = TimeZone.getDefault()): Long? {
        val from = DiaryDay.at(dayStart, EVENING_HOUR, 0, tz)
        val to = DiaryDay.add(dayStart, 1, tz)
        fun eating(e: Entry) = Together.acts(e).any { it in eat }
        entries.forEachIndexed { i, e ->
            if (e.start in from until to && eating(e)) return entries.drop(i + 1).firstOrNull { !eating(it) }?.start
        }
        return null
    }

    // --- What Write opens ---

    /** Whether diary day [key] is today's calendar date, so Obsidian's own "today" is the same day (it isn't between midnight and 4am). */
    fun isToday(key: String, now: Long, tz: TimeZone = TimeZone.getDefault()): Boolean {
        val c = java.util.Calendar.getInstance(tz)
        c.timeInMillis = now
        return key == ObsidianDay.key(c.get(java.util.Calendar.YEAR), c.get(java.util.Calendar.MONTH) + 1, c.get(java.util.Calendar.DAY_OF_MONTH))
    }

    // --- Words ---

    fun title(items: List<Item>): String {
        val day = items.any { it.what == DAY }
        val week = items.any { it.what == WEEK }
        return if (day && week) "Write about today and your week" else if (week) "Write about your week" else "Write about today"
    }

    /**
     * "2 steps unmarked · 2 gaps to fill first": counts only, so it's fine on the lock screen; blank when
     * there's nothing. [r] null: gaps aren't asked about (the setting is off). [steps]: the day's plan
     * steps that still need a Done or a Skip ([PlanDay.unmarked]).
     */
    fun hint(r: DayRecap?, steps: Int = 0): String {
        val parts = ArrayList<String>()
        val g = r?.closedGaps?.size ?: 0
        val u = r?.unlabelled?.size ?: 0
        if (g > 0) parts.add(if (g == 1) "1 gap" else "$g gaps")
        if (u > 0) parts.add("$u unlabelled")
        val gaps = if (r == null || !r.logged || parts.isEmpty()) "" else parts.joinToString(" and ") + " to fill first"
        val marks = if (steps <= 0) "" else if (steps == 1) "1 step unmarked" else "$steps steps unmarked"
        return listOf(marks, gaps).filter { it.isNotEmpty() }.joinToString(" · ")
    }
}
