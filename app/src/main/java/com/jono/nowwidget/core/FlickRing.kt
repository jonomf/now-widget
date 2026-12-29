package com.jono.nowwidget.core

/**
 * Now's side of docs/FLICK.md: the "what are you doing?" ring handed to Flick (com.jono.flick), and
 * the answer Flick sends back. Building and reading only; the Android side sends and applies. No
 * Android in here.
 */
object FlickRing {
    const val VERSION = 1L
    const val MAX_GROUPS = 5
    /** A group's name when activities have none, and the last group's when others were merged into it. */
    const val UNGROUPED = "Ungrouped"
    const val MORE = "More"
    val SPARE = listOf("NOTHING", "NOTE")

    /** What's on: the entry and its activity. [title] the entry's own words, if any. */
    data class On(
        val act: Act, val title: String?, val since: Long, val forStep: Boolean,
        /** The other activities on it ("Eat + Family"), who's there, and where. */
        val also: List<Act> = emptyList(), val with: List<Link> = emptyList(), val place: Link? = null, val context: Link? = null,
        /** You said there's no one ([CheckInFlow.saidAlone]); without it, nobody in [with] only means it wasn't said. */
        val alone: Boolean = false,
    )

    /** The last feeling noted, for Flick's feeling zone. */
    data class Felt(val mood: Mood, val at: Long, val tags: List<FeelingTag> = emptyList())

    /** Flick's face (1 frown to 5 smile) for a mood of [level] (1 best to 5 worst). */
    fun face(level: Int): Int = (6 - level).coerceIn(1, 5)

    /** The newest feeling with a mood among [moments]. */
    fun lastFelt(moments: List<Moment>, moods: List<Mood>, tags: List<FeelingTag> = emptyList()): Felt? =
        moments.filter { it.kind == MomentKind.FEELING && it.moodId != null }.maxByOrNull { it.ts }
            ?.let { m -> moods.firstOrNull { it.id == m.moodId }?.let { Felt(it, m.ts, m.tags.mapNotNull { id -> tags.firstOrNull { t -> t.id == id } }) } }

    /**
     * Groups for the ring: the activities with a button, in Now's order (position), grouped by their
     * group in the order each first comes; at most [MAX_GROUPS], the rest merged into the last (then
     * called [MORE]). Groups with no shown activity aren't there.
     */
    fun groups(acts: List<Act>): List<Pair<String, List<Act>>> {
        val shown = acts.filter { it.show && !it.archived && it.id != IDLE }.sortedWith(compareBy({ it.pos }, { it.id }))
        val byGroup = LinkedHashMap<String, MutableList<Act>>()
        shown.forEach { byGroup.getOrPut(it.group.trim()) { ArrayList() }.add(it) }
        val all = byGroup.entries.map { (g, a) -> g.ifEmpty { UNGROUPED } to a.toList() }
        if (all.size <= MAX_GROUPS) return all
        return all.take(MAX_GROUPS - 1) + (MORE to all.drop(MAX_GROUPS - 1).flatMap { it.second })
    }

    /** What Up does for [o]: its main button as Flick names it, or null when Up has nothing to do. */
    fun tapOf(o: PlanSteps.Offer): String? {
        val b = o.buttons.firstOrNull { it.main } ?: return null
        return when (b.tap) {
            PlanSteps.Tap.DONE -> "DONE"
            PlanSteps.Tap.DO -> when (o.phase) {
                PlanSteps.Phase.PAUSED -> "RESUME"
                PlanSteps.Phase.FINISHED -> "NEXT"
                else -> "DO"
            }
            else -> null
        }
    }

    /** The offer without Mom's tick (it's never in the ring); null when only the tick was there. */
    fun withoutTick(o: PlanSteps.Offer?): PlanSteps.Offer? {
        if (o == null || o.buttons.none { it.tap == PlanSteps.Tap.TICK }) return o
        val rest = o.buttons.filter { it.tap != PlanSteps.Tap.TICK }
        return if (rest.isEmpty()) null else o.copy(buttons = rest)
    }

    /** Up: the planned step. Without [lock] permission no title or time ([hidden] instead). */
    fun up(o: PlanSteps.Offer?, lock: Boolean, hidden: String): Map<String, Any?>? {
        val offer = withoutTick(o) ?: return null
        val tap = tapOf(offer) ?: return null
        return mapOf(
            "ref" to offer.ref,
            "title" to if (lock) offer.title else hidden,
            "line" to if (lock) offer.time else "",
            "phase" to offer.phase.name,
            "tap" to tap,
        )
    }

    /** The ring as a map ([HubJson.write] makes it the JSON). */
    fun build(at: Long, on: On?, offer: PlanSteps.Offer?, lock: Boolean, acts: List<Act>, hidden: String, felt: Felt? = null, idleSince: Long? = null, day: List<Map<String, Any?>> = emptyList(),
              events: List<Map<String, Any?>> = emptyList(), lastPlace: Link? = null): Map<String, Any?> = mapOf(
        "v" to VERSION,
        "at" to at,
        "on" to on?.let {
            mapOf(
                "act" to it.act.id, "name" to it.act.name, "emoji" to it.act.emoji,
                // A step's words only where they may show on the lock screen.
                "title" to it.title?.takeIf { _ -> lock || !it.forStep },
                "ask" to if (it.forStep) null else FreeWrite.ask(it.act.name),
                "since" to it.since,
                "also" to it.also.map { a -> thing(a.name, a.emoji) },
                "with" to it.with.map { l -> thing(l.title, l.emoji) },
                "alone" to (it.alone && it.with.isEmpty()),
                "place" to it.place?.let { l -> thing(l.title, l.emoji) },
                "context" to it.context?.let { l -> thing(l.title, l.emoji) },
            )
        },
        "day" to day,
        "events" to events,
        // Only when what's on doesn't say where.
        "lastPlace" to lastPlace?.takeIf { on?.place == null }?.let { thing(it.title, it.emoji) },
        "idle" to idleSince?.takeIf { on == null },
        "up" to up(offer, lock, hidden),
        "lock" to lock,
        "groups" to groups(acts).map { (name, list) ->
            mapOf("name" to name, "acts" to list.map { mapOf("id" to it.id, "name" to it.name, "emoji" to it.emoji) })
        },
        "spare" to SPARE,
        "mood" to felt?.let {
            mapOf(
                "face" to face(it.mood.level), "name" to it.mood.name, "at" to it.at,
                "emoji" to it.mood.emoji, "tags" to it.tags.map { t -> thing(t.name, t.emoji) },
            )
        },
    )

    /** The most of a day that's sent: the latest ones. */
    private const val MAX_DAY = 60

    /**
     * Today so far, oldest first: each stretch with its activities, people and last feeling. The one
     * going on has no end (null), so that it doesn't count as news every minute.
     */
    fun day(spans: List<Span>, running: Long?, acts: List<Act>, links: List<Link>, moments: List<Moment>, moods: List<Mood>): List<Map<String, Any?>> {
        val byId = acts.associateBy { it.id }
        val people = links.filter { it.kind == LinkKind.PERSON }.associateBy { it.id }
        return spans.filter { it.entry.activityId != IDLE }.takeLast(MAX_DAY).map { s ->
            val on = s.entry.id == running
            val felt = lastFelt(moments.filter { it.ts >= s.from && (on || it.ts < s.to) }, moods)
            mapOf(
                "at" to s.from, "to" to s.to.takeIf { !on },
                "acts" to Together.acts(s.entry).mapNotNull { byId[it] }.map { thing(it.name, it.emoji) },
                "with" to s.entry.links.mapNotNull { people[it] }.sortedBy { it.id }.map { thing(it.title, it.emoji) },
                "mood" to felt?.let { mapOf("face" to face(it.mood.level), "emoji" to it.mood.emoji) },
            )
        }
    }

    /** The last place said among [spans] (oldest first). */
    fun lastPlace(spans: List<Span>, links: List<Link>): Link? {
        val places = links.filter { it.kind == LinkKind.PLACE }.associateBy { it.id }
        return spans.asReversed().firstNotNullOfOrNull { s -> s.entry.links.firstNotNullOfOrNull { places[it] } }
    }

    /** Today's one-off events, oldest first (see [Events]): a moment each, beside the stretches of [day]. */
    fun events(shown: List<Events.Shown>): List<Map<String, Any?>> = shown.takeLast(MAX_DAY).map { e ->
        mapOf(
            "at" to e.at,
            "act" to (if (e.name.isBlank() && e.emoji.isBlank()) null else thing(e.name, e.emoji)),
            "with" to e.who.map { thing(it.title, it.emoji) },
            "note" to EntryNote.clean(e.note).take(Events.NOTE_MAX).ifEmpty { null },
        )
    }

    private fun thing(name: String, emoji: String) = mapOf("name" to name, "emoji" to emoji)

    fun json(ring: Map<String, Any?>): String = HubJson.write(ring)

    /** Whether two rings say the same (when each was built doesn't count). */
    fun same(a: Map<String, Any?>?, b: Map<String, Any?>?): Boolean =
        a != null && b != null && a.filterKeys { it != "at" } == b.filterKeys { it != "at" }

    // --- The answer ---

    sealed class Pick {
        data class Up(val ref: String, val tap: String) : Pick()
        data class Activity(val id: Long) : Pick()
        object Nothing : Pick()
        data class Feel(val level: Int) : Pick()
    }

    /** Flick's DOING extras; null when they don't make sense. NOTE isn't one: Flick opens Now's note screen itself. */
    fun pick(pick: String?, act: Long?, ref: String?, tap: String?, feel: Int?): Pick? = when (pick) {
        "UP" -> if (ref.isNullOrEmpty() || tap.isNullOrEmpty()) null else Pick.Up(ref, tap)
        "ACT" -> act?.takeIf { it != IDLE && it > 0 }?.let { Pick.Activity(it) }
        "NOTHING" -> Pick.Nothing
        // Flick's faces go 1 = frown to 5 = smile; Now's mood levels go 1 = best (rad) to 5 = worst.
        "FEEL" -> feel?.takeIf { it in 1..5 }?.let { Pick.Feel(6 - it) }
        else -> null
    }

    /** The button Up stands for, if [o] is still the offer Flick showed ([ref] and [tap] as it said); else null. */
    fun upButton(o: PlanSteps.Offer?, ref: String, tap: String): PlanSteps.Button? {
        val offer = withoutTick(o) ?: return null
        if (offer.ref != ref || tapOf(offer) != tap) return null
        return offer.buttons.firstOrNull { it.main }
    }

    /** An activity Flick may pick: one Now has with a button. */
    fun pickable(id: Long, acts: List<Act>): Act? = acts.firstOrNull { it.id == id && it.id != IDLE && !it.archived && it.show }

    /** The mood for a level: the first of that level in Now's order, not archived. */
    fun mood(level: Int, moods: List<Mood>): Mood? =
        moods.filter { !it.archived && it.level == level }.minWithOrNull(compareBy({ it.pos }, { it.id }))

    /** When a feeling is noted: the flick's end when it's believable (the last 10 minutes), else [now]. */
    fun feltAt(at: Long?, now: Long): Long = if (at != null && at <= now && now - at <= 10 * 60_000L) at else now
}
