package com.jono.nowwidget.core

import java.util.Locale

/**
 * Another device's version of an activity, a person/place/context link, a tracker, a mood or a
 * feeling word (hub/PROTOCOL.md kinds `act`, `link`, `tracker`, `mood`, `tag`), merged onto the
 * phone's own row by the phone's rules, so nothing that comes in can break the log here:
 * - nothing is ever deleted: a deletion only archives (entries and moments still use the row);
 * - a mood's level must be 1–5 (a change of level is taken: old feelings show at the new level);
 * - a blank name, an unknown kind and a record missing its fields keep what the phone has (a new
 *   record that can't be made sense of is not taken in: [None]);
 * - a link that's a note in the vault keeps its title (the title is the note's name);
 * - a tracker with readings keeps its kind and unit (the readings were made for them);
 * - a built-in tracker's preset is the phone's: never changed from outside; a new tracker gets one
 *   only if no tracker here has it already.
 * What was kept back is said in [Merged.kept] (for Settings → Hub's status), and the HubSync then
 * sends the phone's version back so every device ends up with it.
 */
object HubMerge {
    /** [row] is what the phone's row becomes ([id] 0 for a new one); [kept] says what wasn't taken. */
    data class Merged<T>(val row: T, val kept: List<String>)

    private fun str(r: Map<String, Any?>, key: String): String? = r[key] as? String
    private fun bool(r: Map<String, Any?>, key: String): Boolean? = r[key] as? Boolean
    private fun int(r: Map<String, Any?>, key: String): Int? = HubRecords.long(r, key)?.let {
        if (it in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) it.toInt() else null
    }

    private fun deleted(r: Map<String, Any?>) = HubRecords.bool(r, "del")

    /** An activity. Null: a new one with no name, or a deletion of one the phone doesn't have. */
    fun act(have: Act?, r: Map<String, Any?>, newColor: Int = PALETTE[0]): Merged<Act>? {
        if (deleted(r)) return have?.let { Merged(it.copy(archived = true), emptyList()) }
        val kept = ArrayList<String>()
        val name = str(r, "name")?.trim()?.takeIf { it.isNotEmpty() }
            ?: (have?.name ?: return null).also { if (r.containsKey("name")) kept.add("kept the name of ${it} (a blank name)") }
        return Merged(
            Act(
                id = have?.id ?: 0L,
                name = name,
                emoji = str(r, "emoji")?.trim() ?: have?.emoji ?: "",
                color = HubRecords.long(r, "color")?.toInt() ?: have?.color ?: newColor,
                pos = int(r, "pos") ?: have?.pos ?: 0,
                show = bool(r, "show") ?: have?.show ?: true,
                group = str(r, "group")?.trim() ?: have?.group ?: "",
                archived = bool(r, "archived") ?: have?.archived ?: false,
            ),
            kept,
        )
    }

    val LINK_KINDS = setOf(LinkKind.PERSON, LinkKind.PLACE, LinkKind.CONTEXT, LinkKind.OTHER)

    /**
     * A person, place or context. [vaultBound]: the phone's link is a note in the vault (or was made
     * by the vault scan): its title stays. Null: a new one with no title or kind, or a deletion of one
     * the phone doesn't have.
     */
    fun link(have: Link?, vaultBound: Boolean, r: Map<String, Any?>): Merged<Link>? {
        if (deleted(r)) return have?.let { Merged(it.copy(archived = true), emptyList()) }
        val kept = ArrayList<String>()
        val wanted = str(r, "title")?.trim()?.takeIf { it.isNotEmpty() }
        val title = when {
            have == null -> wanted ?: return null
            wanted == null -> have.title
            wanted != have.title && vaultBound -> {
                kept.add("kept ${have.title}'s name (it's a note in your vault; rename the note instead)")
                have.title
            }
            else -> wanted
        }
        val k = str(r, "kind")
        val kind = when {
            k != null && k in LINK_KINDS -> k
            have != null -> have.kind.also { if (k != null) kept.add("kept ${have.title}'s kind (\"$k\" isn't one)") }
            else -> return null
        }
        return Merged(
            Link(
                id = have?.id ?: 0L,
                title = title,
                kind = kind,
                emoji = str(r, "emoji")?.trim() ?: have?.emoji ?: "",
                pos = int(r, "pos") ?: have?.pos ?: 0,
                archived = bool(r, "archived") ?: have?.archived ?: false,
                pinned = bool(r, "pinned") ?: have?.pinned ?: true,
                inVault = have?.inVault ?: false,
                fromVault = have?.fromVault ?: false,
                uses = have?.uses ?: 0,
                // A record without the key (a device that doesn't know the garden rebuilt it) keeps the phone's;
                // the phone's version then goes back out.
                garden = if (r.containsKey("garden")) Garden.parse(r["garden"]) ?: have?.garden else have?.garden,
            ),
            kept,
        )
    }

    /**
     * A tracker. [readings]: how many the phone's tracker has (its kind and unit are fixed then).
     * [presetsHere]: the presets of the phone's other trackers. Null: a new one with no name or kind,
     * or a deletion of one the phone doesn't have.
     */
    fun tracker(have: Tracker?, readings: Int, presetsHere: Set<String>, r: Map<String, Any?>): Merged<Tracker>? {
        if (deleted(r)) return have?.let { Merged(it.copy(archived = true), emptyList()) }
        val kept = ArrayList<String>()
        val name = str(r, "name")?.trim()?.takeIf { it.isNotEmpty() }
            ?: (have?.name ?: return null).also { if (r.containsKey("name")) kept.add("kept the name of ${it} (a blank name)") }
        val label = have?.name ?: name
        val k = str(r, "kind")
        var kind = when {
            k != null && k in TrackerKind.ALL -> k
            have != null -> have.kind.also { if (k != null) kept.add("kept $label's kind (\"$k\" isn't one)") }
            else -> return null
        }
        var unit = (str(r, "unit") ?: have?.unit ?: "").trim()
        if (have != null && readings > 0 && (kind != have.kind || unit != have.unit.trim())) {
            kept.add("kept $label's kind and unit (it has $readings reading" + (if (readings == 1) "" else "s") + ")")
            kind = have.kind
            unit = have.unit.trim()
        }
        // As the phone's tracker editor saves them: choices only for a pick, a unit only for a pick or a number.
        val options = if (kind == TrackerKind.PICK) str(r, "options")?.let { Trackers.parseOptions(it) } ?: have?.options ?: emptyList() else emptyList()
        if (kind != TrackerKind.PICK && kind != TrackerKind.NUMBER && (have == null || readings == 0)) unit = ""
        val preset = when {
            have != null -> have.preset
            else -> str(r, "preset")?.takeIf { it.isNotEmpty() && it !in presetsHere }
        }
        return Merged(
            Tracker(
                id = have?.id ?: 0L,
                name = name,
                emoji = str(r, "emoji")?.trim() ?: have?.emoji ?: "",
                kind = kind,
                options = options,
                unit = unit,
                pos = int(r, "pos") ?: have?.pos ?: 0,
                archived = bool(r, "archived") ?: have?.archived ?: false,
                preset = preset,
            ),
            kept,
        )
    }

    /**
     * A mood (the PC's Edit view: name, emoji, level, archived). A new level is taken, so feelings
     * already logged with this mood show at its new level (in the timeline, stats and the notes).
     * A level that isn't 1–5 keeps the phone's; a new mood with none gets the middle one (3), so
     * the feelings that use it still come in with it. [byName]: [have] is the phone's mood by the same
     * name (a new record matched onto it, not the record's own row): it keeps its level, since the
     * feelings already logged with it were rated on that level. Null: a new one with no name, or a
     * deletion of one the phone doesn't have.
     */
    fun mood(have: Mood?, r: Map<String, Any?>, byName: Boolean = false): Merged<Mood>? {
        if (deleted(r)) return have?.let { Merged(it.copy(archived = true), emptyList()) }
        val kept = ArrayList<String>()
        val name = str(r, "name")?.trim()?.takeIf { it.isNotEmpty() }
            ?: (have?.name ?: return null).also { if (r.containsKey("name")) kept.add("kept the name of the mood ${it} (a blank name)") }
        val label = have?.name ?: name
        val l = int(r, "level")
        val level = when {
            byName && have != null && l != null && l != have.level ->
                have.level.also { kept.add("kept $label's level ${have.level} (it was already on this phone)") }
            l != null && l in 1..5 -> l
            have != null -> have.level.also { if (r.containsKey("level")) kept.add("kept $label's level (it has to be 1 to 5)") }
            else -> 3.also { kept.add("put the mood $label at level 3 (it came with no level 1 to 5)") }
        }
        return Merged(
            Mood(
                id = have?.id ?: 0L,
                name = name,
                level = level,
                emoji = str(r, "emoji")?.trim() ?: have?.emoji ?: "",
                pos = int(r, "pos") ?: have?.pos ?: 0,
                archived = bool(r, "archived") ?: have?.archived ?: false,
            ),
            kept,
        )
    }

    /** A feeling word (name, emoji, archived). Null: a new one with no name, or a deletion of one the phone doesn't have. */
    fun tag(have: FeelingTag?, r: Map<String, Any?>): Merged<FeelingTag>? {
        if (deleted(r)) return have?.let { Merged(it.copy(archived = true), emptyList()) }
        val kept = ArrayList<String>()
        val name = str(r, "name")?.trim()?.takeIf { it.isNotEmpty() }
            ?: (have?.name ?: return null).also { if (r.containsKey("name")) kept.add("kept the feeling word ${it} (a blank name)") }
        return Merged(
            FeelingTag(
                id = have?.id ?: 0L,
                name = name,
                emoji = str(r, "emoji")?.trim() ?: have?.emoji ?: "",
                pos = int(r, "pos") ?: have?.pos ?: 0,
                archived = bool(r, "archived") ?: have?.archived ?: false,
            ),
            kept,
        )
    }

    /** What a moment's `mood` and `tags` are here: local rows. */
    data class MomentRefs(val mood: Long?, val tags: List<Long>)

    /**
     * A moment record's mood and feeling words as local rows, or null when any of them isn't on this
     * phone (yet): the moment is then not taken in, and comes again (like a reading of a tracker the
     * phone doesn't have), so it never arrives without its mood or words.
     */
    fun momentRefs(r: Map<String, Any?>, mood: (String) -> Long?, tag: (String) -> Long?): MomentRefs? {
        val m = HubRecords.str(r, "mood")?.takeIf { it.isNotEmpty() }?.let { g -> mood(g) ?: return null }
        val tags = HubRecords.ids(r, "tags").map { g -> tag(g) ?: return null }
        return MomentRefs(m, tags.distinct())
    }

    /**
     * Whether the one-time re-read fills in a moment the phone already took in: only the version it
     * took ([v] == [haveV]) and only while the phone's row is exactly as it was taken in
     * ([localHash] == [haveHash]): a newer edit on either side is never overwritten.
     */
    fun refills(v: Long, haveV: Long, haveHash: String, localHash: String): Boolean =
        v == haveV && haveHash.isNotEmpty() && haveHash != "-" && haveHash == localHash

    /** What [fill] adds: a mood (null: none to set) and feeling words. */
    data class Fill(val mood: Long?, val tags: List<Long>)

    /**
     * What a moment taken in earlier without its mood or words gets now: only what's missing (a mood
     * when it has none; words it doesn't have). Null: nothing to add.
     */
    fun fill(localMood: Long?, localTags: Collection<Long>, refs: MomentRefs): Fill? {
        val mood = if (localMood == null) refs.mood else null
        val tags = refs.tags.filter { it !in localTags }.distinct()
        return if (mood == null && tags.isEmpty()) null else Fill(mood, tags)
    }

    /** A row here as [sameName] needs it. */
    data class Named(val id: Long, val name: String, val archived: Boolean)

    /**
     * The phone's row a new record by [name] (any case, trimmed) is: one no hub record names yet
     * first, then one in use over an archived one, then the oldest. Null: none by that name. The
     * caller then asks [newRow] with whether it's [claimed].
     */
    fun sameName(rows: List<Named>, name: String, claimed: (Long) -> Boolean): Named? {
        val n = name.trim().lowercase(Locale.ROOT)
        if (n.isEmpty()) return null
        return rows.filter { it.name.trim().lowercase(Locale.ROOT) == n }
            .minWithOrNull(compareBy<Named>({ if (claimed(it.id)) 1 else 0 }, { if (it.archived) 1 else 0 }, { it.id }))
    }

    /** What an activity's `parents` become here ([ids], local rows) and what wasn't taken ([kept]). */
    data class Parents(val ids: List<Long>, val kept: List<String>, val loop: Boolean = false)

    /**
     * An activity record's `parents` (the activities it counts toward), for the phone's row [child]
     * named [name], which has [have] now; [graph] is every activity's parents here. A missing key
     * means none. [resolve] gives the local row for a gid, or null: a gid the phone doesn't know is
     * left out (and said). When the record's parents would make a loop here (A counts toward B
     * counts toward A), the phone keeps what it has. A deletion changes nothing.
     */
    fun parents(child: Long, name: String, have: Set<Long>, r: Map<String, Any?>, resolve: (String) -> Long?, graph: Map<Long, Set<Long>>): Parents {
        if (deleted(r)) return Parents(have.sorted(), emptyList())
        val kept = ArrayList<String>()
        val gids = HubRecords.ids(r, "parents")
        val wanted = ArrayList<Long>()
        var unknown = 0
        gids.forEach { g ->
            val id = resolve(g)
            if (id == null || id == IDLE) unknown++ else if (id != child) wanted.add(id)
        }
        if (unknown > 0) kept.add("left out $unknown of what $name counts toward (not on this phone)")
        val ok = Categories.allowed(child, wanted, graph)
        if (ok.size < wanted.distinct().size) {
            kept.add("kept what $name counts toward (the new choice would loop)")
            return Parents(have.sorted(), kept, loop = true)
        }
        return Parents(ok.sorted(), kept)
    }

    /**
     * Whether the phone, having applied [incoming], has exactly what it says (in the fields the phone
     * keeps): when it doesn't (something was kept back, or tidied like a pick's choices), the phone
     * sends its own version back so every device ends up the same. `parents` is always compared
     * (it's left out of a record that has none, so its absence on one side is a difference).
     */
    fun same(local: Map<String, Any?>, incoming: Map<String, Any?>): Boolean =
        HubRecords.hash(local) == HubRecords.hash(incoming.filterKeys { it in local.keys || it in ALWAYS_COMPARED })

    /** Optional keys the phone writes only when set: compared even when the phone's record leaves them out. */
    private val ALWAYS_COMPARED = setOf("parents")

    /**
     * Whose activities, links and trackers are taken in: this install's own (edited elsewhere) and the
     * PC's. Another phone install's (an old install's history still in the hub) are left out, so
     * they never come back as duplicates.
     */
    fun takes(device: String, gid: String): Boolean = gid.startsWith("$device:") || gid.startsWith("pc-")

    /** What a record of a row the phone doesn't have yet does. */
    sealed class NewRow {
        /** Not taken in. */
        object Skip : NewRow()
        /** A new local row. */
        object Create : NewRow()
        /**
         * The phone's row [id] by the same name: an unclaimed one becomes this record's ([alias] false);
         * one another record already names is shared ([alias] true): the PC's entries and readings that
         * use this record then apply to it, and the phone keeps sending the row under its first id.
         */
        data class Use(val id: Long, val alias: Boolean) : NewRow()
    }

    fun newRow(device: String, gid: String, sameName: Long?, claimed: Boolean): NewRow = when {
        !takes(device, gid) -> NewRow.Skip
        sameName == null -> NewRow.Create
        !claimed -> NewRow.Use(sameName, alias = false)
        gid.startsWith("pc-") -> NewRow.Use(sameName, alias = true)
        else -> NewRow.Skip
    }

    /** The day field of a sync row that only shares another record's local row ([NewRow.Use] alias). */
    const val ALIAS = "alias"

    /** One sync row as [claims] needs it: its gid, its local key ("a:12") and whether it's an alias. */
    data class Claim(val gid: String, val key: String, val alias: Boolean)

    /**
     * Which gid names each local row when the phone sends it: the rows that aren't aliases as they
     * come (as before), then an alias only for a row nothing else names.
     */
    fun claims(rows: Iterable<Claim>): Map<String, String> {
        val out = HashMap<String, String>()
        rows.filter { !it.alias }.forEach { out[it.key] = it.gid }
        rows.filter { it.alias }.sortedBy { it.gid }.forEach { out.putIfAbsent(it.key, it.gid) }
        return out
    }

    /** A link with this title (any case) and kind that no hub record names yet: the one a new record is. */
    fun unclaimed(links: List<Link>, title: String, kind: String, claimed: (Long) -> Boolean): Link? =
        links.filter { it.kind == kind && it.title.trim().lowercase(Locale.ROOT) == title.trim().lowercase(Locale.ROOT) && !claimed(it.id) }
            .minWithOrNull(compareBy<Link>({ if (it.archived) 1 else 0 }, { it.id }))
}
