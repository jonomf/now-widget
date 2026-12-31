package com.jono.nowwidget

import android.content.Context
import android.net.Uri
import com.jono.nowwidget.core.HubJson
import com.jono.nowwidget.core.HubRecords
import com.jono.nowwidget.core.Json
import com.jono.nowwidget.core.MovieNotes
import java.io.File
import java.time.Instant
import java.util.Locale

/**
 * Keeps Jono Dash's movies and his two movie notes in step (core/MovieNotes has the rules): what he
 * changes in the notes goes to the hub, and what he changes in Jono Dash is listed in the app's own
 * section of each note. Runs at the end of a hub sync, on its thread. Off until he turns it on.
 *
 * These are his own notes, so a write is careful: the note is copied first, it's only written when it's
 * still what was read, and it's read back after. One cut short is put right at the next run.
 */
object MovieSync {
    private const val SEEN_NOTE = "Movies I've Seen"
    private const val WANT_NOTE = "Movies"
    private const val MAX_REQUESTS = 60
    private const val PUSH = 50

    private class Note(val name: String, val seen: Boolean)
    private val NOTES = listOf(Note(SEEN_NOTE, true), Note(WANT_NOTE, false))

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("movie_notes", Context.MODE_PRIVATE)
    private fun dir(ctx: Context) = File(ctx.filesDir, "movie_notes").apply { mkdirs() }
    private fun recordsFile(ctx: Context) = File(dir(ctx), "records.json")

    fun on(ctx: Context): Boolean = prefs(ctx).getBoolean("on", false)

    /** Turning it on takes the notes as they are: only what he changes in them from then on goes to Jono Dash. */
    fun setOn(ctx: Context, v: Boolean) {
        val e = prefs(ctx).edit().putBoolean("on", v).remove("status")
        if (v) NOTES.forEach { e.remove("lines:${it.name}") }
        e.commit()
    }

    fun status(ctx: Context): String = prefs(ctx).getString("status", "") ?: ""
    private fun say(ctx: Context, s: String) = prefs(ctx).edit().putString("status", s).apply()

    /** Another hub: its movies are read from the start. What was written in the notes is still the app's. */
    fun forget(ctx: Context) {
        recordsFile(ctx).delete()
        prefs(ctx).edit().remove("cursor").remove("epoch").apply { NOTES.forEach { remove("lines:${it.name}") } }.commit()
    }

    private class Problem(msg: String) : Exception(msg)

    /** What it did, for the sync's status line; blank when there was nothing to do. Throws when the hub can't be reached. */
    fun run(ctx: Context, url: String, key: String, dev: String, cursor: Long, epoch: Long): String {
        if (!on(ctx)) return ""
        return try {
            val did = sync(ctx, url, key, dev, cursor, epoch)
            if (did.isNotEmpty() || status(ctx).isEmpty() || status(ctx).startsWith("Problem")) say(ctx, (did.ifEmpty { "In step with your notes" }) + " · " + Fmt.day(System.currentTimeMillis()) + ", " + Fmt.time(ctx, System.currentTimeMillis()))
            did
        } catch (e: Exception) {
            say(ctx, "Problem: " + (e.message ?: e.javaClass.simpleName))
            throw e
        }
    }

    private fun sync(ctx: Context, url: String, key: String, dev: String, cursor: Long, epoch: Long): String {
        val tree = Prefs.vaultTree(ctx)?.let { Uri.parse(it) } ?: throw Problem("choose your vault folder first")
        val recs = pull(ctx, url, key, dev, cursor, epoch)
        val list = MovieNotes.unpack(recs.values.filter { it["k"] == "movies" }) ?: throw Problem("no movie list in the hub yet: load it on Jono Dash's Movies page")
        val vault = Store.vaultCache(ctx).values

        class Open(val note: Note, val docId: String, val text: String, val split: MovieNotes.Split, val lines: Map<String, MovieNotes.Line>)
        val open = NOTES.map { n ->
            val found = vault.filter { it.name == "${n.name}.md" }
            if (found.isEmpty()) throw Problem("there's no note called \"${n.name}\" in the vault (Rescan vault, if it's new)")
            if (found.size > 1) throw Problem("there are ${found.size} notes called \"${n.name}\": keep one")
            val docId = found[0].docId
            repair(ctx, tree, n, docId)
            val text = text(VaultAccess.readAll(ctx, tree, docId)) ?: throw Problem("\"${n.name}\" isn't plain text, so it was left alone")
            if (text.isBlank()) throw Problem("\"${n.name}\" is empty here: waiting for Obsidian Sync")
            val split = MovieNotes.split(text, ours(ctx, n))
            Open(n, docId, text, split, MovieNotes.read(split.his, n.seen))
        }

        // 1. His notes to the hub: what's new in them since last time. The first time only remembers them.
        var fromNotes = 0
        for (o in open) {
            val had = prefs(ctx).getString("lines:${o.note.name}", null)
            if (had != null) {
                @Suppress("UNCHECKED_CAST")
                val before = Json.parse(had) as Map<String, Any?>
                val changes = MovieNotes.changes(o.lines, before, MovieNotes.movies(list, movieRecs(recs)), Instant.now().toString())
                changes.entries.chunked(PUSH).forEach { some ->
                    val push = some.map { (k, c) ->
                        val id = MovieNotes.recId(k)
                        val v = maxOf(System.currentTimeMillis(), (recs[id]?.let { HubRecords.long(it, "v") } ?: 0L) + 1)
                        mapOf("k" to "movie", "id" to id, "v" to v, "dev" to dev, "c" to c)
                    }
                    HubClient.post(url, HubJson.write(mapOf("key" to key, "dev" to dev, "push" to push, "since" to cursor, "limit" to 1L, "epoch" to epoch)))
                    push.forEach { recs[it["id"] as String] = it }
                    save(ctx, recs)
                }
                fromNotes += changes.size
            }
            // Only once they're in the hub: a sync that failed looks at them again.
            val lines = HubJson.write(MovieNotes.remember(o.lines))
            if (lines != had) prefs(ctx).edit().putString("lines:${o.note.name}", lines).commit()
        }

        // 2. The hub to his notes.
        @Suppress("UNCHECKED_CAST")
        val groups = (list["groups"] as? Map<String, Any?>)?.mapNotNull { (k, v) -> (v as? String)?.let { k to it } }?.toMap() ?: emptyMap()
        val titles = vault.filter { it.name.endsWith(".md", ignoreCase = true) }.associate { it.name.dropLast(3).let { t -> t.lowercase(Locale.ROOT) to t } }
        val s = MovieNotes.sections(MovieNotes.movies(list, movieRecs(recs)), open.flatMap { it.lines.values }, groups, titles)
        var written = 0
        for (o in open) {
            val lines = if (o.note.seen) s.seen else s.want
            val new = MovieNotes.withSection(o.split, lines)
            if (new == o.text) continue
            if (write(ctx, tree, o.note, o.docId, o.text, new, lines)) written++
        }
        return listOfNotNull(
            if (fromNotes > 0) "$fromNotes movie" + (if (fromNotes == 1) "" else "s") + " from your notes" else null,
            if (written > 0) "movie changes added to " + (if (written == 1) "a note" else "$written notes") else null,
        ).joinToString(", ")
    }

    private fun movieRecs(recs: Map<String, Map<String, Any?>>) = recs.filterValues { it["k"] == "movie" }

    // --- The hub's movie records, kept here: the ordinary sync skips kinds that aren't the log's ---

    private fun save(ctx: Context, recs: Map<String, Map<String, Any?>>) {
        val tmp = File(dir(ctx), "records.tmp")
        tmp.writeText(HubJson.write(recs.values.toList()))
        if (!tmp.renameTo(recordsFile(ctx))) throw Problem("the movies couldn't be kept on this phone")
    }

    private fun pull(ctx: Context, url: String, key: String, dev: String, cursor: Long, epoch: Long): HashMap<String, Map<String, Any?>> {
        val recs = HashMap<String, Map<String, Any?>>()
        @Suppress("UNCHECKED_CAST")
        val kept = runCatching { Json.parse(recordsFile(ctx).readText()) as List<Map<String, Any?>> }.getOrNull()
        kept?.forEach { r -> (r["id"] as? String)?.let { recs[it] = r } }
        var at = if (kept == null) 0L else prefs(ctx).getLong("cursor", 0L)
        var ep = if (kept == null) epoch else prefs(ctx).getLong("epoch", 0L)
        if (kept != null && at >= cursor && ep == epoch) return recs
        var n = 0
        do {
            val res = HubClient.post(url, HubJson.write(mapOf("key" to key, "dev" to dev, "push" to emptyList<Any>(), "since" to at, "limit" to 500L, "epoch" to ep)))
            (res["changes"] as? List<*>)?.forEach { c ->
                @Suppress("UNCHECKED_CAST")
                val r = c as? Map<String, Any?> ?: return@forEach
                val id = r["id"] as? String ?: return@forEach
                if (r["k"] != "movie" && !(r["k"] == "movies" && r["set"] == "list") && id !in recs) return@forEach
                val had = recs[id]
                val v = HubRecords.long(r, "v") ?: 0L
                val hv = had?.let { HubRecords.long(it, "v") } ?: -1L
                if (v > hv || (v == hv && (r["dev"] as? String ?: "") > (had?.get("dev") as? String ?: ""))) recs[id] = r - "seq"
            }
            at = HubRecords.long(res, "seq") ?: at
            HubRecords.long(res, "epoch")?.let { ep = it }
            n++
        } while (res["more"] == true && n < MAX_REQUESTS)
        save(ctx, recs)
        prefs(ctx).edit().putLong("cursor", at).putLong("epoch", ep).commit()
        return recs
    }

    // --- Writing in his notes ---

    /** The lines the app wrote in a note last (and, around a write, the ones it's writing). */
    private fun ours(ctx: Context, n: Note): Set<String> = prefs(ctx).getString("ours:${n.name}", "")!!.split("\n").filter { it.isNotEmpty() }.toSet()

    /** The bytes as text, or null when they aren't UTF-8 (writing them back would change them). */
    private fun text(b: ByteArray): String? = String(b, Charsets.UTF_8).takeIf { it.toByteArray(Charsets.UTF_8).contentEquals(b) }

    private fun backup(ctx: Context, n: Note) = File(dir(ctx), if (n.seen) "seen.before.md" else "want.before.md")
    private fun intended(ctx: Context, n: Note) = File(dir(ctx), if (n.seen) "seen.writing.md" else "want.writing.md")

    private fun write(ctx: Context, tree: Uri, n: Note, docId: String, was: String, new: String, lines: List<String>): Boolean {
        // Changed since it was read (he's typing, or Obsidian Sync just brought it): next time.
        if (text(VaultAccess.readAll(ctx, tree, docId)) != was) return false
        backup(ctx, n).writeText(was)
        intended(ctx, n).writeText(new)
        prefs(ctx).edit().putString("ours:${n.name}", (ours(ctx, n) + lines).joinToString("\n")).commit()
        VaultAccess.write(ctx, tree, docId, new)
        if (text(VaultAccess.readAll(ctx, tree, docId)) != new) throw Problem("\"${n.name}\" didn't read back as it was written; it's checked again at the next sync")
        prefs(ctx).edit().putString("ours:${n.name}", lines.joinToString("\n")).commit()
        intended(ctx, n).delete()
        return true
    }

    /** After a write that was cut short: a note that's only the start of what was being written is written again. */
    private fun repair(ctx: Context, tree: Uri, n: Note, docId: String) {
        val f = intended(ctx, n)
        if (!f.exists()) return
        val whole = f.readBytes()
        val now = VaultAccess.readAll(ctx, tree, docId)
        if (now.size < whole.size && whole.copyOf(now.size).contentEquals(now) && !now.contentEquals(backup(ctx, n).readBytes())) {
            VaultAccess.write(ctx, tree, docId, String(whole, Charsets.UTF_8))
            if (!VaultAccess.readAll(ctx, tree, docId).contentEquals(whole)) throw Problem("\"${n.name}\" couldn't be written; its text is safe in the app and it's tried again at the next sync")
        }
        f.delete()
    }
}
