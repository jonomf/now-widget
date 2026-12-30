package com.jono.nowwidget

import android.content.Context
import android.graphics.Bitmap
import com.jono.nowwidget.core.HubJson
import com.jono.nowwidget.core.HubPhotos
import com.jono.nowwidget.core.HubRecords
import com.jono.nowwidget.core.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID

/**
 * Photos shared to Now (SharePhotoActivity) on their way out: the small copy to the hub, for Jono Dash's
 * shelves, then the full one to a folder in his Drive, through the hub's script. They wait here, in the
 * app's own files, until each is sent; nothing stays after that. Re-made from the pixels, so where a photo
 * was taken (and whatever else is written in the file) goes nowhere.
 */
object PhotoSync {
    /** Full ones in one sync at most: they're big. */
    private const val FULL_A_RUN = 4

    private fun dir(ctx: Context) = File(ctx.filesDir, "photos")
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("photos", Context.MODE_PRIVATE)
    private fun smallFile(ctx: Context, id: String) = File(dir(ctx), "$id.small")
    private fun fullFile(ctx: Context, id: String) = File(dir(ctx), "$id.full")

    /** The hub's script is too old to take the full ones: they wait. */
    fun waitingForScript(ctx: Context): Int = if (!prefs(ctx).getBoolean("old_script", false)) 0 else waiting(ctx).count { fullFile(ctx, it).exists() }

    private fun waiting(ctx: Context): List<String> = prefs(ctx).all.keys.filter { it.startsWith("photo:") }.map { it.removePrefix("photo:") }

    /** Keeps [b] to send, on the shelf at [ts]; false when it can't be made small enough. Off the main thread. */
    fun add(ctx: Context, b: Bitmap, ts: Long, caption: String, what: String): Boolean {
        val (small, w, h) = small(b) ?: return false
        val id = UUID.randomUUID().toString()
        dir(ctx).mkdirs()
        smallFile(ctx, id).writeBytes(small)
        fullFile(ctx, id).outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        val o = mapOf("ts" to ts, "w" to w.toLong(), "h" to h.toLong(), "t" to caption.trim(), "name" to HubPhotos.fileName(id, ts, what))
        prefs(ctx).edit().putString("photo:$id", HubJson.write(o)).commit()
        return true
    }

    /** A copy that fits a hub record: less quality first, then smaller. */
    private fun small(b: Bitmap): Triple<ByteArray, Int, Int>? {
        for (side in intArrayOf(HubPhotos.SMALL_SIDE, 400, 320, 240)) {
            val (w, h) = HubPhotos.fit(b.width, b.height, side)
            val s = Bitmap.createScaledBitmap(b, w, h, true)
            for (q in intArrayOf(80, 65, 50)) {
                val out = ByteArrayOutputStream().also { s.compress(Bitmap.CompressFormat.WEBP_LOSSY, q, it) }.toByteArray()
                if (out.size <= HubPhotos.SMALL_BYTES) return Triple(out, w, h)
            }
        }
        return null
    }

    class Done(val shelves: Int, val drive: Int, val more: Boolean)

    /** Part of a sync, after the log. Throws when the hub can't be reached; what wasn't sent goes next time. */
    fun send(ctx: Context, url: String, key: String, dev: String, cursor: Long, epoch: Long): Done {
        var shelves = 0
        var drive = 0
        var more = false
        var old = false
        fun push(rec: Map<String, Any?>) {
            HubClient.post(url, HubJson.write(mapOf("key" to key, "dev" to dev, "push" to listOf(rec + mapOf("v" to System.currentTimeMillis(), "dev" to dev)), "since" to cursor, "limit" to 1L, "epoch" to epoch)))
        }
        @Suppress("UNCHECKED_CAST")
        val all = waiting(ctx).mapNotNull { id -> (runCatching { Json.parse(prefs(ctx).getString("photo:$id", "") ?: "") }.getOrNull() as? Map<String, Any?>)?.let { id to it } }
            .sortedBy { HubRecords.long(it.second, "ts") ?: 0L }
        // Every small one first: the shelves are complete before anything big goes out.
        for ((id, o) in all) {
            val f = smallFile(ctx, id).takeIf { it.exists() } ?: continue
            HubPhotos.small(id, HubRecords.long(o, "ts") ?: continue, (HubRecords.long(o, "w") ?: 0L).toInt(), (HubRecords.long(o, "h") ?: 0L).toInt(), HubRecords.str(o, "t") ?: "", f.readBytes())
                ?.let { push(it); shelves++ }
            f.delete()
        }
        for ((id, o) in all) {
            val f = fullFile(ctx, id).takeIf { it.exists() }
            if (f != null) {
                if (old) continue
                if (drive >= FULL_A_RUN) {
                    more = true
                    break
                }
                val res = HubClient.post(url, HubJson.write(HubPhotos.upload(key, dev, id, HubRecords.str(o, "name") ?: "$id.jpg", f.readBytes(), cursor, epoch)))
                val file = HubRecords.str(res, "file")
                if (file == null) {
                    old = true
                    continue
                }
                push(HubPhotos.full(id, HubRecords.long(o, "ts") ?: 0L, file))
                f.delete()
                drive++
            }
            prefs(ctx).edit().remove("photo:$id").commit()
        }
        prefs(ctx).edit().putBoolean("old_script", old).apply()
        return Done(shelves, drive, more)
    }
}
