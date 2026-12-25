package com.jono.nowwidget.core

import java.security.MessageDigest

/**
 * The Now hub's records (see hub/PROTOCOL.md): every row of the log as a JSON object with a global
 * id and a version, shared with the Windows Now widget through a Google Sheet. Pure, so it's
 * unit-tested. Records are plain maps; [HubJson] writes them with sorted keys, so the same content
 * always gives the same text and the same [hash].
 */
object HubRecords {
    const val IDLE = "idle"

    const val ACT = 'a'
    const val LINK = 'l'
    const val MOOD = 'm'
    const val TAG = 't'
    const val ENTRY = 'e'
    const val MOMENT = 'n'
    const val TRACKER = 'k'
    /** A rendered (now) note for the PC to write into the vault (see [dayNote]). */
    const val DAY = 'd'
    /** A Backplan plan and the progress on one of its steps (see [PlanSteps]): their ids aren't a device's. */
    const val PLAN = 'p'
    const val STEP = 's'

    fun kindOf(letter: Char): String = when (letter) {
        ACT -> "act"
        LINK -> "link"
        MOOD -> "mood"
        TAG -> "tag"
        ENTRY -> "entry"
        MOMENT -> "moment"
        TRACKER -> "tracker"
        DAY -> "day"
        PLAN -> "plan"
        STEP -> "step"
        else -> throw IllegalArgumentException("letter $letter")
    }

    fun letterOf(kind: String): Char? = when (kind) {
        "act" -> ACT
        "link" -> LINK
        "mood" -> MOOD
        "tag" -> TAG
        "entry" -> ENTRY
        "moment" -> MOMENT
        "tracker" -> TRACKER
        "day" -> DAY
        "plan" -> PLAN
        "step" -> STEP
        else -> null
    }

    /** This install's id for one of its own rows: `ph-3f9a1c:e:812`. */
    fun ownId(device: String, letter: Char, localId: Long): String = "$device:$letter:$localId"

    /** The local row id when [gid] is one of this install's own rows of that kind; null otherwise. */
    fun ownLocal(device: String, letter: Char, gid: String): Long? {
        val prefix = "$device:$letter:"
        return if (gid.startsWith(prefix)) gid.substring(prefix.length).toLongOrNull() else null
    }

    /** Newest version wins; on a tie, the higher device name (every device decides the same way). */
    fun wins(v: Long, dev: String, haveV: Long, haveDev: String): Boolean =
        if (v != haveV) v > haveV else dev > haveDev

    /** The content's hash: everything but the version and device, so a re-send of the same content isn't a change. */
    fun hash(rec: Map<String, Any?>): String {
        val text = HubJson.write(rec.filterKeys { it != "v" && it != "dev" && it != "seq" })
        val d = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return d.joinToString("") { "%02x".format(it) }.take(32)
    }

    /**
     * An activity. [parents] are the ids of the activities it counts toward (see [Categories]):
     * written as `parents`, sorted, only when there are any, so an activity with none has exactly the
     * record (and hash) it had before categories. "Show a button" is the long-standing `show`.
     */
    fun act(gid: String, a: Act, parents: Collection<String> = emptyList()): Map<String, Any?> {
        val base = mapOf(
            "k" to "act", "id" to gid, "name" to a.name, "emoji" to a.emoji, "color" to a.color.toLong(),
            "pos" to a.pos.toLong(), "show" to a.show, "group" to a.group, "archived" to a.archived,
        )
        val p = parents.filter { it.isNotEmpty() && it != gid && it != IDLE }.distinct().sorted()
        return if (p.isEmpty()) base else base + ("parents" to p)
    }

    /**
     * A person, place or context. `garden` (the people garden, core/Garden.kt) is written only for a
     * link that was ever added to it, so every other link has exactly the record (and hash) it had before.
     */
    fun link(gid: String, l: Link): Map<String, Any?> {
        val base = mapOf(
            "k" to "link", "id" to gid, "title" to l.title, "kind" to l.kind, "emoji" to l.emoji,
            "pos" to l.pos.toLong(), "pinned" to l.pinned, "archived" to l.archived,
        )
        return if (l.garden == null) base else base + ("garden" to Garden.record(l.garden))
    }

    fun mood(gid: String, m: Mood): Map<String, Any?> = mapOf(
        "k" to "mood", "id" to gid, "name" to m.name, "level" to m.level.toLong(), "emoji" to m.emoji,
        "pos" to m.pos.toLong(), "archived" to m.archived,
    )

    fun tag(gid: String, t: FeelingTag): Map<String, Any?> = mapOf(
        "k" to "tag", "id" to gid, "name" to t.name, "emoji" to t.emoji, "pos" to t.pos.toLong(), "archived" to t.archived,
    )

    /** A tracker (Settings → Trackers): `options` one per line, as on the phone. */
    fun tracker(gid: String, t: Tracker): Map<String, Any?> = mapOf(
        "k" to "tracker", "id" to gid, "name" to t.name, "emoji" to t.emoji, "kind" to t.kind,
        "options" to Trackers.optionsText(t.options), "unit" to t.unit, "pos" to t.pos.toLong(),
        "archived" to t.archived, "preset" to t.preset,
    )

    /**
     * An entry: ids of other records are already global ([act] is [IDLE] for doing nothing). [plan]
     * (`<plan id>/<step key>`) is written only for an entry made for a plan's step, so every other
     * entry has exactly the record (and hash) it had before plans.
     */
    fun entry(
        gid: String, start: Long, act: String, links: Collection<String>, ctx: String?, title: String?, extras: Collection<String>,
        plan: String? = null,
    ): Map<String, Any?> {
        val base = mapOf(
            "k" to "entry", "id" to gid, "act" to act, "start" to start,
            "links" to links.distinct().sorted(), "ctx" to ctx, "title" to title,
            "extras" to extras.filter { it != act }.distinct().sorted(),
        )
        return if (plan.isNullOrEmpty()) base else base + ("plan" to plan)
    }

    private const val PLAN_PREFIX = "backplan:p:"
    private const val STEP_PREFIX = "backplan:s:"

    /** A plan record's plan id, or null when [gid] isn't a plan's. */
    fun planOf(gid: String): String? = gid.takeIf { it.startsWith(PLAN_PREFIX) }?.substring(PLAN_PREFIX.length)?.takeIf { it.isNotEmpty() }

    /** The id of the progress on a step: the same from every device, so the newest version replaces it. */
    fun stepId(plan: String, step: String): String = "$STEP_PREFIX$plan/$step"

    fun isStep(gid: String): Boolean = gid.startsWith(STEP_PREFIX)

    /** Progress on a plan's step; [entry] the global id of the entry it was logged as, or null. */
    fun step(s: StepState, entry: String?): Map<String, Any?> = mapOf(
        "k" to "step", "id" to stepId(s.plan, s.step), "plan" to s.plan, "step" to s.step, "status" to s.status,
        "started" to s.started, "ended" to s.ended, "entry" to entry,
    )

    /**
     * A note, feeling or tracker reading. A reading also has `tracker` (its tracker's id), `value`
     * and `amount` (number or null); other moments leave those three out, so their records (and
     * hashes) are exactly what they were before trackers.
     */
    fun moment(
        gid: String, ts: Long, kind: String, title: String, text: String, mood: String?, entry: String?,
        tags: Collection<String>, refs: Collection<Pair<String, String>>, src: String?,
        tracker: String? = null, value: String = "", amount: Double? = null,
    ): Map<String, Any?> {
        val base = mapOf(
            "k" to "moment", "id" to gid, "ts" to ts, "kind" to kind, "title" to title, "text" to text,
            "mood" to mood, "entry" to entry, "tags" to tags.distinct().sorted(),
            "refs" to refs.distinct().sortedWith(compareBy({ it.first }, { it.second })).map { listOf(it.first, it.second) },
            "src" to src,
        )
        return if (tracker == null) base else base + mapOf("tracker" to tracker, "value" to value, "amount" to amount)
    }

    /** The id of a device's rendered note for one diary day: `ph-3f9a1c:d:2026-11-29`. */
    fun dayId(device: String, day: String): String = "$device:$DAY:$day"

    /** Exactly `YYYY-M-D` with no zero padding, as the note's file name starts. */
    private val DAY_KEY = Regex("^[1-9]\\d{3}-([1-9]|1[0-2])-([1-9]|[12]\\d|3[01])$")

    fun isDayKey(day: String): Boolean = DAY_KEY.matches(day)

    /**
     * One diary day's `YYYY-M-D (now).md`, rendered on the phone by [ObsidianDay.render], for the PC
     * to write byte for byte: [day] the unpadded day key, [text] the whole note (UTF-8, LF line
     * endings), [hash] [ObsidianDay.hash] of it (SHA-256 hex of the UTF-8 bytes), so the PC can
     * check it got the text whole. [prev] is the hash of the note the phone believes is in the vault
     * for that day (the last one it sent, else the one it wrote itself; "" for none): the PC only
     * replaces a file whose bytes hash to it (or to what the PC itself last wrote there).
     */
    fun dayNote(gid: String, day: String, text: String, prev: String = ""): Map<String, Any?> {
        require(isDayKey(day)) { "day $day" }
        return mapOf("k" to "day", "id" to gid, "day" to day, "text" to text, "hash" to ObsidianDay.hash(text), "prev" to prev)
    }

    fun tombstone(gid: String, kind: String): Map<String, Any?> = mapOf("k" to kind, "id" to gid, "del" to true)

    // --- Reading a record that came from the hub ---

    fun str(r: Map<String, Any?>, key: String): String? = (r[key] as? String)

    fun long(r: Map<String, Any?>, key: String): Long? = when (val v = r[key]) {
        is Long -> v
        is Int -> v.toLong()
        is Double -> v.toLong()
        else -> null
    }

    fun bool(r: Map<String, Any?>, key: String): Boolean = r[key] == true

    fun double(r: Map<String, Any?>, key: String): Double? = when (val v = r[key]) {
        is Double -> v.takeIf { !it.isNaN() && !it.isInfinite() }
        is Long -> v.toDouble()
        is Int -> v.toDouble()
        else -> null
    }

    fun ids(r: Map<String, Any?>, key: String): List<String> =
        (r[key] as? List<*>)?.mapNotNull { it as? String }?.filter { it.isNotEmpty() }?.distinct() ?: emptyList()

    fun refs(r: Map<String, Any?>): List<Pair<String, String>> =
        (r["refs"] as? List<*>)?.mapNotNull { p ->
            val l = p as? List<*> ?: return@mapNotNull null
            val k = l.getOrNull(0) as? String
            val id = l.getOrNull(1) as? String
            if (k != null && id != null) k to id else null
        } ?: emptyList()
}

/** Writes JSON with object keys sorted, so the same content always gives the same text. */
object HubJson {
    fun write(v: Any?): String = StringBuilder().also { append(it, v) }.toString()

    private fun append(sb: StringBuilder, v: Any?) {
        when (v) {
            null -> sb.append("null")
            is String -> str(sb, v)
            is Boolean -> sb.append(if (v) "true" else "false")
            is Long, is Int, is Short, is Byte -> sb.append(v.toString())
            is Double -> sb.append(if (v == Math.floor(v) && !v.isInfinite() && Math.abs(v) < 1e15) v.toLong().toString() else v.toString())
            is Float -> append(sb, v.toDouble())
            is Map<*, *> -> {
                sb.append('{')
                v.entries.map { it.key.toString() to it.value }.sortedBy { it.first }.forEachIndexed { i, (k, x) ->
                    if (i > 0) sb.append(',')
                    str(sb, k)
                    sb.append(':')
                    append(sb, x)
                }
                sb.append('}')
            }
            is Collection<*> -> {
                sb.append('[')
                v.forEachIndexed { i, x ->
                    if (i > 0) sb.append(',')
                    append(sb, x)
                }
                sb.append(']')
            }
            else -> str(sb, v.toString())
        }
    }

    private fun str(sb: StringBuilder, s: String) {
        sb.append('"')
        for (c in s) {
            when {
                c == '"' -> sb.append("\\\"")
                c == '\\' -> sb.append("\\\\")
                c == '\n' -> sb.append("\\n")
                c == '\r' -> sb.append("\\r")
                c == '\t' -> sb.append("\\t")
                c < ' ' || c == ' ' || c == ' ' -> sb.append("\\u%04x".format(c.code))
                else -> sb.append(c)
            }
        }
        sb.append('"')
    }
}
