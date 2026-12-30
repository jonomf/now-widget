package com.jono.nowwidget.core

import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * His photos on the day's shelves (hub/PROTOCOL.md, "Photos"): each shared photo is a `doc` record with a
 * small copy, and, once the hub's script has put the full one in his Drive, a second record saying which
 * file it is. Two records, so finding the full one never brings back a photo that was taken off meanwhile.
 * PhotoSync keeps and sends them. No Android in here.
 */
object HubPhotos {
    /** The small copy: its longest side, and what still fits a hub cell (50,000 characters) as text. */
    const val SMALL_SIDE = 480
    const val SMALL_BYTES = 26_000
    /** The full one, as it goes to Drive. */
    const val FULL_SIDE = 2560
    /** This many at a time. */
    const val MOST = 10
    private const val PRE = "jonodash:doc:photos/"
    private const val MAX_CAPTION = 300

    fun smallId(id: String) = PRE + id
    fun fullId(id: String) = "$PRE$id/full"

    fun small(id: String, ts: Long, w: Int, h: Int, caption: String, b: ByteArray): Map<String, Any?>? {
        val type = HubFaces.type(b)?.takeIf { b.size <= SMALL_BYTES } ?: return null
        val c = linkedMapOf<String, Any?>("ts" to ts, "w" to w.toLong(), "h" to h.toLong(), "m" to type, "p" to Base64.getEncoder().encodeToString(b))
        caption.trim().take(MAX_CAPTION).takeIf { it.isNotEmpty() }?.let { c["t"] = it }
        return mapOf("k" to "doc", "id" to smallId(id), "c" to c)
    }

    fun full(id: String, ts: Long, file: String): Map<String, Any?> = mapOf("k" to "doc", "id" to fullId(id), "c" to mapOf("ts" to ts, "f" to file))

    /** The request that has the hub's script save the full one. An older script takes it for an empty sync (no `file` back). */
    fun upload(key: String, dev: String, id: String, name: String, b: ByteArray, since: Long, epoch: Long): Map<String, Any?> = mapOf(
        "key" to key, "dev" to dev, "photo" to mapOf("id" to id, "name" to name, "type" to "image/jpeg", "data" to Base64.getEncoder().encodeToString(b)),
        "since" to since, "limit" to 1L, "epoch" to epoch,
    )

    /** What the file is called in Drive: when, what was on, and enough of [id] to be the only one. */
    fun fileName(id: String, ts: Long, what: String, zone: TimeZone = TimeZone.getDefault()): String {
        val at = SimpleDateFormat("yyyy-MM-dd HH.mm", Locale.US).apply { timeZone = zone }.format(Date(ts))
        val on = what.replace(Regex("[\\p{Cntrl}\\\\/:*?\"<>|]"), " ").replace(Regex("\\s+"), " ").trim().take(60).trim()
        return listOf(at, on, id.take(8)).filter { it.isNotEmpty() }.joinToString(" ") + ".jpg"
    }

    /** When it was taken, from the photo's own "2026:06:10 11:45:00" and, if there, "+02:00". Null: not said, or not a time that can be. */
    fun takenAt(date: String?, offset: String?, now: Long, zone: TimeZone = TimeZone.getDefault()): Long? {
        val d = date?.trim()?.takeIf { Regex("\\d{4}:\\d\\d:\\d\\d \\d\\d:\\d\\d:\\d\\d").matches(it) } ?: return null
        val z = offset?.trim()?.takeIf { Regex("[+-]\\d\\d:\\d\\d").matches(it) }?.let { TimeZone.getTimeZone("GMT$it") } ?: zone
        val f = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).apply { isLenient = false; timeZone = z }
        val at = runCatching { f.parse(d)?.time }.getOrNull() ?: return null
        return at.takeIf { it in 946_684_800_000L..(now + 5 * 60_000L) }?.coerceAtMost(now)
    }

    /** [w]×[h] made to fit in [side], never larger. */
    fun fit(w: Int, h: Int, side: Int): Pair<Int, Int> {
        val k = minOf(1.0, side.toDouble() / maxOf(w, h, 1))
        return maxOf(1, Math.round(w * k).toInt()) to maxOf(1, Math.round(h * k).toInt())
    }
}
