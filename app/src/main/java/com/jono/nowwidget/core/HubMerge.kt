package com.jono.nowwidget.core

import java.util.Locale

/**
 * Another device's version of an activity, a person/place/context link or a tracker (hub/PROTOCOL.md
 * kinds `act`, `link`, `tracker`), merged onto the phone's own row by the phone's rules, so nothing
 * that comes in can break the log here:
 * - nothing is ever deleted: a deletion only archives (entries and moments still use the row);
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
     * Whether the phone, having applied [incoming], has exactly what it says (in the fields the phone
     * keeps): when it doesn't (something was kept back, or tidied like a pick's choices), the phone
     * sends its own version back so every device ends up the same.
     */
    fun same(local: Map<String, Any?>, incoming: Map<String, Any?>): Boolean =
        HubRecords.hash(local) == HubRecords.hash(incoming.filterKeys { it in local.keys })

    /** A link with this title (any case) and kind that no hub record names yet: the one a new record is. */
    fun unclaimed(links: List<Link>, title: String, kind: String, claimed: (Long) -> Boolean): Link? =
        links.filter { it.kind == kind && it.title.trim().lowercase(Locale.ROOT) == title.trim().lowercase(Locale.ROOT) && !claimed(it.id) }
            .minWithOrNull(compareBy<Link>({ if (it.archived) 1 else 0 }, { it.id }))
}
