package com.jono.nowwidget.core

/**
 * The expand panel's sections: Doing, Note, At, With, Feeling, Track. No Android in here.
 */
object PanelSections {
    enum class Section { DOING, NOTE, AT, WITH, FEELING, TRACK }

    /**
     * Which sections show. While the check-in flow runs, the panel is the flow (no sections). With
     * something on: all of them. When idle: Doing (to start something), Note (the idle stretch's
     * note), Feeling (a loose check-in) and Track (a reading needs nothing running); At and With
     * belong to an activity, so they're hidden.
     * Track only shows when there are trackers ([tracking]).
     */
    fun visible(idle: Boolean, flowRunning: Boolean, tracking: Boolean = true): List<Section> = when {
        flowRunning -> emptyList()
        idle -> listOf(Section.DOING, Section.NOTE, Section.FEELING, Section.TRACK)
        else -> Section.values().toList()
    }.filter { it != Section.TRACK || tracking }

    /**
     * The check-in the Feeling section shows and adds tags to: the latest moment (by time, then id)
     * on the current entry [entryId]; when idle (null), the latest loose one since [idleSince]
     * (a check-in from before the gap isn't this one). Notes count; imported ones, tracker
     * readings and events don't (a tag tapped there must never turn one of those into a feeling).
     */
    fun latestCheckIn(moments: List<Moment>, entryId: Long?, idleSince: Long?, imported: Set<Long> = emptySet()): Moment? =
        moments.filter { it.id !in imported && it.kind != MomentKind.TRACKER && it.kind != MomentKind.EVENT }
            .filter { m -> if (entryId != null) m.entryId == entryId else m.entryId == null && (idleSince == null || m.ts >= idleSince) }
            .maxWithOrNull(compareBy<Moment>({ it.ts }, { it.id }))

    /**
     * The check-in the Feeling section shows and adds feeling words to: as [latestCheckIn], but a
     * plain note is the activity's description (see [EntryNote]), not a feeling, so it's never
     * picked (a feeling word tapped there would turn the note into a feeling).
     */
    fun latestFeeling(moments: List<Moment>, entryId: Long?, idleSince: Long?, imported: Set<Long> = emptySet()): Moment? =
        latestCheckIn(moments.filter { !EntryNote.isPlain(it) }, entryId, idleSince, imported)

    /** The tags a check-in toggles, most used first, at most [max]; any already on it stay in. */
    fun topTags(tags: List<FeelingTag>, uses: Map<Long, Int>, on: Collection<Long>, max: Int = 8): List<FeelingTag> {
        val live = tags.filter { !it.archived || it.id in on }
            .sortedWith(compareByDescending<FeelingTag> { uses[it.id] ?: 0 }.thenBy { it.pos }.thenBy { it.id })
        val shown = live.take(max).toMutableList()
        live.drop(max).filter { it.id in on }.forEach { shown.add(it) }
        return shown
    }

    /**
     * Whether a check-in with feeling words [tags] (after a tap) would have nothing left: no mood,
     * no words, no text. It's then deleted rather than left as an empty moment.
     */
    fun emptyAfter(m: Moment, tags: List<Long>): Boolean = m.moodId == null && tags.isEmpty() && m.text.isBlank() && m.title.isBlank()

    /** Tapping tag [tag]: the check-in's tags with it switched. */
    fun toggle(tags: List<Long>, tag: Long): List<Long> = if (tag in tags) tags - tag else tags + tag
}
