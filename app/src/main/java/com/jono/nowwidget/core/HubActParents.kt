package com.jono.nowwidget.core

/**
 * Taking in what other devices' activities count toward (their `parents`), once every record of a
 * sync is in, so a parent made in the same sync is found. Pure, against [Store] (HubSync gives it the
 * real one; tests a fake).
 *
 * Two steps per sync:
 * 1. While records are applied, each activity taken in gets a [provisional] row: mapped to its local
 *    row (so entries in the same run find it) but with the phone's current hash and the version the
 *    phone had before. A run cut short after that resends nothing, and takes the record in again next
 *    time (its version is still newer).
 * 2. [finish]: oldest version first, each activity's parents are set by [HubMerge.parents]. One whose
 *    choice would loop is tried again after the others (another record in the batch may undo the
 *    loop), until a pass changes nothing; what still loops keeps the phone's parents. Then each row is
 *    saved with its own version and, when the phone has exactly the record, its hash; otherwise the
 *    hash is left empty so the phone's version goes back out.
 */
object HubActParents {
    /** What step 2 reads and writes. */
    interface Store {
        /** The activity row [id] ([Act.name] is used in messages); null when it's gone. */
        fun act(id: Long): Act?
        fun known(): Set<Long>
        fun parents(): Map<Long, Set<Long>>
        fun setParents(child: Long, ids: List<Long>)
        /** The phone's record for [gid] / row [id] as it would send it now. */
        fun record(gid: String, id: Long): Map<String, Any?>
        fun save(row: Row)
        /** The local row for an act gid, or null. */
        fun resolve(gid: String): Long?
    }

    /** A sync row for an activity: [alias] when it only shares a row another record names. */
    data class Row(val gid: String, val id: Long, val alias: Boolean, val hash: String, val v: Long)

    /** An activity record taken in, waiting for its parents: [kept] is what its merge kept back. */
    data class Pending(val gid: String, val id: Long, val v: Long, val alias: Boolean, val r: Map<String, Any?>, val kept: List<String> = emptyList())

    data class Result(val kept: List<String>, val resend: Boolean)

    /** Step 1's row: the phone's current hash ([phoneHash]) and the version it had before ([prevV], 0 for none). */
    fun provisional(gid: String, id: Long, alias: Boolean, phoneHash: String, prevV: Long): Row = Row(gid, id, alias, phoneHash, prevV)

    fun finish(pending: List<Pending>, store: Store): Result {
        val order = pending.sortedWith(compareBy<Pending>({ it.v }, { it.gid }))
        val outcome = HashMap<String, HubMerge.Parents>()
        var todo = order.filter { store.act(it.id) != null }
        // Passes until nothing more can be taken: a choice refused for a loop waits for the others.
        while (true) {
            val waiting = ArrayList<Pending>()
            var progress = false
            for (p in todo) {
                val act = store.act(p.id) ?: continue
                val graph = store.parents()
                val have = graph[p.id] ?: emptySet()
                val known = store.known()
                val res = HubMerge.parents(p.id, act.name, have, p.r, { g -> store.resolve(g)?.takeIf { it in known } }, graph)
                if (res.loop) {
                    waiting.add(p)
                    outcome[p.gid] = res
                    continue
                }
                if (res.ids.toSet() != have) {
                    store.setParents(p.id, res.ids)
                    progress = true
                }
                outcome[p.gid] = res
            }
            if (waiting.isEmpty() || !progress) break
            todo = waiting
        }
        val kept = ArrayList<String>()
        var resend = false
        for (p in order) {
            store.act(p.id) ?: continue
            val res = outcome[p.gid] ?: continue
            val rec = store.record(p.gid, p.id)
            val k = p.kept + res.kept
            val same = k.isEmpty() && HubMerge.same(rec, p.r)
            store.save(Row(p.gid, p.id, p.alias, if (same) HubRecords.hash(rec) else "", p.v))
            if (!same) resend = true
            kept.addAll(k)
        }
        return Result(kept, resend)
    }
}
