package com.jono.nowwidget.core

import java.util.Locale

/**
 * Mom's shower or walk, ticked in Momma Log (com.jono.mommawidget) with one tap: when a step whose
 * `who` includes `mom` is finished and its title says shower (or bath) or walk, Now offers "Log
 * Momma's shower" / "Log Momma's walk" for [SHOW_MS]. Now only opens Momma Log with the kind and
 * the time; nothing about her is kept here beyond this offer, and nothing goes to the hub. No
 * Android in here.
 */
object MommaTick {
    /** How long the offer stays, from the tap that finished the step. */
    const val SHOW_MS = 5L * 60_000L

    enum class Kind(val key: String, val label: String, val short: String) {
        SHOWER("shower", "Log Momma's shower", "Log 🚿"),
        WALK("walk", "Log Momma's walk", "Log 🚶"),
    }

    private val SHOWER = Regex("\\b(shower|showers|showered|showering|bath|baths|bathe|bathes|bathed|bathing|bathtime)\\b")
    private val WALK = Regex("\\b(walk|walks|walked|walking)\\b")

    /** Whether the step has Mom's lane (`mom` or `momma`, any case). */
    fun withMom(step: PlanStep): Boolean = step.who.any { it.trim().lowercase(Locale.ROOT) in PlanSteps.MOM_NAMES }

    /** What finishing [step] can tick for her, or null: only with her lane, and only a shower/bath or a walk. */
    fun kind(step: PlanStep): Kind? {
        if (!withMom(step)) return null
        val t = step.title.lowercase(Locale.ROOT)
        return when {
            SHOWER.containsMatchIn(t) -> Kind.SHOWER
            WALK.containsMatchIn(t) -> Kind.WALK
            else -> null
        }
    }

    /** One offer: step [ref] ([title]) was finished; Momma Log logs it at [at]; offered from [shown]. */
    data class Tick(val ref: String, val kind: Kind, val title: String, val at: Long, val shown: Long) {
        fun encode(): String = HubJson.write(mapOf("ref" to ref, "kind" to kind.key, "title" to title, "at" to at, "shown" to shown))

        companion object {
            fun decode(s: String?): Tick? {
                @Suppress("UNCHECKED_CAST") val m = try {
                    s?.let { Json.parse(it) } as? Map<String, Any?>
                } catch (e: IllegalArgumentException) {
                    null
                } ?: return null
                val kind = Kind.values().firstOrNull { it.key == m["kind"] } ?: return null
                return Tick(
                    HubRecords.str(m, "ref") ?: return null, kind, HubRecords.str(m, "title") ?: "",
                    HubRecords.long(m, "at") ?: return null, HubRecords.long(m, "shown") ?: return null,
                )
            }
        }
    }

    fun live(t: Tick?, now: Long): Boolean = t != null && now >= t.shown && now - t.shown < SHOW_MS

    /**
     * The offer a set of step changes makes: the last one that turned a step of Mom's shower or walk
     * `done` (skipped never offers). Its time is when the step was done ([StepState.ended], else [now]).
     */
    fun from(plans: List<Plan>, changes: List<PlanSteps.Change>, now: Long): Tick? =
        changes.filter { it.after.status == StepStatus.DONE && it.before?.status != StepStatus.DONE }.mapNotNull { c ->
            val (_, s) = PlanSteps.find(plans, c.after.ref) ?: return@mapNotNull null
            kind(s)?.let { Tick(c.after.ref, it, s.title, c.after.ended ?: now, now) }
        }.lastOrNull()

    /** The button for [t]. */
    fun button(t: Tick, main: Boolean = false) = PlanSteps.Button(PlanSteps.Tap.TICK, t.ref, t.kind.label, t.kind.short, main)

    /**
     * [o] with the tick while it's [live]: right after the main button (so the small sizes, which show
     * one or two, still have it), or on its own ("✓ Shower Momma") when nothing else is offered.
     */
    fun withTick(o: PlanSteps.Offer?, t: Tick?, now: Long): PlanSteps.Offer? {
        if (t == null || !live(t, now)) return o
        if (o == null) return PlanSteps.Offer(t.ref, "✓ " + t.title, "", PlanSteps.Phase.FINISHED, listOf(button(t, main = true)))
        if (o.buttons.any { it.tap == PlanSteps.Tap.TICK }) return o
        val at = o.buttons.indexOfFirst { it.main } + 1
        return o.copy(buttons = o.buttons.take(at) + button(t) + o.buttons.drop(at))
    }

    /** Taking back the tap that finished the step takes the offer back too. */
    fun afterUndo(t: Tick?, undone: List<StepState>): Tick? =
        t?.takeIf { k -> undone.none { it.ref == k.ref && it.status != StepStatus.DONE } }
}
