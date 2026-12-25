package com.jono.nowwidget.core

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.TextStyle
import java.time.temporal.IsoFields
import java.util.Locale

/** One day of a week's list note: its (now) note's data, and the title of his own daily note to link to. */
data class WeekDay(val data: DayData, val note: String)

/** Everything a week's list note is made from. [categories]: name and time, most first, over the whole week. */
data class WeekData(val days: List<WeekDay>, val categories: List<Pair<String, Long>> = emptyList(), val notes: Map<String, String> = emptyMap())

/**
 * The weekly list note, `YYYY-Www (now week).md` (ISO week) in the vault's root: lists only, for his own
 * `YYYY-Www` note to embed. Pure and deterministic, like [ObsidianDay]. It's written only where
 * there's no file, a blank one, or exactly what this app last wrote ([write]).
 */
object WeekNote {
    const val FIRST_LINE = "#log-now-week #ai-gen"
    private val OURS = Regex("^\\d{4}-W\\d{2} \\(now week(?: list)?\\)$")
    private val HIS = Regex("^\\d{4}-W\\d{2}$")

    /** The ISO week of a date, `2026-W51`: also the title of his own note for the week. */
    fun key(year: Int, month: Int, day: Int): String {
        val d = LocalDate.of(year, month, day)
        return d.get(IsoFields.WEEK_BASED_YEAR).toString() + "-W" + d.get(IsoFields.WEEK_OF_WEEK_BASED_YEAR).toString().padStart(2, '0')
    }

    /** The Monday of week [key] as (year, month, day); null for something that isn't a week. */
    fun monday(key: String): Triple<Int, Int, Int>? {
        if (!HIS.matches(key)) return null
        val week = key.substring(6).toInt()
        // The 4th of January is always in week 1.
        val first = LocalDate.of(key.substring(0, 4).toInt(), 1, 4).with(DayOfWeek.MONDAY)
        val d = first.plusWeeks(week - 1L)
        return Triple(d.year, d.monthValue, d.dayOfMonth).takeIf { week >= 1 && key(d.year, d.monthValue, d.dayOfMonth) == key }
    }

    fun isSunday(year: Int, month: Int, day: Int): Boolean = LocalDate.of(year, month, day).dayOfWeek == DayOfWeek.SUNDAY

    fun title(key: String): String = "$key (now week)"

    /** Used when a note called [title] is there that this app didn't write. */
    fun otherTitle(key: String): String = "$key (now week list)"

    /** The app's own weekly notes (they're never linkable people or places). */
    fun isOurTitle(title: String): Boolean = OURS.matches(title.trim())

    /** His own weekly notes, `2026-W51`. */
    fun isHisTitle(title: String): Boolean = HIS.matches(title.trim())

    fun embed(title: String): String = "![[$title]]"

    private fun byTime(weights: List<Pair<String, Long>>): List<Pair<String, Long>> {
        val m = LinkedHashMap<String, Long>()
        weights.forEach { (n, ms) -> n.trim().takeIf { it.isNotEmpty() }?.let { m[it] = (m[it] ?: 0L) + ms } }
        return m.entries.filter { it.value >= 60_000L }.map { it.key to it.value }
            .sortedWith(compareByDescending<Pair<String, Long>> { it.second }.thenBy { it.first.lowercase(Locale.ROOT) })
    }

    private fun section(out: ArrayList<String>, name: String, items: List<String>) {
        if (items.isEmpty()) return
        out.add("")
        out.add("## $name")
        items.forEach { out.add("- $it") }
    }

    fun render(w: WeekData): String {
        val out = arrayListOf(FIRST_LINE, "")
        w.days.forEach { d ->
            val name = LocalDate.of(d.data.year, d.data.month, d.data.day).dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.US)
            out.add("- $name " + ObsidianDay.link(d.note))
        }
        val spans = w.days.flatMap { it.data.spans }
        fun list(items: List<Pair<String, Long>>, link: Boolean) = items.map { (n, ms) ->
            (if (link) ObsidianDay.link(n, w.notes[n]) else n) + " " + formatDuration(ms)
        }
        // Each group once per span, even when two of its activities are on it (as in the (now) notes).
        section(out, "time", list(byTime(spans.flatMap { s ->
            (listOf(s.group.ifBlank { s.activity }) + s.also.map { it.group.ifBlank { it.name } }).toSet().map { it to (s.to - s.from) }
        }), false))
        section(out, "categories", list(w.categories, false))
        section(out, "people", list(byTime(spans.flatMap { s -> s.people.distinct().map { it to (s.to - s.from) } }), true))
        section(out, "places", list(byTime(spans.flatMap { s -> s.places.distinct().map { it to (s.to - s.from) } }), true))
        section(out, "plans", PlanDay.weekLines(w.days.map { d ->
            Triple(LocalDate.of(d.data.year, d.data.month, d.data.day).dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.US), d.note, d.data.plans)
        }))
        section(out, "feelings", w.days.mapNotNull { d -> feelings(d.data)?.let { ObsidianDay.link(d.note) + ": " + it } })
        return out.joinToString("\n") + "\n"
    }

    /** A day's moods in order (one said twice in a row once), then its feeling words; null when none. */
    private fun feelings(d: DayData): String? {
        val shown = d.moments.sortedBy { it.ts }
        val moods = ArrayList<String>()
        shown.filter { it.mood.isNotBlank() }.forEach { m ->
            val s = ObsidianDay.feelingPart(m.copy(tags = emptyList()))
            if (moods.lastOrNull() != s) moods.add(s)
        }
        val words = shown.flatMap { it.tags }.map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase(Locale.ROOT) }
        return (moods + listOf(words.joinToString(", "))).filter { it.isNotEmpty() }.joinToString(" · ").ifEmpty { null }
    }

    // --- Writing it ---

    /** What was last written under a note's title: the hash ("" while a write is under way or was cut short) and the file. */
    interface Ledger {
        fun hash(title: String): String?
        fun docId(title: String): String?
        fun save(title: String, docId: String, hash: String)
    }

    sealed class Result {
        /** The note is there and current, under [title]. */
        data class Written(val title: String) : Result()
        data class Unchanged(val title: String) : Result()
        /** Both names are taken by notes this app didn't write (or that were changed since): nothing touched. */
        data class Refused(val why: String) : Result()
        data class Failed(val why: String) : Result()
    }

    /** Whether this app may replace a file holding [bytes]: blank, exactly what it last wrote, or the start of [text] from its own cut-short write. */
    fun ours(bytes: ByteArray, docId: String, stored: String?, storedDoc: String?, text: ByteArray): Boolean {
        if (String(bytes, Charsets.UTF_8).removePrefix("\uFEFF").isBlank()) return true
        if (stored == null) return false
        if (stored.isNotEmpty()) return ObsidianDay.hashBytes(bytes) == stored
        return docId == storedDoc && bytes.size <= text.size && bytes.contentEquals(text.copyOf(bytes.size))
    }

    /**
     * Writes week [key]'s note. A `(now week)` note made elsewhere, or changed since this app wrote it,
     * is left alone and `(now week list)` is used instead; that one by the same rule. Once the second
     * name is in use for a week it stays in use.
     */
    fun write(key: String, text: String, ledger: Ledger, folder: NoteFolder): Result {
        if (monday(key) == null) return Result.Failed("$key isn't a week")
        try {
            val files = folder.files()
            val first = title(key)
            val other = otherTitle(key)
            fun file(t: String) = files.firstOrNull { it.name == "$t.md" }
            val order = if (ledger.hash(other) != null && file(other) != null) listOf(other, first) else listOf(first, other)
            val now = text.toByteArray(Charsets.UTF_8)
            for (t in order) {
                val f = file(t)
                val docId = if (f == null) folder.create("$t.md") else {
                    val bytes = folder.bytes(f.docId)
                    if (!ours(bytes, f.docId, ledger.hash(t), ledger.docId(t), now)) continue
                    if (bytes.contentEquals(now)) {
                        ledger.save(t, f.docId, ObsidianDay.hash(text))
                        return Result.Unchanged(t)
                    }
                    f.docId
                }
                // Blanked first: a write cut short is recognised as this app's own half-written file.
                ledger.save(t, docId, "")
                folder.write(docId, text)
                ledger.save(t, docId, ObsidianDay.hash(text))
                return Result.Written(t)
            }
            return Result.Refused("$first and $other weren't written by this app (or were changed since), so they were left alone")
        } catch (e: SecurityException) {
            throw e
        } catch (e: Exception) {
            return Result.Failed(e.message ?: e.javaClass.simpleName)
        }
    }
}
