package com.jono.nowwidget.core

/**
 * The people garden as Flick shows it (docs/FLICK.md, "The garden"): who's in it, in the garden's own
 * order, and what each plant looks like now. No notes, dates or rhythms leave Now. No Android.
 */
object FlickGarden {
    /** More than a bar could ever show; the rest are only counted. */
    const val MOST = 24

    fun build(now: Long, people: List<Pair<Link, PlantState>>): Map<String, Any?> = linkedMapOf(
        "v" to 1L, "at" to now, "count" to people.size.toLong(),
        "people" to people.take(MOST).map { (l, s) ->
            linkedMapOf(
                "id" to l.id, "name" to l.title, "emoji" to l.emoji, "state" to Garden.cell(s).name,
                "hue" to Garden.hue(l.title).toLong(),
                // How far it has grown towards a bloom, in tenths: finer would only mean more redrawing.
                "grown" to (s.r.coerceIn(0.0, 1.0) * 10).toLong(),
            )
        },
    )
}
