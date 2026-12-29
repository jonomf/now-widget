package com.jono.nowwidget.core

import java.security.MessageDigest
import java.util.Calendar
import java.util.TimeZone

/** One stretch of one activity on a diary day, with the names of what it was linked to. */
data class DaySpan(
    val entryId: Long,
    val activityId: Long,
    val activity: String,
    val emoji: String,
    /** The activity's group; blank when it has none. */
    val group: String,
    val from: Long,
    val to: Long,
    val people: List<String> = emptyList(),
    val places: List<String> = emptyList(),
    val context: String? = null,
    /** Still going: it has no end time yet. */
    val running: Boolean = false,
    /** Free-written words ("fixing the bike"); [activity] is then its category. */
    val title: String? = null,
    /** Extra activities at the same time ("Eat + Family"), in a stable order. */
    val also: List<DayAct> = emptyList(),
) {
    /** What it was: the free-written title, else the activity's name. */
    val label: String get() = FreeWrite.clean(title) ?: activity

    /** "🍽️ Eat + 🏡 Family": the primary (with its emoji) and every extra. */
    val fullLabel: String get() {
        val head = (if (emoji.isNotBlank()) emoji.trim() + " " else "") + label.trim()
        return head + also.joinToString("") { a -> " + " + (if (a.emoji.isNotBlank()) a.emoji.trim() + " " else "") + a.name.trim() }
    }
}

/** An extra activity of a span: its name, emoji and group. */
data class DayAct(val id: Long, val name: String, val emoji: String = "", val group: String = "")

/** A note or feeling, attached to an entry or on its own. */
data class DayMoment(
    val ts: Long,
    val kind: String,
    val entryId: Long? = null,
    /** The mood's name and level (1 is best); blank and null when it has none. */
    val mood: String = "",
    val moodLevel: Int? = null,
    /** The mood's own face; blank means the face for its level. */
    val moodEmoji: String = "",
    val tags: List<String> = emptyList(),
    val title: String = "",
    val text: String = "",
    /** Came in from a Daylio import, not from the phone's own log. */
    val imported: Boolean = false,
    /** A tracker reading, as text ("😴 Woke", "🚶 Walk · 30 min"); blank for notes and feelings. */
    val tracker: String = "",
    /** A one-off event, as text ("📱 Phone w [[Ted]]", links already written); blank for everything else. */
    val event: String = "",
    /**
     * Its entry's main note (see [EntryNote]), decided over the whole entry; null: not decided, so
     * the day's own moments decide (an entry running past 4am may have a later note on the next day).
     */
    val main: Boolean? = null,
)

/** Everything one diary day's note is made from. [month] is 1–12. */
data class DayData(
    val year: Int,
    val month: Int,
    val day: Int,
    val spans: List<DaySpan>,
    val moments: List<DayMoment>,
    val tz: TimeZone = TimeZone.getDefault(),
    /** Link title to the title of the vault note it is bound to by alias, where that differs. */
    val notes: Map<String, String> = emptyMap(),
    /** The night that ended this day (see [Sleep]); null when nothing says. */
    val sleep: SleepLine? = null,
    /** Exercise that day (see [Exercise]), in ms; null or 0 when none. */
    val exerciseMs: Long? = null,
    /** The trackers' day totals ("Water 6 · Caffeine 2 · Meds ✓", see [Tallies]); null when none. */
    val tallies: String? = null,
    /** The activity categories' time that day ("Exercise 1h 20m · Commute 45m", see [Categories.line]); null when none. */
    val categories: String? = null,
    /** The plans that ran that day, planned against actual (see [PlanDay]); empty when none. */
    val plans: List<PlanDay.PlanWent> = emptyList(),
)

/**
 * Writes a diary day as the markdown of a `YYYY-M-D (now).md` note, in the style of his own logs.
 * Pure and deterministic: the same data always gives the same text, so an unchanged day is never
 * rewritten.
 */
object ObsidianDay {
    const val FIRST_LINE = "#log-now #ai-gen"

    /** First lines of notes this app wrote before they were tagged #ai-gen: still ours. */
    val OWN_FIRST_LINES = setOf(FIRST_LINE, "#log-now")

    /** Day key as export_day and export_state store it, and as the file name starts: unpadded. */
    fun key(year: Int, month: Int, day: Int): String = "$year-$month-$day"

    fun fileName(year: Int, month: Int, day: Int): String = key(year, month, day) + " (now).md"

    /** Anything to say about this day at all. */
    fun hasContent(d: DayData): Boolean = d.spans.isNotEmpty() || d.moments.any { momentText(it) != null } || d.plans.isNotEmpty()

    /** Nothing but Daylio-imported check-ins: the day is only written when that's asked for. */
    fun onlyImported(d: DayData): Boolean = d.spans.isEmpty() && d.moments.isNotEmpty() && d.moments.all { it.imported }

    fun hash(text: String): String = hashBytes(text.toByteArray(Charsets.UTF_8))

    /** SHA-256 hex of a file's bytes as they are ([hash] of a text is this of its UTF-8). */
    fun hashBytes(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { b -> String.format("%02x", b.toInt() and 0xFF) }

    /** His short style: 9a, 10:40a, 12p, 3:05p. Past midnight (before 4am) reads the same. */
    fun time(ms: Long, tz: TimeZone): String {
        val c = Calendar.getInstance(tz)
        c.timeInMillis = ms
        val h24 = c.get(Calendar.HOUR_OF_DAY)
        val min = c.get(Calendar.MINUTE)
        val h12 = if (h24 % 12 == 0) 12 else h24 % 12
        val ap = if (h24 < 12) "a" else "p"
        return if (min == 0) "$h12$ap" else "$h12:" + min.toString().padStart(2, '0') + ap
    }

    /**
     * `[[Title]]`, unless the title has something that would break a link (a pipe, a hash,
     * brackets) or a line break: then plain text, so no link is ever half right. A link that is
     * bound to a note under another title (an alias) is `[[Note Title|Link title]]`; if either part
     * would break the link, the link title is written as plain text.
     */
    fun link(name: String, note: String? = null): String {
        val n = clean(name)
        val target = if (note == null) n else clean(note)
        if (broken(n) || broken(target)) return n
        return if (target.equals(n, ignoreCase = false)) "[[$n]]" else "[[$target|$n]]"
    }

    private fun clean(s: String): String = s.replace("\r", " ").replace("\n", " ").trim()

    private fun broken(n: String): Boolean = n.isEmpty() || n.contains('|') || n.contains('#') || n.contains("[[") ||
        n.contains("]]") || n.startsWith("[") || n.endsWith("]")

    /** "a", "a and b", "a, b and c". */
    fun names(items: List<String>): String = when (items.size) {
        0 -> ""
        1 -> items[0]
        else -> items.dropLast(1).joinToString(", ") + " and " + items.last()
    }

    /** A run of back-to-back spans of one activity with the same links, and the entries in it. */
    class Merged(var span: DaySpan, val entries: MutableSet<Long>)

    private fun sameThings(a: DaySpan, b: DaySpan): Boolean =
        a.activityId == b.activityId && sameTitle(a.title, b.title) && a.also.map { it.id }.toSet() == b.also.map { it.id }.toSet() &&
            a.people.toSet() == b.people.toSet() &&
            a.places.toSet() == b.places.toSet() && a.context == b.context

    /** Both plain, or the same free-written title (any case). */
    private fun sameTitle(a: String?, b: String?): Boolean {
        val x = FreeWrite.clean(a)
        val y = FreeWrite.clean(b)
        return if (x == null || y == null) x == y else x.equals(y, ignoreCase = true)
    }

    /** Back-to-back spans of the same activity, title and links become one. Also used by the calendar export. */
    fun merge(spans: List<DaySpan>): List<Merged> {
        val out = ArrayList<Merged>()
        spans.sortedBy { it.from }.forEach { s ->
            val last = out.lastOrNull()
            if (last != null && sameThings(last.span, s) && s.from <= last.span.to) {
                last.span = last.span.copy(to = maxOf(last.span.to, s.to), running = s.running)
                last.entries.add(s.entryId)
            } else {
                out.add(Merged(s, linkedSetOf(s.entryId)))
            }
        }
        return out
    }

    /** The name with the most time; the first one seen wins a tie. */
    private fun top(weights: List<Pair<String, Long>>): List<String> {
        val m = LinkedHashMap<String, Long>()
        weights.forEach { (n, ms) -> if (n.isNotBlank()) m[n] = (m[n] ?: 0L) + ms }
        return m.entries.sortedByDescending { it.value }.map { it.key }
    }

    private fun header(d: DayData): Pair<String, String?> {
        val place = top(d.spans.flatMap { s -> s.places.map { it to (s.to - s.from) } }).firstOrNull()
        val people = top(d.spans.flatMap { s -> s.people.map { it to (s.to - s.from) } })
        val context = top(d.spans.mapNotNull { s -> s.context?.let { it to (s.to - s.from) } }).firstOrNull()
        val parts = ArrayList<String>()
        if (place != null) parts.add("At " + link(place, d.notes[place]))
        if (people.isNotEmpty()) parts.add("w " + names(people.map { link(it, d.notes[it]) }))
        if (context != null) parts.add("in " + link(context, d.notes[context]))
        return parts.joinToString(" ") to context
    }

    fun feelingPart(m: DayMoment): String {
        val mood = if (m.mood.isBlank()) "" else {
            val face = m.moodEmoji.ifBlank { levelFace(m.moodLevel ?: 3) }
            "$face ${m.mood.trim()}"
        }
        val tags = m.tags.map { it.trim() }.filter { it.isNotEmpty() }.joinToString(", ")
        return listOf(mood, tags).filter { it.isNotEmpty() }.joinToString(" · ")
    }

    /** The words after a moment's time, possibly over several lines; null when there's nothing. */
    fun momentText(m: DayMoment): String? {
        val title = m.title.replace("\r", " ").replace("\n", " ").trim()
        val reading = m.tracker.replace("\r", " ").replace("\n", " ").trim()
        val event = m.event.replace("\r", " ").replace("\n", " ").trim()
        val head = listOf(if (title.isEmpty()) "" else "**$title**", reading, event, feelingPart(m)).filter { it.isNotEmpty() }
            .joinToString(" ")
        val text = m.text.replace("\r\n", "\n").replace('\r', '\n').trim().lines().joinToString("\n") { it.trimEnd() }
        return when {
            head.isEmpty() && text.isEmpty() -> null
            text.isEmpty() -> head
            head.isEmpty() -> text
            else -> "$head — $text"
        }
    }

    /** One bullet. Continuation lines sit under the text so a multi-line note stays in its item. */
    private fun bullet(sb: MutableList<String>, indent: String, time: String, body: String) {
        val lines = body.split("\n")
        sb.add("$indent- $time ${lines[0]}")
        lines.drop(1).forEach { sb.add(if (it.isEmpty()) "" else "$indent  $it") }
    }

    private class Item(val time: Long, val order: Int, val lines: List<String>)

    /**
     * The day's moments as the note shows them: a mood only when it differs from the day's previous
     * mood, and feeling words only when they differ from the previous set (in time order). A feeling
     * left with nothing to say drops out. The log itself keeps every check-in as it was.
     */
    fun changesOnly(moments: List<DayMoment>): java.util.IdentityHashMap<DayMoment, DayMoment> {
        val out = java.util.IdentityHashMap<DayMoment, DayMoment>()
        var lastMood: String? = null
        var lastTags: Set<String>? = null
        moments.sortedBy { it.ts }.forEach { m ->
            val mood = m.mood.trim().lowercase()
            val tags = m.tags.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
            var shown = m
            if (mood.isNotEmpty()) {
                if (mood == lastMood) shown = shown.copy(mood = "", moodLevel = null, moodEmoji = "")
                lastMood = mood
            }
            if (tags.isNotEmpty()) {
                if (tags == lastTags) shown = shown.copy(tags = emptyList())
                lastTags = tags
            }
            out[m] = shown
        }
        return out
    }

    /**
     * The note that goes on a span's own line ("🎨 Hobby — painting the fence"): the main note of
     * one of its entries, when exactly one of them has one and it's a single line. Otherwise none,
     * and every note stays a sub-bullet with its time.
     */
    private fun inlineNote(attached: List<DayMoment>, mains: Set<DayMoment>): DayMoment? {
        val own = attached.filter { it in mains }
        val only = own.singleOrNull() ?: return null
        return only.takeIf { !EntryNote.clean(it.text).contains('\n') }
    }

    fun render(d: DayData): String {
        val out = ArrayList<String>()
        out.add(FIRST_LINE)
        if (d.spans.isEmpty() && d.moments.none { momentText(it) != null }) {
            // A plan's steps with nothing logged (all unmarked, say) still show, so they aren't lost.
            out.addAll(PlanDay.section(d.plans, d.tz))
            return out.joinToString("\n") + "\n"
        }

        val (head, headContext) = header(d)
        if (head.isNotEmpty()) out.add(head)
        // The night that ended this day, in full: "😴 11:40p–7:10a · 7h30".
        d.sleep?.let { out.add(Sleep.text(it, d.tz)) }
        out.add("")

        val shown = changesOnly(d.moments)
        val merged = merge(d.spans)
        val byEntry = HashMap<Long, Int>()
        merged.forEachIndexed { i, m -> m.entries.forEach { byEntry[it] = i } }
        val attached = merged.map { ArrayList<DayMoment>() }
        val loose = ArrayList<DayMoment>()
        val sorted = d.moments.sortedBy { it.ts }
        // Each entry's main note is its description: on the activity's own line when it's one line.
        val mains = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<DayMoment, Boolean>())
        EntryNote.mainIndexes(sorted).values.forEach { mains.add(sorted[it]) }
        sorted.forEach { m ->
            val i = m.entryId?.let { byEntry[it] }
            if (i != null) attached[i].add(m) else loose.add(m)
        }

        val items = ArrayList<Item>()
        merged.forEachIndexed { i, m ->
            val s = m.span
            val lines = ArrayList<String>()
            val sb = StringBuilder("- ")
            sb.append(time(s.from, d.tz)).append('–')
            if (!s.running) sb.append(time(s.to, d.tz))
            sb.append(' ')
            sb.append(s.fullLabel)
            val inline = inlineNote(attached[i], mains)
            if (inline != null) sb.append(" — ").append(EntryNote.clean(inline.text))
            if (s.people.isNotEmpty()) sb.append(" w ").append(names(s.people.map { link(it, d.notes[it]) }))
            if (s.places.isNotEmpty()) sb.append(" at ").append(names(s.places.map { link(it, d.notes[it]) }))
            if (s.context != null && s.context != headContext) sb.append(" in ").append(link(s.context, d.notes[s.context]))
            if (s.running) sb.append(" (running)")
            lines.add(sb.toString())
            attached[i].forEach { mo ->
                if (mo === inline) return@forEach
                momentText(shown[mo] ?: mo)?.let { bullet(lines, "\t", time(mo.ts, d.tz), it) }
            }
            items.add(Item(s.from, 0, lines))
        }
        loose.forEach { mo ->
            momentText(shown[mo] ?: mo)?.let {
                val lines = ArrayList<String>()
                bullet(lines, "", time(mo.ts, d.tz), it)
                items.add(Item(mo.ts, 1, lines))
            }
        }
        items.sortedWith(compareBy<Item>({ it.time }, { it.order })).forEach { out.addAll(it.lines) }

        // Each plan that ran, planned against actual; unmarked steps say so, never assumed done.
        out.addAll(PlanDay.section(d.plans, d.tz))

        val totals = LinkedHashMap<String, Long>()
        // Each group once per span, even when two of its activities are on it.
        d.spans.forEach { s ->
            (listOf(s.group.ifBlank { s.activity }) + s.also.map { it.group.ifBlank { it.name } }).toSet().forEach { g ->
                totals[g] = (totals[g] ?: 0L) + (s.to - s.from)
            }
        }
        val sleepMs = d.sleep?.ms?.takeIf { it > 0 }
        val exercise = d.exerciseMs?.takeIf { it > 0 }
        val tallies = d.tallies?.replace("\r", " ")?.replace("\n", " ")?.trim()?.takeIf { it.isNotEmpty() }
        val categories = d.categories?.replace("\r", " ")?.replace("\n", " ")?.trim()?.takeIf { it.isNotEmpty() }
        if (totals.isNotEmpty() || sleepMs != null || exercise != null || tallies != null || categories != null) {
            out.add("")
            out.add("## totals")
            if (totals.isNotEmpty()) out.add("- " + totals.entries.sortedByDescending { it.value }
                .joinToString(" · ") { (g, ms) -> g + " " + formatDuration(ms) })
            // Activities that others count toward ("Bike → Exercise"), right under the groups.
            if (categories != null) out.add("- $categories")
            if (sleepMs != null) out.add("- Sleep " + Sleep.duration(sleepMs))
            if (exercise != null) out.add("- Exercise " + formatDuration(exercise))
            if (tallies != null) out.add("- $tallies")
        }
        return out.joinToString("\n") + "\n"
    }
}
