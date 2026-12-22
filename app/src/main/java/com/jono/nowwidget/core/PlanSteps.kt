package com.jono.nowwidget.core

import java.util.Locale
import java.util.TimeZone

/** One step of a Backplan plan ([key] is unique in the plan). [kind]: task, checklist, wait, buffer or leg. */
data class PlanStep(val key: String, val title: String, val start: Long, val end: Long, val kind: String, val who: List<String>)

/** A Backplan plan (hub record kind `plan`): made by Backplan only, never here. [steps] in time order. */
data class Plan(val id: String, val name: String, val tz: String, val deadline: Long, val active: Boolean, val steps: List<PlanStep>)

object StepStatus {
    const val TODO = "todo"
    const val DOING = "doing"
    const val PAUSED = "paused"
    const val DONE = "done"
    const val SKIPPED = "skipped"
    val ALL = listOf(TODO, DOING, PAUSED, DONE, SKIPPED)
}

/**
 * Progress on one step (hub record kind `step`). [entryId] is the entry it was logged as, by its row
 * here; [entryGid] is the hub's name for it when it isn't on this phone.
 */
data class StepState(
    val plan: String,
    val step: String,
    val status: String,
    val started: Long? = null,
    val ended: Long? = null,
    val entryId: Long? = null,
    val entryGid: String? = null,
) {
    /** `<plan id>/<step key>`, as an entry's `plan` key says it. Compared whole, never taken apart. */
    val ref: String get() = PlanSteps.ref(plan, step)
}

/**
 * The rules for working through a Backplan plan (hub/PROTOCOL.md, "Plans and progress"): reading its
 * records, which step to offer now, and what each tap writes. No Android in here.
 */
object PlanSteps {
    const val ME = "me"
    const val LEG = "leg"
    const val BUFFER = "buffer"
    const val WAIT = "wait"

    /** A plan is stale this long after its deadline: it's no longer offered, whatever its state. */
    const val STALE_MS = 12L * 60 * 60_000L

    /** With nothing due, the next step can be started early from this long before its time. */
    const val AHEAD_MS = 12L * 60 * 60_000L

    /** How long a tap on a step can be undone. */
    const val UNDO_MS = StartShift.UNDO_MS

    fun ref(plan: String, step: String): String = "$plan/$step"

    // --- Records ---

    /** A `plan` record. Null when it has no id of the right form or no deadline. Steps that make no sense are left out. */
    fun plan(r: Map<String, Any?>): Plan? {
        val id = HubRecords.planOf(HubRecords.str(r, "id") ?: return null) ?: return null
        val deadline = HubRecords.long(r, "deadline") ?: return null
        val seen = HashSet<String>()
        val steps = (r["steps"] as? List<*>).orEmpty().mapNotNull { s ->
            @Suppress("UNCHECKED_CAST") val m = s as? Map<String, Any?> ?: return@mapNotNull null
            val key = HubRecords.str(m, "key")?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val title = FreeWrite.clean(HubRecords.str(m, "title")) ?: return@mapNotNull null
            val start = HubRecords.long(m, "start") ?: return@mapNotNull null
            val end = HubRecords.long(m, "end") ?: return@mapNotNull null
            if (end < start || !seen.add(key)) return@mapNotNull null
            PlanStep(key, title, start, end, HubRecords.str(m, "kind") ?: "task", HubRecords.ids(m, "who"))
        }.sortedBy { it.start } // stable: steps at the same time keep the plan's order
        return Plan(
            id, FreeWrite.clean(HubRecords.str(r, "name")) ?: "Plan", HubRecords.str(r, "tz") ?: "", deadline,
            HubRecords.str(r, "state") == "active", steps,
        )
    }

    /** A `step` record ([entry]: its local row for a gid, or null). Null when it can't be made sense of. */
    fun state(r: Map<String, Any?>, entry: (String) -> Long?): StepState? {
        val plan = HubRecords.str(r, "plan")?.takeIf { it.isNotEmpty() } ?: return null
        val step = HubRecords.str(r, "step")?.takeIf { it.isNotEmpty() } ?: return null
        if (HubRecords.str(r, "id") != HubRecords.stepId(plan, step)) return null
        val status = HubRecords.str(r, "status")?.takeIf { it in StepStatus.ALL } ?: return null
        val gid = HubRecords.str(r, "entry")?.takeIf { it.isNotEmpty() }
        return StepState(plan, step, status, HubRecords.long(r, "started"), HubRecords.long(r, "ended"), gid?.let(entry), gid)
    }

    /**
     * What an entry's `plan` becomes when another device's version of the entry comes in: the record's
     * when it says one, none when it says null, and what the phone [have]s when the key is missing (a
     * device that doesn't know plans rebuilt the record): the phone then sends its version back.
     */
    fun entryPlan(r: Map<String, Any?>, have: String?): String? =
        if (r.containsKey("plan")) HubRecords.str(r, "plan")?.takeIf { it.isNotEmpty() } else have

    /** The version a step goes out as: a new one for a change made here, the one it has when it's only sent again ([gen] below 0). */
    fun sendVersion(now: Long, had: Long, gen: Int): Long = if (gen < 0) had else HubDayNotes.version(now, had)

    // --- What to offer ---

    fun live(p: Plan, now: Long): Boolean = p.active && now < p.deadline + STALE_MS

    /** Something for the user to do: their own, and not a buffer. */
    fun mine(s: PlanStep): Boolean = ME in s.who && s.kind != BUFFER

    private fun open(st: StepState?) = st == null || st.status == StepStatus.TODO || st.status == StepStatus.PAUSED || st.status == StepStatus.DOING

    /**
     * Whether [st] is really what's being done, given the [latest] entry (idle included): a device that
     * doesn't know plans may have switched without pausing the step, which then only shows as paused
     * (so does one whose entry was deleted). One with no entry (started in Backplan) is being done
     * until something else starts.
     */
    fun onIt(st: StepState?, latest: Entry?): Boolean {
        if (st == null || st.status != StepStatus.DOING) return false
        if (latest == null || latest.plan == st.ref) return true
        return st.entryId == null && st.entryGid == null && latest.start <= (st.started ?: Long.MAX_VALUE)
    }

    /** [NEXT]: nothing is due, and this is what comes up (its time is the latest it can start, so it can be done early). */
    enum class Phase { CURRENT, LATE, PAUSED, DOING, FINISHED, NEXT }
    /** [TICK]: log Mom's shower or walk in Momma Log ([MommaTick]); never part of an [Undo]. */
    enum class Tap { DO, ELSE, SKIP, DONE, UNDO, TICK }

    /** A button: what it does, to which step, its words, and shorter ones for the small sizes. */
    data class Button(val tap: Tap, val ref: String, val label: String, val short: String, val main: Boolean = false)

    /** What the widget and the panel show first. [time]: "until 5:20", "due 3:10" (when late), or blank. */
    data class Offer(val ref: String, val title: String, val time: String, val phase: Phase, val buttons: List<Button>) {
        val line: String get() = if (time.isEmpty()) title else "$title, $time"
        /** What "Something else" hides: this step in this phase (it's offered again once it's late). */
        val hushKey: String get() = "$phase|$ref"
    }

    private data class Found(val plan: Plan, val step: PlanStep, val state: StepState?)

    /** The step being done, of all live plans (the one started last, if two devices disagree). */
    private fun doing(plans: List<Plan>, states: Map<String, StepState>, latest: Entry?, now: Long): Found? =
        plans.filter { live(it, now) }.flatMap { p -> p.steps.map { s -> Found(p, s, states[ref(p.id, s.key)]) } }
            .filter { onIt(it.state, latest) }
            .maxByOrNull { it.state?.started ?: 0L }

    /**
     * The step to offer: a current one (its time is now) before a late one, the latest-starting
     * first. A step before one that was started or done is over: only the recap asks about it.
     */
    private fun due(plans: List<Plan>, states: Map<String, StepState>, now: Long): Found? =
        plans.filter { live(it, now) }.flatMap { p ->
            val lastWorked = p.steps.indexOfLast { s ->
                states[ref(p.id, s.key)]?.status.let { it == StepStatus.DOING || it == StepStatus.PAUSED || it == StepStatus.DONE }
            }
            p.steps.mapIndexedNotNull { i, s ->
                val st = states[ref(p.id, s.key)]
                Found(p, s, st).takeIf { mine(s) && s.start <= now && open(st) && (i > lastWorked || st?.status == StepStatus.PAUSED || st?.status == StepStatus.DOING) }
            }
        }.sortedWith(compareBy<Found>({ if (now < it.step.end) 0 else 1 }, { -it.step.start })).firstOrNull()

    /** With nothing due: the next step to come up within [AHEAD_MS], after the last one that was started or done. */
    private fun upcoming(plans: List<Plan>, states: Map<String, StepState>, now: Long): Found? =
        plans.filter { live(it, now) }.flatMap { p ->
            val lastWorked = p.steps.indexOfLast { s ->
                states[ref(p.id, s.key)]?.status.let { it == StepStatus.DOING || it == StepStatus.PAUSED || it == StepStatus.DONE }
            }
            p.steps.mapIndexedNotNull { i, s ->
                val st = states[ref(p.id, s.key)]
                Found(p, s, st).takeIf { mine(s) && i > lastWorked && s.start > now && s.start - now <= AHEAD_MS && (st == null || st.status == StepStatus.TODO) }
            }
        }.minByOrNull { it.step.start }

    /** The next step of [p] after [key] that's still to do. */
    fun next(p: Plan, key: String, states: Map<String, StepState>): PlanStep? {
        val at = p.steps.indexOfFirst { it.key == key }
        if (at < 0) return null
        return p.steps.drop(at + 1).firstOrNull { mine(it) && states[ref(p.id, it.key)].let { st -> st == null || st.status == StepStatus.TODO } }
    }

    /**
     * What to show first now, or null for nothing (no plan, nothing due, or hidden by "Something
     * else": [hushed]). [clock] writes a time ("5:20") in the plan's time zone.
     */
    fun offer(
        plans: List<Plan>, states: Map<String, StepState>, latest: Entry?, undo: Undo?, hushed: String?, now: Long,
        clock: (Long, String) -> String,
    ): Offer? {
        val undoable = undo?.takeIf { undoLive(it, latest, now) }
        fun undoButton() = undoable?.let { Button(Tap.UNDO, it.ref, "Undo", "Undo") }
        fun nextButton(p: Plan, key: String) = next(p, key, states)?.let { Button(Tap.DO, ref(p.id, it.key), "Next: " + it.title, "Next") }
        fun time(p: Plan, s: PlanStep) = (if (now < s.end) "until " else "due ") + clock(s.end, p.tz)

        doing(plans, states, latest, now)?.let { f ->
            val r = ref(f.plan.id, f.step.key)
            // Just started: Undo is worth more than what comes next.
            return Offer(r, f.step.title, time(f.plan, f.step), Phase.DOING,
                listOfNotNull(Button(Tap.DONE, r, "Done", "Done", main = true), undoButton(), nextButton(f.plan, f.step.key)))
        }
        // Just finished: what comes next, for as long as it can be undone.
        if (undoable != null && undoable.did == Tap.DONE) {
            plans.firstOrNull { p -> live(p, now) && p.steps.any { ref(p.id, it.key) == undoable.ref } }?.let { p ->
                val s = p.steps.first { ref(p.id, it.key) == undoable.ref }
                val n = nextButton(p, s.key)?.copy(main = true)
                return Offer(undoable.ref, "✓ " + s.title, "", Phase.FINISHED, listOfNotNull(n, undoButton()))
            }
        }
        val f = due(plans, states, now) ?: run {
            val n = upcoming(plans, states, now) ?: return skipped(plans, undoable)
            val nr = ref(n.plan.id, n.step.key)
            return Offer(nr, "Next: " + n.step.title, "at " + clock(n.step.start, n.plan.tz), Phase.NEXT, listOfNotNull(
                Button(Tap.DO, nr, "Start now", "Start", main = true), undoButton() ?: Button(Tap.ELSE, nr, "Not yet", "Later"), Button(Tap.SKIP, nr, "Skip", "Skip"),
            )).takeIf { it.hushKey != hushed }
        }
        val r = ref(f.plan.id, f.step.key)
        val st = f.state?.status
        val phase = when {
            st == StepStatus.PAUSED || st == StepStatus.DOING -> Phase.PAUSED
            now < f.step.end -> Phase.CURRENT
            else -> Phase.LATE
        }
        val buttons = if (phase == Phase.PAUSED) listOf(
            Button(Tap.DO, r, "Resume", "Resume", main = true), Button(Tap.DONE, r, "Done", "Done"), Button(Tap.SKIP, r, "Skip", "Skip"),
        ) else listOf(
            Button(Tap.DO, r, "Doing it", "Do it", main = true), Button(Tap.ELSE, r, "Something else", "Else"), Button(Tap.SKIP, r, "Skip", "Skip"),
        )
        // A Skip a moment ago can be taken back from the step that comes up in its place.
        val o = Offer(r, f.step.title, time(f.plan, f.step), phase, listOfNotNull(*buttons.toTypedArray(), undoButton()))
        return o.takeIf { it.hushKey != hushed }
    }

    /** Right after a Skip with nothing else due: only Undo. */
    private fun skipped(plans: List<Plan>, undo: Undo?): Offer? {
        if (undo == null || undo.did != Tap.SKIP) return null
        val s = find(plans, undo.ref)?.second ?: return null
        return Offer(undo.ref, "Skipped " + s.title, "", Phase.FINISHED, listOf(Button(Tap.UNDO, undo.ref, "Undo", "Undo")))
    }

    /** [o] with nothing of the plan's words in it ([name] instead), for the lock screen. Mom's tick never shows there. */
    fun generic(o: Offer, name: String): Offer? {
        val buttons = o.buttons.filter { it.tap != Tap.TICK }.map { if (it.label.startsWith("Next: ")) it.copy(label = "Next step") else it }
        return if (buttons.isEmpty()) null else o.copy(title = name, time = "", buttons = buttons)
    }

    /** The next moment the offer can change by itself: a step coming within reach, starting or getting late, or a plan going stale. */
    fun nextBoundary(plans: List<Plan>, now: Long): Long? =
        plans.filter { live(it, now) }
            .flatMap { p -> p.steps.filter { mine(it) }.flatMap { listOf(it.start - AHEAD_MS, it.start, it.end) } + (p.deadline + STALE_MS) }
            .filter { it > now }.minOrNull()

    fun find(plans: List<Plan>, ref: String): Pair<Plan, PlanStep>? {
        plans.forEach { p -> p.steps.forEach { s -> if (ref(p.id, s.key) == ref) return p to s } }
        return null
    }

    // --- What a tap writes ---

    /** Doing it: [ref] is being done from [now]; what else that changes (see hub/PROTOCOL.md). Entries are set by the caller. */
    fun start(plans: List<Plan>, states: Map<String, StepState>, ref: String, now: Long): List<StepState> {
        val (p, s) = find(plans, ref) ?: return emptyList()
        val out = ArrayList<StepState>()
        val order = p.steps.mapIndexed { i, x -> x.key to i }.toMap()
        val at = order.getValue(s.key)
        states.values.filter { it.ref != ref }.sortedBy { it.ref }.forEach { o ->
            val before = o.plan == p.id && (order[o.step] ?: Int.MAX_VALUE) < at
            when {
                before && (o.status == StepStatus.DOING || o.status == StepStatus.PAUSED) -> out.add(o.copy(status = StepStatus.DONE, ended = now))
                o.status == StepStatus.DOING -> out.add(o.copy(status = StepStatus.PAUSED))
            }
        }
        val had = states[ref]
        val resumed = had != null && (had.status == StepStatus.PAUSED || had.status == StepStatus.DOING)
        out.add(StepState(p.id, s.key, StepStatus.DOING, started = had?.started?.takeIf { resumed } ?: now, ended = null, entryId = had?.entryId, entryGid = had?.entryGid))
        return out
    }

    /** Done ([at] now, or the step's own end for the recap). Null when it already is. */
    fun done(plans: List<Plan>, states: Map<String, StepState>, ref: String, at: Long): StepState? = finish(plans, states, ref, StepStatus.DONE, at)

    fun skip(plans: List<Plan>, states: Map<String, StepState>, ref: String, at: Long): StepState? = finish(plans, states, ref, StepStatus.SKIPPED, at)

    private fun finish(plans: List<Plan>, states: Map<String, StepState>, ref: String, status: String, at: Long): StepState? {
        val (p, s) = find(plans, ref) ?: return null
        val had = states[ref] ?: StepState(p.id, s.key, StepStatus.TODO)
        if (had.status == StepStatus.DONE || had.status == StepStatus.SKIPPED) return null
        return had.copy(status = status, ended = at)
    }

    /** After a switch to an entry for step [ref] (null: one outside any plan, or idle): every other step being done is paused. */
    fun pauses(states: Map<String, StepState>, ref: String?): List<StepState> =
        states.values.filter { it.status == StepStatus.DOING && it.ref != ref }.sortedBy { it.ref }.map { it.copy(status = StepStatus.PAUSED) }

    // --- Undo ---

    /** One step as it was ([before] null: no record) and as the tap left it. */
    data class Change(val before: StepState?, val after: StepState)

    /**
     * What undoing the last tap needs: [changes] to put back, the entry it made ([entryId], deleted
     * again), and the people and places the tap put on it by itself ([links]: not something he added).
     */
    data class Undo(val did: Tap, val ref: String, val at: Long, val entryId: Long?, val links: Set<Long>, val changes: List<Change>) {
        fun encode(): String = HubJson.write(mapOf(
            "did" to did.name, "ref" to ref, "at" to at, "entry" to entryId, "links" to links.sorted(),
            "changes" to changes.map { listOf(it.before?.let(::pack), pack(it.after)) },
        ))

        companion object {
            private fun pack(s: StepState): Map<String, Any?> = mapOf(
                "plan" to s.plan, "step" to s.step, "status" to s.status, "started" to s.started, "ended" to s.ended, "entry" to s.entryId, "gid" to s.entryGid,
            )

            private fun unpack(v: Any?): StepState? {
                @Suppress("UNCHECKED_CAST") val m = v as? Map<String, Any?> ?: return null
                return StepState(
                    HubRecords.str(m, "plan") ?: return null, HubRecords.str(m, "step") ?: return null, HubRecords.str(m, "status") ?: return null,
                    HubRecords.long(m, "started"), HubRecords.long(m, "ended"), HubRecords.long(m, "entry"), HubRecords.str(m, "gid"),
                )
            }

            fun decode(s: String?): Undo? = try {
                @Suppress("UNCHECKED_CAST") val m = s?.let { Json.parse(it) } as? Map<String, Any?>
                val did = m?.let { x -> Tap.values().firstOrNull { it.name == x["did"] } }
                if (m == null || did == null) null else Undo(
                    did, HubRecords.str(m, "ref") ?: "", HubRecords.long(m, "at") ?: 0L, HubRecords.long(m, "entry"),
                    (m["links"] as? List<*>).orEmpty().mapNotNull { it as? Long }.toSet(),
                    (m["changes"] as? List<*>).orEmpty().mapNotNull { c ->
                        val l = c as? List<*> ?: return@mapNotNull null
                        Change(unpack(l.getOrNull(0)), unpack(l.getOrNull(1)) ?: return@mapNotNull null)
                    },
                )
            } catch (e: IllegalArgumentException) {
                null
            }
        }
    }

    /** Still undoable: within [UNDO_MS], and nothing was started since ([latest] is still the entry the tap made, or older than the tap). */
    fun undoLive(u: Undo, latest: Entry?, now: Long): Boolean =
        now >= u.at && now - u.at < UNDO_MS && (if (u.entryId != null) latest?.id == u.entryId else latest == null || latest.start <= u.at)

    /** What undoing writes: each step as it was (`todo` when it had no record), unless it changed since. */
    fun undone(u: Undo, states: Map<String, StepState>): List<StepState> =
        u.changes.filter { states[it.after.ref] == it.after }
            .map { it.before ?: StepState(it.after.plan, it.after.step, StepStatus.TODO) }

    // --- The entry a step makes ---

    /**
     * Its activity: [byTitle] (the keyword rules and names on the title, as for free-written ones)
     * when that found one; else by the kind: a leg is Commute, a task or checklist Chores, when there
     * are such activities; else null (the caller's Other).
     */
    fun activity(step: PlanStep, acts: List<Act>, byTitle: Long?): Long? {
        if (byTitle != null) return byTitle
        fun named(n: String) = acts.filter { !it.archived && it.name.trim().equals(n, ignoreCase = true) }.minByOrNull { it.pos }?.id
        return when (step.kind) {
            LEG -> named("Commute") ?: named("Chores")
            WAIT -> null
            else -> named("Chores")
        }
    }

    val MOM_NAMES = listOf("mom", "momma")

    /**
     * The person link for the `mom` lane when the step has it: the one called Mom or Momma (any case),
     * by title first, then by a vault note's alias; the most used of several. Never a removed one, and
     * never a new one: null then, and the entry just has no person.
     */
    fun momLink(step: PlanStep, links: List<LinkEntry>): Long? {
        if (step.who.none { it.trim().lowercase(Locale.ROOT) in MOM_NAMES }) return null
        fun norm(s: String) = s.trim().lowercase(Locale.ROOT)
        return links.filter { it.kind == LinkKind.PERSON && !it.archived }.mapNotNull { l ->
            val byTitle = MOM_NAMES.indexOf(norm(l.title))
            val rank = if (byTitle >= 0) byTitle else if (l.aliases.any { norm(it) in MOM_NAMES }) MOM_NAMES.size else return@mapNotNull null
            Triple(rank, -l.uses, l.id)
        }.minWithOrNull(compareBy({ it.first }, { it.second }, { it.third }))?.third
    }

    // --- The evening recap ---

    /**
     * The day's steps nobody marked, over by [now]: of active plans (a stale one too: that day still
     * happened), the user's own, starting in [from, to). Not the one being done.
     */
    fun unmarked(plans: List<Plan>, states: Map<String, StepState>, latest: Entry?, from: Long, to: Long, now: Long): List<Pair<Plan, PlanStep>> =
        plans.filter { it.active }.flatMap { p -> p.steps.map { p to it } }
            .filter { (p, s) ->
                val st = states[ref(p.id, s.key)]
                mine(s) && s.start >= from && s.start < to && s.end <= now && open(st) && !onIt(st, latest)
            }.sortedBy { it.second.start }

    // --- The calendar ---

    private val TAG = Regex("\\[backplan:([^\\]\\s]+)]")

    /** The plan an event was made for (`[backplan:<id>]` in its description or title), or null. */
    fun tagOf(text: String?): String? = text?.let { TAG.find(it)?.groupValues?.get(1) }

    /** The planned events the calendar nudge may use: not a live plan's own (its steps are offered instead). */
    fun forNudge(events: List<PlannedEvent>, plans: List<Plan>, now: Long): List<PlannedEvent> {
        val ids = plans.filter { live(it, now) }.map { it.id }.toSet()
        return if (ids.isEmpty()) events else events.filter { it.plan == null || it.plan !in ids }
    }

    // --- Words ---

    /** "5:20" ("17:20" with [h24]) in the plan's zone [tz]; with the zone's name when the phone's clock differs then. */
    fun clock(ms: Long, tz: String, h24: Boolean, here: TimeZone = TimeZone.getDefault()): String {
        // An unknown id would silently become GMT.
        val zone = TimeZone.getTimeZone(tz).takeIf { tz.isNotEmpty() && (it.id == tz) } ?: here
        val c = java.util.Calendar.getInstance(zone)
        c.timeInMillis = ms
        val h = c.get(java.util.Calendar.HOUR_OF_DAY)
        val shown = if (h24) h else if (h % 12 == 0) 12 else h % 12
        val t = shown.toString() + ":" + c.get(java.util.Calendar.MINUTE).toString().padStart(2, '0')
        return if (zone.getOffset(ms) == here.getOffset(ms)) t else t + " " + zone.getDisplayName(zone.inDaylightTime(java.util.Date(ms)), TimeZone.SHORT, Locale.US)
    }
}
