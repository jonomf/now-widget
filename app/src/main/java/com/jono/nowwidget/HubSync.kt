package com.jono.nowwidget

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import com.jono.nowwidget.core.Act
import com.jono.nowwidget.core.DiaryDay
import com.jono.nowwidget.core.Entry
import com.jono.nowwidget.core.HubActParents
import com.jono.nowwidget.core.HubDayNotes
import com.jono.nowwidget.core.HubJson
import com.jono.nowwidget.core.HubMerge
import com.jono.nowwidget.core.HubRecords
import com.jono.nowwidget.core.HubRestore
import com.jono.nowwidget.core.IDLE
import com.jono.nowwidget.core.Json
import com.jono.nowwidget.core.ObsidianDay
import com.jono.nowwidget.core.PALETTE
import com.jono.nowwidget.core.PlanFollow
import com.jono.nowwidget.core.PlanSteps
import com.jono.nowwidget.core.StepState
import com.jono.nowwidget.core.StepStatus
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList

/** The hub's settings. The key has its own preferences file, kept out of backups and device transfers. */
object HubPrefs {
    private fun p(ctx: Context) = ctx.getSharedPreferences("now", Context.MODE_PRIVATE)
    private fun secret(ctx: Context) = ctx.getSharedPreferences("hub_secret", Context.MODE_PRIVATE)

    fun url(ctx: Context): String? = p(ctx).getString("hub_url", null)?.takeIf { it.isNotBlank() }
    fun key(ctx: Context): String? = secret(ctx).getString("key", null)?.takeIf { it.isNotBlank() }
    fun setHub(ctx: Context, url: String, key: String) {
        p(ctx).edit().putString("hub_url", url).apply()
        secret(ctx).edit().putString("key", key).commit()
    }
    fun clearHub(ctx: Context) {
        p(ctx).edit().remove("hub_url").remove("hub_on").remove("hub_cursor").remove("hub_epoch").apply()
        secret(ctx).edit().remove("key").commit()
    }

    fun on(ctx: Context): Boolean = p(ctx).getBoolean("hub_on", false)
    fun setOn(ctx: Context, v: Boolean) = p(ctx).edit().putBoolean("hub_on", v).apply()

    /** This install's device name in the log, made once: ph-xxxxxx. A reinstall is a new device. */
    fun device(ctx: Context): String {
        p(ctx).getString("hub_device", null)?.let { return it }
        val d = "ph-" + java.util.UUID.randomUUID().toString().replace("-", "").take(6)
        p(ctx).edit().putString("hub_device", d).commit()
        return d
    }

    fun cursor(ctx: Context): Long = p(ctx).getLong("hub_cursor", 0L)

    /**
     * The hub's epoch the cursor belongs to: a compaction of the hub's log moves it on, and the hub
     * then serves this phone from the start again (hub/PROTOCOL.md). Saved together with the cursor.
     */
    fun epoch(ctx: Context): Long = p(ctx).getLong("hub_epoch", 0L)
    fun setCursor(ctx: Context, v: Long, epoch: Long) = p(ctx).edit().putLong("hub_cursor", v).putLong("hub_epoch", epoch).apply()

    /**
     * Once per install of a build that takes in more of other devices' records (1: activities, links
     * and trackers; 2: moods and feeling words; 3: Backplan plans and their steps): the hub is read again from the start, so the ones an
     * older build skipped (and moved past) come in. Records already here are skipped by version.
     */
    private const val DEFS_READ = 3
    fun needsReread(ctx: Context): Boolean = p(ctx).getInt("hub_defs_read", 0) < DEFS_READ
    fun setReread(ctx: Context) = p(ctx).edit().putInt("hub_defs_read", DEFS_READ).apply()

    /**
     * A restore from the hub under way ([HubRestore.State]): set together with the adopted device id,
     * so an interrupted one carries on at the next sync; cleared when it's done.
     */
    fun restoreState(ctx: Context): HubRestore.State? = HubRestore.State.decode(p(ctx).getString("hub_restore", null))

    /** Takes on the old install's device id, in one write with the restore's state: from now on this phone is [s].target. */
    fun adopt(ctx: Context, s: HubRestore.State) {
        p(ctx).edit()
            .putString("hub_device", s.target)
            .putString("hub_restore", s.encode())
            .putString("hub_device_before", s.from)
            .putBoolean("hub_on", true)
            .putLong("hub_cursor", 0L)
            .commit()
    }

    fun finishRestore(ctx: Context) = p(ctx).edit().remove("hub_restore").commit()

    /** Gives up on a restore: no longer carried on, and syncing off until he turns it on again. */
    fun cancelRestore(ctx: Context) = p(ctx).edit().remove("hub_restore").putBoolean("hub_on", false).commit()

    fun lastSync(ctx: Context): Long = p(ctx).getLong("hub_last", 0L)
    fun lastResult(ctx: Context): String = p(ctx).getString("hub_result", "") ?: ""
    fun error(ctx: Context): String = p(ctx).getString("hub_error", "") ?: ""
    fun setResult(ctx: Context, at: Long, result: String) =
        p(ctx).edit().putLong("hub_last", at).putString("hub_result", result).putString("hub_error", "").apply()
    fun setError(ctx: Context, e: String) = p(ctx).edit().putString("hub_error", e).apply()
}

class HubException(msg: String) : Exception(msg)

/** One POST to the hub's web app. Google answers with a redirect to the result, which is read with a GET. */
object HubClient {
    private const val CONNECT_MS = 15_000
    private const val READ_MS = 60_000

    fun post(url: String, body: String): Map<String, Any?> {
        var conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = "POST"
            conn.connectTimeout = CONNECT_MS
            conn.readTimeout = READ_MS
            conn.instanceFollowRedirects = false
            conn.useCaches = false
            conn.setRequestProperty("Content-Type", "application/json")
            val bytes = body.toByteArray(Charsets.UTF_8)
            conn.doOutput = true
            conn.setFixedLengthStreamingMode(bytes.size)
            conn.outputStream.use { it.write(bytes) }
            var code = conn.responseCode
            var hops = 0
            while (code in 300..399 && hops < 5) {
                val next = conn.getHeaderField("Location") ?: break
                conn.disconnect()
                conn = URL(URL(url), next).openConnection() as HttpURLConnection
                conn.connectTimeout = CONNECT_MS
                conn.readTimeout = READ_MS
                conn.instanceFollowRedirects = false
                conn.useCaches = false
                code = conn.responseCode
                hops++
            }
            val text = (if (code >= 400) conn.errorStream else conn.inputStream)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
            if (code >= 400) throw HubException("The hub answered HTTP $code")
            val parsed = try {
                Json.parse(text)
            } catch (e: IllegalArgumentException) {
                null
            }
            @Suppress("UNCHECKED_CAST")
            val res = parsed as? Map<String, Any?>
                ?: throw HubException("That URL didn't answer like the hub: it should end in /exec, with access set to Anyone")
            if (res["ok"] != true) {
                val err = res["error"] as? String
                throw HubException(if (err == "wrong key") "The hub didn't accept the key" else "Hub: ${err ?: "unknown error"}")
            }
            return res
        } catch (e: IOException) {
            throw HubException("Couldn't reach the hub (${e.javaClass.simpleName})")
        } finally {
            conn.disconnect()
        }
    }
}

/**
 * Keeps this phone's log and the hub's in step (hub/PROTOCOL.md): sends what changed here, takes in
 * what other devices (the Windows Now widget) changed. Both are equal; for each record the newest
 * version wins. What changed here is found the way the exports find it: the dirty days of target
 * 'hub' for entries and moments, and a full look at activities, links, moods and feeling words
 * (small tables). Runs on a background thread, one at a time; a run is a few requests.
 */
object HubSync {
    private const val BATCH = 200
    private const val MAX_REQUESTS = 60
    private const val DEBOUNCE_MS = 3_000L
    private const val POLL_MS = 15 * 60_000L

    val listeners = CopyOnWriteArrayList<() -> Unit>()

    @Volatile var busy = false
        private set
    private val lock = Any()

    /** Set by a run: go again after this many ms (0: no need). Scheduled only once the run is over. */
    @Volatile private var again = 0L

    /** Schedules the follow-up run a run asked for. Never from inside a running job (that would stop it). */
    fun scheduleAgain(ctx: Context) {
        val delay = again
        again = 0L
        if (delay > 0L && configured(ctx)) HubJob.schedule(ctx.applicationContext, delay)
    }

    fun configured(ctx: Context): Boolean = HubPrefs.on(ctx) && HubPrefs.url(ctx) != null && HubPrefs.key(ctx) != null

    private fun notifyListeners() = listeners.forEach { it() }

    /** The Store calls this when it marked days dirty. Never throws. */
    fun changed(ctx: Context) {
        try {
            if (!configured(ctx) || busy || HubJob.active) return
            HubJob.schedule(ctx.applicationContext, DEBOUNCE_MS)
        } catch (e: Exception) {
            // The days stay marked; the next sync sends them.
        }
    }

    fun onAppOpen(ctx: Context) {
        if (configured(ctx)) syncNow(ctx)
    }

    /** Turning it on: the whole log is looked at once, so the hub gets all of it. */
    fun start(ctx: Context) {
        task(ctx) { app ->
            Store.markDaysDirty(app, Store.HUB, Store.hubAllDays(app))
            run(app)
        }
    }

    fun syncNow(ctx: Context) = task(ctx) { run(it) }

    /** A different hub: forget what the old one was sent and taken from it. */
    fun forget(ctx: Context) {
        Store.forgetHub(ctx)
        FaceSync.forget(ctx)
        MovieSync.forget(ctx)
        HubPrefs.setCursor(ctx, 0L, 0L)
    }

    fun runJob(ctx: Context) {
        synchronized(lock) { runGuarded(ctx) }
    }

    private fun task(ctx: Context, block: (Context) -> Unit) {
        val app = ctx.applicationContext
        Thread {
            synchronized(lock) {
                busy = true
                notifyListeners()
                try {
                    block(app)
                } catch (e: Throwable) {
                    HubPrefs.setError(app, e.message ?: e.javaClass.simpleName)
                } finally {
                    busy = false
                    notifyListeners()
                }
            }
            try {
                if (!HubJob.active) scheduleAgain(app)
                scheduleFast(app)
            } catch (e: Exception) {
                HubPrefs.setError(app, e.message ?: e.javaClass.simpleName)
            }
        }.start()
    }

    private fun runGuarded(ctx: Context) {
        busy = true
        notifyListeners()
        try {
            run(ctx)
        } catch (e: Throwable) {
            HubPrefs.setError(ctx, e.message ?: e.javaClass.simpleName)
        } finally {
            busy = false
            notifyListeners()
        }
    }

    private class Out(val gid: String, val letter: Char, val localId: Long, val day: String, val rec: Map<String, Any?>, val hash: String, val deleted: Boolean, val step: Store.StepOut? = null)

    private fun dayKey(ms: Long): String {
        val (y, m, d) = DiaryDay.date(ms)
        return ObsidianDay.key(y, m, d)
    }

    private fun dayStartOf(key: String): Long? {
        val p = key.split('-').mapNotNull { it.toIntOrNull() }
        return if (p.size == 3) DiaryDay.startOf(p[0], p[1], p[2]) else null
    }

    /** Maps between local rows and global ids for one run. */
    private class Ids(val dev: String, val rows: MutableMap<String, Store.HubRow>, val restoring: Boolean = false) {
        val reverse = HashMap<String, String>(HubMerge.claims(rows.values.filter { it.localId != 0L }
            .map { HubMerge.Claim(it.gid, "${it.letter}:${it.localId}", it.day == HubMerge.ALIAS) }))

        fun gid(letter: Char, id: Long): String =
            if (letter == HubRecords.ACT && id == IDLE) HubRecords.IDLE else reverse["$letter:$id"] ?: HubRecords.ownId(dev, letter, id)

        /** The local row for a global id: a mapped row first, then one of this install's own ids. */
        fun local(letter: Char, gid: String): Long? {
            if (letter == HubRecords.ACT && gid == HubRecords.IDLE) return IDLE
            rows[gid]?.let { r -> return if (r.localId != 0L && r.letter == letter) r.localId else null }
            // While restoring, this install's definitions aren't at their own ids (seeds by name, ids
            // taken here): only the plan's rows say where they are. Entries and moments are.
            if (restoring && letter != HubRecords.ENTRY && letter != HubRecords.MOMENT) return null
            return HubRecords.ownLocal(dev, letter, gid)
        }

        /** Whether some record already names this local row. */
        fun claimed(letter: Char, id: Long): Boolean = reverse.containsKey("$letter:$id")

        fun remember(r: Store.HubRow) {
            rows[r.gid] = r
            if (r.localId == 0L) return
            val key = "${r.letter}:${r.localId}"
            // An alias never takes a row's name from the record that has it.
            if (r.day == HubMerge.ALIAS && reverse[key].let { it != null && it != r.gid }) return
            reverse[key] = r.gid
        }
    }

    /** An activity with what it counts toward, as global ids (only parents that are still activities here). */
    private fun actRec(ids: Ids, gid: String, a: Act, parents: Map<Long, Set<Long>>): Map<String, Any?> =
        HubRecords.act(gid, a, (parents[a.id] ?: emptySet()).filter { it != IDLE }.map { ids.gid(HubRecords.ACT, it) })

    private fun entryRec(ids: Ids, gid: String, e: Entry): Map<String, Any?> = HubRecords.entry(
        gid, e.start, ids.gid(HubRecords.ACT, e.activityId), e.links.map { ids.gid(HubRecords.LINK, it) },
        e.contextId?.let { ids.gid(HubRecords.LINK, it) }, e.title, e.extras.map { ids.gid(HubRecords.ACT, it) },
        plan = e.plan,
    )

    private fun momentRec(ids: Ids, gid: String, h: Store.HubMoment): Map<String, Any?> = HubRecords.moment(
        gid, h.m.ts, h.m.kind, h.m.title, h.m.text, h.m.moodId?.let { ids.gid(HubRecords.MOOD, it) },
        h.m.entryId?.let { ids.gid(HubRecords.ENTRY, it) }, h.m.tags.map { ids.gid(HubRecords.TAG, it) },
        h.refs.map { (k, id) -> k to ids.gid(if (k == "activity") HubRecords.ACT else HubRecords.LINK, id) }, h.src,
        tracker = h.m.trackerId?.let { ids.gid(HubRecords.TRACKER, it) }, value = h.m.value, amount = h.m.amount,
    )

    private fun run(ctx: Context) {
        if (!configured(ctx)) return
        val url = HubPrefs.url(ctx) ?: return
        val key = HubPrefs.key(ctx) ?: return
        // A restore under way carries on first; the ordinary sync comes after it's done.
        HubPrefs.restoreState(ctx)?.let { st ->
            restoreRun(ctx, url, key, st, null)
            return
        }
        val dev = HubPrefs.device(ctx)
        val ids = Ids(dev, HashMap(Store.hubRows(ctx)))
        val out = ArrayList<Out>()

        fun consider(letter: Char, localId: Long, day: String, gid: String, rec: Map<String, Any?>) {
            // A row a restore planned and never took in: never sent over the hub's record.
            if (!HubRestore.sendable(ids.rows[gid]?.day ?: "")) return
            val h = HubRecords.hash(rec)
            if (ids.rows[gid]?.hash != h) out.add(Out(gid, letter, localId, day, rec, h, false))
        }
        fun tombstone(r: Store.HubRow) {
            if (r.hash != "-" && HubRestore.sendable(r.day)) out.add(Out(r.gid, r.letter, 0L, r.day, HubRecords.tombstone(r.gid, HubRecords.kindOf(r.letter)), "-", true))
        }

        // 1. What changed here: the small tables, whole.
        val acts = Store.allActs(ctx)
        val parents = Store.actParents(ctx)
        acts.forEach { a -> ids.gid(HubRecords.ACT, a.id).let { consider(HubRecords.ACT, a.id, "", it, actRec(ids, it, a, parents)) } }
        val links = Store.allLinks(ctx)
        links.filter { it.chip || it.garden != null }.forEach { l -> ids.gid(HubRecords.LINK, l.id).let { consider(HubRecords.LINK, l.id, "", it, HubRecords.link(it, l)) } }
        val moods = Store.allMoods(ctx)
        moods.forEach { m -> ids.gid(HubRecords.MOOD, m.id).let { consider(HubRecords.MOOD, m.id, "", it, HubRecords.mood(it, m)) } }
        val tags = Store.allTags(ctx)
        tags.forEach { t -> ids.gid(HubRecords.TAG, t.id).let { consider(HubRecords.TAG, t.id, "", it, HubRecords.tag(it, t)) } }
        val trackers = Store.allTrackers(ctx)
        trackers.forEach { t -> ids.gid(HubRecords.TRACKER, t.id).let { consider(HubRecords.TRACKER, t.id, "", it, HubRecords.tracker(it, t)) } }
        val present = mapOf(
            HubRecords.ACT to acts.map { it.id }.toSet(), HubRecords.LINK to links.map { it.id }.toSet(),
            HubRecords.MOOD to moods.map { it.id }.toSet(), HubRecords.TAG to tags.map { it.id }.toSet(),
            HubRecords.TRACKER to trackers.map { it.id }.toSet(),
        )
        ids.rows.values.filter { it.letter in present.keys && it.localId != 0L && it.localId !in present.getValue(it.letter) }.forEach { tombstone(it) }

        // ...and the dirty days' entries and moments.
        val dirty = Store.dirtyDays(ctx, Store.HUB)
        for ((key, _) in dirty) {
            val from = dayStartOf(key) ?: continue
            val to = DiaryDay.add(from, 1)
            val seen = HashSet<String>()
            Store.entriesStarting(ctx, from, to).forEach { e ->
                val gid = ids.gid(HubRecords.ENTRY, e.id)
                seen.add(gid)
                consider(HubRecords.ENTRY, e.id, key, gid, entryRec(ids, gid, e))
            }
            Store.hubMoments(ctx, from, to).forEach { h ->
                val gid = ids.gid(HubRecords.MOMENT, h.m.id)
                seen.add(gid)
                consider(HubRecords.MOMENT, h.m.id, key, gid, momentRec(ids, gid, h))
            }
            // Gone from this day: moved to another one, or deleted.
            ids.rows.values.filter { it.day == key && it.localId != 0L && it.gid !in seen && (it.letter == HubRecords.ENTRY || it.letter == HubRecords.MOMENT) }
                .forEach { r ->
                    if (r.letter == HubRecords.ENTRY) {
                        val e = Store.entryById(ctx, r.localId)
                        if (e != null) consider(HubRecords.ENTRY, e.id, dayKey(e.start), r.gid, entryRec(ids, r.gid, e)) else tombstone(r)
                    } else {
                        val h = Store.hubMomentById(ctx, r.localId)
                        if (h != null) consider(HubRecords.MOMENT, h.m.id, dayKey(h.m.ts), r.gid, momentRec(ids, r.gid, h)) else tombstone(r)
                    }
                }
        }

        // ...and the plan steps tapped here (after the entries they were logged as).
        Store.stepsToSend(ctx).forEach { s ->
            val entry = s.state.entryId?.takeIf { Store.entryById(ctx, it) != null }?.let { ids.gid(HubRecords.ENTRY, it) } ?: s.state.entryGid
            val rec = HubRecords.step(s.state, entry)
            out.add(Out(s.gid, HubRecords.STEP, 0L, "", rec, HubRecords.hash(rec), false, step = s))
        }

        // ...and, when the PC writes the (now) notes, each dirty day's rendered note whose text changed.
        val notes = dayNotes(ctx, dev, out)

        // 2. Send it, a batch at a time, taking in what's new from the hub as we go.
        val reread = HubPrefs.needsReread(ctx)
        var cursor = if (reread) 0L else HubPrefs.cursor(ctx)
        // Sent with every request: when the hub's log was compacted since (another epoch), the hub
        // answers from its start, and records already here are skipped by their version in [apply].
        var epoch = HubPrefs.epoch(ctx)
        var compacted = false
        val incoming = ArrayList<Map<String, Any?>>()
        var sent = 0
        var requests = 0
        var more: Boolean
        do {
            val batch = out.subList(sent, minOf(sent + BATCH, out.size))
            val now = System.currentTimeMillis()
            val versions = batch.map { o ->
                if (o.step != null) return@map PlanSteps.sendVersion(now, o.step.had, o.step.gen)
                val had = if (o.letter == HubRecords.DAY) notes.versions[o.gid] else ids.rows[o.gid]?.v
                HubDayNotes.version(now, had ?: 0L)
            }
            val push = batch.mapIndexed { i, o -> o.rec + mapOf("v" to versions[i], "dev" to dev) }
            val res = HubClient.post(url, HubJson.write(mapOf("key" to key, "dev" to dev, "push" to push, "since" to cursor, "limit" to 500L, "epoch" to epoch)))
            val saved = batch.mapIndexedNotNull { i, o -> if (o.letter == HubRecords.DAY || o.step != null) null else Store.HubRow(o.gid, o.letter, o.localId, o.day, o.hash, versions[i]) }
            Store.saveHubRows(ctx, saved)
            saved.forEach { ids.remember(it) }
            // Steps keep their own version (plan_step); one tapped again meanwhile goes out next time.
            batch.forEachIndexed { i, o -> o.step?.let { Store.stepSent(ctx, it.gid, it.gen, versions[i], dev) } }
            // A day note's record: the hash of the text sent, in target 'hub-note' (never in 'hub').
            Store.saveHubNoteRows(ctx, batch.mapIndexedNotNull { i, o -> if (o.letter == HubRecords.DAY && !o.deleted) HubDayNotes.Sent(o.day, o.gid, o.hash, versions[i]) else null })
            Store.hubNoteRetired(ctx, batch.filter { it.letter == HubRecords.DAY && it.deleted }.map { it.day })
            sent += batch.size
            (res["changes"] as? List<*>)?.forEach { c -> @Suppress("UNCHECKED_CAST") (c as? Map<String, Any?>)?.let { incoming.add(it) } }
            cursor = HubRecords.long(res, "seq") ?: cursor
            // A hub from before compaction sends no epoch: nothing changes.
            HubRecords.long(res, "epoch")?.let { e ->
                if (e != epoch) compacted = true
                epoch = e
            }
            more = res["more"] == true
            requests++
        } while ((sent < out.size || more) && requests < MAX_REQUESTS)

        // 3. Take in what other devices changed.
        val taken = apply(ctx, ids, incoming, reread)
        val applied = taken.applied
        val skipped = taken.skipped
        HubPrefs.setCursor(ctx, cursor, epoch)
        if (reread) HubPrefs.setReread(ctx)

        // 4. The days that were sent in full are clean (unless marked again meanwhile).
        if (sent >= out.size) {
            dirty.forEach { (k, g) -> Store.clearDirtyIf(ctx, k, g, Store.HUB) }
            notes.dirty.forEach { (k, g) -> if (k !in notes.failed) Store.clearDirtyIf(ctx, k, g, Store.HUB_NOTE) }
        }

        val parts = ArrayList<String>()
        if (compacted) parts.add("the hub was compacted, so its log was read again from the start")
        else if (reread) parts.add("read the hub again from the start once, for what older builds left out")
        parts.add(if (sent == 0) "nothing to send" else "sent $sent")
        parts.add(if (applied == 0) "nothing new from other devices" else "took in $applied from other devices")
        if (notes.retiring > 0) parts.add("retired ${notes.retiring} (now) note" + (if (notes.retiring == 1) "" else "s") + " the PC had")
        if (notes.sent > 0) parts.add("${notes.sent} (now) note" + (if (notes.sent == 1) "" else "s") + " for the PC")
        if (notes.failed.isNotEmpty()) parts.add("(now) notes not sent: " + notes.problems.take(3).joinToString("; "))
        if (skipped > 0) parts.add("$skipped not taken in (made on another install, or they point at something this phone doesn't have)")
        if (taken.kept.isNotEmpty()) parts.add("from other devices, " + taken.kept.distinct().take(3).joinToString("; ") + (if (taken.kept.distinct().size > 3) "; …" else ""))
        if (sent < out.size || more) parts.add("more to do next time")
        // People's pictures, last and by themselves: whatever goes wrong with them, the log is in step.
        try {
            val n = FaceSync.send(ctx, url, key, dev, cursor, epoch)
            if (n > 0) parts.add("$n of people's pictures for Jono Dash")
        } catch (e: Exception) {
            parts.add("people's pictures not sent: " + (e.message ?: e.javaClass.simpleName))
        }
        var photosLeft = false
        try {
            val p = PhotoSync.send(ctx, url, key, dev, cursor, epoch)
            photosLeft = p.more
            if (p.shelves > 0) parts.add("${p.shelves} photo" + (if (p.shelves == 1) "" else "s") + " for the shelves")
            if (p.drive > 0) parts.add("${p.drive} full photo" + (if (p.drive == 1) "" else "s") + " to Drive")
            PhotoSync.waitingForScript(ctx).takeIf { it > 0 }?.let { parts.add("$it full photo" + (if (it == 1) "" else "s") + " waiting: the hub's script needs updating to save them to Drive") }
        } catch (e: Exception) {
            parts.add("photos not sent: " + (e.message ?: e.javaClass.simpleName))
        }
        try {
            MovieSync.run(ctx, url, key, dev, cursor, epoch).takeIf { it.isNotEmpty() }?.let { parts.add(it) }
        } catch (e: Exception) {
            parts.add("movie notes: " + (e.message ?: e.javaClass.simpleName))
        }
        HubPrefs.setResult(ctx, System.currentTimeMillis(), parts.joinToString(", "))
        if (applied > 0) WidgetRenderer.refresh(ctx)
        // More waiting, or changed while this ran (taps during a run don't schedule one): go again soon.
        // Days dirtied only by taking changes in settle on that next run, which finds nothing to send.
        again = when {
            sent < out.size || more || photosLeft -> 10_000L
            // Something was kept back here: this phone's version goes out next.
            taken.resend -> DEBOUNCE_MS
            Store.dirtyDays(ctx, Store.HUB).isNotEmpty() || Store.stepsToSend(ctx).isNotEmpty() -> DEBOUNCE_MS
            else -> 0L
        }
    }

    /** What [dayNotes] found: the dirty days it looked at, the ones that failed, and the versions last sent. */
    private class Notes(
        val dirty: Map<String, Int>,
        val failed: Set<String>,
        val problems: List<String>,
        val versions: Map<String, Long>,
        val sent: Int,
        val retiring: Int = 0,
    )

    /**
     * The PC writes the (now) notes (Settings → Obsidian): every dirty day of target 'hub-note' is
     * rendered by the same code that writes them on the phone ([ObsidianExport.renderDay]) and
     * decided by [HubDayNotes.decide]: a `day` record goes into [out] when the text's hash differs
     * from the last one sent; a day never sent whose text is exactly what this phone last wrote
     * into the vault is only remembered. While the phone writes them, nothing is sent (the days stay
     * marked for later), except the deletions of the notes the PC had ([HubDayNotes.retire]).
     */
    private fun dayNotes(ctx: Context, dev: String, out: ArrayList<Out>): Notes {
        val versions = HashMap<String, Long>()
        if (!Prefs.notesByPc(ctx)) {
            val retire = HubDayNotes.retire(Store.hubNotesToRetire(ctx))
            val days = Store.hubNotesToRetire(ctx).associate { it.gid to it.day }
            retire.forEach { (gid, rec, had) ->
                versions[gid] = had
                out.add(Out(gid, HubRecords.DAY, 0L, days[gid] ?: "", rec, "-", true))
            }
            return Notes(emptyMap(), emptySet(), emptyList(), versions, 0, retire.size)
        }
        val dirty = Store.dirtyDays(ctx, Store.HUB_NOTE)
        val failed = HashSet<String>()
        val problems = ArrayList<String>()
        val settled = ArrayList<HubDayNotes.Sent>()
        var sent = 0
        if (dirty.isEmpty()) return Notes(dirty, failed, problems, versions, 0)
        val lk = ObsidianExport.Lookups(ctx)
        val now = System.currentTimeMillis()
        for (key in dirty.keys) {
            val ymd = ObsidianExport.parseKey(key)
            val dayStart = ymd?.let { DiaryDay.startOf(it.first, it.second, it.third) }
            // Not a day (or one still to come): nothing to send; the mark is cleared.
            if (dayStart == null || dayStart > now || !HubRecords.isDayKey(key)) continue
            try {
                val row = Store.hubNoteRow(ctx, key)
                val written = Store.exportHash(ctx, key)?.takeIf { it.isNotEmpty() }
                val text = ObsidianExport.renderDay(ctx, lk, dayStart, now, everWritten = row != null || written != null)
                when (val step = HubDayNotes.decide(dev, key, text, row, written)) {
                    HubDayNotes.Step.Skip -> {}
                    is HubDayNotes.Step.Settle -> settled.add(step.row)
                    is HubDayNotes.Step.TooLong -> {
                        failed.add(key)
                        problems.add("$key is too long for the hub")
                    }
                    is HubDayNotes.Step.Send -> {
                        versions[step.gid] = step.had
                        out.add(Out(step.gid, HubRecords.DAY, 0L, key, step.rec, step.hash, false))
                        sent++
                    }
                }
            } catch (e: SecurityException) {
                throw e
            } catch (e: Exception) {
                failed.add(key)
                problems.add("$key: " + (e.message ?: e.javaClass.simpleName))
            }
        }
        Store.saveHubNoteRows(ctx, settled)
        return Notes(dirty, failed, problems, versions, sent)
    }

    /** What [apply] did: how many records it took in or not, what it kept back, and whether to send this phone's versions back. */
    private class Taken(var applied: Int = 0, var skipped: Int = 0, val kept: ArrayList<String> = ArrayList(), var resend: Boolean = false) {
        /** Activities taken in whose `parents` are set after every record is in ([finishActs]), so a parent made in the same run is found. */
        val acts = ArrayList<HubActParents.Pending>()
        /** Step records that ask the phone to follow ([PlanFollow.asks]), acted on once every record is in. */
        val follow = ArrayList<Following>()
    }

    private class Following(val key: String, val v: Long, val state: StepState)

    /** Applies the newest version of each record from other devices. */
    /**
     * [reread]: the one-time read from the start: a moment the phone already has at the same version
     * gets the mood and feeling words it came without (an older build took it in before it had them),
     * only while the phone's row is still exactly as it was taken in.
     */
    private fun apply(ctx: Context, ids: Ids, incoming: List<Map<String, Any?>>, reread: Boolean = false): Taken {
        val newest = LinkedHashMap<String, Map<String, Any?>>()
        for (r in incoming) {
            if (HubRecords.str(r, "dev") == ids.dev) continue
            val id = HubRecords.str(r, "id") ?: continue
            val have = newest[id]
            if (have == null || HubRecords.wins(HubRecords.long(r, "v") ?: 0L, HubRecords.str(r, "dev") ?: "", HubRecords.long(have, "v") ?: 0L, HubRecords.str(have, "dev") ?: "")) newest[id] = r
        }
        val order = HubRestore.ORDER
        val taken = Taken()
        for (r in newest.values.sortedBy { order.indexOf(HubRecords.str(it, "k")).let { i -> if (i < 0) 99 else i } }) {
            val gid = HubRecords.str(r, "id") ?: continue
            val letter = HubRecords.letterOf(HubRecords.str(r, "k") ?: "") ?: continue
            // A rendered (now) note is for the PC to write; another install's is left alone (not counted).
            if (letter == HubRecords.DAY) continue
            val v = HubRecords.long(r, "v") ?: 0L
            if (letter == HubRecords.PLAN || letter == HubRecords.STEP) {
                applyPlanOrStep(ctx, ids, letter, gid, v, r, taken)?.let { if (it) taken.applied++ else taken.skipped++ }
                continue
            }
            val have = ids.rows[gid]
            // What this phone has is as new or newer (it was sent or taken in already).
            if (have != null && v <= have.v) {
                if (reread && letter == HubRecords.ENTRY && have.localId != 0L && !HubRecords.bool(r, "del")) {
                    try {
                        if (refillPlan(ctx, ids, gid, have, v, r)) taken.applied++
                    } catch (e: Exception) {
                        HubPrefs.setError(ctx, "Couldn't fill in an entry's plan: ${e.message ?: e.javaClass.simpleName}")
                    }
                }
                if (reread && letter == HubRecords.MOMENT && have.localId != 0L && !HubRecords.bool(r, "del")) {
                    try {
                        if (refill(ctx, ids, gid, have, v, r)) taken.applied++
                    } catch (e: Exception) {
                        HubPrefs.setError(ctx, "Couldn't fill in a feeling: ${e.message ?: e.javaClass.simpleName}")
                    }
                }
                continue
            }
            val ok = try {
                when (letter) {
                    HubRecords.ENTRY -> applyEntry(ctx, ids, gid, v, r)
                    HubRecords.MOMENT -> applyMoment(ctx, ids, gid, v, r)
                    HubRecords.ACT, HubRecords.LINK, HubRecords.TRACKER, HubRecords.MOOD, HubRecords.TAG -> applyDefinition(ctx, ids, letter, gid, v, r, taken)
                    else -> false
                }
            } catch (e: Exception) {
                HubPrefs.setError(ctx, "Couldn't take in ${HubRecords.str(r, "k")}: ${e.message ?: e.javaClass.simpleName}")
                false
            }
            if (ok) taken.applied++ else taken.skipped++
        }
        finishActs(ctx, ids, taken)
        follow(ctx, taken)
        return taken
    }

    /**
     * Another device's taps on steps that asked to be followed: Now starts or ends the step's entry,
     * oldest record first. Each record acts once ([PlanFollow.key] is remembered), so a re-send never
     * acts again. The run's redraw shows it.
     */
    private fun follow(ctx: Context, taken: Taken) {
        if (taken.follow.isEmpty()) return
        try {
            Prefs.setPlanFollowed(ctx, PlanFollow.remember(Prefs.planFollowed(ctx), taken.follow.map { it.key }))
            for (f in taken.follow.sortedBy { it.v }) {
                val now = System.currentTimeMillis()
                when (val act = PlanFollow.decide(f.state, Store.latestEntry(ctx), now)) {
                    is PlanFollow.Start -> Store.followStart(ctx, act.ref, act.at, now)
                    is PlanFollow.End -> Store.followEnd(ctx, act.ref, act.at)
                    null -> Unit
                }
                // Done in Backplan: Mom's shower or walk can be ticked here too.
                if (f.state.status == StepStatus.DONE) Store.offerTick(ctx, Store.livePlans(ctx, now), listOf(PlanSteps.Change(null, f.state)), now)
            }
        } catch (e: Exception) {
            HubPrefs.setError(ctx, "Couldn't follow a step marked elsewhere: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    /**
     * The second step for the activities taken in: what each counts toward ([HubMerge.parents]: gids
     * the phone doesn't have are left out, a choice that would loop keeps the phone's), then the
     * record as the phone now has it is remembered; when that isn't exactly what came in, the phone's
     * version goes back out.
     */
    private fun finishActs(ctx: Context, ids: Ids, taken: Taken) {
        if (taken.acts.isEmpty()) return
        try {
            val res = HubActParents.finish(taken.acts, object : HubActParents.Store {
                override fun act(id: Long) = Store.allActs(ctx).firstOrNull { it.id == id }
                override fun known() = Store.allActs(ctx).map { it.id }.toSet()
                override fun parents() = Store.actParents(ctx)
                override fun setParents(child: Long, ids: List<Long>) { Store.setParents(ctx, child, ids) }
                override fun record(gid: String, id: Long): Map<String, Any?> = actRec(ids, gid, act(id)!!, Store.actParents(ctx))
                override fun save(row: HubActParents.Row) { saveActRow(ctx, ids, row) }
                override fun resolve(gid: String) = ids.local(HubRecords.ACT, gid)
            })
            if (res.resend) taken.resend = true
            taken.kept.addAll(res.kept)
        } catch (e: Exception) {
            // The rows keep their provisional version: the records are taken in again next run.
            HubPrefs.setError(ctx, "Couldn't take in what activities count toward: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private fun saveActRow(ctx: Context, ids: Ids, row: HubActParents.Row) {
        val r = Store.HubRow(row.gid, HubRecords.ACT, row.id, if (row.alias) HubMerge.ALIAS else "", row.hash, row.v)
        Store.saveHubRows(ctx, listOf(r))
        ids.remember(r)
    }

    /**
     * Another device's activity, person/place/context, tracker, mood or feeling word (the PC's Edit
     * view), merged by the phone's rules ([HubMerge]): never deleted (archived), a vault note's link
     * keeps its title, a tracker with readings keeps its kind and unit, a mood's level stays 1–5. A new one becomes a local row, unless a row by
     * that name is already on the hub (another install's copy): that isn't taken in. When the phone
     * ends up with something other than the record (kept back, or tidied), its own version is sent
     * back next, so every device ends up the same.
     */
    private fun applyDefinition(ctx: Context, ids: Ids, letter: Char, gid: String, v: Long, r: Map<String, Any?>, taken: Taken): Boolean {
        if (letter == HubRecords.ACT && gid == HubRecords.IDLE) return false
        // Only this install's own and the PC's: never an old phone install's history.
        if (!HubMerge.takes(ids.dev, gid)) return false
        val del = HubRecords.bool(r, "del")
        val local = ids.local(letter, gid)
        var alias = ids.rows[gid]?.day == HubMerge.ALIAS
        fun remember(id: Long, hash: String) {
            val row = Store.HubRow(gid, letter, id, if (alias && id != 0L) HubMerge.ALIAS else "", hash, v)
            Store.saveHubRows(ctx, listOf(row))
            ids.remember(row)
        }
        // Not taken in, and not tried again until a newer version comes.
        fun notTaken(why: String?): Boolean {
            if (why != null) taken.kept.add(why)
            remember(0L, "-")
            return why == null
        }
        // Shares row [id] (same name) without changing it: the PC's entries and readings using this record apply to it.
        fun shareRow(id: Long, note: String): Boolean {
            alias = true
            taken.kept.add(note)
            remember(id, HubRecords.hash(r))
            return true
        }
        val id: Long
        val rec: Map<String, Any?>
        val kept: List<String>
        when (letter) {
            HubRecords.ACT -> {
                val acts = Store.allActs(ctx)
                var have = local?.let { l -> acts.firstOrNull { it.id == l } }
                if (have == null && !del) {
                    val name = HubRecords.str(r, "name")?.trim().orEmpty()
                    val same = acts.firstOrNull { it.name.trim().equals(name, ignoreCase = true) }
                    when (val n = HubMerge.newRow(ids.dev, gid, same?.id, same != null && ids.claimed(letter, same.id))) {
                        HubMerge.NewRow.Skip -> return notTaken("didn't add the activity $name: there's one by that name")
                        HubMerge.NewRow.Create -> {}
                        is HubMerge.NewRow.Use -> {
                            if (n.alias) return shareRow(n.id, "the PC's activity $name is the one here")
                            have = same
                        }
                    }
                }
                val m = HubMerge.act(have, r, PALETTE[acts.size % PALETTE.size]) ?: return notTaken(null).let { del }
                id = Store.hubPutAct(ctx, have?.id, m.row)
                val act = Store.allActs(ctx).firstOrNull { it.id == id } ?: return false
                if (!del) {
                    // Mapped now, so entries in this run find it, with the phone's hash and its previous
                    // version: cut short here, nothing is resent and the record is taken in again.
                    // Its parents, hash and version come once every record is in (finishActs).
                    val phone = actRec(ids, gid, act, Store.actParents(ctx))
                    saveActRow(ctx, ids, HubActParents.provisional(gid, id, alias, HubRecords.hash(phone), ids.rows[gid]?.v ?: 0L))
                    taken.acts.add(HubActParents.Pending(gid, id, v, alias, r, m.kept))
                    return true
                }
                rec = actRec(ids, gid, act, Store.actParents(ctx))
                kept = m.kept
            }
            HubRecords.LINK -> {
                val links = Store.allLinks(ctx)
                var have = local?.let { l -> links.firstOrNull { it.id == l } }
                if (have == null && !del) {
                    val title = HubRecords.str(r, "title")?.trim().orEmpty()
                    val kind = HubRecords.str(r, "kind") ?: ""
                    // A name the phone has that no hub record names yet (a vault note's link off the chips): that one;
                    // else one that's named already, shared.
                    val same = HubMerge.unclaimed(links, title, kind) { ids.claimed(HubRecords.LINK, it) }
                        ?: links.filter { it.kind == kind && it.title.trim().equals(title, ignoreCase = true) }.minByOrNull { it.id }
                    when (val n = HubMerge.newRow(ids.dev, gid, same?.id, same != null && ids.claimed(letter, same.id))) {
                        HubMerge.NewRow.Skip -> return notTaken("didn't add $title: there's one by that name")
                        HubMerge.NewRow.Create -> {}
                        is HubMerge.NewRow.Use -> {
                            if (n.alias) return shareRow(n.id, "the PC's $title is the one here")
                            have = same
                        }
                    }
                }
                val m = HubMerge.link(have, have != null && (have.inVault || have.fromVault), r) ?: return notTaken(null).let { del }
                id = Store.hubPutLink(ctx, have?.id, m.row)
                rec = HubRecords.link(gid, Store.allLinks(ctx).firstOrNull { it.id == id } ?: return false)
                kept = m.kept
            }
            HubRecords.MOOD -> {
                val moods = Store.allMoods(ctx)
                var have = local?.let { l -> moods.firstOrNull { it.id == l } }
                var byName = false
                if (have == null && !del) {
                    val name = HubRecords.str(r, "name")?.trim().orEmpty()
                    val same = HubMerge.sameName(moods.map { HubMerge.Named(it.id, it.name, it.archived) }, name) { ids.claimed(letter, it) }
                    when (val n = HubMerge.newRow(ids.dev, gid, same?.id, same != null && ids.claimed(letter, same.id))) {
                        HubMerge.NewRow.Skip -> return notTaken("didn't add the mood $name: there's one by that name")
                        HubMerge.NewRow.Create -> {}
                        is HubMerge.NewRow.Use -> {
                            if (n.alias) return shareRow(n.id, "the PC's mood $name is the one here")
                            have = moods.firstOrNull { it.id == n.id }
                            byName = have != null
                        }
                    }
                }
                val m = HubMerge.mood(have, r, byName) ?: return notTaken(null).let { del }
                id = Store.hubPutMood(ctx, have?.id, m.row)
                rec = HubRecords.mood(gid, Store.allMoods(ctx).firstOrNull { it.id == id } ?: return false)
                kept = m.kept
            }
            HubRecords.TAG -> {
                val tags = Store.allTags(ctx)
                var have = local?.let { l -> tags.firstOrNull { it.id == l } }
                if (have == null && !del) {
                    val name = HubRecords.str(r, "name")?.trim().orEmpty()
                    val same = HubMerge.sameName(tags.map { HubMerge.Named(it.id, it.name, it.archived) }, name) { ids.claimed(letter, it) }
                    when (val n = HubMerge.newRow(ids.dev, gid, same?.id, same != null && ids.claimed(letter, same.id))) {
                        HubMerge.NewRow.Skip -> return notTaken("didn't add the feeling word $name: there's one by that name")
                        HubMerge.NewRow.Create -> {}
                        is HubMerge.NewRow.Use -> {
                            if (n.alias) return shareRow(n.id, "the PC's feeling word $name is the one here")
                            have = tags.firstOrNull { it.id == n.id }
                        }
                    }
                }
                val m = HubMerge.tag(have, r) ?: return notTaken(null).let { del }
                id = Store.hubPutTag(ctx, have?.id, m.row)
                rec = HubRecords.tag(gid, Store.allTags(ctx).firstOrNull { it.id == id } ?: return false)
                kept = m.kept
            }
            else -> {
                val trackers = Store.allTrackers(ctx)
                var have = local?.let { l -> trackers.firstOrNull { it.id == l } }
                if (have == null && !del) {
                    val name = HubRecords.str(r, "name")?.trim().orEmpty()
                    val same = trackers.firstOrNull { it.name.trim().equals(name, ignoreCase = true) }
                    when (val n = HubMerge.newRow(ids.dev, gid, same?.id, same != null && ids.claimed(letter, same.id))) {
                        HubMerge.NewRow.Skip -> return notTaken("didn't add the tracker $name: there's one by that name")
                        HubMerge.NewRow.Create -> {}
                        is HubMerge.NewRow.Use -> {
                            if (n.alias) return shareRow(n.id, "the PC's tracker $name is the one here")
                            have = same
                        }
                    }
                }
                val readings = have?.let { Store.readingCount(ctx, it.id) } ?: 0
                val presets = trackers.filter { it.id != have?.id }.mapNotNull { it.preset }.toSet()
                val m = HubMerge.tracker(have, readings, presets, r) ?: return notTaken(null).let { del }
                id = Store.hubPutTracker(ctx, have?.id, m.row)
                rec = HubRecords.tracker(gid, Store.allTrackers(ctx).firstOrNull { it.id == id } ?: return false)
                kept = m.kept
            }
        }
        // A deletion is kept here as an archived row; the others take the record as it is.
        val same = del || (kept.isEmpty() && HubMerge.same(rec, r))
        remember(id, if (same) HubRecords.hash(rec) else "")
        if (!same) taken.resend = true
        taken.kept.addAll(kept)
        return true
    }

    private fun applyEntry(ctx: Context, ids: Ids, gid: String, v: Long, r: Map<String, Any?>, atId: Boolean = false): Boolean {
        val local = ids.local(HubRecords.ENTRY, gid)
        if (HubRecords.bool(r, "del")) {
            if (local != null) Store.hubDeleteEntry(ctx, local)
            val row = Store.HubRow(gid, HubRecords.ENTRY, 0L, ids.rows[gid]?.day ?: "", "-", v)
            Store.saveHubRows(ctx, listOf(row))
            ids.remember(row)
            return true
        }
        val start = HubRecords.long(r, "start") ?: return false
        val act = ids.local(HubRecords.ACT, HubRecords.str(r, "act") ?: HubRecords.IDLE) ?: return false
        val links = HubRecords.ids(r, "links").mapNotNull { ids.local(HubRecords.LINK, it) }.toSet()
        val context = HubRecords.str(r, "ctx")?.let { ids.local(HubRecords.LINK, it) }
        val extras = HubRecords.ids(r, "extras").mapNotNull { ids.local(HubRecords.ACT, it) }.toSet()
        // The step it was made for: kept when the record comes back without the key at all.
        val hadPlan = local?.let { Store.entryById(ctx, it)?.plan }
        val plan = PlanSteps.entryPlan(r, hadPlan)
        val id = Store.hubPutEntry(ctx, local, act, start, links, context, HubRecords.str(r, "title"), extras, atId = atId && local != null, plan = plan)
        // Remember it as this phone would send it back, so taking it in isn't sent again as a change.
        ids.remember(Store.HubRow(gid, HubRecords.ENTRY, id, dayKey(start), "", v))
        val e = Store.entryById(ctx, id) ?: return false
        // (Unless it kept its step though the record had none: then this phone's version goes back out.)
        val hash = if (plan != null && !r.containsKey("plan")) "" else HubRecords.hash(entryRec(ids, gid, e))
        val row = Store.HubRow(gid, HubRecords.ENTRY, id, dayKey(e.start), hash, v)
        Store.saveHubRows(ctx, listOf(row))
        ids.remember(row)
        return true
    }

    /**
     * A Backplan plan, or the progress on one of its steps: the newest version is kept as it came. A
     * step tapped here and not sent yet wins (it goes out with a newer version). Null: nothing new.
     */
    private fun applyPlanOrStep(ctx: Context, ids: Ids, letter: Char, gid: String, v: Long, r: Map<String, Any?>, taken: Taken? = null): Boolean? {
        val dev = HubRecords.str(r, "dev") ?: ""
        val del = HubRecords.bool(r, "del")
        try {
            if (letter == HubRecords.PLAN) {
                if (HubRecords.planOf(gid) == null) return false
                Store.planVersion(ctx, gid)?.let { (hv, hd) -> if (!HubRecords.wins(v, dev, hv, hd)) return null }
                val plan = if (del) null else PlanSteps.plan(r)
                Store.hubPutPlan(ctx, gid, r, plan, v, dev)
                return del || plan != null
            }
            val have = Store.stepVersion(ctx, gid)
            if (have != null && !HubRecords.wins(v, dev, have.first, have.second)) return null
            if (have != null && have.third) {
                Store.stepPast(ctx, gid, v)
                return null
            }
            val state = if (!del) PlanSteps.state(r) { g -> ids.local(HubRecords.ENTRY, g)?.takeIf { Store.entryById(ctx, it) != null } }
            else Store.stepStates(ctx).values.firstOrNull { HubRecords.stepId(it.plan, it.step) == gid }?.let { StepState(it.plan, it.step, StepStatus.TODO) }
            if (state == null) return if (del) null else false
            // [taken] is null while restoring: what a restore takes in never starts or ends anything.
            val had = if (taken != null && !del) Store.stepStates(ctx)[state.ref] else null
            Store.hubPutStep(ctx, state, v, dev)
            if (taken != null && !del && PlanFollow.asks(r, ids.dev, state, had, Prefs.planFollowed(ctx).toSet(), System.currentTimeMillis())) {
                taken.follow.add(Following(PlanFollow.key(gid, v, dev), v, state))
            }
            return true
        } catch (e: Exception) {
            HubPrefs.setError(ctx, "Couldn't take in a plan: ${e.message ?: e.javaClass.simpleName}")
            return false
        }
    }

    /** The one-time re-read: an entry an older build took in without the step it was made for gets it, while it's still as it was taken in. */
    private fun refillPlan(ctx: Context, ids: Ids, gid: String, have: Store.HubRow, v: Long, r: Map<String, Any?>): Boolean {
        val plan = HubRecords.str(r, "plan")?.takeIf { it.isNotEmpty() } ?: return false
        val e = Store.entryById(ctx, have.localId) ?: return false
        if (e.plan != null || !HubMerge.refills(v, have.v, have.hash, HubRecords.hash(entryRec(ids, gid, e)))) return false
        Store.hubFillEntryPlan(ctx, e.id, plan)
        val row = Store.HubRow(gid, HubRecords.ENTRY, e.id, dayKey(e.start), HubRecords.hash(entryRec(ids, gid, Store.entryById(ctx, e.id) ?: return false)), v)
        Store.saveHubRows(ctx, listOf(row))
        ids.remember(row)
        return true
    }

    /** The re-read's fill-in of one moment ([HubMerge.refills], [HubMerge.fill]). True when it added something. */
    private fun refill(ctx: Context, ids: Ids, gid: String, have: Store.HubRow, v: Long, r: Map<String, Any?>): Boolean {
        val h = Store.hubMomentById(ctx, have.localId) ?: return false
        if (!HubMerge.refills(v, have.v, have.hash, HubRecords.hash(momentRec(ids, gid, h)))) return false
        val refs = HubMerge.momentRefs(r, { ids.local(HubRecords.MOOD, it) }, { ids.local(HubRecords.TAG, it) }) ?: return false
        val fill = HubMerge.fill(h.m.moodId, h.m.tags, refs) ?: return false
        Store.hubFillMoment(ctx, h.m.id, fill.mood, fill.tags)
        val now = Store.hubMomentById(ctx, h.m.id) ?: return false
        val row = Store.HubRow(gid, HubRecords.MOMENT, now.m.id, dayKey(now.m.ts), HubRecords.hash(momentRec(ids, gid, now)), v)
        Store.saveHubRows(ctx, listOf(row))
        ids.remember(row)
        return true
    }

    private fun applyMoment(ctx: Context, ids: Ids, gid: String, v: Long, r: Map<String, Any?>, atId: Boolean = false): Boolean {
        val local = ids.local(HubRecords.MOMENT, gid)
        if (HubRecords.bool(r, "del")) {
            if (local != null) Store.hubDeleteMoment(ctx, local)
            val row = Store.HubRow(gid, HubRecords.MOMENT, 0L, ids.rows[gid]?.day ?: "", "-", v)
            Store.saveHubRows(ctx, listOf(row))
            ids.remember(row)
            return true
        }
        val ts = HubRecords.long(r, "ts") ?: return false
        // A mood or feeling word this phone doesn't have: not taken in (nothing stored), so it comes
        // again rather than arriving without them.
        val feel = HubMerge.momentRefs(r, { ids.local(HubRecords.MOOD, it) }, { ids.local(HubRecords.TAG, it) }) ?: return false
        val mood = feel.mood
        // On an entry this phone doesn't have (or deleted): the entry covering its time here, never a
        // dangling id and never dropped to loose when something is on then.
        val entry = HubRecords.str(r, "entry")?.let { g ->
            ids.local(HubRecords.ENTRY, g)?.takeIf { Store.entryById(ctx, it) != null } ?: Store.coveringEntry(ctx, ts)
        }
        val tags = feel.tags
        val refs = HubRecords.refs(r).mapNotNull { (k, id) ->
            ids.local(if (k == "activity") HubRecords.ACT else HubRecords.LINK, id)?.let { k to it }
        }
        // A reading of a tracker this phone doesn't have isn't taken in (it would lose what it was).
        val trackerGid = HubRecords.str(r, "tracker")
        val tracker = trackerGid?.let { ids.local(HubRecords.TRACKER, it) ?: return false }
        val id = Store.hubPutMoment(
            ctx, local, ts, HubRecords.str(r, "kind") ?: "note", HubRecords.str(r, "title") ?: "", HubRecords.str(r, "text") ?: "",
            mood, entry, tags, refs, HubRecords.str(r, "src"),
            trackerId = tracker, value = if (tracker != null) HubRecords.str(r, "value") ?: "" else "",
            amount = if (tracker != null) HubRecords.double(r, "amount") else null, atId = atId && local != null,
        )
        ids.remember(Store.HubRow(gid, HubRecords.MOMENT, id, dayKey(ts), "", v))
        val h = Store.hubMomentById(ctx, id) ?: return false
        val row = Store.HubRow(gid, HubRecords.MOMENT, id, dayKey(h.m.ts), HubRecords.hash(momentRec(ids, gid, h)), v)
        Store.saveHubRows(ctx, listOf(row))
        ids.remember(row)
        return true
    }

    // --- Restoring a reinstalled phone from the hub (hub/PROTOCOL.md "Restoring a phone"; core/HubRestore.kt) ---

    /** The whole hub log as read once: every row, the cursor after it and the hub's epoch. */
    private class Pulled(val records: List<Map<String, Any?>>, val seq: Long, val epoch: Long)

    /**
     * Reads the hub's whole log from row 0 into memory, a page at a time while `more`. Pushes
     * nothing. A compaction part way (another epoch) starts it again from the hub's new start.
     */
    private fun pullAll(url: String, key: String, dev: String, epoch0: Long): Pulled {
        val out = ArrayList<Map<String, Any?>>()
        var since = 0L
        var epoch = epoch0
        var requests = 0
        var more: Boolean
        do {
            val res = HubClient.post(url, HubJson.write(mapOf("key" to key, "dev" to dev, "push" to emptyList<Any>(), "since" to since, "limit" to 500L, "epoch" to epoch)))
            HubRecords.long(res, "epoch")?.let { e ->
                // The hub answered from its start: what was read before is another log's.
                if (e != epoch && requests > 0) out.clear()
                epoch = e
            }
            // A rendered note's text isn't needed (and can be long): only its id, version and hash.
            (res["changes"] as? List<*>)?.forEach { c -> @Suppress("UNCHECKED_CAST") (c as? Map<String, Any?>)?.let { out.add(HubRestore.slim(it)) } }
            since = HubRecords.long(res, "seq") ?: since
            more = res["more"] == true
            if (++requests > 10_000) throw HubException("The hub's log is too long to read in one go")
        } while (more)
        return Pulled(out, since, epoch)
    }

    /**
     * Whether to offer "Restore from the hub" here: the hub is set up and this install has logged
     * nothing yet (no entries, no moments; its seeded activities, moods and trackers don't count),
     * or a restore is under way.
     */
    fun restoreOffered(ctx: Context): Boolean {
        val restoring = HubPrefs.restoreState(ctx) != null
        val hubSet = HubPrefs.url(ctx) != null && HubPrefs.key(ctx) != null
        if (!hubSet) return false
        val empty = restoring || Store.logEmpty(ctx)
        return HubRestore.offered(hubSet, if (empty) 0L else 1L, 0L, restoring)
    }

    /** The phone installs in the hub other than this one (one read of the whole log). Network: call off the main thread. */
    fun findInstalls(ctx: Context): List<HubRestore.Device> {
        val url = HubPrefs.url(ctx) ?: throw HubException("Connect to the hub first")
        val key = HubPrefs.key(ctx) ?: throw HubException("Connect to the hub first")
        val self = HubPrefs.device(ctx)
        return HubRestore.devices(pullAll(url, key, self, HubPrefs.epoch(ctx)).records, self)
    }

    /** Starts restoring this install as [target] (a `ph-` device in the hub), in the background. */
    fun restore(ctx: Context, target: String) = task(ctx) { app -> startRestore(app, target) }

    private fun startRestore(ctx: Context, target: String) {
        val url = HubPrefs.url(ctx) ?: throw HubException("Connect to the hub first")
        val key = HubPrefs.key(ctx) ?: throw HubException("Connect to the hub first")
        HubPrefs.restoreState(ctx)?.let { st ->
            restoreRun(ctx, url, key, st, null)
            return
        }
        val self = HubPrefs.device(ctx)
        if (!HubRestore.isPhone(target) || target == self) throw HubException("That isn't another phone install")
        val notEmpty = "Restoring is only for a phone that hasn't logged anything yet"
        if (!Store.logEmpty(ctx)) throw HubException(notEmpty)
        val pulled = pullAll(url, key, self, HubPrefs.epoch(ctx))
        if (HubRestore.devices(pulled.records, self).none { it.dev == target }) throw HubException("$target isn't in the hub")
        // Still empty after the read (a tap meanwhile stops it), and in the same step the entry and
        // moment counters go far above the old install's ids, so no tap from now on takes one of them.
        val gids = pulled.records.mapNotNull { HubRecords.str(it, "id") }
        val counters = mapOf(
            table(HubRecords.ENTRY) to HubRestore.counter(HubRestore.maxOwnId(target, HubRecords.ENTRY, gids)),
            table(HubRecords.MOMENT) to HubRestore.counter(HubRestore.maxOwnId(target, HubRecords.MOMENT, gids)),
        )
        if (!Store.hubRestoreClaim(ctx, counters)) throw HubException(notEmpty)
        // From here on this phone is [target]; an interruption carries on at the next sync.
        val st = HubRestore.State(target, self)
        HubPrefs.adopt(ctx, st)
        restoreRun(ctx, url, key, st, pulled)
        schedulePoll(ctx)
    }

    private fun table(letter: Char) = when (letter) {
        HubRecords.ACT -> "activity"
        HubRecords.LINK -> "link"
        HubRecords.MOOD -> "mood"
        HubRecords.TAG -> "feeling_tag"
        HubRecords.TRACKER -> "tracker"
        HubRecords.ENTRY -> "entry"
        else -> "moment"
    }

    private val DEF_LETTERS = listOf(HubRecords.ACT, HubRecords.LINK, HubRecords.MOOD, HubRecords.TAG, HubRecords.TRACKER)

    /**
     * The restore itself, as device [st].target. Safe to run again after an interruption: the hub is
     * read again, records already taken in are skipped by version, and the plan keeps the rows it gave.
     * 1. Read the whole hub. 2. Plan the definitions ([HubRestore.planDefs]) and write the plan in one
     * transaction (sync rows, rows made ahead, next ids above every id the device used; this
     * install's records under its earlier id are unmapped, their deletions still to send). 3. Take
     * in every record (any device's, this id's too) in [HubRestore.order], newest version of each,
     * definitions first; activities' parents last ([finishActs]). Rows are remembered at the hub's
     * versions and hashes, so nothing is sent back. 4. Send deletions for the records this install
     * sent under its earlier id. 5. Cursor at the end of what was read, every day marked for the
     * exports, done.
     */
    private fun restoreRun(ctx: Context, url: String, key: String, st: HubRestore.State, pulled: Pulled?) {
        val dev = st.target
        val p = pulled ?: pullAll(url, key, dev, HubPrefs.epoch(ctx))
        val records = HubRestore.order(p.records, dev)
        val allGids = records.mapNotNull { HubRecords.str(it, "id") }

        // 2. The plan.
        var ids = Ids(dev, HashMap(Store.hubRows(ctx)), restoring = true)
        val targets = HashMap<String, HubRestore.Target>()
        val rows = ArrayList<Store.HubRow>()
        val placeholders = ArrayList<Pair<Char, Long>>()
        val nextIds = HashMap<String, Long>()
        // The earlier id's rows name nothing any more; their hash stays until their deletion is sent.
        ids.rows.values.filter { it.gid.startsWith("${st.from}:") && it.localId != 0L }
            .forEach { rows.add(Store.HubRow(it.gid, it.letter, 0L, "", it.hash, it.v)) }
        for (letter in DEF_LETTERS) {
            val kind = HubRecords.kindOf(letter)
            val remotes = records.filter { HubRecords.str(it, "k") == kind && HubRestore.deviceOf(HubRecords.str(it, "id") ?: "") == dev }.map { r ->
                HubRestore.Remote(
                    HubRecords.str(r, "id")!!, HubRecords.str(r, if (letter == HubRecords.LINK) "title" else "name") ?: "",
                    HubRecords.str(r, "kind") ?: "", HubRecords.bool(r, "del"),
                )
            }
            val locals = when (letter) {
                HubRecords.ACT -> Store.allActs(ctx).map { HubRestore.Local(it.id, it.name) }
                HubRecords.LINK -> Store.allLinks(ctx).map { HubRestore.Local(it.id, it.title, it.kind) }
                HubRecords.MOOD -> Store.allMoods(ctx).map { HubRestore.Local(it.id, it.name) }
                HubRecords.TAG -> Store.allTags(ctx).map { HubRestore.Local(it.id, it.name) }
                else -> Store.allTrackers(ctx).map { HubRestore.Local(it.id, it.name) }
            }.filter { !(letter == HubRecords.ACT && it.id == IDLE) }
            val mine = ids.rows.values.filter { it.letter == letter && it.day != HubMerge.ALIAS }
            val mapped = mine.filter { it.gid.startsWith("$dev:") }.associate { it.gid to it.localId }
            val claimed = mine.filter { it.localId != 0L && !it.gid.startsWith("$dev:") && !it.gid.startsWith("${st.from}:") }.map { it.localId }.toSet()
            val plan = HubRestore.planDefs(dev, letter, locals, remotes, mapped, claimed)
            for ((gid, t) in plan.targets) {
                targets[gid] = t
                val have = ids.rows[gid]
                val at = when (t) {
                    is HubRestore.Target.Existing -> t.id
                    is HubRestore.Target.New -> t.id.also { placeholders.add(letter to it) }
                    else -> continue
                }
                // Version 0: the record's own version is newer, so it's taken in below. Planned: never
                // sent until it's taken in (a restore given up keeps the row as it stands).
                if (have == null || have.localId != at) rows.add(Store.HubRow(gid, letter, at, HubRestore.PLANNED, "", 0L))
            }
            // Sent under a fresh id later (hash "" until then), never over one of the hub's records.
            plan.reserved.forEach { (local, gid) -> rows.add(Store.HubRow(gid, letter, local, "", "", 0L)) }
            nextIds[table(letter)] = HubRestore.counter(plan.maxId)
        }
        nextIds[table(HubRecords.ENTRY)] = HubRestore.counter(HubRestore.maxOwnId(dev, HubRecords.ENTRY, allGids))
        nextIds[table(HubRecords.MOMENT)] = HubRestore.counter(HubRestore.maxOwnId(dev, HubRecords.MOMENT, allGids))
        Store.hubRestorePrepare(ctx, rows, placeholders, nextIds, HubRestore.dayNotes(p.records, dev))
        ids = Ids(dev, HashMap(Store.hubRows(ctx)), restoring = true)

        // 3. Take everything in, definitions first, this device's own first within each kind.
        val taken = Taken()
        var ownFailed = 0
        for (r in records) {
            val gid = HubRecords.str(r, "id") ?: continue
            val letter = HubRecords.letterOf(HubRecords.str(r, "k") ?: "") ?: continue
            if (letter == HubRecords.DAY) continue
            if (letter == HubRecords.ACT && gid == HubRecords.IDLE) continue
            // The earlier id's own records: they get deletions below.
            if (gid.startsWith("${st.from}:")) continue
            val v = HubRecords.long(r, "v") ?: 0L
            if (letter == HubRecords.PLAN || letter == HubRecords.STEP) {
                applyPlanOrStep(ctx, ids, letter, gid, v, r)?.let { if (it) taken.applied++ else taken.skipped++ }
                continue
            }
            val have = ids.rows[gid]
            if (have != null && v <= have.v) continue
            val own = HubRestore.deviceOf(gid) == dev
            val ok = try {
                when (letter) {
                    HubRecords.ENTRY -> applyEntry(ctx, ids, gid, v, r, atId = own)
                    HubRecords.MOMENT -> applyMoment(ctx, ids, gid, v, r, atId = own)
                    else -> if (own) restoreDef(ctx, ids, letter, gid, v, r, targets[gid], taken) else applyDefinition(ctx, ids, letter, gid, v, r, taken)
                }
            } catch (e: Exception) {
                HubPrefs.setError(ctx, "Couldn't take in ${HubRecords.str(r, "k")}: ${e.message ?: e.javaClass.simpleName}")
                false
            }
            if (ok) taken.applied++ else taken.skipped++
            if (!ok && own) {
                ownFailed++
                try {
                    asItStands(ctx, ids, letter, gid)
                } catch (e: Exception) {
                    // The row stays planned (never sent); the next run tries again.
                }
            }
        }
        finishActs(ctx, ids, taken)
        // This device's own activities are taken as the hub has them: never sent back.
        taken.acts.filter { HubRestore.deviceOf(it.gid) == dev }.forEach { pa ->
            val row = Store.hubRows(ctx)[pa.gid] ?: return@forEach
            if (row.hash.isEmpty()) asItStands(ctx, ids, HubRecords.ACT, pa.gid, row.v)
        }

        // 4. What this install sent under its earlier id: deleted, so the PC drops those copies.
        val stale = Store.hubRows(ctx).values.filter { it.gid.startsWith("${st.from}:") && it.hash != "-" && it.letter != HubRecords.DAY }
        if (stale.isNotEmpty()) {
            val now = System.currentTimeMillis()
            val sent = stale.map { Store.HubRow(it.gid, it.letter, 0L, it.day, "-", HubDayNotes.version(now, it.v)) }
            val push = sent.map { HubRecords.tombstone(it.gid, HubRecords.kindOf(it.letter)) + mapOf("v" to it.v, "dev" to dev) }
            HubClient.post(url, HubJson.write(mapOf("key" to key, "dev" to dev, "push" to push, "since" to p.seq, "limit" to 1L, "epoch" to p.epoch)))
            Store.saveHubRows(ctx, sent)
        }

        if (!HubRestore.finished(ownFailed)) {
            // Not done: the restore stays under way and the next sync tries again (the rows taken in stay).
            HubPrefs.setResult(ctx, System.currentTimeMillis(),
                "restoring as $dev: took in ${taken.applied}, but $ownFailed of its records couldn't be taken in yet; " +
                    "it tries again at the next sync (Cancel restore in Settings → Hub if it keeps happening)")
            WidgetRenderer.refresh(ctx)
            return
        }

        // 5. Done: read on from where this read ended; every day is written out again here.
        HubPrefs.setCursor(ctx, p.seq, p.epoch)
        HubPrefs.setReread(ctx)
        Store.restoredDaysDirty(ctx)
        HubPrefs.finishRestore(ctx)
        val parts = ArrayList<String>()
        parts.add("restored this phone as $dev: took in ${taken.applied} record" + (if (taken.applied == 1) "" else "s"))
        if (taken.skipped > 0) parts.add("${taken.skipped} not taken in (another install's, or they point at something that isn't here)")
        if (stale.isNotEmpty()) parts.add("removed the ${stale.size} this install sent as ${st.from}")
        if (taken.kept.isNotEmpty()) parts.add(taken.kept.distinct().take(3).joinToString("; "))
        HubPrefs.setResult(ctx, System.currentTimeMillis(), parts.joinToString(", "))
        WidgetRenderer.refresh(ctx)
        again = DEBOUNCE_MS
    }

    /**
     * One of the adopted device's definitions, onto the row the plan gave it ([HubRestore.Target]):
     * the record is this phone's own history, so it's taken as it is (through [HubMerge], which only
     * tidies: a vault note's link keeps its title). A new one fills in its row made ahead.
     */
    private fun restoreDef(ctx: Context, ids: Ids, letter: Char, gid: String, v: Long, r: Map<String, Any?>, t: HubRestore.Target?, taken: Taken): Boolean {
        val del = HubRecords.bool(r, "del")
        fun remember(id: Long, hash: String) {
            val row = Store.HubRow(gid, letter, id, "", hash, v)
            Store.saveHubRows(ctx, listOf(row))
            ids.remember(row)
        }
        val (id, fresh) = when (t) {
            is HubRestore.Target.Existing -> t.id to false
            is HubRestore.Target.New -> t.id to true
            else -> {
                remember(0L, "-")
                return del
            }
        }
        // What the phone has at [id] now, as it would send it (null: the row is gone).
        fun local(): Map<String, Any?>? = when (letter) {
            HubRecords.ACT -> Store.allActs(ctx).firstOrNull { it.id == id }?.let { actRec(ids, gid, it, Store.actParents(ctx)) }
            HubRecords.LINK -> Store.allLinks(ctx).firstOrNull { it.id == id }?.let { HubRecords.link(gid, it) }
            HubRecords.MOOD -> Store.allMoods(ctx).firstOrNull { it.id == id }?.let { HubRecords.mood(gid, it) }
            HubRecords.TAG -> Store.allTags(ctx).firstOrNull { it.id == id }?.let { HubRecords.tag(gid, it) }
            else -> Store.allTrackers(ctx).firstOrNull { it.id == id }?.let { HubRecords.tracker(gid, it) }
        }
        // Not taken in: the row stays mapped at its current content, so it's never sent over the record.
        fun notTaken(): Boolean {
            remember(id, local()?.let { HubRecords.hash(it) } ?: "-")
            return false
        }
        val kept: List<String>
        when (letter) {
            HubRecords.ACT -> {
                val acts = Store.allActs(ctx)
                val have = acts.firstOrNull { it.id == id } ?: return notTaken()
                val m = HubMerge.act(if (fresh || have.name.isBlank()) null else have, r, PALETTE[acts.size % PALETTE.size]) ?: return notTaken()
                Store.hubPutAct(ctx, id, m.row.copy(id = id))
                if (!del) {
                    val act = Store.allActs(ctx).firstOrNull { it.id == id } ?: return false
                    val phone = actRec(ids, gid, act, Store.actParents(ctx))
                    saveActRow(ctx, ids, HubActParents.provisional(gid, id, false, HubRecords.hash(phone), ids.rows[gid]?.v ?: 0L))
                    taken.acts.add(HubActParents.Pending(gid, id, v, false, r, m.kept))
                    return true
                }
                kept = m.kept
            }
            HubRecords.LINK -> {
                val have = Store.allLinks(ctx).firstOrNull { it.id == id } ?: return notTaken()
                val m = HubMerge.link(if (fresh || have.title.isBlank()) null else have, !fresh && have.title.isNotBlank() && (have.inVault || have.fromVault), r) ?: return notTaken()
                Store.hubPutLink(ctx, id, m.row)
                kept = m.kept
            }
            HubRecords.MOOD -> {
                val have = Store.allMoods(ctx).firstOrNull { it.id == id } ?: return notTaken()
                val m = HubMerge.mood(if (fresh || have.name.isBlank()) null else have, r) ?: return notTaken()
                Store.hubPutMood(ctx, id, m.row)
                kept = m.kept
            }
            HubRecords.TAG -> {
                val have = Store.allTags(ctx).firstOrNull { it.id == id } ?: return notTaken()
                val m = HubMerge.tag(if (fresh || have.name.isBlank()) null else have, r) ?: return notTaken()
                Store.hubPutTag(ctx, id, m.row)
                kept = m.kept
            }
            else -> {
                val trackers = Store.allTrackers(ctx)
                val have = trackers.firstOrNull { it.id == id } ?: return notTaken()
                val presets = trackers.filter { it.id != id }.mapNotNull { it.preset }.toSet()
                // A row made ahead (blank) is filled in as a new one, also when a restore carries on.
                val blank = fresh || have.name.isBlank()
                val m = HubMerge.tracker(if (blank) null else have, Store.readingCount(ctx, id), presets, r) ?: return notTaken()
                Store.hubPutTracker(ctx, id, m.row)
                val preset = m.row.preset
                if (blank && preset != null) Store.hubRestoreTrackerPreset(ctx, id, preset)
                kept = m.kept
            }
        }
        val rec = local() ?: return notTaken()
        // Remembered as the phone has it: a restore never sends one of the device's own records back.
        remember(id, HubRecords.hash(rec))
        taken.kept.addAll(kept)
        return true
    }

    /**
     * One of the adopted device's records that wasn't taken in (or a planned row given up): its row
     * is remembered as the phone has it now (the hash of what it would send, at version [v], 0 by
     * default so a later run still takes the record in), so the ordinary sync never sends it over the
     * hub's record. Nothing here at all: remembered as gone.
     */
    private fun asItStands(ctx: Context, ids: Ids, letter: Char, gid: String, v: Long = 0L) {
        val have = ids.rows[gid]
        val id = have?.localId?.takeIf { it != 0L } ?: if (letter == HubRecords.ENTRY || letter == HubRecords.MOMENT) ids.local(letter, gid) else null
        val rec: Map<String, Any?>? = id?.let { i ->
            when (letter) {
                HubRecords.ENTRY -> Store.entryById(ctx, i)?.let { entryRec(ids, gid, it) }
                HubRecords.MOMENT -> Store.hubMomentById(ctx, i)?.let { momentRec(ids, gid, it) }
                HubRecords.ACT -> Store.allActs(ctx).firstOrNull { it.id == i }?.let { actRec(ids, gid, it, Store.actParents(ctx)) }
                HubRecords.LINK -> Store.allLinks(ctx).firstOrNull { it.id == i }?.let { HubRecords.link(gid, it) }
                HubRecords.MOOD -> Store.allMoods(ctx).firstOrNull { it.id == i }?.let { HubRecords.mood(gid, it) }
                HubRecords.TAG -> Store.allTags(ctx).firstOrNull { it.id == i }?.let { HubRecords.tag(gid, it) }
                HubRecords.TRACKER -> Store.allTrackers(ctx).firstOrNull { it.id == i }?.let { HubRecords.tracker(gid, it) }
                else -> null
            }
        }
        val row = if (id != null && rec != null) {
            val day = when (letter) {
                HubRecords.ENTRY -> (rec["start"] as? Long)?.let { dayKey(it) } ?: ""
                HubRecords.MOMENT -> (rec["ts"] as? Long)?.let { dayKey(it) } ?: ""
                else -> ""
            }
            Store.HubRow(gid, letter, id, day, HubRecords.hash(rec), v)
        } else {
            Store.HubRow(gid, letter, 0L, "", "-", v)
        }
        Store.saveHubRows(ctx, listOf(row))
        ids.remember(row)
    }

    /**
     * Gives up on an unfinished restore (Settings → Hub → Cancel restore): every row it planned and
     * didn't take in is kept as it stands (never sent over the hub), the restore is no longer carried
     * on, and syncing is turned off. This phone keeps the id it took on.
     */
    fun cancelRestore(ctx: Context) = task(ctx) { app ->
        if (HubPrefs.restoreState(app) == null) return@task
        val dev = HubPrefs.device(app)
        val ids = Ids(dev, HashMap(Store.hubRows(app)), restoring = true)
        ids.rows.values.filter { it.day == HubRestore.PLANNED }.toList().forEach { asItStands(app, ids, it.letter, it.gid) }
        HubPrefs.cancelRestore(app)
        schedulePoll(app)
        HubPrefs.setResult(app, System.currentTimeMillis(), "restore cancelled; syncing is off")
    }

    fun status(ctx: Context): List<String> {
        val out = ArrayList<String>()
        if (HubPrefs.url(ctx) == null || HubPrefs.key(ctx) == null) {
            out.add("Not connected.")
            return out
        }
        out.add(if (HubPrefs.on(ctx)) "Syncing is on. This phone is ${HubPrefs.device(ctx)}." else "Syncing is off.")
        val last = HubPrefs.lastSync(ctx)
        if (last > 0L) out.add("Last sync: ${Fmt.day(last)} ${Fmt.time(ctx, last)}: ${HubPrefs.lastResult(ctx)}")
        val waiting = Store.dirtyDays(ctx, Store.HUB).size
        if (HubPrefs.on(ctx) && waiting > 0) out.add("Days waiting to sync: $waiting")
        val plans = Store.livePlans(ctx, System.currentTimeMillis())
        val received = Store.planLastReceived(ctx)
        out.add("Backplan: " + (if (plans.isEmpty()) "no active plan" else plans.joinToString(", ") { it.name }) +
            ", last received " + (if (received == 0L) "never" else "${Fmt.day(received)} ${Fmt.time(ctx, received)}"))
        val err = HubPrefs.error(ctx)
        if (err.isNotBlank()) out.add("Last problem: $err")
        HubPrefs.restoreState(ctx)?.let { out.add("Restoring this phone as ${it.target} from the hub: not finished yet; it carries on at the next sync.") }
        if (busy) out.add("Syncing…")
        return out
    }

    /**
     * While a plan is live ([PlanFollow.fast]), one more pull about every two minutes: a one-off job
     * (network required) that sets the next when it's done. Nothing live: none waits, and the
     * 15-minute poll carries on alone. No exact alarm. [chain]: from the fast job itself, once it's
     * finished (it may still be listed as waiting).
     */
    fun scheduleFast(ctx: Context, chain: Boolean = false) {
        try {
            val scheduler = ctx.getSystemService(JobScheduler::class.java) ?: return
            val now = System.currentTimeMillis()
            val live = configured(ctx) && PlanFollow.fast(Store.livePlans(ctx, now), Store.stepStates(ctx), now)
            val waiting = scheduler.getPendingJob(HubJob.FAST_ID) != null
            if (!live) {
                if (waiting) scheduler.cancel(HubJob.FAST_ID)
                return
            }
            if (waiting && !chain) return
            scheduler.schedule(
                JobInfo.Builder(HubJob.FAST_ID, ComponentName(ctx, HubJob::class.java))
                    .setMinimumLatency(PlanFollow.FAST_MS)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .build()
            )
        } catch (e: Exception) {
            HubPrefs.setError(ctx, "Couldn't schedule the quicker sync for a plan: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    /** Keeps the phone up to date with other devices' changes while the app isn't open. */
    fun schedulePoll(ctx: Context) {
        try {
            val scheduler = ctx.getSystemService(JobScheduler::class.java) ?: return
            if (!configured(ctx)) {
                scheduler.cancel(HubJob.POLL_ID)
                scheduler.cancel(HubJob.FAST_ID)
                return
            }
            if (scheduler.getPendingJob(HubJob.POLL_ID) != null) return
            scheduler.schedule(
                JobInfo.Builder(HubJob.POLL_ID, ComponentName(ctx, HubJob::class.java))
                    .setPeriodic(POLL_MS)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPersisted(true)
                    .build()
            )
        } catch (e: Exception) {
            HubPrefs.setError(ctx, "Couldn't schedule the background sync: ${e.message ?: e.javaClass.simpleName}")
        }
    }
}

/** The hub sync's job: a few seconds after a change, every 15 minutes to take in other devices' changes, and about every 2 while a plan is live. Needs a network. */
class HubJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        val app = applicationContext
        Thread {
            active = true
            try {
                HubSync.runJob(app)
            } finally {
                jobFinished(params, false)
                active = false
                HubSync.scheduleAgain(app)
                HubSync.schedulePoll(app)
                HubSync.scheduleFast(app, chain = params.jobId == FAST_ID)
            }
        }.start()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = true

    companion object {
        // 4201-4207 are taken by the other jobs (CheckIn uses 4206 and 4207).
        const val JOB_ID = 4211
        const val POLL_ID = 4212
        /** The quicker pull while a plan is live (4213 was an old job's; 4214 is the plan's redraw). */
        const val FAST_ID = 4215

        @Volatile var active = false

        fun schedule(ctx: Context, delay: Long) {
            try {
                val scheduler = ctx.getSystemService(JobScheduler::class.java) ?: return
                scheduler.schedule(
                    JobInfo.Builder(JOB_ID, ComponentName(ctx, HubJob::class.java))
                        .setMinimumLatency(delay)
                        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                        .setPersisted(true)
                        .build()
                )
            } catch (e: Exception) {
                // Never crash over scheduling: say so in Settings → Hub; opening the app still syncs.
                HubPrefs.setError(ctx, "Couldn't schedule the background sync: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }
}
