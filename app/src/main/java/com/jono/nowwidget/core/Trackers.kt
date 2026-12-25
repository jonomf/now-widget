package com.jono.nowwidget.core

import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * Trackers: things he logs now and then that aren't an activity or a feeling (when he went to bed,
 * a walk, a glass of water). Each reading is a moment of kind `tracker` at its own time. Pure, so
 * it's unit-tested; the Store reads and writes the rows.
 */
object TrackerKind {
    /** Tap and it's logged ("💊 Meds"). */
    const val TOGGLE = "toggle"
    /** One of its options ("🚶 Walk"); with a unit, an optional amount too ("· 30 min"). */
    const val PICK = "pick"
    const val NUMBER = "number"
    const val TEXT = "text"
    /** A moment in time ("😴 Woke"): the reading's own time is the value. */
    const val TIME = "time"
    val ALL = listOf(TOGGLE, PICK, NUMBER, TEXT, TIME)

    fun label(kind: String): String = when (kind) {
        TOGGLE -> "Tap to log"
        PICK -> "Pick one"
        NUMBER -> "Number"
        TEXT -> "Text"
        TIME -> "A time"
        else -> kind
    }
}

/** The built-in trackers, found by this mark (so a rename keeps their rules). */
object TrackerPreset {
    const val BED = "sleep-bed"
    const val WOKE = "sleep-woke"
    const val EXERCISE = "exercise"
    /** Glasses of water: a number, one tap on the panel adds 1. */
    const val WATER = "water"
    /** Coffee, tea…: a pick with optional cups. */
    const val CAFFEINE = "caffeine"
    /** Tap when taken; an optional note. No medication names are seeded. */
    const val MEDS = "meds"
    /** A number in lb; the day shows its last reading. */
    const val WEIGHT = "weight"
    /** The people garden's texts, calls and hangs (core/Garden.kt): hidden from the Track section and Customize. */
    const val CONTACT = "contact"
}

data class Tracker(
    val id: Long,
    val name: String,
    val emoji: String,
    val kind: String,
    /** A pick's choices, in order. */
    val options: List<String>,
    /** A number's unit ("kg"), or a pick's amount unit ("min"); blank for none. */
    val unit: String,
    val pos: Int,
    val archived: Boolean,
    val preset: String? = null,
) {
    val label: String get() = if (emoji.isBlank()) name.trim() else emoji.trim() + " " + name.trim()
}

/** One reading: a tracker moment. */
data class Reading(
    val momentId: Long,
    val ts: Long,
    val trackerId: Long,
    val value: String,
    val amount: Double?,
    val entryId: Long? = null,
)

object Trackers {
    /** A pick's options as typed, one per line: trimmed, blanks and repeats (any case) dropped. */
    fun parseOptions(text: String): List<String> {
        val seen = HashSet<String>()
        return text.replace("\r", "\n").split('\n').map { it.trim() }.filter { it.isNotEmpty() && seen.add(it.lowercase(Locale.ROOT)) }
    }

    fun optionsText(options: List<String>): String = options.joinToString("\n")

    /** Whether readings of [t] carry a number: always for a number, optional for a pick with a unit. */
    fun hasAmount(t: Tracker): Boolean = t.kind == TrackerKind.NUMBER || (t.kind == TrackerKind.PICK && t.unit.isNotBlank())

    /** "30", "2.5", "-1"; null for anything that isn't a plain number. */
    fun parseAmount(s: String): Double? {
        val t = s.trim().replace(',', '.')
        if (t.isEmpty()) return null
        val d = t.toDoubleOrNull() ?: return null
        return if (d.isNaN() || d.isInfinite()) null else d
    }

    /** 30.0 → "30", 2.5 → "2.5", 1/3 → "0.33". */
    fun number(d: Double): String {
        if (d == Math.rint(d) && Math.abs(d) < 1e12) return d.toLong().toString()
        return String.format(Locale.US, "%.2f", d).trimEnd('0').trimEnd('.')
    }

    /** "30 min", "72.5 kg", "8". */
    fun amountText(amount: Double, unit: String): String = if (unit.isBlank()) number(amount) else number(amount) + " " + unit.trim()

    /**
     * What one tap on the panel's chip logs for a number tracker, with no editor: 1 for the Water
     * preset ("+1 glass"); null for the others (they open the editor; holding the chip always does).
     */
    fun quickAmount(t: Tracker): Double? = if (t.kind == TrackerKind.NUMBER && t.preset == TrackerPreset.WATER) 1.0 else null

    /** The − / ＋ step of an amount: 5 for minutes (Exercise), 1 for anything else (cups, glasses, lb). */
    fun amountStep(t: Tracker): Int {
        val u = t.unit.trim().lowercase(Locale.ROOT)
        return if (t.kind == TrackerKind.PICK && (u == "min" || u == "mins" || u == "minutes")) 5 else 1
    }

    /** Whether a reading of [t] can carry a short note of its own (a toggle: "💊 Meds — with food"). */
    fun hasNote(t: Tracker): Boolean = t.kind == TrackerKind.TOGGLE

    /** One step of a number's − / ＋ buttons. */
    fun step(amount: Double?, by: Int, min: Double? = null): Double {
        val v = (amount ?: 0.0) + by
        return if (min != null && v < min) min else v
    }

    /** Whether this would be a reading worth saving. */
    fun valid(t: Tracker, value: String, amount: Double?): Boolean = when (t.kind) {
        TrackerKind.PICK -> value.isNotBlank()
        TrackerKind.NUMBER -> amount != null
        TrackerKind.TEXT -> value.isNotBlank()
        else -> true
    }

    /** What a reading saves as its value: '1' for a toggle, '' for a time and a number, the words otherwise. */
    fun valueFor(t: Tracker, value: String): String = when (t.kind) {
        TrackerKind.TOGGLE -> "1"
        TrackerKind.TIME, TrackerKind.NUMBER -> ""
        else -> value.trim()
    }

    /** Whether readings of [t] carry words: a pick's choice or a text. */
    fun hasValue(t: Tracker): Boolean = t.kind == TrackerKind.PICK || t.kind == TrackerKind.TEXT

    /**
     * An edited reading's (value, amount): the new ones where the tracker's kind uses them, the old
     * ones kept where it doesn't (or the tracker is gone), so an edit never wipes what's there.
     */
    fun edited(t: Tracker?, oldValue: String, oldAmount: Double?, value: String, amount: Double?): Pair<String, Double?> {
        if (t == null) return oldValue to oldAmount
        val v = if (hasValue(t)) value.trim() else oldValue
        val a = if (hasAmount(t)) amount else oldAmount
        return v to a
    }

    /** What a reading saves as its amount: only where [hasAmount]. */
    fun amountFor(t: Tracker, amount: Double?): Double? = if (hasAmount(t)) amount else null

    /** True when the text starts with something that isn't a letter or digit, like an emoji ("🚶 Walk"). */
    fun startsWithSymbol(s: String): Boolean {
        val t = s.trim()
        if (t.isEmpty()) return false
        val cp = t.codePointAt(0)
        return !Character.isLetterOrDigit(cp)
    }

    /**
     * A reading as text, in the diary's style (no time):
     * - toggle and time: "😴 Woke"
     * - pick: the option when it has its own emoji ("🚶 Walk"), else "🏃 Exercise · Swim"; then " · 30 min"
     * - number: "⚖️ Weight · 72.5 kg"
     * - text: "📖 Reading · Dune"
     * A reading of a tracker that's gone is "Tracker · value".
     */
    fun label(t: Tracker?, value: String, amount: Double?): String {
        val v = value.replace('\r', ' ').replace('\n', ' ').trim()
        if (t == null) {
            val parts = listOfNotNull(v.takeIf { it.isNotEmpty() && it != "1" }, amount?.let { number(it) })
            return (listOf("Tracker") + parts).joinToString(" · ")
        }
        // A stored amount always shows, even if the tracker has since lost its unit.
        val amountPart = amount?.let { amountText(it, t.unit) }
        val head = when (t.kind) {
            TrackerKind.PICK -> if (v.isEmpty()) t.label else if (startsWithSymbol(v)) v else t.label + " · " + v
            TrackerKind.TEXT -> if (v.isNotEmpty()) t.label + " · " + v else t.label
            else -> t.label
        }
        return if (amountPart != null) "$head · $amountPart" else head
    }

    /** The trackers the panel's Track section shows: not removed, in his order. */
    fun shown(all: List<Tracker>): List<Tracker> = all.filter { !it.archived && it.preset != TrackerPreset.CONTACT }.sortedWith(compareBy({ it.pos }, { it.id }))

    /**
     * The panel's time choices for a time tracker: now, 15 and 30 minutes ago. "Set time…" picks a
     * clock time, which [pickedTime] turns into a moment no later than now.
     */
    fun timeChoices(now: Long): List<Pair<String, Long>> = listOf("Now" to now, "−15" to now - 15 * 60_000L, "−30" to now - 30 * 60_000L)

    /** A clock time picked for a reading: today at that time, or yesterday when that would be after [now]. */
    fun pickedTime(now: Long, hour: Int, minute: Int, tz: TimeZone = TimeZone.getDefault()): Long {
        val c = Calendar.getInstance(tz)
        c.timeInMillis = now
        c.set(Calendar.HOUR_OF_DAY, hour)
        c.set(Calendar.MINUTE, minute)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        if (c.timeInMillis > now) c.add(Calendar.DAY_OF_MONTH, -1)
        return c.timeInMillis
    }
}

/**
 * The (now) note's tracker totals for one diary day, from the built-in presets (found by their
 * mark, so a rename keeps working; the line uses the current names):
 * - Water and Caffeine: counts, each reading adding its amount or 1 ("Water 6 · Caffeine 2")
 * - Meds: "Meds ✓" when any was logged
 * - Weight: the day's last reading ("Weight 172.4 lb")
 * Other trackers aren't totalled. Null when there's nothing to say.
 */
object Tallies {
    private val ORDER = listOf(TrackerPreset.WATER, TrackerPreset.CAFFEINE, TrackerPreset.MEDS, TrackerPreset.WEIGHT)

    /** [readings]: the day's readings (any order); [trackers]: every tracker by id, removed ones too. */
    fun line(trackers: Map<Long, Tracker>, readings: List<Reading>): String? {
        val parts = ArrayList<String>()
        for (preset in ORDER) {
            val t = trackers.values.filter { it.preset == preset }.minByOrNull { it.id } ?: continue
            val rs = readings.filter { it.trackerId == t.id }.sortedWith(compareBy({ it.ts }, { it.momentId }))
            if (rs.isEmpty()) continue
            val name = t.name.replace('\r', ' ').replace('\n', ' ').trim()
            if (name.isEmpty()) continue
            when (preset) {
                TrackerPreset.WATER, TrackerPreset.CAFFEINE -> {
                    val n = rs.sumOf { it.amount ?: 1.0 }
                    if (n > 0.0) parts.add(name + " " + Trackers.number(n))
                }
                TrackerPreset.MEDS -> parts.add("$name ✓")
                TrackerPreset.WEIGHT -> rs.lastOrNull { it.amount != null }?.amount?.let { parts.add(name + " " + Trackers.amountText(it, t.unit)) }
            }
        }
        return if (parts.isEmpty()) null else parts.joinToString(" · ")
    }
}

/** A night's sleep: when he went to bed and woke ([bed] null when only the waking is known). */
data class SleepLine(val bed: Long?, val woke: Long, val fromEntry: Boolean) {
    val ms: Long? get() = bed?.let { woke - it }
}

/**
 * Sleep, from what's already in the log (nothing is stored twice):
 * - **The Sleep activity:** a run of Sleep (back-to-back Sleep spans) that ends in the morning is
 *   the night: its start is Bed, its end is Woke.
 * - **The Bed and Woke trackers:** for when he forgot to tap Sleep. They're used when there's no
 *   such run, and they correct a run they fall inside (a Woke reading during the run is when he
 *   really woke; a Bed reading during it is when he really went to bed).
 * A night belongs to the diary day he woke up on: its wake-up falls between 2am and 4pm of that
 * day (the diary day starts at 4am).
 */
object Sleep {
    const val WAKE_FROM_MS = -2 * 3_600_000L
    const val WAKE_TO_MS = 12 * 3_600_000L
    /** A Sleep run shorter than this is a nap, not the night. */
    const val MIN_NIGHT_MS = 2 * 3_600_000L
    /** A Bed reading this long before a Sleep run still counts as that night's bedtime. */
    const val BED_BEFORE_MS = 3 * 3_600_000L
    /** A Bed reading counts for a Woke reading at most this long after it. */
    const val MAX_NIGHT_MS = 16 * 3_600_000L

    /** How far before the diary day's start to read entries and readings so the whole night is seen. */
    const val LOOK_BACK_MS = 2 * 3_600_000L + MAX_NIGHT_MS

    /** Back-to-back spans (each [from, to)) become runs; [running] spans are left out (no wake-up yet). */
    fun runs(spans: List<Pair<Long, Long>>): List<Pair<Long, Long>> {
        val out = ArrayList<Pair<Long, Long>>()
        spans.sortedBy { it.first }.forEach { s ->
            val last = out.lastOrNull()
            if (last != null && s.first <= last.second) out[out.size - 1] = last.first to maxOf(last.second, s.second)
            else out.add(s)
        }
        return out
    }

    /**
     * The night that ends on the diary day starting at [dayStart]. [sleepRuns]: finished Sleep runs
     * (see [runs]); [beds] / [wokes]: the times of Bed and Woke readings near that day.
     */
    fun forDay(dayStart: Long, sleepRuns: List<Pair<Long, Long>>, beds: List<Long>, wokes: List<Long>): SleepLine? {
        val from = dayStart + WAKE_FROM_MS
        val to = dayStart + WAKE_TO_MS
        val run = sleepRuns.filter { it.second in from until to && it.second - it.first >= MIN_NIGHT_MS }
            .maxByOrNull { it.second - it.first }
        if (run != null) {
            val woke = wokes.filter { it > run.first && it <= run.second }.maxOrNull() ?: run.second
            // A Bed reading during the run, or up to BED_BEFORE_MS before it (Bed, then tapped Sleep later): the latest.
            val bed = beds.filter { it >= run.first - BED_BEFORE_MS && it < woke }.maxOrNull() ?: run.first
            return SleepLine(bed, woke, fromEntry = true)
        }
        val woke = wokes.filter { it in from until to }.maxOrNull() ?: return null
        val bed = beds.filter { it < woke && woke - it <= MAX_NIGHT_MS }.maxOrNull()
        return SleepLine(bed, woke, fromEntry = false)
    }

    /** "7h30", "45m", "8h00". */
    fun duration(ms: Long): String {
        val m = Math.max(0L, ms) / 60_000L
        return if (m < 60L) "${m}m" else "${m / 60L}h" + (m % 60L).toString().padStart(2, '0')
    }

    /** "😴 11:40p–7:10a · 7h30", or "😴 woke 7:10a" when bedtime isn't known. */
    fun text(s: SleepLine, tz: TimeZone): String {
        val bed = s.bed ?: return "😴 woke " + ObsidianDay.time(s.woke, tz)
        return "😴 " + ObsidianDay.time(bed, tz) + "–" + ObsidianDay.time(s.woke, tz) + " · " + duration(s.woke - bed)
    }

    /** The average length of the nights whose bedtime is known; null when there are none. */
    fun average(nights: List<SleepLine>): Long? {
        val known = nights.mapNotNull { it.ms }.filter { it > 0 }
        return if (known.isEmpty()) null else known.sum() / known.size
    }
}

/**
 * Exercise on a diary day, from what's in the log: time on the Move activity, plus the Exercise
 * tracker's readings. A reading logged during a Move span describes that span ("it was a walk"),
 * so its minutes aren't counted again.
 */
object Exercise {
    /**
     * [moveSpans]: [from, to) of Move that day (Move and whatever counts toward it, so stretches may
     * overlap: they're merged first and count once); [readings]: (time, minutes or null). Total ms.
     */
    fun ms(moveSpans: List<Pair<Long, Long>>, readings: List<Pair<Long, Double?>>): Long {
        val move = merge(moveSpans).sumOf { it.second - it.first }
        val extra = readings.filter { (ts, _) -> moveSpans.none { ts >= it.first && ts <= it.second } }
            .sumOf { (_, min) -> ((min ?: 0.0) * 60_000.0).toLong().coerceAtLeast(0L) }
        return move + extra
    }

    /** Overlapping or touching stretches as one, oldest first; empty ones dropped. */
    fun merge(spans: List<Pair<Long, Long>>): List<Pair<Long, Long>> {
        val out = ArrayList<Pair<Long, Long>>()
        spans.filter { it.second > it.first }.sortedBy { it.first }.forEach { s ->
            val last = out.lastOrNull()
            if (last != null && s.first <= last.second) out[out.size - 1] = last.first to maxOf(last.second, s.second) else out.add(s)
        }
        return out
    }

    /** The activities that are Move: the Move activity and everything that counts toward it ([Categories.descendants]). */
    fun moveActs(move: Long?, parents: Map<Long, Set<Long>>): Set<Long> =
        if (move == null) emptySet() else setOf(move) + Categories.descendants(move, parents)

    /** Whether the day had any exercise: Move ran, or any Exercise reading. */
    fun did(moveSpans: List<Pair<Long, Long>>, readings: List<Pair<Long, Double?>>): Boolean =
        readings.isNotEmpty() || moveSpans.any { it.second > it.first }

    /** "4 of 7 days", "12 of 30 days · 2.8 a week". */
    fun daysText(days: Int, of: Int): String {
        val base = "$days of $of day" + if (of == 1) "" else "s"
        if (of < 14) return base
        val perWeek = days * 7.0 / of
        return base + " · " + String.format(Locale.US, "%.1f", perWeek) + " a week"
    }
}
