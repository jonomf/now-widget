package com.jono.nowwidget.core

/**
 * One-off events: something that happened at a moment while whatever was on went on ("just messaged
 * Sam, about the trip"). An event is a [Moment] of kind [MomentKind.EVENT]: what it was (an activity)
 * and who it's about are its refs, its words are the text. It's never an entry, so it starts and ends
 * nothing and adds no time to any total. No Android in here.
 */
object Events {
    /** The kinds of ref, as moment_ref and the hub have them. */
    const val ACTIVITY = "activity"
    const val LINK = "link"
    /** The most of an event's note that Flick is sent. */
    const val NOTE_MAX = 200

    /** An event's refs: what it was first, then the people, each once. */
    fun refs(actId: Long?, people: Collection<Long>): List<Pair<String, Long>> =
        listOfNotNull(actId?.takeIf { it != IDLE }?.let { ACTIVITY to it }) + people.distinct().map { LINK to it }

    /** Whether there's anything to log. */
    fun hasContent(actId: Long?, people: Collection<Long>, text: String): Boolean =
        actId != null || people.isNotEmpty() || EntryNote.clean(text).isNotEmpty()

    /** "📱 Phone w Sam and Ana"; without an activity "w Sam"; with neither, "" (its words say it). */
    fun label(act: Act?, who: List<String>): String = listOf(
        act?.let { listOf(it.emoji.trim(), it.name.trim()).filter { s -> s.isNotEmpty() }.joinToString(" ") } ?: "",
        if (who.isEmpty()) "" else "w " + ObsidianDay.names(who),
    ).filter { it.isNotEmpty() }.joinToString(" ")

    /** One event as it's shown on the day: when, what (both blank: only words), who, and its note. */
    data class Shown(val momentId: Long, val at: Long, val name: String, val emoji: String, val who: List<Link>, val note: String)

    /**
     * The events among [moments], oldest first: his own, and the people garden's texts, calls and
     * hangs (readings of the contact tracker: "💬 Texted"), which are the same kind of thing.
     */
    fun shown(moments: List<Moment>, acts: List<Act>, links: List<Link>, trackers: List<Tracker>): List<Shown> {
        val byAct = acts.associateBy { it.id }
        val byLink = links.associateBy { it.id }
        val contact = trackers.firstOrNull { it.preset == TrackerPreset.CONTACT }?.id
        return moments.sortedWith(compareBy({ it.ts }, { it.id })).mapNotNull { m ->
            val who = m.linkIds.mapNotNull { byLink[it] }
            when {
                m.isEvent -> m.actId?.let { byAct[it] }.let { a -> Shown(m.id, m.ts, a?.name ?: "", a?.emoji ?: "", who, m.text) }
                contact != null && m.trackerId == contact -> {
                    // "💬 Texted": the reading's value is its emoji and its word.
                    val v = m.value.trim()
                    Shown(m.id, m.ts, v.substringAfter(' ', v).trim(), if (' ' in v) v.substringBefore(' ') else "🌱", who, m.text)
                }
                else -> null
            }
        }
    }

    private val CONTACT_WORDS = setOf("phone", "call", "calls", "text", "texts", "message", "messages", "messaging", "email", "mail", "chat")

    /** An activity that's mostly a moment ("Phone", "Email"): offered first until his own events say otherwise. */
    fun likely(a: Act): Boolean = a.name.lowercase().split(Regex("[^\\p{L}]+")).any { it in CONTACT_WORDS }

    /** What the event box offers: the most used on events first, the rest in the order they came. [on] always stays in. */
    fun <T> offered(items: List<T>, uses: (T) -> Int, on: (T) -> Boolean, max: Int): List<T> {
        val sorted = items.sortedByDescending(uses) // stable
        val shown = sorted.take(max)
        return shown + sorted.drop(max).filter(on)
    }
}
