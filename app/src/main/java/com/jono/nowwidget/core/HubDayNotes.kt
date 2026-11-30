package com.jono.nowwidget.core

/**
 * The rendered (now) notes the phone sends the PC through the hub (record kind `day`, see
 * hub/PROTOCOL.md), decided here so it's unit-tested; HubSync does the sending and the Store keeps
 * the records (export_state target 'hub-note', and 'hub-note-left' once handed back).
 */
object HubDayNotes {
    /** What was last sent for a day: the record's id, the text's hash and the version. */
    data class Sent(val day: String, val gid: String, val hash: String, val v: Long)

    sealed class Step {
        /** Nothing to do: no note, or the PC already has this text. */
        object Skip : Step()

        /** Never sent, and the text is exactly what this phone wrote into the vault: just remember it. */
        data class Settle(val row: Sent) : Step()

        /** Send [rec]; [had] is the version last sent (0 for none), so the new one is newer. */
        data class Send(val gid: String, val rec: Map<String, Any?>, val hash: String, val had: Long) : Step()

        /** Too long for one sheet cell: the hub would cut it short. Not sent. */
        data class TooLong(val day: String) : Step()
    }

    /** A record whose JSON is longer than this would be cut by the hub (a sheet cell holds 50,000 characters). */
    const val MAX_JSON = 45_000

    /**
     * One dirty day. [text]: the rendered note (null: nothing to write); [row]: what was last sent;
     * [written]: the hash of what this phone last wrote into the vault itself (null or "" for none).
     * `prev` tells the PC which file it may replace: the last note sent, else the phone's own.
     */
    fun decide(device: String, day: String, text: String?, row: Sent?, written: String?): Step {
        if (text == null || !HubRecords.isDayKey(day)) return Step.Skip
        val hash = ObsidianDay.hash(text)
        if (row?.hash == hash) return Step.Skip
        val mine = written?.takeIf { it.isNotEmpty() }
        val gid = row?.gid ?: HubRecords.dayId(device, day)
        if (row == null && mine == hash) return Step.Settle(Sent(day, gid, hash, 0L))
        val rec = HubRecords.dayNote(gid, day, text, prev = row?.hash ?: mine ?: "")
        if (HubJson.write(rec).length > MAX_JSON) return Step.TooLong(day)
        return Step.Send(gid, rec, hash, row?.v ?: 0L)
    }

    /** The version to send: now, or one past the last one sent if the clock is behind it. */
    fun version(now: Long, had: Long): Long = maxOf(now, had + 1)

    /**
     * Back to "This phone": every day note the PC got is retired with a deletion (newer than the
     * last version sent), so the PC stops writing it. Returns (gid, tombstone, the version it had).
     */
    fun retire(rows: Collection<Sent>): List<Triple<String, Map<String, Any?>, Long>> =
        rows.filter { it.gid.isNotEmpty() }.sortedBy { it.day }.map { Triple(it.gid, HubRecords.tombstone(it.gid, "day"), it.v) }
}
