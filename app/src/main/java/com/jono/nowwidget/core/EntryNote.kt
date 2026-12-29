package com.jono.nowwidget.core

/**
 * An entry's note is its description ("painting the fence"): the main note is the latest plain note
 * on it (kind note: no mood, no feeling words, not a reading, no title); earlier ones stay as timed
 * notes. The widget's 📝 always adds a new note at the time it's saved ([add]); a note changes only
 * when it's opened directly for editing ([edit]), and goes away only when he empties it and
 * confirms. Nothing else ever removes a note with words ([guarded]). While nothing is on, the idle
 * stretch's latest loose note is the one. No Android in here.
 */
object EntryNote {

    /** A plain note with words: the kind that can be an entry's description (same rule as the export's). */
    fun isPlain(m: Moment): Boolean =
        m.kind == MomentKind.NOTE && m.trackerId == null && m.moodId == null && m.tags.isEmpty() && m.title.isBlank() &&
            clean(m.text).isNotEmpty()

    /**
     * The main note: the latest plain note (by time, then id) on entry [entryId]; when idle (null),
     * the latest loose one at or after [since] (the idle stretch's start). [imported] ones never count.
     */
    fun main(moments: List<Moment>, entryId: Long?, since: Long?, imported: Set<Long> = emptySet()): Moment? =
        moments.filter { isPlain(it) && it.id !in imported }
            .filter { m -> if (entryId != null) m.entryId == entryId else m.entryId == null && (since == null || m.ts >= since) }
            .maxWithOrNull(compareBy<Moment>({ it.ts }, { it.id }))

    enum class Save { NONE, CREATE, UPDATE, DELETE, ASK_DELETE }

    /** The 📝 box (add mode): words make a new note; an empty box does nothing, never deletes. */
    fun add(text: String): Save = if (clean(text).isEmpty()) Save.NONE else Save.CREATE

    /**
     * Saving the box opened on one note to edit it ([note] as it is now, read again; null when it
     * was removed meanwhile): changed words update it in place (same time); emptied, it asks before
     * deleting; when it's gone, words make a new note and nothing is removed.
     */
    fun edit(note: Moment?, text: String): Save {
        val t = clean(text)
        return when {
            note == null -> if (t.isEmpty()) Save.NONE else Save.CREATE
            t.isEmpty() -> Save.ASK_DELETE
            t == clean(note.text) -> Save.NONE
            else -> Save.UPDATE
        }
    }

    /**
     * A note, feeling or event with words, which nothing but his own confirmed delete may remove (kind,
     * text, whether it's a tracker reading). Readings, and notes or feelings without words, aren't.
     */
    fun guarded(kind: String, text: String?, reading: Boolean): Boolean =
        (kind == MomentKind.NOTE || kind == MomentKind.FEELING || kind == MomentKind.EVENT) && !reading && clean(text ?: "").isNotEmpty()

    /**
     * Leaving the box without Save (Close, a tap outside, Back, Home): typed words are never lost.
     * Adding ([editing] false): words make a new note. Editing [note]: changed words are saved; an
     * emptied box keeps the note as it was (only Save, then a confirm, deletes); a note removed
     * meanwhile gets the words as a new one.
     */
    fun leave(note: Moment?, text: String, editing: Boolean): Save =
        if (!editing) add(text) else edit(note, text).let { if (it == Save.ASK_DELETE) Save.NONE else it }

    /**
     * The notes already there, shown above the 📝 box: notes with words on entry [entryId] (when idle,
     * null: the loose ones at or after [since]), newest first. Feelings and readings aren't listed.
     */
    fun earlier(moments: List<Moment>, entryId: Long?, since: Long?): List<Moment> =
        moments.filter { it.kind == MomentKind.NOTE && guarded(it.kind, it.text, it.trackerId != null) }
            .filter { m -> if (entryId != null) m.entryId == entryId else m.entryId == null && (since == null || m.ts >= since) }
            .sortedWith(compareByDescending<Moment> { it.ts }.thenByDescending { it.id })

    /**
     * What saving [text] does to the main note [main] (as it is now, read again at save time):
     * nothing to nothing is nothing; new words make one; changed words update it in place (same
     * time); emptied, it's deleted. Whitespace around the words doesn't count.
     * [entryGone]: the entry the box was opened for went away meanwhile, so [main] is some other
     * entry's note: never touch it; words only ever make a new note (on what's on now).
     */
    fun save(main: Moment?, text: String, entryGone: Boolean = false): Save {
        val t = clean(text)
        return when {
            entryGone -> if (t.isEmpty()) Save.NONE else Save.CREATE
            main == null -> if (t.isEmpty()) Save.NONE else Save.CREATE
            t.isEmpty() -> Save.DELETE
            t == clean(main.text) -> Save.NONE
            else -> Save.UPDATE
        }
    }

    fun clean(text: String): String = text.replace("\r\n", "\n").replace('\r', '\n').trim()

    /**
     * For the (now) note: the main note of each entry among [moments] (in their order: by time,
     * then id), as the index of that moment in the list. A plain note with words only; imported ones
     * and those on no entry don't count. When the caller marked moments with [DayMoment.main]
     * (decided over the whole entry, which may run past this diary day), that marking is used.
     */
    fun mainIndexes(moments: List<DayMoment>): Map<Long, Int> {
        if (moments.any { it.main != null }) {
            val marked = HashMap<Long, Int>()
            moments.forEachIndexed { i, m -> if (m.main == true && m.entryId != null && isPlain(m)) marked[m.entryId] = i }
            return marked
        }
        val out = HashMap<Long, Int>()
        val best = HashMap<Long, Long>()
        moments.forEachIndexed { i, m ->
            val e = m.entryId ?: return@forEachIndexed
            if (!isPlain(m)) return@forEachIndexed
            val prev = best[e]
            if (prev == null || m.ts >= prev) {
                best[e] = m.ts
                out[e] = i
            }
        }
        return out
    }

    fun isPlain(m: DayMoment): Boolean =
        m.kind == MomentKind.NOTE && !m.imported && m.tracker.isBlank() && m.title.isBlank() && m.mood.isBlank() &&
            m.tags.isEmpty() && clean(m.text).isNotEmpty()
}

/**
 * `[[` autocomplete in a note: what's being typed as a link, and putting the chosen one in.
 * No Android in here.
 */
object NoteLinks {
    /** A link being typed: `[[` starts at [start], [query] is what's after it up to the cursor. */
    data class Open(val start: Int, val query: String)

    /**
     * The link being typed at [cursor]: the last `[[` before it with no `]]`, `[[` or line break
     * between; null when the cursor isn't inside one.
     */
    fun open(text: String, cursor: Int): Open? {
        if (cursor < 2 || cursor > text.length) return null
        val before = text.substring(0, cursor)
        val start = before.lastIndexOf("[[")
        if (start < 0) return null
        val q = before.substring(start + 2)
        if (q.contains("]]") || q.contains('\n') || q.contains('[') || q.contains('|') || q.length > 60) return null
        return Open(start, q)
    }

    /**
     * [text] with the open link at [cursor] replaced by [link] (already `[[…]]`), swallowing a `]]`
     * right after the cursor (from an editor that closes brackets); and where the cursor goes, after it.
     */
    fun complete(text: String, cursor: Int, link: String): Pair<String, Int>? {
        val o = open(text, cursor) ?: return null
        var end = cursor
        if (text.startsWith("]]", end)) end += 2
        val out = text.substring(0, o.start) + link + text.substring(end)
        return out to (o.start + link.length)
    }
}
