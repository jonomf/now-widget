package com.jono.nowwidget.core

import java.util.Locale

/**
 * Restoring a reinstalled phone from the hub (hub/PROTOCOL.md, "Restoring a phone"). A reinstall is
 * a new device (`ph-xxxxxx`), so its old install's records would only ever be another phone's. With
 * an empty log, this install can adopt the old install's device id and take every record of that id
 * in as its own. Pure, so it's unit-tested; HubSync does the reading and writing.
 *
 * The phone uses its database ids in its record ids (`ph-3f9a1c:e:812` is entry row 812), so the
 * restore keeps that true wherever it can: entries and moments go back in at their own row ids (the
 * log is empty, so they're free), and definitions (activities, links, moods, feeling words, trackers)
 * either land on the row this install already has for them (a seeded Sleep or rad, by name) or at
 * their own id. [planDefs] works that out, and says which of this install's rows would otherwise
 * be sent under an id the hub already uses for something else ([Plan.reserved]).
 */
object HubRestore {
    /** A phone install's device id: `ph-` and a few lowercase letters or digits. */
    private val PHONE = Regex("^ph-[0-9a-z]{1,32}$")

    fun isPhone(dev: String): Boolean = PHONE.matches(dev)

    /** The device part of a record id (`ph-3f9a1c` of `ph-3f9a1c:e:812`), or null. */
    fun deviceOf(gid: String): String? = gid.indexOf(':').takeIf { it > 0 }?.let { gid.substring(0, it) }

    /** That device wrote to the hub this recently: it still looks in use. */
    const val ACTIVE_MS = 24 * 60 * 60_000L

    /** Kinds in the order a restore takes them in: definitions before the entries and moments that use them. */
    val ORDER = listOf("act", "link", "mood", "tag", "tracker", "entry", "moment", "plan", "step")

    /**
     * One phone install found in the hub. Counts are of its records as they stand (the newest
     * version of each id, deletions left out); `day` records (rendered notes) aren't counted.
     * [lastWrite]: the newest version that device itself sent (0: none), for [active].
     */
    data class Device(
        val dev: String,
        val entries: Int,
        val moments: Int,
        val definitions: Int,
        val firstEntry: Long?,
        val lastEntry: Long?,
        val lastWrite: Long,
    ) {
        val records: Int get() = entries + moments + definitions
    }

    /** The newest version of each id ([HubRecords.wins]), in the order the ids first appeared. */
    fun newest(records: List<Map<String, Any?>>): LinkedHashMap<String, Map<String, Any?>> {
        val out = LinkedHashMap<String, Map<String, Any?>>()
        for (r in records) {
            val id = HubRecords.str(r, "id") ?: continue
            val have = out[id]
            if (have == null || HubRecords.wins(HubRecords.long(r, "v") ?: 0L, HubRecords.str(r, "dev") ?: "", HubRecords.long(have, "v") ?: 0L, HubRecords.str(have, "dev") ?: "")) out[id] = r
        }
        return out
    }

    /**
     * The phone installs in the hub other than [self], the most recently active first. A device is
     * listed when it has at least one record of its own that isn't a deletion or a rendered note.
     */
    fun devices(records: List<Map<String, Any?>>, self: String): List<Device> {
        val lastWrite = HashMap<String, Long>()
        for (r in records) {
            val d = HubRecords.str(r, "dev") ?: continue
            val v = HubRecords.long(r, "v") ?: continue
            if (v > (lastWrite[d] ?: 0L)) lastWrite[d] = v
        }
        class Acc(var e: Int = 0, var m: Int = 0, var defs: Int = 0, var first: Long? = null, var last: Long? = null)
        val acc = LinkedHashMap<String, Acc>()
        for ((gid, r) in newest(records)) {
            val dev = deviceOf(gid) ?: continue
            if (dev == self || !isPhone(dev) || HubRecords.bool(r, "del")) continue
            val a = acc.getOrPut(dev) { Acc() }
            when (HubRecords.str(r, "k")) {
                "entry" -> {
                    a.e++
                    HubRecords.long(r, "start")?.let { s ->
                        a.first = minOf(a.first ?: s, s)
                        a.last = maxOf(a.last ?: s, s)
                    }
                }
                "moment" -> a.m++
                "act", "link", "mood", "tag", "tracker" -> a.defs++
            }
        }
        return acc.filter { it.value.e + it.value.m + it.value.defs > 0 }
            .map { (dev, a) -> Device(dev, a.e, a.m, a.defs, a.first, a.last, lastWrite[dev] ?: 0L) }
            .sortedWith(compareByDescending<Device> { it.lastWrite }.thenBy { it.dev })
    }

    /** Whether [d] wrote to the hub in the last 24 hours (or "in the future": a clock ahead counts as active). */
    fun active(d: Device, now: Long): Boolean = d.lastWrite > 0L && now - d.lastWrite < ACTIVE_MS

    /** Whether to offer a restore: the hub is set up and this install has logged nothing yet (or one is under way). */
    fun offered(hubSet: Boolean, entries: Long, moments: Long, restoring: Boolean): Boolean =
        hubSet && (restoring || (entries == 0L && moments == 0L))

    /**
     * What a restore takes in, newest version of each id, in a dependency-safe order: definitions
     * ([ORDER]) first, then entries, then moments (a moment can point at an entry). Within each kind
     * the adopted device's ([dev]) own records come first, so its rows are settled before another
     * device's record of the same name is matched against them. `day` records (rendered notes) and
     * kinds this build doesn't know are left out.
     */
    fun order(records: List<Map<String, Any?>>, dev: String? = null): List<Map<String, Any?>> =
        newest(records).values.filter { HubRecords.str(it, "k") in ORDER }
            .sortedWith(compareBy<Map<String, Any?>>({ ORDER.indexOf(HubRecords.str(it, "k")) }, { if (dev != null && deviceOf(HubRecords.str(it, "id") ?: "") == dev) 0 else 1 }))

    /**
     * How far above the highest id in use each table's next id goes after a restore: far enough that
     * the old install, if it's somehow still running under the same id, and this one never hand out
     * the same row ids (and so never the same record ids).
     */
    const val ID_GAP = 1_000_000L

    /** A table's next-id counter after a restore: above [maxUsed] by [ID_GAP]. */
    fun counter(maxUsed: Long): Long = maxOf(0L, maxUsed) + ID_GAP

    /**
     * The (now) notes the old install sent for the PC (its newest `day` record per day, not deleted),
     * as this phone remembers what it sent: so a restored day whose note renders the same isn't sent
     * again. Only the fields the phone keeps are needed (id, day, hash, version).
     */
    fun dayNotes(records: List<Map<String, Any?>>, dev: String): List<HubDayNotes.Sent> =
        newest(records).values.filter { HubRecords.str(it, "k") == "day" && !HubRecords.bool(it, "del") }.mapNotNull { r ->
            val gid = HubRecords.str(r, "id") ?: return@mapNotNull null
            if (deviceOf(gid) != dev) return@mapNotNull null
            val day = HubRecords.str(r, "day")?.takeIf { HubRecords.isDayKey(it) && gid == HubRecords.dayId(dev, it) } ?: return@mapNotNull null
            val hash = HubRecords.str(r, "hash")?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            HubDayNotes.Sent(day, gid, hash, HubRecords.long(r, "v") ?: 0L)
        }.sortedBy { it.gid }

    /**
     * A `day` row as a restore keeps it in memory: everything but the note's text (it can be 50,000
     * characters, and only [dayNotes] reads these). Other rows are kept whole.
     */
    fun slim(r: Map<String, Any?>): Map<String, Any?> =
        if (HubRecords.str(r, "k") == "day") r.filterKeys { it in DAY_KEYS } else r

    private val DAY_KEYS = setOf("k", "id", "v", "dev", "del", "day", "hash", "seq")

    /**
     * The day field of a sync row a restore planned (a record mapped onto a row here, not taken in
     * yet): such a row is never sent; taking the record in (or giving up on it) gives it a hash.
     */
    const val PLANNED = "planned"

    /** Whether the ordinary sync may send the row it remembers under [day] with [hash]: never a planned one. */
    fun sendable(day: String): Boolean = day != PLANNED

    /**
     * Whether a restore run is done: only when every one of the adopted device's own records was
     * taken in (another device's that can't be taken in are left, as in any sync). Otherwise the
     * restore stays under way and the next sync tries again.
     */
    fun finished(ownFailed: Int): Boolean = ownFailed == 0

    // --- Definitions: which row each of the old install's records lands on ---

    /** A row this install has: its id, its name (a link's title) and, for a link, its kind. */
    data class Local(val id: Long, val name: String, val kind: String = "")

    /** One of the old install's records of this kind, as it stands now ([deleted]: its newest version is a deletion). */
    data class Remote(val gid: String, val name: String, val kind: String = "", val deleted: Boolean = false)

    sealed class Target {
        /** Taken in onto this install's row [id] (an existing one: a seed by name, or one mapped before). */
        data class Existing(val id: Long) : Target()
        /** A new row at [id] (its own id when free). */
        data class New(val id: Long) : Target()
        /** A deletion of something this install doesn't have: only remembered. */
        object Gone : Target()
    }

    /**
     * [targets]: every remote record's row. [reserved]: this install's rows that no record names and
     * whose own id ([HubRecords.ownId]) the hub already uses for another record: each is sent under
     * the new id given here instead, so it never overwrites that record. [maxId]: the highest id the
     * hub uses or the plan hands out; new rows of this kind must start above it.
     */
    data class Plan(val targets: Map<String, Target>, val reserved: Map<Long, String>, val maxId: Long)

    private fun norm(s: String) = s.trim().lowercase(Locale.ROOT)

    /**
     * Where each of the old install's records of one kind ([letter]) goes, for device [dev] (the id
     * being adopted).
     * - [mapped]: records already given a row (a restore that was interrupted): gid → row (0: gone). Kept.
     * - [claimed]: rows another device's record already names (the PC's, taken in before): never used.
     * - Then by name: a record lands on a row by the same name (any case; a link also by kind) that
     *   nothing names yet, its own id first, then the oldest. That's how the seeds a fresh install
     *   makes (Sleep, rad, Water) become the old install's, so they're never sent over its records.
     * - Then, when [identity] (activities, moods and trackers: seeded the same way on every install),
     *   a record whose own id is a row nothing names lands on it: a seed the old install renamed or
     *   deleted (deleted: it's archived here). Never for links and feeling words, which aren't seeded.
     * - A remaining deletion is [Target.Gone]; a remaining record is a new row at its own id when
     *   that's free, else above every id in use.
     */
    fun planDefs(
        dev: String,
        letter: Char,
        locals: List<Local>,
        remotes: List<Remote>,
        mapped: Map<String, Long> = emptyMap(),
        claimed: Set<Long> = emptySet(),
        identity: Boolean = letter != HubRecords.LINK && letter != HubRecords.TAG,
    ): Plan {
        val localIds = locals.map { it.id }.toSet()
        val targets = LinkedHashMap<String, Target>()
        // Rows a record of this device was already given (a restore carrying on) are never handed to another.
        val taken = HashSet<Long>(claimed + mapped.values.filter { it != 0L })
        fun suffix(gid: String) = HubRecords.ownLocal(dev, letter, gid)
        // Already given a row.
        for (r in remotes) {
            val id = mapped[r.gid] ?: continue
            if (id == 0L) targets[r.gid] = Target.Gone
            else if (id in localIds) targets[r.gid] = Target.Existing(id)
        }
        val todo = remotes.filter { it.gid !in targets }
            .sortedWith(compareBy<Remote>({ suffix(it.gid) ?: Long.MAX_VALUE }, { it.gid }))
        // By name.
        for (r in todo.filter { !it.deleted }) {
            val n = norm(r.name)
            if (n.isEmpty()) continue
            val own = suffix(r.gid)
            val hit = locals.filter { it.id !in taken && norm(it.name) == n && (letter != HubRecords.LINK || it.kind == r.kind) }
                .minWithOrNull(compareBy<Local>({ if (it.id == own) 0 else 1 }, { it.id })) ?: continue
            targets[r.gid] = Target.Existing(hit.id)
            taken.add(hit.id)
        }
        // By id: a seed the old install changed.
        if (identity) {
            for (r in todo.filter { it.gid !in targets }) {
                val own = suffix(r.gid) ?: continue
                if (own in localIds && own !in taken) {
                    targets[r.gid] = Target.Existing(own)
                    taken.add(own)
                }
            }
        }
        // The rest: new rows, at their own id when nothing here has it.
        val suffixes = (remotes.mapNotNull { suffix(it.gid) } + mapped.keys.mapNotNull { suffix(it) }).toSet()
        var next = (suffixes + localIds + mapped.values + 0L).max()
        val used = HashSet<Long>(localIds)
        targets.values.forEach { if (it is Target.New) used.add(it.id) }
        for (r in todo.filter { it.gid !in targets }) {
            if (r.deleted) {
                targets[r.gid] = Target.Gone
                continue
            }
            val own = suffix(r.gid)
            val id = if (own != null && own > 0L && own !in used) own else ++next
            used.add(id)
            targets[r.gid] = Target.New(id)
        }
        // Rows nothing names whose own id the hub uses for something else: a fresh id each.
        val named = targets.values.mapNotNull { (it as? Target.Existing)?.id }.toSet() + claimed + mapped.values
        val hubIds = (remotes.map { it.gid } + mapped.keys).toSet()
        val reserved = LinkedHashMap<Long, String>()
        for (l in locals.sortedBy { it.id }) {
            if (l.id in named) continue
            if (HubRecords.ownId(dev, letter, l.id) in hubIds) reserved[l.id] = HubRecords.ownId(dev, letter, ++next)
        }
        return Plan(targets, reserved, next)
    }

    /** The highest numeric id [dev] uses for records of [letter] (entries and moments: where new rows must start above). */
    fun maxOwnId(dev: String, letter: Char, gids: Collection<String>): Long =
        gids.mapNotNull { HubRecords.ownLocal(dev, letter, it) }.maxOrNull() ?: 0L

    /**
     * The restore under way, as kept in the phone's settings: the device id adopted ([target]) and the
     * one this install had before ([from]), whose records in the hub get deletions once it's done.
     */
    data class State(val target: String, val from: String) {
        fun encode(): String = "$target|$from"

        companion object {
            fun decode(s: String?): State? {
                val p = s?.split('|') ?: return null
                if (p.size != 2 || !isPhone(p[0])) return null
                return State(p[0], p[1])
            }
        }
    }
}
