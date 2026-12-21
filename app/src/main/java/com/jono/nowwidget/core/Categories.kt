package com.jono.nowwidget.core

/**
 * Activity categories: any activity can count toward other activities ("parents"), e.g. Bike and
 * Swim → Exercise, Train and Drive → Commute, Exercise → Body. Tags, not a tree: an activity can have
 * several parents, parents can have parents, and loops are refused. A parent can be an ordinary
 * activity with a button (Commute) or a category-only name with no button (Exercise).
 *
 * An entry counts toward category C when any of its activities (primary or extra) is C or has C as an
 * ancestor. Time per category is the union of the time those entries cover, so overlapping spans and
 * "Bike + Commute" entries never count twice within one category. Idle never counts.
 *
 * [parents] maps an activity id to the ids it counts toward (child → parents). No Android in here.
 */
object Categories {
    /** Every activity [id] counts toward, through any number of steps (not [id] itself). Safe on a loop. */
    fun ancestors(id: Long, parents: Map<Long, Set<Long>>): Set<Long> {
        val out = LinkedHashSet<Long>()
        val todo = ArrayDeque<Long>()
        parents[id]?.let { todo.addAll(it) }
        while (todo.isNotEmpty()) {
            val p = todo.removeFirst()
            if (p == id || !out.add(p)) continue
            parents[p]?.let { todo.addAll(it) }
        }
        return out
    }

    /** Every activity that counts toward [id], through any number of steps (not [id] itself). */
    fun descendants(id: Long, parents: Map<Long, Set<Long>>): Set<Long> {
        val children = HashMap<Long, MutableSet<Long>>()
        parents.forEach { (c, ps) -> ps.forEach { p -> children.getOrPut(p) { LinkedHashSet() }.add(c) } }
        val out = LinkedHashSet<Long>()
        val todo = ArrayDeque<Long>()
        children[id]?.let { todo.addAll(it) }
        while (todo.isNotEmpty()) {
            val c = todo.removeFirst()
            if (c == id || !out.add(c)) continue
            children[c]?.let { todo.addAll(it) }
        }
        return out
    }

    /** Whether making [parent] a parent of [child] would close a loop (or is [child] itself). */
    fun wouldCycle(child: Long, parent: Long, parents: Map<Long, Set<Long>>): Boolean =
        parent == child || child in ancestors(parent, parents)

    /**
     * The parents [child] can have out of [wanted], in [wanted]'s order: [child]'s own parents are
     * replaced by these, and each one is taken unless it would close a loop with the ones taken
     * before it (or is idle, or [child] itself).
     */
    fun allowed(child: Long, wanted: Collection<Long>, parents: Map<Long, Set<Long>>): List<Long> {
        val graph = HashMap(parents)
        graph[child] = emptySet()
        val out = ArrayList<Long>()
        for (p in wanted.distinct()) {
            if (p == IDLE || wouldCycle(child, p, graph)) continue
            out.add(p)
            graph[child] = out.toSet()
        }
        return out
    }

    /** The activities [child] may be given as parents in an editor: not itself, not idle, nothing that counts toward it. */
    fun choices(child: Long?, all: Collection<Long>, parents: Map<Long, Set<Long>>): List<Long> {
        if (child == null) return all.filter { it != IDLE }
        val below = descendants(child, parents)
        return all.filter { it != IDLE && it != child && it !in below }
    }

    /** The activities that are categories: something counts toward them. */
    fun withChildren(parents: Map<Long, Set<Long>>): Set<Long> =
        parents.entries.flatMap { (c, ps) -> ps.filter { it != c } }.toSet()

    /** What one entry's activities count toward: each of them and all their ancestors. Idle never counts. */
    fun covered(acts: Collection<Long>, parents: Map<Long, Set<Long>>, cache: MutableMap<Long, Set<Long>>? = null): Set<Long> {
        val out = LinkedHashSet<Long>()
        acts.filter { it != IDLE }.forEach { a ->
            out.add(a)
            out.addAll(cache?.getOrPut(a) { ancestors(a, parents) } ?: ancestors(a, parents))
        }
        out.remove(IDLE)
        return out
    }

    /** A stretch of time and the activities on it (the primary and any extras). */
    data class Piece(val from: Long, val to: Long, val acts: Collection<Long>)

    /** A span as a [Piece]: its entry's primary and extras; an idle entry has none. */
    fun piece(s: Span): Piece = Piece(s.from, s.to, if (s.entry.activityId == IDLE) emptyList() else Together.acts(s.entry))

    /**
     * Time per activity in [from, to): the union of the time covered by every piece that counts
     * toward it (pieces are clipped to the range). Every activity with time is in the map, the
     * categories and the plain ones alike; [only], when given, keeps just those ids.
     */
    fun totals(pieces: List<Piece>, parents: Map<Long, Set<Long>>, from: Long, to: Long, only: Set<Long>? = null): Map<Long, Long> {
        val spans = HashMap<Long, MutableList<LongArray>>()
        // Ancestors once per activity: a month has thousands of pieces but few activities.
        val cache = HashMap<Long, Set<Long>>()
        for (p in pieces) {
            val a = maxOf(p.from, from)
            val b = minOf(p.to, to)
            if (b <= a) continue
            for (c in covered(p.acts, parents, cache)) {
                if (only != null && c !in only) continue
                spans.getOrPut(c) { ArrayList() }.add(longArrayOf(a, b))
            }
        }
        val out = HashMap<Long, Long>()
        spans.forEach { (c, list) -> union(list).takeIf { it > 0 }?.let { out[c] = it } }
        return out
    }

    /** [totals] of [spans] (see [piece]). */
    fun spanTotals(spans: List<Span>, parents: Map<Long, Set<Long>>, from: Long, to: Long, only: Set<Long>? = null): Map<Long, Long> =
        totals(spans.map { piece(it) }, parents, from, to, only)

    /** The categories' time only (activities something counts toward), each over the whole range. */
    fun categoryTotals(pieces: List<Piece>, parents: Map<Long, Set<Long>>, from: Long, to: Long): Map<Long, Long> =
        totals(pieces, parents, from, to, withChildren(parents))

    /**
     * Per diary day (4am to 4am): the categories' time on each day starting at [dayStarts] (each day
     * runs to the next 4am by [DiaryDay.add]). A piece across 4am is split between the days.
     */
    fun byDay(pieces: List<Piece>, parents: Map<Long, Set<Long>>, dayStarts: List<Long>, tz: java.util.TimeZone = java.util.TimeZone.getDefault()): Map<Long, Map<Long, Long>> =
        dayStarts.associateWith { d -> categoryTotals(pieces, parents, d, DiaryDay.add(d, 1, tz)) }

    /**
     * The categories as a (now) note line, "Exercise 1h 20m · Commute 45m": most time first (ties by
     * name), only categories with at least a minute; null when none. [names] gives each id's name.
     * [hide]: left out of the line (archived categories, whose time still went to their own parents;
     * the Move activity, which has the note's own Exercise line).
     */
    fun line(totals: Map<Long, Long>, names: (Long) -> String?, hide: Set<Long> = emptySet()): String? {
        val items = items(totals, names, hide)
        if (items.isEmpty()) return null
        return items.joinToString(" · ") { (n, ms) -> n + " " + formatDuration(ms) }
    }

    /** The same as names and times, for the weekly note's list. */
    fun items(totals: Map<Long, Long>, names: (Long) -> String?, hide: Set<Long> = emptySet()): List<Pair<String, Long>> =
        totals.entries.filter { it.value >= 60_000L && it.key !in hide }
            .mapNotNull { (id, ms) -> names(id)?.trim()?.takeIf { it.isNotEmpty() }?.let { it to ms } }
            .sortedWith(compareByDescending<Pair<String, Long>> { it.second }.thenBy { it.first.lowercase() })

    /** The 4am that starts the week (Monday, as the weekly diary note's ISO week) holding the diary day at [dayStart]. */
    fun weekStart(dayStart: Long, tz: java.util.TimeZone = java.util.TimeZone.getDefault()): Long {
        val (y, m, d) = DiaryDay.date(dayStart, tz)
        val c = java.util.Calendar.getInstance(tz)
        c.clear()
        c.set(y, m - 1, d)
        val back = (c.get(java.util.Calendar.DAY_OF_WEEK) + 5) % 7 // Monday 0 … Sunday 6
        return DiaryDay.add(DiaryDay.startOf(y, m, d, tz), -back, tz)
    }

    /** The 4am that starts the month (its 1st) holding the diary day at [dayStart]. */
    fun monthStart(dayStart: Long, tz: java.util.TimeZone = java.util.TimeZone.getDefault()): Long {
        val (y, m, _) = DiaryDay.date(dayStart, tz)
        return DiaryDay.startOf(y, m, 1, tz)
    }

    /** Length of the union of half-open intervals [a, b). */
    private fun union(list: MutableList<LongArray>): Long {
        list.sortBy { it[0] }
        var total = 0L
        var curA = Long.MIN_VALUE
        var curB = Long.MIN_VALUE
        for (iv in list) {
            if (iv[0] > curB) {
                if (curB > curA) total += curB - curA
                curA = iv[0]
                curB = iv[1]
            } else if (iv[1] > curB) {
                curB = iv[1]
            }
        }
        if (curB > curA) total += curB - curA
        return total
    }
}
