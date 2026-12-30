package com.jono.nowwidget

import android.content.Context
import com.jono.nowwidget.core.HubDayNotes
import com.jono.nowwidget.core.HubFaces
import com.jono.nowwidget.core.HubJson
import com.jono.nowwidget.core.LinkKind
import java.io.File

/**
 * Passes the pictures Flick sends along (docs/FLICK.md, "The day") on to the hub, so Jono Dash can show
 * people's faces: only of people in this log, only while syncing and "People's pictures" are on. Turned off,
 * or a person gone from the log, and theirs are deleted from the hub. Kept in the app's own files until sent.
 */
object FaceSync {
    private const val BATCH = 10

    private fun dir(ctx: Context) = File(ctx.filesDir, "faces")
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("faces", Context.MODE_PRIVATE)
    private fun file(ctx: Context, name: String) = File(dir(ctx), HubFaces.id(name).substringAfterLast('/'))

    fun on(ctx: Context): Boolean = prefs(ctx).getBoolean("on", true)

    fun setOn(ctx: Context, v: Boolean) {
        prefs(ctx).edit().putBoolean("on", v).apply()
        if (!v) synchronized(this) { dir(ctx).deleteRecursively() }
        HubSync.changed(ctx)
    }

    private fun people(ctx: Context): List<String> =
        Store.allLinks(ctx).filter { it.kind == LinkKind.PERSON && it.chip }.map { it.title }

    /** Flick's pictures, just in: keeps the ones to send. Off the main thread; never throws. */
    fun take(ctx: Context, pictures: Map<String, ByteArray>) {
        val app = ctx.applicationContext
        if (pictures.isEmpty() || !on(app) || !HubSync.configured(app)) return
        Thread {
            runCatching {
                var new = false
                synchronized(this) {
                    dir(app).mkdirs()
                    HubFaces.pick(people(app), pictures).forEach { (name, b) ->
                        val f = file(app, name)
                        if (!f.exists() || !f.readBytes().contentEquals(b)) {
                            f.writeBytes(b)
                            new = true
                        }
                    }
                }
                if (new) HubSync.changed(app)
            }
        }.start()
    }

    private fun sent(ctx: Context): Map<String, HubFaces.Sent> = prefs(ctx).all.mapNotNull { (k, v) ->
        if (!k.startsWith("sent:")) return@mapNotNull null
        val (h, at) = (v as? String)?.split(' ')?.takeIf { it.size == 2 } ?: return@mapNotNull null
        k.removePrefix("sent:") to HubFaces.Sent(h, at.toLongOrNull() ?: 0L)
    }.toMap()

    /** Part of a sync: sends what's new and takes out what's gone. Returns how many; throws when the hub can't be reached. */
    fun send(ctx: Context, url: String, key: String, dev: String, cursor: Long, epoch: Long): Int {
        val had = sent(ctx)
        val out = synchronized(this) {
            val wanted = if (!on(ctx)) emptyMap()
            else people(ctx).distinctBy { HubFaces.id(it) }.mapNotNull { n -> file(ctx, n).takeIf { it.exists() }?.let { n to it.readBytes() } }.toMap()
            HubFaces.plan(wanted, had)
        }
        out.chunked(BATCH).forEach { batch ->
            val now = System.currentTimeMillis()
            val versions = batch.map { HubDayNotes.version(now, had[it.id]?.v ?: 0L) }
            val push = batch.mapIndexed { i, o -> o.rec + mapOf("v" to versions[i], "dev" to dev) }
            // What the hub answers with is left for the next sync: the cursor doesn't move here.
            HubClient.post(url, HubJson.write(mapOf("key" to key, "dev" to dev, "push" to push, "since" to cursor, "limit" to 1L, "epoch" to epoch)))
            val e = prefs(ctx).edit()
            batch.forEachIndexed { i, o -> e.putString("sent:" + o.id, "${o.hash} ${versions[i]}") }
            e.apply()
        }
        return out.size
    }

    /** Another hub: it has none of them yet. */
    fun forget(ctx: Context) {
        val e = prefs(ctx).edit()
        prefs(ctx).all.keys.filter { it.startsWith("sent:") }.forEach { e.remove(it) }
        e.apply()
    }
}
