package com.jono.nowwidget.core

/**
 * Following another device's taps on a plan's steps (hub/PROTOCOL.md, "Following another device's
 * taps"): Backplan marks a step doing or done with `follow: true`, and the phone's Now follows. Also
 * when the phone pulls the hub more often. No Android in here; the Store does the writes.
 */
object PlanFollow {
    /** A record older than this (by its `v`) never acts: it's history, not a tap. */
    const val MAX_AGE_MS = 30L * 60_000L

    /** While a plan is live, the hub is pulled about this often (else the 15-minute poll). */
    const val FAST_MS = 2L * 60_000L

    /** A plan is live for the fast pull when a step of `me` starts within this long. */
    const val FAST_AHEAD_MS = 60L * 60_000L

    /** How many records that acted are remembered, so none acts twice. */
    const val REMEMBER = 50

    /** What following a record does: start the step's entry at [at], or end it at [at] and go idle. */
    sealed class Act {
        abstract val ref: String
        abstract val at: Long
    }

    data class Start(override val ref: String, override val at: Long) : Act()
    data class End(override val ref: String, override val at: Long) : Act()

    /** The name a record acted under: one version of one step from one device. */
    fun key(gid: String, v: Long, dev: String): String = "$gid@$v@$dev"

    /**
     * Whether record [r], just taken in as [state], asks the phone to follow: it's another device's
     * ([self] is this phone), says `follow: true`, is at most [MAX_AGE_MS] old, changes the status
     * of the phone's copy from before it ([had]; none counts as `todo`), and hasn't acted already
     * ([acted], by [key]). A record that asks is remembered whether or not it ends up doing anything.
     */
    fun asks(r: Map<String, Any?>, self: String, state: StepState, had: StepState?, acted: Set<String>, now: Long): Boolean {
        if (!HubRecords.bool(r, "follow")) return false
        val dev = HubRecords.str(r, "dev")?.takeIf { it.isNotEmpty() } ?: return false
        if (dev == self) return false
        val v = HubRecords.long(r, "v") ?: return false
        if (now - v > MAX_AGE_MS) return false
        val gid = HubRecords.str(r, "id") ?: return false
        if (key(gid, v, dev) in acted) return false
        return state.status != (had?.status ?: StepStatus.TODO)
    }

    /**
     * What following [state] does, given the [latest] entry (idle included). `doing`: start its entry,
     * unless what's on is already its own, from its `started` but not before what's on started and
     * never in the future. `done`/`skipped`: when what's on is its entry, end that at `ended` (not
     * before its start, never in the future). Anything else: nothing.
     */
    fun decide(state: StepState, latest: Entry?, now: Long): Act? = when (state.status) {
        StepStatus.DOING ->
            if (latest?.plan == state.ref) null
            else Start(state.ref, maxOf(minOf(state.started ?: now, now), latest?.start ?: Long.MIN_VALUE))
        StepStatus.DONE, StepStatus.SKIPPED ->
            if (latest == null || latest.plan != state.ref) null
            else End(state.ref, maxOf(minOf(state.ended ?: now, now), latest.start))
        else -> null
    }

    /** The remembered keys after [new] acted: the newest [REMEMBER], oldest first. */
    fun remember(had: List<String>, new: List<String>): List<String> = (had.filter { it !in new } + new).takeLast(REMEMBER)

    /**
     * Whether to pull the hub every [FAST_MS]: a live plan has a step of `me` being done, or one still
     * open that's due now or starts within [FAST_AHEAD_MS].
     */
    fun fast(plans: List<Plan>, states: Map<String, StepState>, now: Long): Boolean =
        plans.any { p ->
            PlanSteps.live(p, now) && p.steps.any { s ->
                val st = states[PlanSteps.ref(p.id, s.key)]?.status ?: StepStatus.TODO
                PlanSteps.mine(s) && (st == StepStatus.DOING ||
                    ((st == StepStatus.TODO || st == StepStatus.PAUSED) && s.start - now <= FAST_AHEAD_MS && now < s.end))
            }
        }
}
