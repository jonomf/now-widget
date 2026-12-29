package com.jono.nowwidget

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.net.Uri
import com.jono.nowwidget.core.Categories
import com.jono.nowwidget.core.DayData
import com.jono.nowwidget.core.DayLedger
import com.jono.nowwidget.core.ExportProtocol
import com.jono.nowwidget.core.NoteFile
import com.jono.nowwidget.core.NoteFolder
import com.jono.nowwidget.core.WriteTarget
import com.jono.nowwidget.core.DayMoment
import com.jono.nowwidget.core.EntryNote
import com.jono.nowwidget.core.Events
import com.jono.nowwidget.core.DayAct
import com.jono.nowwidget.core.DaySpan
import com.jono.nowwidget.core.Together
import com.jono.nowwidget.core.Trackers
import com.jono.nowwidget.core.TrackerPreset
import com.jono.nowwidget.core.Garden
import com.jono.nowwidget.core.DiaryDay
import com.jono.nowwidget.core.LinkKind
import com.jono.nowwidget.core.ObsidianDay
import com.jono.nowwidget.core.ObsidianUri
import com.jono.nowwidget.core.WeekData
import com.jono.nowwidget.core.WeekDay
import com.jono.nowwidget.core.WeekNote
import java.util.TimeZone
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.atomic.AtomicBoolean

/** What a write run did. */
class WriteReport(val written: Int, val unchanged: Int, val skipped: Int, val errors: List<String>)

/**
 * Writes the `YYYY-M-D (now).md` notes into the vault: one per diary day, regenerated whole, only
 * when its text changed, and only ever the app's own notes. The phone's log is the only source;
 * nothing is read back. All of it runs on background threads.
 */
object ObsidianExport {
    private const val SCAN_EVERY_MS = 60L * 60L * 1000L
    private const val SCHEDULE_GAP_MS = 5_000L
    private const val MAX_PASSES = 20
    private val NOW_NOTE = Regex("^(\\d{4}-\\d{1,2}-\\d{1,2}) \\(now\\)(?: \\(\\d+\\))?\\.md$")

    private val lock = Any()
    private val openRunning = AtomicBoolean(false)
    @Volatile private var lastScheduled = 0L

    /** True while a write run is going through the dirty days (the job, the app-open run, the buttons). */
    private val writing = AtomicBoolean(false)

    /** Each day the last run tried, with its change counter then, so a failed day isn't retried in the same run. */
    @Volatile private var lastAttempted: Map<String, Int> = emptyMap()

    /** Screens that show the export's status redraw when this fires. */
    val listeners = CopyOnWriteArraySet<() -> Unit>()

    /** What's running right now, for the settings screen; blank when nothing is. */
    @Volatile var busy: String = ""
        private set

    fun configured(ctx: Context): Boolean = Prefs.vaultTree(ctx) != null && Prefs.vaultRoot(ctx) != null

    /** This phone writes the (now) notes (the default). When the PC does, the vault is only read. */
    fun phoneWrites(ctx: Context): Boolean = !Prefs.notesByPc(ctx)

    /** What the buttons and status say while the PC writes the notes. */
    const val PC_WRITES = "The PC writes the (now) notes (Settings → Obsidian); this phone sends them through the hub."

    private fun notifyListeners() = listeners.forEach { it() }

    /**
     * The Store calls this whenever it marked days dirty: a job runs about a minute after the last
     * change and writes every dirty day. Never throws: a scheduling problem must not break a save.
     */
    fun changed(ctx: Context) {
        try {
            if (!configured(ctx) || !phoneWrites(ctx)) return
            // A run in progress looks at the dirty days again before it ends, and a job that's running
            // would be cancelled by scheduling its own id: neither needs another schedule.
            if (writing.get() || ExportJob.active) return
            val now = System.currentTimeMillis()
            if (now - lastScheduled < SCHEDULE_GAP_MS) return
            lastScheduled = now
            ExportJob.schedule(ctx.applicationContext)
        } catch (e: Exception) {
            // The days are marked in the database; the next app open writes them.
        }
    }

    // --- Running things in the background ---

    /** Runs [block] on its own thread, one at a time, recording any failure as the last error. */
    private fun task(ctx: Context, label: String, block: () -> Unit) {
        val app = ctx.applicationContext
        Thread {
            synchronized(lock) {
                busy = label
                notifyListeners()
                try {
                    block()
                } catch (e: Throwable) {
                    Prefs.setVaultError(app, describe(e))
                } finally {
                    busy = ""
                    notifyListeners()
                }
            }
        }.start()
    }

    private fun describe(e: Throwable): String = when (e) {
        is SecurityException -> "Android no longer lets this app use the vault folder. Choose it again."
        else -> (e.message ?: e.javaClass.simpleName)
    }

    /** When the app opens: scan the vault if it's been an hour, then write what changed (and today). */
    fun onAppOpen(ctx: Context) {
        if (!configured(ctx) || !openRunning.compareAndSet(false, true)) return
        task(ctx, "Checking the vault…") {
            try {
                val app = ctx.applicationContext
                if (System.currentTimeMillis() - Prefs.vaultLastScan(app) > SCAN_EVERY_MS) scanNow(app, deep = false)
                Store.markTodayDirty(app)
                if (phoneWrites(app)) writeDirty(app)
            } finally {
                openRunning.set(false)
            }
        }
    }

    fun rescan(ctx: Context) = task(ctx, "Scanning the vault…") { scanNow(ctx.applicationContext, deep = true) }

    fun writeToday(ctx: Context) = task(ctx, "Writing today…") {
        val app = ctx.applicationContext
        if (!phoneWrites(app)) sendToPc(app, listOf(Fmt.today())) else write(app, listOf(keyOf(Fmt.today())), force = true)
    }

    fun writeAll(ctx: Context) = task(ctx, "Writing all days…") {
        val app = ctx.applicationContext
        val days = Store.activeDays(app, Prefs.exportImported(app))
        if (!phoneWrites(app)) sendToPc(app, days) else write(app, days.map { keyOf(it) }, force = true)
    }

    /** While the PC writes the notes, the buttons mark the days for the hub instead (only changed text is sent). */
    private fun sendToPc(ctx: Context, dayStarts: List<Long>) {
        Store.markDaysDirty(ctx, Store.HUB_NOTE, dayStarts)
        HubSync.syncNow(ctx)
    }

    /** The first scan after choosing a folder: index it, then write whatever is already dirty. */
    fun startUp(ctx: Context) = task(ctx, "Scanning the vault…") {
        val app = ctx.applicationContext
        scanNow(app, deep = true)
        if (phoneWrites(app)) writeDirty(app)
    }

    /** The debounced job. */
    fun runJob(ctx: Context) {
        synchronized(lock) {
            if (!configured(ctx) || !phoneWrites(ctx)) return
            busy = "Writing notes…"
            notifyListeners()
            try {
                writeDirty(ctx)
            } catch (e: Throwable) {
                Prefs.setVaultError(ctx, describe(e))
            } finally {
                busy = ""
                notifyListeners()
            }
        }
    }

    /** After a job has finished: a change that came in right at the end still gets its own job. */
    fun scheduleIfPending(ctx: Context) {
        try {
            if (configured(ctx) && phoneWrites(ctx) && pendingNow(ctx)) ExportJob.schedule(ctx.applicationContext)
        } catch (e: Exception) {
            // The days stay dirty; the next app open writes them.
        }
    }

    private fun pendingNow(ctx: Context): Boolean =
        ExportProtocol.pending(Store.dirtyDays(ctx), lastAttempted).isNotEmpty()

    private fun keyOf(dayStart: Long): String {
        val (y, m, d) = DiaryDay.date(dayStart)
        return ObsidianDay.key(y, m, d)
    }

    private fun scanNow(ctx: Context, deep: Boolean) {
        try {
            val r = VaultIndex.scan(ctx, deep) { text ->
                busy = text
                notifyListeners()
            }
            Prefs.setVaultScan(ctx, System.currentTimeMillis(), r.text())
            Prefs.setVaultScanError(ctx, "")
        } catch (e: Throwable) {
            Prefs.setVaultScanError(ctx, describe(e))
        }
        notifyListeners()
    }

    /**
     * Writes every dirty day, then looks at the dirty days again, until nothing is left that wasn't
     * just tried: a change made while this ran is picked up here instead of by another schedule.
     */
    private fun writeDirty(ctx: Context) {
        if (!phoneWrites(ctx)) return
        writing.set(true)
        val attempted = HashMap<String, Int>()
        try {
            var pass = 0
            while (pass++ < MAX_PASSES) {
                val dirty = Store.dirtyDays(ctx)
                val keys = ExportProtocol.pending(dirty, attempted)
                if (keys.isEmpty()) break
                keys.forEach { attempted[it] = dirty.getValue(it) }
                lastAttempted = HashMap(attempted)
                write(ctx, keys, force = false)
            }
            // A week whose list note was made follows its days.
            attempted.keys.mapNotNull { parseKey(it) }.map { (y, m, d) -> WeekNote.key(y, m, d) }.distinct()
                .filter { weekWritten(ctx, it) }.forEach { writeWeek(ctx, it) }
        } finally {
            lastAttempted = HashMap(attempted)
            writing.set(false)
        }
        // Not from inside the job: scheduling a running job's own id would cancel it (see ExportJob).
        if (!ExportJob.active && phoneWrites(ctx) && pendingNow(ctx)) ExportJob.schedule(ctx.applicationContext)
    }

    // --- Writing ---

    /** Names for ids, loaded once per run. The calendar export uses it too. */
    class Lookups(ctx: Context) {
        val acts = Store.allActs(ctx).associateBy { it.id }
        val links = Store.allLinks(ctx).associateBy { it.id }
        val moods = Store.allMoods(ctx).associateBy { it.id }
        val tags = Store.allTags(ctx).associateBy { it.id }
        val trackers = Store.allTrackers(ctx).associateBy { it.id }
        /** What each activity counts toward (categories). */
        val parents: Map<Long, Set<Long>> = Store.actParents(ctx)
        /** The Move activity: its time has the note's own Exercise line, so it's left out of the categories line. */
        val moveRole: Long? = Store.moveRole(ctx)
        val runningId: Long? = Store.current(ctx)?.id

        /** Link title to the title of the note it's bound to by alias. */
        val notes: Map<String, String> = Store.boundNotes(ctx).mapNotNull { (id, note) ->
            links[id]?.let { it.title to note }
        }.toMap()
    }

    /** Everything one diary day's note (or calendar events) is made from. */
    fun dayData(ctx: Context, lk: Lookups, dayStart: Long, now: Long): DayData {
        val end = DiaryDay.add(dayStart, 1)
        val spans = Store.spans(ctx, dayStart, end)
        val moments = Store.moments(ctx, dayStart, end)
        val imported = Store.importedMomentIds(ctx, dayStart, end)
        val isToday = now >= dayStart && now < end
        val (y, m, d) = DiaryDay.date(dayStart)
        val daySpans = spans.mapNotNull { s ->
            val act = lk.acts[s.entry.activityId] ?: return@mapNotNull null
            val linked = s.entry.links.mapNotNull { lk.links[it] }.sortedWith(compareBy({ it.pos }, { it.id }))
            DaySpan(
                entryId = s.entry.id,
                activityId = act.id,
                activity = act.name,
                emoji = act.emoji,
                group = act.group,
                from = s.from,
                to = s.to,
                people = linked.filter { it.kind == LinkKind.PERSON }.map { it.title },
                places = linked.filter { it.kind == LinkKind.PLACE }.map { it.title },
                context = s.entry.contextId?.let { lk.links[it]?.title },
                running = isToday && lk.runningId == s.entry.id,
                title = s.entry.title,
                also = Together.acts(s.entry).drop(1).mapNotNull { id -> lk.acts[id] }
                    .map { DayAct(it.id, it.name, it.emoji, it.group) },
            )
        }
        // Each entry's note (its description) is decided over the whole entry, since one running
        // past 4am may have a later note on the next day; only entries with a note today are looked at.
        val mains: Set<Long> = moments.filter { EntryNote.isPlain(it) && it.id !in imported }.mapNotNull { it.entryId }.toSet()
            .mapNotNull { Store.mainNote(ctx, it)?.id }.toSet()
        // The garden's contact readings name their person: "💬 Texted [[Sam]]".
        val contactTracker = lk.trackers.values.firstOrNull { it.preset == TrackerPreset.CONTACT }?.id
        val contactWho = if (contactTracker == null) emptyMap() else Store.contactPeople(ctx, moments.filter { it.trackerId == contactTracker }.map { it.id })
        val dayMoments = moments.map { mo ->
            val mood = mo.moodId?.let { lk.moods[it] }
            DayMoment(
                ts = mo.ts,
                kind = mo.kind,
                entryId = mo.entryId,
                mood = mood?.name ?: "",
                moodLevel = mood?.level,
                moodEmoji = mood?.emoji ?: "",
                tags = mo.tags.mapNotNull { lk.tags[it] }.sortedWith(compareBy({ it.pos }, { it.id })).map { it.name },
                title = mo.title,
                text = mo.text,
                imported = mo.id in imported,
                tracker = when {
                    !mo.isReading -> ""
                    mo.trackerId == contactTracker -> Garden.noteLine(
                        mo.value, (contactWho[mo.id] ?: emptyList()).mapNotNull { lk.links[it]?.title }.map { ObsidianDay.link(it, lk.notes[it]) },
                    )
                    else -> Trackers.label(mo.trackerId?.let { lk.trackers[it] }, mo.value, mo.amount)
                },
                event = if (!mo.isEvent) "" else Events.label(
                    mo.actId?.let { lk.acts[it] }, mo.linkIds.mapNotNull { lk.links[it]?.title }.map { ObsidianDay.link(it, lk.notes[it]) },
                ),
                main = mo.id in mains,
            )
        }
        val health = Store.dayHealth(ctx, dayStart, 1, now).firstOrNull()
        return DayData(
            y, m, d, daySpans, dayMoments, TimeZone.getDefault(), lk.notes, health?.sleep, health?.exerciseMs,
            tallies = Store.dayTallies(ctx, dayStart, lk.trackers),
            categories = Categories.line(Categories.categoryTotals(spans.map { Categories.piece(it) }, lk.parents, dayStart, end), { lk.acts[it]?.name },
                hide = lk.acts.values.filter { it.archived }.map { it.id }.toSet() + listOfNotNull(lk.moveRole)),
        )
    }

    /**
     * One day's (now) note, the one renderer for this phone's writes and for the notes it sends the
     * PC: null when there's nothing to write (only imported check-ins and that's off; or no content
     * and nothing was ever written for it, [everWritten]).
     */
    fun renderDay(ctx: Context, lk: Lookups, dayStart: Long, now: Long, everWritten: Boolean): String? {
        val data = withPlans(ctx, dayData(ctx, lk, dayStart, now), dayStart, now)
        return when {
            ObsidianDay.onlyImported(data) && !Prefs.exportImported(ctx) -> null
            !ObsidianDay.hasContent(data) && !everWritten -> null
            else -> ObsidianDay.render(data)
        }
    }

    /** The plans that ran that day, planned against actual ([PlanDay]), for the (now) note and the week's list. */
    private fun withPlans(ctx: Context, data: DayData, dayStart: Long, now: Long): DayData {
        val plans = try {
            Store.planDay(ctx, dayStart, DiaryDay.add(dayStart, 1), now)
        } catch (e: Exception) {
            emptyList()
        }
        return if (plans.isEmpty()) data else data.copy(plans = plans)
    }

    fun parseKey(key: String): Triple<Int, Int, Int>? {
        val p = key.split("-")
        if (p.size != 3) return null
        val y = p[0].toIntOrNull() ?: return null
        val m = p[1].toIntOrNull() ?: return null
        val d = p[2].toIntOrNull() ?: return null
        return Triple(y, m, d)
    }

    /** The real vault folder, for [ExportProtocol]. */
    private class RealFolder(val ctx: Context, val tree: Uri, val root: String) : NoteFolder {
        override fun files(): List<NoteFile> =
            VaultAccess.list(ctx, tree, root).filter { !it.isDir }.map { NoteFile(it.docId, it.name) }

        /** The whole file: "blank" must mean the whole file is whitespace, not just its start. */
        override fun head(docId: String): String = String(bytes(docId), Charsets.UTF_8)
        override fun bytes(docId: String): ByteArray = VaultAccess.readAll(ctx, tree, docId)
        override fun create(name: String): String = VaultAccess.create(ctx, tree, root, name)
        override fun write(docId: String, text: String) = VaultAccess.write(ctx, tree, docId, text)
    }

    /** The Store's export tables as [ExportProtocol] sees them. */
    private class StoreLedger(val ctx: Context) : DayLedger {
        override fun gen(key: String): Int = Store.dayGen(ctx, key)
        override fun hash(key: String): String? = Store.exportHash(ctx, key)
        override fun docId(key: String): String? = Store.exportDocId(ctx, key)
        override fun saveHash(key: String, docId: String, hash: String) = Store.saveExportHash(ctx, key, docId, hash)
        override fun clearIfUnchanged(key: String, gen: Int): Boolean = Store.clearDirtyIf(ctx, key, gen)
        override fun handedBack(key: String): String? = Store.handedBackHash(ctx, key)
    }

    /**
     * Writes the notes for these day keys through [ExportProtocol.writeDay]: a day stays dirty until
     * its file was written and its hash saved, and only if nothing changed it meanwhile; its stored
     * hash is blanked before the file is opened, so a write cut short is redone. Without [force], a
     * day whose text is unchanged since it was last written is left alone; with it (the buttons), the
     * file is checked and recreated if it's gone. Only the app's own notes are ever opened for writing.
     */
    fun write(ctx: Context, keys: List<String>, force: Boolean): WriteReport {
        if (!phoneWrites(ctx)) return WriteReport(0, 0, 0, listOf(PC_WRITES))
        val tree = Uri.parse(Prefs.vaultTree(ctx) ?: return report(ctx, 0, 0, 0, listOf("No vault folder is chosen")))
        val root = Prefs.vaultRoot(ctx) ?: return report(ctx, 0, 0, 0, listOf("No vault folder is chosen"))
        val held = ctx.contentResolver.persistedUriPermissions.any { it.uri == tree && it.isWritePermission }
        if (!held) {
            return report(ctx, 0, 0, 0, listOf("The folder permission is gone. Choose the vault folder again."))
        }

        val now = System.currentTimeMillis()
        val lk = Lookups(ctx)
        val ledger = StoreLedger(ctx)
        val folder = RealFolder(ctx, tree, root)
        val errors = ArrayList<String>()
        var written = 0
        var unchanged = 0
        var skipped = 0
        var waiting = 0

        // The folder is listed once, and only if something needs writing.
        var listing: List<NoteFile>? = null
        fun notes(): List<NoteFile> {
            listing?.let { return it }
            val all = folder.files().filter { NOW_NOTE.matches(it.name) }
            listing = all
            return all
        }

        val dupes = LinkedHashSet<String>()
        for (key in keys.distinct().sortedBy { sortKey(it) }) {
            val ymd = parseKey(key)
            val dayStart = if (ymd == null) null else DiaryDay.startOf(ymd.first, ymd.second, ymd.third)
            if (ymd == null || dayStart == null || dayStart > now) {
                Store.clearDirtyIf(ctx, key, Store.dayGen(ctx, key))
                skipped++
                continue
            }
            val name = ObsidianDay.fileName(ymd.first, ymd.second, ymd.third)
            val result = try {
                ExportProtocol.writeDay(ledger, folder, ::notes, key, name, force) {
                    renderDay(ctx, lk, dayStart, now, everWritten = ledger.hash(key) != null)
                }
            } catch (e: SecurityException) {
                errors.add(describe(e))
                break
            }
            when (result) {
                ExportProtocol.Result.Written -> {
                    written++
                    val same = notes().count { it.name == name }
                    if (same > 1) dupes.add("$name exists $same times")
                    WriteTarget.copiesOf(key, notes()).forEach { dupes.add("$it is a duplicate") }
                }
                ExportProtocol.Result.Unchanged -> unchanged++
                ExportProtocol.Result.Skipped -> skipped++
                is ExportProtocol.Result.Refused -> errors.add(result.why)
                is ExportProtocol.Result.Waiting -> waiting++
                is ExportProtocol.Result.Failed -> errors.add("$key: " + result.why)
            }
        }
        errors.addAll(dupes.map { "Duplicate: $it" })
        Prefs.setVaultWaiting(ctx, waiting)
        return report(ctx, written, unchanged, skipped, errors)
    }

    // --- Writing about a day or a week (WriteActivity, the reminders) ---

    /** Before Obsidian opens: diary day [key]'s (now) note is current, by the usual path. Blocks; call off the main thread. */
    fun prepareDay(ctx: Context, key: String) {
        if (!phoneWrites(ctx)) {
            val (y, m, d) = parseKey(key) ?: return
            if (HubSync.configured(ctx)) sendToPc(ctx, listOf(DiaryDay.startOf(y, m, d)))
            return
        }
        if (configured(ctx)) synchronized(lock) { write(ctx, listOf(key), force = false) }
    }

    /** Week [key]'s list note is written and current. Its title, or null when there's none (no vault, the PC writes, or refused). Blocks. */
    fun prepareWeek(ctx: Context, key: String): String? = if (!configured(ctx) || !phoneWrites(ctx)) null else synchronized(lock) { writeWeek(ctx, key) }

    /** The same in the background, when the weekly reminder shows. */
    fun writeWeekSoon(ctx: Context, key: String) {
        if (configured(ctx) && phoneWrites(ctx)) task(ctx, "Writing the week's list…") { writeWeek(ctx.applicationContext, key) }
    }

    private fun weekWritten(ctx: Context, key: String): Boolean = Store.WeekLedger(ctx).let {
        it.hash(WeekNote.title(key)) != null || it.hash(WeekNote.otherTitle(key)) != null
    }

    /** Writes week [key]'s `(now week)` note into the vault's root by [WeekNote.write]'s rules: never over a note that isn't exactly this app's. */
    private fun writeWeek(ctx: Context, key: String): String? {
        val tree = Uri.parse(Prefs.vaultTree(ctx) ?: return null)
        val root = Prefs.vaultRoot(ctx) ?: return null
        val (y, m, d) = WeekNote.monday(key) ?: return null
        val now = System.currentTimeMillis()
        val lk = Lookups(ctx)
        val his = Store.dayNoteFiles(ctx)
        val monday = DiaryDay.startOf(y, m, d)
        val days = (0..6).map { DiaryDay.add(monday, it) }.map { start ->
            val data = withPlans(ctx, dayData(ctx, lk, start, now), start, now)
            val date = Triple(data.year, data.month, data.day)
            // His own spelling of the note (2026-1-5 or 2026-01-05) when it's there.
            WeekDay(data, ObsidianUri.dayNote(his, date)?.name?.dropLast(3) ?: ObsidianDay.key(date.first, date.second, date.third))
        }
        val end = DiaryDay.add(monday, 7)
        val totals = Categories.categoryTotals(Store.spans(ctx, monday, end).map { Categories.piece(it) }, lk.parents, monday, end)
        val hide = lk.acts.values.filter { it.archived }.map { it.id }.toSet()
        val text = WeekNote.render(WeekData(days, Categories.items(totals, { lk.acts[it]?.name }, hide), lk.notes))
        return when (val r = WeekNote.write(key, text, Store.WeekLedger(ctx), RealFolder(ctx, tree, root))) {
            is WeekNote.Result.Written -> r.title
            is WeekNote.Result.Unchanged -> r.title
            is WeekNote.Result.Refused -> null.also { Prefs.setVaultError(ctx, r.why) }
            is WeekNote.Result.Failed -> null.also { Prefs.setVaultError(ctx, "$key: " + r.why) }
        }
    }

    /**
     * Where one of his own notes is, by [pick] among the ones the index knows, checked to be there
     * still; else among the files now in the vault's root and in the folders of the notes like it
     * ([known]): one made since the last scan. Read only. Null: not there.
     */
    fun findHis(ctx: Context, known: List<ObsidianUri.Note>, pick: (List<ObsidianUri.Note>) -> ObsidianUri.Note?): String? {
        val tree = Uri.parse(Prefs.vaultTree(ctx) ?: return null)
        val root = Prefs.vaultRoot(ctx) ?: return null
        val hit = pick(known)?.takeIf { n ->
            try {
                VaultAccess.nameOf(ctx, tree, n.docId) == n.name
            } catch (e: Exception) {
                false
            }
        }
        if (hit != null) return ObsidianUri.path(hit, root)
        val folders = known.map { it.docId.substringBeforeLast('/') }.filter { it.startsWith("$root/") }
            .groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(4).map { it.key }
        val live = (listOf(root) + folders).distinct().flatMap { f ->
            try {
                VaultAccess.list(ctx, tree, f).filter { !it.isDir }.map { ObsidianUri.Note(it.docId, it.name) }
            } catch (e: Exception) {
                emptyList()
            }
        }
        return pick(live)?.let { ObsidianUri.path(it, root) }
    }

    private fun sortKey(key: String): Long {
        val p = parseKey(key) ?: return Long.MAX_VALUE
        return p.first * 10_000L + p.second * 100L + p.third
    }

    /** Records the outcome where the settings screen shows it. */
    private fun report(ctx: Context, written: Int, unchanged: Int, skipped: Int, errors: List<String>): WriteReport {
        if (written > 0) Prefs.setVaultLastExport(ctx, System.currentTimeMillis())
        Prefs.setVaultError(ctx, errors.take(3).joinToString("\n") + if (errors.size > 3) "\n…and ${errors.size - 3} more" else "")
        notifyListeners()
        return WriteReport(written, unchanged, skipped, errors)
    }
}

/**
 * The debounce: scheduled about a minute after the last change, it writes every dirty day.
 * Plain framework JobScheduler (no WorkManager); the manifest guards the service with BIND_JOB_SERVICE.
 */
class ExportJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        val app = applicationContext
        active = true
        Thread {
            try {
                ObsidianExport.runJob(app)
            } catch (e: Throwable) {
                Prefs.setVaultError(app, e.message ?: e.javaClass.simpleName)
            }
            jobFinished(params, false)
            // Only now: scheduling this job's own id while it runs would cancel it.
            active = false
            ObsidianExport.scheduleIfPending(app)
        }.start()
        return true
    }

    /** Android stopped the job (conditions changed): ask for it again. A half-done day is redone, see ExportProtocol. */
    override fun onStopJob(params: JobParameters): Boolean = true

    companion object {
        private const val JOB_ID = 4201
        private const val DELAY_MS = 60_000L
        private const val LATEST_MS = 5L * 60_000L

        /** True while the job runs, so a change doesn't schedule over it. */
        @Volatile var active = false

        /** Replaces any waiting job, so it always runs a minute after the last change. */
        fun schedule(ctx: Context) {
            val scheduler = ctx.getSystemService(JobScheduler::class.java) ?: return
            val info = JobInfo.Builder(JOB_ID, ComponentName(ctx, ExportJob::class.java))
                .setMinimumLatency(DELAY_MS)
                .setOverrideDeadline(DELAY_MS + LATEST_MS)
                .build()
            scheduler.schedule(info)
        }
    }
}
