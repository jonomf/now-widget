package com.jono.nowwidget.core

/**
 * A diary day as its panel tells it (DayPanelActivity): oldest first, one row for each thing done, and
 * under it what was noted along the way. A [Mark] is anything that happened at one moment without
 * changing what was on: a feeling, a note, a reading. No Android in here.
 */
object DayStory {
    /**
     * [emoji] and [words] say what it was, [people] who it was with, [note] what was written about it.
     * [feeling]: a mood, so it's also shown on the row itself. [event]: the moment's id, when it's one of his
     * events (or a contact from the people garden, which is the same kind of thing but edited elsewhere: null).
     */
    data class Mark(
        val ts: Long, val emoji: String, val words: String, val note: String,
        val people: List<Link> = emptyList(), val feeling: Boolean = false, val event: Long? = null,
    )

    /**
     * What was on from [from] to [to]; [acts] the main one first. [entry] is null when nothing was logged
     * then (its marks stand by themselves), and [quiet] is a stretch of nothing in particular.
     */
    data class Row(
        val entry: Entry?, val from: Long, val to: Long, val running: Boolean,
        val name: String, val acts: List<Act>, val people: List<Link>, val place: Link?, val context: Link?,
        val marks: List<Mark>,
    ) {
        val quiet: Boolean get() = entry != null && entry.activityId == IDLE
        val ms: Long get() = to - from
        /** The last feeling noted in it. */
        val felt: Mark? get() = marks.lastOrNull { it.feeling }
    }

    /** A quiet stretch shorter than this, with nothing noted in it, isn't worth a row. */
    const val QUIET_MS = 15 * 60_000L

    /** What the marks need to be put into words. */
    class Words(
        val moods: Map<Long, Mood>, val tags: Map<Long, FeelingTag>, val trackers: Map<Long, Tracker>,
    )

    fun mark(m: Moment, w: Words, acts: Map<Long, Act> = emptyMap(), links: Map<Long, Link> = emptyMap()): Mark {
        Events.shown(listOf(m), acts.values.toList(), links.values.toList(), w.trackers.values.toList()).firstOrNull()?.let { e ->
            val what = listOf(e.name, e.who.joinToString(", ") { it.title }).filter { it.isNotBlank() }.joinToString(" · ")
            return Mark(m.ts, e.emoji.ifBlank { if (e.who.isEmpty()) "•" else "" }, what, e.note.trim(), e.who, event = m.id.takeIf { m.isEvent })
        }
        if (m.kind == MomentKind.TRACKER) {
            return Mark(m.ts, "", Trackers.label(m.trackerId?.let { w.trackers[it] }, m.value, m.amount), m.text.trim())
        }
        val mood = m.moodId?.let { w.moods[it] }
        val tags = m.tags.mapNotNull { w.tags[it] }
        val words = (listOfNotNull(mood?.name?.takeIf { it.isNotBlank() }) + tags.map { it.label }).joinToString(", ")
        return Mark(
            m.ts, mood?.let { it.emoji.ifBlank { levelFace(it.level) } } ?: "",
            listOf(words, m.title.trim()).filter { it.isNotEmpty() }.joinToString(" · "), m.text.trim(), feeling = mood != null,
        )
    }

    /** The day's rows. [running]: the entry that's still going on, if it's in this day. */
    fun rows(spans: List<Span>, running: Long?, moments: List<Moment>, acts: Map<Long, Act>, links: Map<Long, Link>, w: Words): List<Row> {
        val ordered = spans.sortedBy { it.from }
        val shown = ordered.map { it.entry.id }.toSet()
        // A moment goes with the entry it was noted on, else with whatever was on at the time.
        val under = moments.sortedBy { it.ts }.groupBy { m ->
            m.entryId?.takeIf { it in shown } ?: ordered.lastOrNull { m.ts >= it.from && m.ts < it.to }?.entry?.id
        }
        val rows = ordered.mapNotNull { s ->
            val e = s.entry
            val marks = under[e.id].orEmpty().map { mark(it, w, acts, links) }
            if (e.activityId == IDLE && marks.isEmpty() && s.ms < QUIET_MS) return@mapNotNull null
            val linked = e.links.sorted().mapNotNull { links[it] }
            Row(
                e, s.from, s.to, e.id == running,
                if (e.activityId == IDLE) "" else FreeWrite.name(e.title, acts[e.activityId]),
                Together.acts(e).filter { it != IDLE }.mapNotNull { acts[it] },
                linked.filter { it.kind == LinkKind.PERSON }, linked.firstOrNull { it.kind == LinkKind.PLACE },
                e.contextId?.let { links[it] }, marks,
            )
        }
        val loose = under[null].orEmpty().map { m ->
            Row(null, m.ts, m.ts, false, "", emptyList(), emptyList(), null, null, listOf(mark(m, w, acts, links)))
        }
        return (rows + loose).sortedBy { it.from }
    }

    /** The time logged, each minute once. */
    fun logged(rows: List<Row>): Long = rows.filter { it.entry != null && !it.quiet }.sumOf { it.ms }

    /** How much taller a row is for its length (dp): longer is taller, but a whole evening doesn't fill the screen. */
    fun extraHeight(ms: Long): Int = (Math.sqrt(ms / 60_000.0) * 3.5).toInt().coerceIn(0, 54)
}

/** People's faces, by name: Flick has the pictures (docs/FLICK.md). */
object Faces {
    fun key(name: String) = name.trim().lowercase()

    /** As Flick matches them: the same name, else the only one whose first name it is; never a guess between two. */
    fun match(name: String, have: Collection<String>): String? {
        val k = key(name)
        if (k.isEmpty()) return null
        have.firstOrNull { key(it) == k }?.let { return it }
        return have.filter { key(it).substringBefore(' ') == k }.distinctBy { key(it) }.singleOrNull()
    }

    fun initials(name: String): String =
        name.trim().split(' ').filter { it.isNotBlank() }.take(2).joinToString("") { it.take(1).uppercase() }.ifEmpty { "?" }

    /** Always the same colour for the same person, dark enough for white letters (as in Flick). */
    fun color(name: String): Int = COLORS[Math.abs(key(name).hashCode() % COLORS.size)]

    private val COLORS = intArrayOf(
        0xFF3F6FB5.toInt(), 0xFFB5533F.toInt(), 0xFF2F8558.toInt(), 0xFF8A5BC0.toInt(),
        0xFFA8447A.toInt(), 0xFF1F7F8C.toInt(), 0xFF96691F.toInt(), 0xFF5A6B2B.toInt(),
    )
}
