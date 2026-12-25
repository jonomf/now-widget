package com.jono.nowwidget.core

import kotlin.math.ln
import kotlin.math.max

/**
 * The people garden (docs/GARDEN.md): one plant per person you keep in touch with. Time since you last
 * hung out grows it toward a bloom ("ready to pick"); time since any contact (a text, a call, a hang)
 * makes it droop ("thirsty"); long ignored, it goes dormant, and any contact revives it. No Android.
 */

/** A rest: the person's clocks don't run from [from] until [to] (null: still resting). */
data class Rest(val from: Long, val to: Long?)

/**
 * A person's garden settings, kept on their link (hub key `garden`, see hub/PROTOCOL.md). [on] false:
 * taken out of the garden (kept, so a later add keeps the rhythms). [since]: when they were added,
 * which is where their clocks start if there's no contact yet. [plan]: a hang planned for that time.
 */
data class GardenTend(
    val on: Boolean = true,
    val since: Long,
    val textDays: Int = Garden.DEFAULT_TEXT,
    val hangDays: Int = Garden.DEFAULT_HANG,
    val rest: List<Rest> = emptyList(),
    val plan: Long? = null,
)

/** One contact with a person: [kind] is [Garden.TEXT], [Garden.CALL] or [Garden.HANG]. */
data class Touch(val ts: Long, val kind: String)

enum class Phase { GROW, BUD, BLOOM, WILT, DORMANT }

/** What the widget's cell shows, most urgent first in [Garden.urgency]. */
enum class Cell { BLOOM, WILT, DORMANT, THIRSTY, PLAN, REST, BUD, GROW }

/** How long a bloom lasts, how long it fades and when a plant goes dormant, as shares of the person's rhythms. */
data class Tune(val bloom: Double = 0.6, val wilt: Double = 1.0, val dorm: Double = 2.0)

data class PlantState(
    val phase: Phase,
    /** Time since the last hang, as a share of the hang rhythm (1 = due). */
    val r: Double,
    /** Time since the last contact, as a share of the texting rhythm (over 1 = thirsty). */
    val w: Double,
    /** How far through fading (0 to 1) while [phase] is [Phase.WILT]. */
    val pw: Double,
    val resting: Boolean,
    /** A planned hang still to come (or today). */
    val plan: Long?,
    /** A planned hang whose day is over with no hang logged since: did it happen? */
    val passed: Long?,
    val lastContact: Long?,
    val lastHang: Long?,
    val hangs: Int,
) {
    val thirsty: Boolean get() = w > 1 && phase != Phase.DORMANT
    val ready: Boolean get() = phase == Phase.BLOOM || phase == Phase.WILT
    /** Bigger with more hangs over the years; it never shrinks. */
    val size: Double get() = (0.8 + ln(1.0 + hangs) / 7).coerceIn(0.8, 1.3)
}

object Garden {
    const val DAY = 86_400_000L
    const val DEFAULT_TEXT = 14
    const val DEFAULT_HANG = 30

    const val TEXT = "text"
    const val CALL = "call"
    const val HANG = "hang"

    /** Time with someone in Now counts as a hang from this long (back-to-back entries with them add up). */
    const val HANG_MS = 30 * 60_000L
    /** Entries with them this close together are one stretch. */
    private const val JOIN_MS = 10 * 60_000L

    /** The contact tracker's options (its readings' values), in order: text, call, hang. */
    val OPTIONS = listOf("💬 Texted", "📞 Called", "🤝 Hung out")

    /** The rhythms you can step through. */
    val LADDER = listOf(1, 2, 3, 4, 5, 7, 10, 14, 21, 30, 45, 60, 90, 120, 180, 270, 365)

    fun step(days: Int, up: Boolean): Int =
        if (up) LADDER.firstOrNull { it > days } ?: LADDER.last() else LADDER.lastOrNull { it < days } ?: LADDER.first()

    /** A contact reading's kind from its value; null for anything else. */
    fun kindOf(value: String): String? {
        val v = value.lowercase()
        return when {
            "hung" in v || "hang" in v -> HANG
            "call" in v -> CALL
            "text" in v -> TEXT
            else -> null
        }
    }

    fun valueOf(kind: String): String = when (kind) {
        HANG -> OPTIONS[2]
        CALL -> OPTIONS[1]
        else -> OPTIONS[0]
    }

    /**
     * Contact from Now's own log: every stretch of entries with [link] (doing something, not idle) is a
     * contact at its start, and a hang once it adds up to [HANG_MS]. [spans] oldest first.
     */
    fun fromSpans(spans: List<Span>, link: Long): List<Touch> {
        val out = ArrayList<Touch>()
        var start = -1L
        var end = -1L
        fun close() {
            if (start >= 0) out.add(Touch(start, if (end - start >= HANG_MS) HANG else CALL))
            start = -1L
        }
        for (s in spans) {
            if (s.entry.activityId == IDLE || link !in s.entry.links) continue
            if (start >= 0 && s.from - end > JOIN_MS) close()
            if (start < 0) start = s.from
            end = max(end, s.to)
        }
        close()
        return out
    }

    /** How much of [a, b) was spent resting. */
    fun restIn(rest: List<Rest>, a: Long, b: Long): Long =
        rest.sumOf { r -> max(0L, minOf(r.to ?: b, b) - max(r.from, a)) }

    fun resting(rest: List<Rest>, now: Long): Boolean = rest.any { it.from <= now && (it.to == null || it.to > now) }

    fun state(t: GardenTend, touches: List<Touch>, now: Long, tune: Tune = Tune()): PlantState {
        val past = touches.filter { it.ts <= now }
        val lastContact = past.maxOfOrNull { it.ts }
        val hangs = past.filter { it.kind == HANG }
        val lastHang = hangs.maxOfOrNull { it.ts }
        val hFrom = lastHang ?: t.since
        val wFrom = lastContact ?: t.since
        val hAge = max(0L, now - hFrom - restIn(t.rest, hFrom, now))
        val wAge = max(0L, now - wFrom - restIn(t.rest, wFrom, now))
        val r = hAge.toDouble() / (max(1, t.hangDays) * DAY)
        val w = wAge.toDouble() / (max(1, t.textDays) * DAY)
        var pw = 0.0
        val phase = when {
            r >= 1 + tune.bloom + tune.wilt && w >= tune.dorm -> Phase.DORMANT
            r >= 1 + tune.bloom -> {
                pw = ((r - 1 - tune.bloom) / tune.wilt).coerceIn(0.0, 1.0)
                Phase.WILT
            }
            r >= 1 -> Phase.BLOOM
            r >= 0.6 -> Phase.BUD
            else -> Phase.GROW
        }
        // A plan counts until the end of its day; a hang from three days before it on settles it.
        val settled = t.plan != null && lastHang != null && lastHang >= t.plan - 3 * DAY
        val plan = t.plan?.takeIf { !settled && now < it + DAY }
        val passed = t.plan?.takeIf { !settled && now >= it + DAY }
        return PlantState(phase, r, w, pw, resting(t.rest, now), plan, passed, lastContact, lastHang, hangs.size)
    }

    fun cell(s: PlantState): Cell = when {
        s.resting -> Cell.REST
        s.plan != null -> Cell.PLAN
        s.phase == Phase.BLOOM -> Cell.BLOOM
        s.phase == Phase.WILT -> Cell.WILT
        s.phase == Phase.DORMANT -> Cell.DORMANT
        s.w > 1 -> Cell.THIRSTY
        s.phase == Phase.BUD -> Cell.BUD
        else -> Cell.GROW
    }

    /** Who's most ready, highest first; below 0 never asks for anything (resting, or a hang planned). */
    fun urgency(s: PlantState): Double = when (cell(s)) {
        Cell.REST, Cell.PLAN -> -1.0
        Cell.WILT -> 5 + s.pw
        Cell.BLOOM -> 3 + s.r
        Cell.DORMANT -> 2.5
        Cell.THIRSTY -> 1 + s.w
        else -> 0.0
    }

    /** The one thing to do: hang out, say hi, text, or nothing. */
    fun verb(s: PlantState): String = when (cell(s)) {
        Cell.BLOOM, Cell.WILT -> "hang out"
        Cell.DORMANT -> "say hi"
        Cell.THIRSTY -> "text"
        Cell.PLAN -> "planned"
        Cell.REST -> "resting"
        else -> "all good"
    }

    /** A few words for under a name. */
    fun short(s: PlantState): String = when (cell(s)) {
        Cell.REST -> "resting"
        Cell.PLAN -> "hang planned"
        Cell.BLOOM -> "ready to pick"
        Cell.WILT -> "past bloom"
        Cell.DORMANT -> "dormant"
        Cell.THIRSTY -> "thirsty"
        Cell.BUD -> "budding"
        Cell.GROW -> "growing"
    }

    /** The status line, in full. [day] formats a time as a day ("Tue, Dec 29"). */
    fun words(s: PlantState, t: GardenTend, now: Long, day: (Long) -> String): String {
        if (s.resting) return "Resting: clocks paused"
        s.plan?.let { return "Hang planned for ${day(it)}" }
        val head = when (s.phase) {
            Phase.DORMANT -> "Dormant: one text revives it"
            Phase.WILT -> "Past bloom: hang out soon"
            Phase.BLOOM -> "Ready to pick: hang out"
            Phase.BUD -> {
                val left = ((1 - s.r) * t.hangDays).let { kotlin.math.ceil(it).toInt() }.coerceAtLeast(1)
                "Budding: hang due in about $left ${if (left == 1) "day" else "days"}"
            }
            Phase.GROW -> "Growing"
        }
        return if (!s.thirsty) head else if (s.phase == Phase.GROW || s.phase == Phase.BUD) "Thirsty: text or call" else "$head · thirsty"
    }

    /** "2 ready · 3 thirsty · 1 dormant", or "All tended". [compact] leaves dormant out. */
    fun summary(states: Collection<PlantState>, compact: Boolean = false): String {
        val cells = states.map { cell(it) }
        val ready = cells.count { it == Cell.BLOOM || it == Cell.WILT }
        val thirsty = cells.count { it == Cell.THIRSTY }
        val dormant = cells.count { it == Cell.DORMANT }
        val bits = ArrayList<String>()
        if (ready > 0) bits.add("$ready ready")
        if (thirsty > 0) bits.add("$thirsty thirsty")
        if (dormant > 0 && !compact) bits.add("$dormant dormant")
        return bits.joinToString(" · ").ifEmpty { "All tended" }
    }

    /** A contact reading in the (now) note: "💬 Texted [[Sam]]" ([links] already written as links). */
    fun noteLine(value: String, links: List<String>): String {
        val v = value.replace('\r', ' ').replace('\n', ' ').trim().ifEmpty { "🌱 Contact" }
        return if (links.isEmpty()) v else v + " " + ObsidianDay.names(links)
    }

    /** "today", "yesterday", "5d ago". */
    fun ago(ts: Long?, now: Long): String {
        if (ts == null) return "never"
        val d = ((DiaryDay.start(now) - DiaryDay.start(ts)) / DAY).toInt()
        return when {
            d <= 0 -> "today"
            d == 1 -> "yesterday"
            else -> "${d}d ago"
        }
    }

    /** A colour for a person, the same on every device: a hue from their name. */
    fun hue(title: String): Int {
        var h = 0
        for (c in title.trim().lowercase()) h = (h * 31 + c.code) and 0x7fffffff
        return (h % 360)
    }

    // --- Rest and plans ---

    /** Starts a rest at [now], or ends the one under way. */
    fun toggleRest(t: GardenTend, now: Long): GardenTend =
        if (resting(t.rest, now)) t.copy(rest = t.rest.map { if (it.from <= now && (it.to == null || it.to > now)) it.copy(to = now) else it })
        else t.copy(rest = t.rest + Rest(now, null))

    // --- The hub record (a link's `garden` key) ---

    fun record(t: GardenTend): Map<String, Any?> = linkedMapOf(
        "on" to t.on, "since" to t.since, "text" to t.textDays.toLong(), "hang" to t.hangDays.toLong(),
        "rest" to t.rest.map { listOf(it.from, it.to) }, "plan" to t.plan,
    )

    /** A `garden` value from the hub (or the phone's own store); null when it can't be made sense of. */
    fun parse(v: Any?): GardenTend? {
        @Suppress("UNCHECKED_CAST") val m = v as? Map<String, Any?> ?: return null
        val since = HubRecords.long(m, "since") ?: return null
        val rest = (m["rest"] as? List<*>).orEmpty().mapNotNull { p ->
            val l = p as? List<*> ?: return@mapNotNull null
            val from = (l.getOrNull(0) as? Number)?.toLong() ?: return@mapNotNull null
            val to = (l.getOrNull(1) as? Number)?.toLong()
            if (to != null && to < from) null else Rest(from, to)
        }
        return GardenTend(
            on = m["on"] != false,
            since = since,
            textDays = (HubRecords.long(m, "text")?.toInt() ?: DEFAULT_TEXT).coerceIn(1, 3650),
            hangDays = (HubRecords.long(m, "hang")?.toInt() ?: DEFAULT_HANG).coerceIn(1, 3650),
            rest = rest,
            plan = HubRecords.long(m, "plan"),
        )
    }

    fun write(t: GardenTend): String = HubJson.write(record(t))

    fun read(text: String?): GardenTend? = text?.let { runCatching { parse(Json.parse(it)) }.getOrNull() }
}
