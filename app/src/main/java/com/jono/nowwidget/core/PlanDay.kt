package com.jono.nowwidget.core

import java.util.TimeZone

/**
 * Closing the day: how each plan that ran went, step by step, planned against actual. The same rules
 * as Backplan's `web/src/actuals.ts` ("howItWent"), so both apps agree:
 * - A step is listed when it was marked (any status but `todo`), or it's the user's own ([PlanSteps.mine])
 *   and its planned end has passed. A step that hasn't come up yet and wasn't touched isn't listed.
 * - Actual start: the start of the entry the step was logged as, else the earliest entry made for the
 *   step, else the step record's `started`. Actual end: `ended`, and only when the step is `done`.
 * - Minutes are rounded; the actual length is known only with both ends (and end not before start);
 *   the difference is actual minus planned length (positive: took longer).
 * - A step nobody marked is "unmarked", never assumed done. One started and left paused (or doing,
 *   but no longer what's on) is "started, unmarked": it still needs a mark. Only the one that's on now
 *   is "under way".
 * - A plan with no step records at all is left out, as in actuals.ts, unless it's still active (Now's
 *   recap asks about an active plan's steps, so the note does too).
 * Days are diary days (4am to 4am, [DiaryDay]): a step belongs to the day its planned start is in.
 * No Android in here.
 */
object PlanDay {
    enum class Went(val word: String) {
        DONE("done"), SKIPPED("skipped"), DOING("under way"), STARTED("started, unmarked"), UNMARKED("unmarked");

        /** Still needs a Done or a Skip from him. */
        val open: Boolean get() = this == STARTED || this == UNMARKED
    }

    data class StepWent(
        val key: String,
        val title: String,
        val plannedStart: Long,
        val plannedEnd: Long,
        val plannedMin: Int,
        /** ms, null when not known */
        val start: Long?,
        val end: Long?,
        /** only when both start and end are known */
        val actualMin: Int?,
        /** actual minus planned length; positive = took longer */
        val diffMin: Int?,
        /** actual minus planned start; positive = started late */
        val startDiffMin: Int?,
        val went: Went,
    )

    /** One plan's listed steps on one day. [plan] is for marking from the phone; the note shows only its name. */
    data class PlanWent(val plan: Plan, val steps: List<StepWent>)

    private const val MIN = 60_000L
    fun mins(ms: Long): Int = Math.round(ms.toDouble() / MIN).toInt()

    /**
     * How [p] went, step by step ([steps]: every step record, by ref). [entryStart]: the start of the
     * entry a step was logged as, or of the earliest entry made for it, or null. [latest]: what's on
     * (idle included), to tell "under way" from a step left behind.
     */
    fun howItWent(p: Plan, states: Map<String, StepState>, entryStart: (StepState) -> Long?, latest: Entry?, now: Long): List<StepWent> {
        val out = ArrayList<StepWent>()
        for (s in p.steps) {
            val rec = states[PlanSteps.ref(p.id, s.key)]
            val marked = rec != null && rec.status != StepStatus.TODO
            if (!marked && !(PlanSteps.mine(s) && s.end <= now)) continue
            val went = when {
                !marked -> Went.UNMARKED
                rec!!.status == StepStatus.DONE -> Went.DONE
                rec.status == StepStatus.SKIPPED -> Went.SKIPPED
                PlanSteps.onIt(rec, latest) -> Went.DOING
                else -> Went.STARTED
            }
            val start = if (marked) entryStart(rec!!) ?: rec.started else null
            val end = if (marked && rec!!.status == StepStatus.DONE) rec.ended else null
            val actualMin = if (start != null && end != null && end >= start) mins(end - start) else null
            val plannedMin = mins(s.end - s.start)
            out.add(StepWent(
                s.key, s.title, s.start, s.end, plannedMin, start, end, actualMin,
                actualMin?.let { it - plannedMin }, start?.let { mins(it - s.start) }, went,
            ))
        }
        return out
    }

    /**
     * The plans that ran on the diary day [from, to): each with its listed steps planned to start
     * that day, in the plan's order. Plans in deadline order (as the Store gives them).
     */
    fun ofDay(
        plans: List<Plan>, states: Map<String, StepState>, entryStart: (StepState) -> Long?, latest: Entry?,
        from: Long, to: Long, now: Long,
    ): List<PlanWent> = plans.mapNotNull { p ->
        val ran = p.active || states.values.any { it.plan == p.id }
        if (!ran) return@mapNotNull null
        val steps = howItWent(p, states, entryStart, latest, now).filter { it.plannedStart in from until to }
        if (steps.isEmpty()) null else PlanWent(p, steps)
    }

    /** The steps that still need a mark, in time order. */
    fun unmarked(day: List<PlanWent>): List<Pair<PlanWent, StepWent>> =
        day.flatMap { pw -> pw.steps.filter { it.went.open }.map { pw to it } }.sortedBy { it.second.plannedStart }

    // --- Words ---

    /** "12m over", "5m under", "on time". */
    fun diff(min: Int): String = when {
        min > 0 -> formatDuration(min * MIN) + " over"
        min < 0 -> formatDuration(-min * MIN) + " under"
        else -> "on time"
    }

    private fun len(min: Int): String = formatDuration(min * MIN)

    /** "3 done · 1 skipped · 1 unmarked", leaving out what there's none of. */
    fun counts(steps: List<StepWent>): String {
        val done = steps.count { it.went == Went.DONE }
        val skipped = steps.count { it.went == Went.SKIPPED }
        val doing = steps.count { it.went == Went.DOING }
        val open = steps.count { it.went.open }
        return listOfNotNull(
            "$done done".takeIf { done > 0 }, "$skipped skipped".takeIf { skipped > 0 },
            "$doing under way".takeIf { doing > 0 }, "$open unmarked".takeIf { open > 0 },
        ).joinToString(" · ")
    }

    /** The zone a plan's times are shown in: the note's own, unless the plan's (a real zone id) is at a different offset then. */
    fun zone(p: Plan, at: Long, here: TimeZone): TimeZone {
        val z = TimeZone.getTimeZone(p.tz).takeIf { p.tz.isNotEmpty() && it.id == p.tz } ?: return here
        return if (z.getOffset(at) == here.getOffset(at)) here else z
    }

    private fun zoneName(z: TimeZone, at: Long): String = z.getDisplayName(z.inDaylightTime(java.util.Date(at)), TimeZone.SHORT, java.util.Locale.US)

    /** "9:30–10a", in his short style; the end alone when both are the same moment. */
    private fun range(a: Long, b: Long, tz: TimeZone): String = ObsidianDay.time(a, tz) + "–" + ObsidianDay.time(b, tz)

    /** One step's line, without the bullet. */
    fun stepLine(s: StepWent, tz: TimeZone): String {
        val parts = ArrayList<String>()
        parts.add(s.title)
        parts.add("planned " + range(s.plannedStart, s.plannedEnd, tz) + " (" + len(s.plannedMin) + ")")
        when {
            s.start != null && s.end != null && s.actualMin != null -> parts.add("actual " + range(s.start, s.end, tz) + " (" + len(s.actualMin) + ")")
            s.start != null -> parts.add("actual from " + ObsidianDay.time(s.start, tz))
        }
        s.diffMin?.let { parts.add(diff(it)) }
        parts.add(if (s.went.open) "**" + s.went.word + "**" else s.went.word)
        return parts.joinToString(" · ")
    }

    /** The (now) note's section: a `## plans` heading, then each plan and its steps as sub-bullets. Empty when no plan ran. */
    fun section(day: List<PlanWent>, tz: TimeZone): List<String> {
        if (day.isEmpty()) return emptyList()
        val out = arrayListOf("", "## plans")
        day.forEach { pw ->
            val first = pw.steps.first().plannedStart
            val z = zone(pw.plan, first, tz)
            val head = StringBuilder("- ").append(pw.plan.name)
            val c = counts(pw.steps)
            if (c.isNotEmpty()) head.append(": ").append(c)
            if (z !== tz) head.append(" (times in ").append(zoneName(z, first)).append(')')
            out.add(head.toString())
            pw.steps.forEach { out.add("\t- " + stepLine(it, z)) }
        }
        return out
    }

    /**
     * The week's lines, one per plan: "Sun [[2026-12-20]] Dentist trip: 3 done · 1 unmarked · 7m over in
     * all". [days]: each day's short name ("Sun"), the title of his daily note, and its plans, in order.
     * A plan on two days of the week is one line, on its first day, with all its steps.
     */
    fun weekLines(days: List<Triple<String, String, List<PlanWent>>>): List<String> {
        val byPlan = LinkedHashMap<String, Triple<String, String, ArrayList<StepWent>>>()
        val names = HashMap<String, String>()
        days.forEach { (name, note, plans) ->
            plans.forEach { pw ->
                names[pw.plan.id] = pw.plan.name
                byPlan.getOrPut(pw.plan.id) { Triple(name, note, ArrayList()) }.third.addAll(pw.steps)
            }
        }
        return byPlan.map { (id, v) ->
            val (name, note, steps) = v
            val sb = StringBuilder(name).append(' ').append(ObsidianDay.link(note)).append(' ').append(names.getValue(id))
            val c = counts(steps)
            if (c.isNotEmpty()) sb.append(": ").append(c)
            val measured = steps.mapNotNull { it.diffMin }
            if (measured.isNotEmpty()) sb.append(" · ").append(diff(measured.sum())).append(" in all")
            sb.toString()
        }
    }

    /** "Sun" for a diary day's date. */
    fun dayName(year: Int, month: Int, day: Int): String =
        java.time.LocalDate.of(year, month, day).dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.US)
}
