package com.jono.nowwidget

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.SQLException
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.jono.nowwidget.core.Act
import com.jono.nowwidget.core.BindLink
import com.jono.nowwidget.core.BindNote
import com.jono.nowwidget.core.CalRecord
import com.jono.nowwidget.core.Categories
import com.jono.nowwidget.core.CalRecordCodec
import com.jono.nowwidget.core.CalRef
import com.jono.nowwidget.core.CalendarSetup
import com.jono.nowwidget.core.CheckInFlow
import com.jono.nowwidget.core.Daylio
import com.jono.nowwidget.core.DaylioData
import com.jono.nowwidget.core.DiaryDay
import com.jono.nowwidget.core.Entry
import com.jono.nowwidget.core.EntryNote
import com.jono.nowwidget.core.Events
import com.jono.nowwidget.core.FeelingTag
import com.jono.nowwidget.core.FlowSettings
import com.jono.nowwidget.core.FreeWrite
import com.jono.nowwidget.core.IDLE
import com.jono.nowwidget.core.KeywordRule
import com.jono.nowwidget.core.Plan
import com.jono.nowwidget.core.PlanDay
import com.jono.nowwidget.core.PlanSteps
import com.jono.nowwidget.core.PlannedNudge
import com.jono.nowwidget.core.DirtyDays
import com.jono.nowwidget.core.Link
import com.jono.nowwidget.core.LinkBinding
import com.jono.nowwidget.core.LinkEntry
import com.jono.nowwidget.core.LinkIndex
import com.jono.nowwidget.core.LinkKind
import com.jono.nowwidget.core.LinkMerge
import com.jono.nowwidget.core.LogRules
import com.jono.nowwidget.core.MommaTick
import com.jono.nowwidget.core.Moment
import com.jono.nowwidget.core.MomentKind
import com.jono.nowwidget.core.Mentions
import com.jono.nowwidget.core.Mood
import com.jono.nowwidget.core.ObsidianDay
import com.jono.nowwidget.core.ObsidianUri
import com.jono.nowwidget.core.PALETTE
import com.jono.nowwidget.core.RecapSettings
import com.jono.nowwidget.core.Schema
import com.jono.nowwidget.core.StartShift
import com.jono.nowwidget.core.StepState
import com.jono.nowwidget.core.StepStatus
import com.jono.nowwidget.core.StoreSql
import com.jono.nowwidget.core.Span
import com.jono.nowwidget.core.TagTarget
import com.jono.nowwidget.core.Together
import com.jono.nowwidget.core.TogglRecord
import com.jono.nowwidget.core.Exercise
import com.jono.nowwidget.core.Reading
import com.jono.nowwidget.core.Sleep
import com.jono.nowwidget.core.Tallies
import com.jono.nowwidget.core.HubDayNotes
import com.jono.nowwidget.core.HubJson
import com.jono.nowwidget.core.HubRecords
import com.jono.nowwidget.core.Json
import com.jono.nowwidget.core.SleepLine
import com.jono.nowwidget.core.Garden
import com.jono.nowwidget.core.Tracker
import com.jono.nowwidget.core.TrackerKind
import com.jono.nowwidget.core.TrackerPreset
import com.jono.nowwidget.core.Trackers
import com.jono.nowwidget.core.TogglRecordCodec
import com.jono.nowwidget.core.VaultNote
import com.jono.nowwidget.core.VaultNotes
import com.jono.nowwidget.core.WeekNote
import com.jono.nowwidget.core.WriteReminder
import com.jono.nowwidget.core.levelFace
import java.util.Calendar
import java.util.Locale

private class Seed(val name: String, val emoji: String, val group: String)

private val SEEDS = listOf(
    Seed("Sleep", "😴", "Body"),
    Seed("Eat", "🍽️", "Body"),
    Seed("Move", "🏃", "Body"),
    Seed("Rest", "🛋️", "Body"),
    Seed("Work", "💼", "Work"),
    Seed("Family", "🏡", "People"),
    Seed("Friends", "🫂", "People"),
    Seed("Hobby", "🎨", "Play"),
    Seed("Read", "📚", "Play"),
    Seed("Games", "🎮", "Play"),
    Seed("Watch", "🎬", "Play"),
    Seed("Chores", "🧹", "Life"),
    Seed("Errands", "🛒", "Life"),
    Seed("Commute", "🚗", "Life"),
    Seed("Phone", "📱", "Life"),
    Seed("Other", "✳️", "Life"),
)

/**
 * The SQL lives in core/Schema.kt, where tools/test_migration.py checks it. SQLiteOpenHelper runs
 * onCreate and onUpgrade inside one transaction together with the version bump, so an upgrade
 * that fails part way leaves version 1 exactly as it was, and a finished one never runs again.
 */
private class Helper(private val app: Context) : SQLiteOpenHelper(app, "now.db", null, Schema.VERSION) {
    /** WAL: the export's background reads never wait behind a write, and the first vault scan's chunks are cheap. */
    override fun onConfigure(db: SQLiteDatabase) {
        db.enableWriteAheadLogging()
    }

    override fun onCreate(db: SQLiteDatabase) {
        Schema.create().forEach { db.execSQL(it) }
        SEEDS.forEachIndexed { i, s ->
            db.insertOrThrow("activity", null, ContentValues().apply {
                put("name", s.name)
                put("emoji", s.emoji)
                put("color", PALETTE[i % PALETTE.size])
                put("pos", i)
                put("grp", s.group)
            })
        }
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) Schema.upgradeFrom1().forEach { db.execSQL(it) }
        if (oldVersion < 3) Schema.upgradeFrom2().forEach { db.execSQL(it) }
        if (oldVersion < 4) Schema.upgradeFrom3().forEach { db.execSQL(it) }
        if (oldVersion < 5) Schema.upgradeFrom4().forEach { db.execSQL(it) }
        if (oldVersion < 6) Schema.upgradeFrom5().forEach { db.execSQL(it) }
        if (oldVersion < 7) Schema.upgradeFrom6().forEach { db.execSQL(it) }
        if (oldVersion < 8) Schema.upgradeFrom7().forEach { db.execSQL(it) }
        if (oldVersion < 9) Schema.upgradeFrom8().forEach { db.execSQL(it) }
        if (oldVersion < 10) Schema.upgradeFrom9().forEach { db.execSQL(it) }
        // Notes already written gain their Sleep / Exercise lines: Store marks them once (see db()).
        if (oldVersion in 1..6) app.getSharedPreferences("now", Context.MODE_PRIVATE).edit().putBoolean(REWRITE_FLAG, true).commit()
    }

    companion object {
        const val REWRITE_FLAG = "rewrite_written_v7"
    }
}

/** What an import did. [firstTs]/[lastTs] span the check-ins it added (null if none). */
data class ImportResult(
    val added: Int,
    val alreadyThere: Int,
    val skipped: Int,
    val firstTs: Long?,
    val lastTs: Long?,
)

/** A vault note as the scan read it, ready to merge into the link table. */
/** [movedFrom]: the document id the same note had before it moved to another folder. */
class VaultUpsert(val docId: String, val name: String, val modified: Long, val note: VaultNote, val movedFrom: String? = null)

/** What the scan already knows about a vault file. */
class VaultCacheRow(val docId: String, val name: String, val modified: Long, val kind: String, val linkId: Long?, val title: String)

data class VaultMerge(val created: Int, val matched: Int, val removed: Int)

object Store {
    private const val DOUBLE_TAP_MS = 700L
    private const val OBSIDIAN = "obsidian"
    /** The weekly list notes written: local_key the note's title, remote_id its file, content_hash what was written. */
    private const val OBSIDIAN_WEEK = "obsidian-week"
    const val CALENDAR = "calendar"
    /** Records of events left in a calendar that's no longer a log calendar (for "Remove log events from …"). */
    const val CALENDAR_LEFT = "calendar-left"
    private const val CALENDAR_TEST = "calendar-test"
    /** Records of events edited outside Now: never touched or replaced again (key stays taken). */
    private const val CALENDAR_RELEASED = "calendar-released"

    /** Toggl: records of entries sent (export_state), and of entries he deleted in Toggl (never made again). */
    const val TOGGL = "toggl"
    private const val TOGGL_RELEASED = "toggl-released"
    private const val TOGGL_OLD = "toggl-old"
    private const val TOGGL_OLD_RELEASED = "toggl-old-released"

    /** The Now hub's records (export_state) and dirty days (export_day). */
    const val HUB = "hub"

    /**
     * The rendered (now) notes sent through the hub for the PC to write (record kind `day`): dirty
     * days (export_day) and, per day key, the gid, hash and version last sent (export_state).
     */
    const val HUB_NOTE = "hub-note"

    /**
     * Day notes the PC had, kept after switching back to "This phone": local_key the day, remote_id
     * the record id while its deletion still has to be sent ("" once sent), content_hash the last
     * text sent (the phone may then write over a file with that hash), synced_at its version.
     */
    private const val HUB_NOTE_LEFT = "hub-note-left"

    /** Every export target a change marks dirty: one place marks them all. */
    private val TARGETS = listOf(OBSIDIAN, CALENDAR, TOGGL, HUB, HUB_NOTE)

    /** A change reaching further than this many diary days isn't marked past it; "Write all days" covers the rest. */
    private const val MAX_DIRTY_DAYS = 62
    private const val DAY_MS = 86_400_000L

    /** Notes written per transaction by the vault scan. */
    private const val VAULT_CHUNK = 200

    private var helper: Helper? = null
    private var lastTapAct = -1L
    private var lastTapAt = 0L

    @Synchronized
    private fun db(ctx: Context): SQLiteDatabase {
        val h = helper ?: Helper(ctx.applicationContext).also { helper = it }
        val d = h.writableDatabase
        val prefs = ctx.applicationContext.getSharedPreferences("now", Context.MODE_PRIVATE)
        if (prefs.getBoolean(Helper.REWRITE_FLAG, false) || prefs.getInt(NOTE_RENDER_KEY, 0) < NOTE_RENDER) {
            // Once after the upgrade to 7, and once each time the (now) note's look changes: every note
            // already written (by this phone, or sent to the PC) is looked at again; only changed ones are
            // rewritten. The exports pick the days up on their next run.
            d.beginTransaction()
            try {
                d.execSQL(StoreSql.MARK_WRITTEN_BUMP, arrayOf<Any>(OBSIDIAN, OBSIDIAN))
                d.execSQL(StoreSql.MARK_WRITTEN_ADD, arrayOf<Any>(OBSIDIAN, OBSIDIAN))
                d.execSQL(StoreSql.MARK_WRITTEN_BUMP, arrayOf<Any>(HUB_NOTE, HUB_NOTE))
                d.execSQL(StoreSql.MARK_WRITTEN_ADD, arrayOf<Any>(HUB_NOTE, HUB_NOTE))
                d.setTransactionSuccessful()
            } finally {
                d.endTransaction()
            }
            prefs.edit().putBoolean(Helper.REWRITE_FLAG, false).putInt(NOTE_RENDER_KEY, NOTE_RENDER).commit()
        }
        return d
    }

    /**
     * Raise when the (now) note's rendering changes, so notes already written get redone once.
     * 1: feelings only on change. 2: the activity categories' line in the totals. 3: an entry's
     * main note on the activity's own line ("🎨 Hobby — painting the fence").
     */
    private const val NOTE_RENDER = 3
    private const val NOTE_RENDER_KEY = "note_render"

    private fun args(vararg v: Any): Array<String> = v.map { it.toString() }.toTypedArray()

    private fun Cursor.longOrNull(i: Int): Long? = if (isNull(i)) null else getLong(i)

    /**
     * Runs [block] in one transaction (Store calls inside it nest), so a check and the writes it
     * guards land together or not at all: an exception rolls everything back.
     */
    fun <T> inTx(ctx: Context, block: () -> T): T = tx(ctx) { block() }

    private fun <T> tx(ctx: Context, block: (SQLiteDatabase) -> T): T {
        val d = db(ctx)
        d.beginTransaction()
        try {
            val r = block(d)
            d.setTransactionSuccessful()
            return r
        } finally {
            d.endTransaction()
        }
    }

    // --- Activities ---

    /** Every activity, including removed ones, so old entries can still be named. */
    fun allActs(ctx: Context): List<Act> {
        val out = ArrayList<Act>()
        db(ctx).rawQuery(
            "SELECT id, name, emoji, color, pos, show_btn, grp, archived FROM activity ORDER BY pos, id",
            null,
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    Act(
                        c.getLong(0), c.getString(1), c.getString(2), c.getInt(3), c.getInt(4),
                        c.getInt(5) != 0, c.getString(6), c.getInt(7) != 0,
                    )
                )
            }
        }
        return out
    }

    fun saveAct(ctx: Context, id: Long?, name: String, emoji: String, color: Int, group: String, show: Boolean): Long {
        val v = ContentValues().apply {
            put("name", name)
            put("emoji", emoji)
            put("color", color)
            put("grp", group)
            put("show_btn", if (show) 1 else 0)
        }
        return if (id == null) {
            v.put("pos", nextPos(ctx, "activity"))
            db(ctx).insertOrThrow("activity", null, v)
        } else {
            db(ctx).update("activity", v, "id=?", args(id))
            markWrittenDirty(ctx)
            id
        }
    }

    /** What each activity counts toward (child → parents; see [Categories]). Archived ones included. */
    fun actParents(ctx: Context): Map<Long, Set<Long>> {
        val out = HashMap<Long, MutableSet<Long>>()
        db(ctx).rawQuery(StoreSql.PARENTS_ALL, null).use { c ->
            while (c.moveToNext()) out.getOrPut(c.getLong(0)) { LinkedHashSet() }.add(c.getLong(1))
        }
        return out
    }

    /**
     * Sets what [child] counts toward to [wanted], leaving out any that would make a loop
     * ([Categories.allowed], checked inside the transaction against what's stored). Returns what was
     * saved. A change redoes the written (now) notes (their categories line) and reaches the hub.
     */
    fun setParents(ctx: Context, child: Long, wanted: Collection<Long>): List<Long> {
        if (child == IDLE) return emptyList()
        var changed = false
        val saved = tx(ctx) { d ->
            val graph = actParents(ctx)
            val ok = Categories.allowed(child, wanted, graph)
            if (ok.toSet() != (graph[child] ?: emptySet<Long>())) {
                d.execSQL(StoreSql.PARENTS_CLEAR, arrayOf<Any>(child))
                ok.forEach { p -> d.execSQL(StoreSql.PARENT_ADD, arrayOf<Any>(child, p)) }
                changed = true
            }
            ok
        }
        if (changed) markNotesDirty(ctx)
        return saved
    }

    /**
     * What an activity counts toward shows only in the (now) notes (the categories line), not in
     * calendar events or Toggl: only the notes already written are looked at again (by this phone,
     * or sent to the PC). The hub's own record of the activity goes out with its next run.
     */
    private fun markNotesDirty(ctx: Context) {
        tx(ctx) { d ->
            d.execSQL(StoreSql.MARK_WRITTEN_BUMP, arrayOf<Any>(OBSIDIAN, OBSIDIAN))
            d.execSQL(StoreSql.MARK_WRITTEN_ADD, arrayOf<Any>(OBSIDIAN, OBSIDIAN))
            d.execSQL(StoreSql.MARK_WRITTEN_BUMP, arrayOf<Any>(HUB_NOTE, HUB_NOTE))
            d.execSQL(StoreSql.MARK_WRITTEN_ADD, arrayOf<Any>(HUB_NOTE, HUB_NOTE))
            d.execSQL(StoreSql.MARK_WRITTEN_BUMP, arrayOf<Any>(HUB_NOTE, OBSIDIAN))
            d.execSQL(StoreSql.MARK_WRITTEN_ADD, arrayOf<Any>(HUB_NOTE, OBSIDIAN))
        }
        exportersChanged(ctx)
    }

    private fun nextPos(ctx: Context, table: String): Int =
        db(ctx).rawQuery("SELECT COALESCE(MAX(pos), -1) + 1 FROM $table", null).use { c ->
            c.moveToFirst()
            c.getInt(0)
        }

    /** Removing keeps the history; it just takes the item off the buttons and lists. */
    fun archive(ctx: Context, table: String, id: Long) {
        val v = ContentValues().apply { put("archived", 1) }
        db(ctx).update(table, v, "id=?", args(id))
        // The hub carries trackers; a change has to reach it.
        if (table == "tracker") exportersChanged(ctx)
    }

    fun setOrder(ctx: Context, table: String, ids: List<Long>) {
        tx(ctx) { d ->
            ids.forEachIndexed { i, id ->
                val v = ContentValues().apply { put("pos", i) }
                d.update(table, v, "id=?", args(id))
            }
        }
        // Links are written in your order, so a new order changes the notes already written.
        if (table == "link") markWrittenDirty(ctx)
        if (table == "tracker") exportersChanged(ctx)
    }

    // --- Links: people, places, contexts ---

    /** Every link, including removed ones, in your order, with whether the vault has a note for it and how much it's used. */
    fun allLinks(ctx: Context): List<Link> {
        val d = db(ctx)
        val uses = HashMap<Long, Int>()
        d.rawQuery(StoreSql.LINK_USES, null).use { c ->
            while (c.moveToNext()) uses[c.getLong(0)] = c.getInt(1)
        }
        d.rawQuery(StoreSql.CONTEXT_USES, null).use { c ->
            while (c.moveToNext()) uses[c.getLong(0)] = (uses[c.getLong(0)] ?: 0) + c.getInt(1)
        }
        val inVault = HashSet<Long>()
        d.rawQuery("SELECT DISTINCT link_id FROM vault_note WHERE link_id IS NOT NULL UNION SELECT link_id FROM link_note", null).use { c ->
            while (c.moveToNext()) inVault.add(c.getLong(0))
        }
        val fromVault = HashSet<Long>()
        d.rawQuery("SELECT link_id FROM link_source", null).use { c ->
            while (c.moveToNext()) fromVault.add(c.getLong(0))
        }
        val out = ArrayList<Link>()
        val garden = GardenPrefs.all(ctx)
        d.rawQuery("SELECT id, title, kind, emoji, pos, archived, pinned FROM link ORDER BY pos, id", null).use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                out.add(
                    Link(
                        id, c.getString(1), c.getString(2), c.getString(3), c.getInt(4), c.getInt(5) != 0,
                        pinned = c.getInt(6) != 0, inVault = id in inVault, fromVault = id in fromVault,
                        uses = uses[id] ?: 0, garden = garden[id],
                    )
                )
            }
        }
        return out
    }

    fun links(ctx: Context, kind: String): List<Link> = allLinks(ctx).filter { it.kind == kind && !it.archived }

    /** [pinned] null leaves it as it is (a new link starts unpinned). */
    fun saveLink(ctx: Context, id: Long?, title: String, kind: String, emoji: String, pinned: Boolean? = null): Long {
        val v = ContentValues().apply {
            put("title", title)
            put("kind", kind)
            put("emoji", emoji)
            if (pinned != null) put("pinned", if (pinned) 1 else 0)
        }
        return if (id == null) {
            v.put("pos", nextPos(ctx, "link"))
            db(ctx).insertOrThrow("link", null, v)
        } else {
            db(ctx).update("link", v, "id=?", args(id))
            markWrittenDirty(ctx)
            id
        }
    }

    /** A link from the picker or the add screen: brought back if removed, and pinned when [pin]. */
    fun reviveLink(ctx: Context, id: Long, pin: Boolean = false) {
        val v = ContentValues().apply {
            put("archived", 0)
            if (pin) put("pinned", 1)
        }
        db(ctx).update("link", v, "id=?", args(id))
    }

    /**
     * Adds a link from the Add screen. A name that's an alias of a vault note means that note's link;
     * a name you already have comes back if it was removed. Either way it's pinned, so it shows.
     */
    fun addLink(ctx: Context, title: String, kind: String, emoji: String): Long {
        val t = title.trim()
        val id = linkIndex(ctx).resolve(t, setOf(kind))?.id ?: findOrAddLink(ctx, kind, t)
        val v = ContentValues().apply {
            put("archived", 0)
            put("pinned", 1)
            if (emoji.isNotBlank()) put("emoji", emoji)
        }
        db(ctx).update("link", v, "id=?", args(id))
        return id
    }

    /** Type-ahead over every link: titles, and the aliases their vault notes carry. */
    fun linkIndex(ctx: Context): LinkIndex {
        val aliases = vaultAliases(ctx)
        return LinkIndex(allLinks(ctx).map {
            LinkEntry(it.id, it.title, it.kind, aliases[it.id].orEmpty(), it.uses, it.archived, it.pinned)
        }, linkRanks(ctx))
    }

    /** The link of that kind and name (any case), brought back if it was removed, or a new one. */
    fun findOrAddLink(ctx: Context, kind: String, title: String): Long {
        val t = title.trim()
        val found = allLinks(ctx).filter { it.kind == kind && it.title.equals(t, ignoreCase = true) }
            .minByOrNull { if (it.archived) 1 else 0 }
        if (found != null) {
            if (found.archived) unarchive(ctx, "link", found.id)
            return found.id
        }
        return saveLink(ctx, null, t, kind, "")
    }

    private fun unarchive(ctx: Context, table: String, id: Long) {
        val v = ContentValues().apply { put("archived", 0) }
        db(ctx).update(table, v, "id=?", args(id))
    }

    // --- Moods and feeling tags ---

    fun allMoods(ctx: Context): List<Mood> {
        val out = ArrayList<Mood>()
        db(ctx).rawQuery("SELECT id, name, level, emoji, pos, archived FROM mood ORDER BY pos, id", null).use { c ->
            while (c.moveToNext()) {
                out.add(Mood(c.getLong(0), c.getString(1), c.getInt(2), c.getString(3), c.getInt(4), c.getInt(5) != 0))
            }
        }
        return out
    }

    /** A new mood goes after the others of its level, so the faces stay in order. */
    fun saveMood(ctx: Context, id: Long?, name: String, emoji: String, level: Int): Long {
        val v = ContentValues().apply {
            put("name", name)
            put("emoji", emoji)
            put("level", level.coerceIn(1, 5))
        }
        if (id != null) {
            db(ctx).update("mood", v, "id=?", args(id))
            markWrittenDirty(ctx)
            return id
        }
        return tx(ctx) { d ->
            v.put("pos", moodRoom(d, level))
            d.insertOrThrow("mood", null, v)
        }
    }

    /** The pos for a new mood of [level] (after the others of its level), with room made for it. */
    private fun moodRoom(d: SQLiteDatabase, level: Int): Int {
        val pos = d.rawQuery(StoreSql.MOOD_POS_FOR_LEVEL, args(level.coerceIn(1, 5))).use { c ->
            c.moveToFirst()
            c.getInt(0)
        }
        d.execSQL(StoreSql.MOOD_MAKE_ROOM, arrayOf<Any>(pos))
        return pos
    }

    fun allTags(ctx: Context): List<FeelingTag> {
        val out = ArrayList<FeelingTag>()
        db(ctx).rawQuery("SELECT id, name, emoji, pos, archived FROM feeling_tag ORDER BY pos, id", null).use { c ->
            while (c.moveToNext()) {
                out.add(FeelingTag(c.getLong(0), c.getString(1), c.getString(2), c.getInt(3), c.getInt(4) != 0))
            }
        }
        return out
    }

    /** How often each feeling tag has been used. */
    fun tagUses(ctx: Context): Map<Long, Int> {
        val out = HashMap<Long, Int>()
        db(ctx).rawQuery("SELECT tag_id, COUNT(*) FROM moment_tag GROUP BY tag_id", null).use { c ->
            while (c.moveToNext()) out[c.getLong(0)] = c.getInt(1)
        }
        return out
    }

    fun saveTag(ctx: Context, id: Long?, name: String, emoji: String): Long {
        val v = ContentValues().apply {
            put("name", name)
            put("emoji", emoji)
        }
        return if (id == null) {
            v.put("pos", nextPos(ctx, "feeling_tag"))
            db(ctx).insertOrThrow("feeling_tag", null, v)
        } else {
            db(ctx).update("feeling_tag", v, "id=?", args(id))
            markWrittenDirty(ctx)
            id
        }
    }

    fun findOrAddTag(ctx: Context, name: String): Long {
        val n = name.trim()
        val found = allTags(ctx).filter { it.name.equals(n, ignoreCase = true) }.minByOrNull { if (it.archived) 1 else 0 }
        if (found != null) {
            if (found.archived) unarchive(ctx, "feeling_tag", found.id)
            return found.id
        }
        return saveTag(ctx, null, n, "")
    }

    // --- The log ---

    /** What you're doing now; null when nothing is on. */
    fun current(ctx: Context): Entry? = latest(ctx)?.takeIf { it.activityId != IDLE }

    /** When you turned everything off; null if something is on. */
    fun idleSince(ctx: Context): Long? = latest(ctx)?.takeIf { it.activityId == IDLE }?.start

    private const val ENTRY_COLS = "id, activity_id, start_ms, context_id, title, plan"

    private fun readEntry(c: Cursor) = Entry(
        c.getLong(0), c.getLong(1), c.getLong(2), contextId = c.longOrNull(3),
        title = if (c.isNull(4)) null else FreeWrite.clean(c.getString(4)),
        plan = if (c.isNull(5)) null else c.getString(5).ifEmpty { null },
    )

    private fun latest(ctx: Context): Entry? {
        val e = db(ctx).rawQuery(
            "SELECT $ENTRY_COLS FROM entry ORDER BY start_ms DESC, id DESC LIMIT 1",
            null,
        ).use { c -> if (c.moveToFirst()) readEntry(c) else null } ?: return null
        return e.copy(links = linksFor(ctx, listOf(e.id))[e.id] ?: emptySet(), extras = extrasFor(ctx, listOf(e.id))[e.id] ?: emptySet())
    }

    private fun before(ctx: Context, e: Entry): Entry? =
        db(ctx).rawQuery(
            "SELECT $ENTRY_COLS FROM entry " +
                "WHERE (start_ms < ? OR (start_ms = ? AND id < ?)) ORDER BY start_ms DESC, id DESC LIMIT 1",
            args(e.start, e.start, e.id),
        ).use { c -> if (c.moveToFirst()) readEntry(c) else null }

    private fun insert(ctx: Context, activityId: Long, start: Long, contextId: Long? = null, title: String? = null, atId: Long? = null, plan: String? = null): Long {
        val t = FreeWrite.clean(title)
        val id = db(ctx).insertOrThrow("entry", null, ContentValues().apply {
            if (atId != null) put("id", atId)
            put("activity_id", activityId)
            put("start_ms", start)
            if (contextId != null) put("context_id", contextId) else putNull("context_id")
            if (t != null) put("title", t) else putNull("title")
            if (plan != null) put("plan", plan)
        })
        dirtyAround(ctx, start)
        return id
    }

    /**
     * The one thing the buttons do. The rules are in [LogRules.tap]. Returns the new entry's id
     * when the tap switched to a different activity (that starts the check-in flow); null for
     * turning off, undoing and the other taps. A plan's step that was being done is paused, unless this
     * puts a mistaken "Doing it" right: then its steps go back to how they were first.
     */
    fun tap(ctx: Context, activityId: Long): Long? {
        val now = System.currentTimeMillis()
        if (activityId == lastTapAct && now - lastTapAt < DOUBLE_TAP_MS) return null
        lastTapAct = activityId
        lastTapAt = now

        val cur = latest(ctx)
        val mistake = freshStepStart(ctx, cur, now)
        val action = LogRules.tap(
            latest = cur,
            // A note (or feeling, or reading) on it, or a loose one made in its time (while idle),
            // means it was no mistake: it's never undone or replaced, so the note keeps its place.
            latestHasMoments = cur != null && latestHoldsMoments(ctx, cur),
            before = cur?.let { before(ctx, it) },
            activityId = activityId,
            now = now,
            stepMinutes = Prefs.stepMinutes(ctx),
            inheritedContextId = cur?.let { contextBefore(ctx, it) },
            // What the check-in flow put on it by itself isn't something you added.
            inheritedLinks = (cur?.let { inheritedLinks(ctx, it) } ?: emptySet()) + (mistake?.links ?: emptySet()),
            // Which game, which movie. Words filed under Other, and a plan step's, are a thing of their own.
            titleIsDetail = cur != null && cur.plan == null && cur.activityId != otherActivityIfAny(ctx),
        )
        return tx(ctx) { val made = when (action) {
            is LogRules.Tap.Start -> {
                val id = insert(ctx, action.activityId, action.at, LogRules.contextForNew(action.activityId, lastContext(ctx)))
                id.takeIf { action.activityId != IDLE }
            }
            is LogRules.Tap.MoveBack -> {
                if (cur != null) moveBack(ctx, cur, action.byMs)
                null
            }
            is LogRules.Tap.Undo -> {
                if (cur != null) deleteEntry(ctx, cur.id)
                null
            }
            is LogRules.Tap.Replace -> if (cur == null) null else {
                // One transaction: the mistake goes, and its replacement keeps its people,
                // place and context. The replacement goes in first, so anything that was on the
                // mistake (nothing, by the rules, but never lost) lands on it.
                tx(ctx) {
                    val at = action.startAt
                    if (mistake != null) putBackSteps(ctx, mistake)
                    val id = if (at != null) {
                        val id = insert(ctx, activityId, at, cur.contextId)
                        // (Not the people and places a mistaken step brought along.)
                        writeLinks(ctx, id, cur.links - (mistake?.links ?: emptySet()))
                        // Its extras stay with it too (the new primary isn't one of them).
                        writeExtras(ctx, id, cur.extras - activityId)
                        id
                    } else null
                    deleteEntry(ctx, cur.id)
                    id?.takeIf { activityId != IDLE }
                }
            }
        }
        pauseSteps(ctx)
        made }
    }

    // --- Free-written activities (the rules are in core/FreeWrite.kt) ---

    /** Every free-written title, newest first, with its category. */
    fun titleUses(ctx: Context): List<FreeWrite.Used> {
        val out = ArrayList<FreeWrite.Used>()
        db(ctx).rawQuery(StoreSql.TITLES_RECENT, null).use { c ->
            while (c.moveToNext()) out.add(FreeWrite.Used(c.getString(0), c.getLong(1), c.getLong(2)))
        }
        return out
    }

    /** The built-in "✏️ Other": an activity called Other if there is one, else a new one off the buttons. */
    fun otherActivity(ctx: Context): Long {
        allActs(ctx).firstOrNull { !it.archived && it.name.trim().equals(FreeWrite.OTHER_NAME, ignoreCase = true) }?.let { return it.id }
        return saveAct(ctx, null, FreeWrite.OTHER_NAME, FreeWrite.OTHER_EMOJI, PALETTE[PALETTE.size - 1], "", show = false)
    }

    /**
     * The quick box's Go: switch to what he typed. Just an activity's name is that activity's
     * button. Anything else starts a new entry with the words as its title and a category chosen
     * by [FreeWrite.category]. Returns the new entry's id (that starts the check-in flow), or null
     * when nothing changed (it's what's on already).
     */
    fun startTitled(ctx: Context, text: String): Long? {
        val t = FreeWrite.clean(text) ?: return null
        val acts = allActs(ctx)
        val cur = latest(ctx)?.takeIf { it.activityId != IDLE }
        FreeWrite.exactActivity(t, acts)?.let { a ->
            if (cur != null && cur.activityId == a.id && cur.title == null) return null
            return tap(ctx, a.id)
        }
        if (cur != null && FreeWrite.same(cur.title, t)) return null
        val uses = titleUses(ctx)
        val cat = FreeWrite.category(t, acts, FreeWrite.lastActivityFor(t, uses), Prefs.calRules(ctx), NO_OTHER)
            .let { if (it == NO_OTHER) otherActivity(ctx) else it }
        lastTapAct = -1L
        return tx(ctx) {
            insert(ctx, cat, System.currentTimeMillis(), LogRules.contextForNew(cat, lastContext(ctx)), t).also { pauseSteps(ctx) }
        }
    }

    private const val NO_OTHER = -1L

    /**
     * What free-written [text] would be, without starting anything (the recap's ＋): an activity's
     * name is that activity with no title; anything else is the words as a title, in the category
     * [startTitled] would pick. Null for blank text.
     */
    fun freeWriteCategory(ctx: Context, text: String): Pair<Long, String?>? {
        val t = FreeWrite.clean(text) ?: return null
        val acts = allActs(ctx)
        FreeWrite.exactActivity(t, acts)?.let { return it.id to null }
        val cat = FreeWrite.category(t, acts, FreeWrite.lastActivityFor(t, titleUses(ctx)), Prefs.calRules(ctx), NO_OTHER)
            .let { if (it == NO_OTHER) otherActivity(ctx) else it }
        return cat to t
    }

    /** The ✏️ Other activity if there is one (never makes it, unlike [otherActivity]). */
    fun otherActivityIfAny(ctx: Context): Long? =
        allActs(ctx).firstOrNull { !it.archived && it.name.trim().equals(FreeWrite.OTHER_NAME, ignoreCase = true) }?.id

    /** How many entries have this title (any case). */
    fun titleCount(ctx: Context, title: String): Int = titleUses(ctx).count { FreeWrite.same(it.title, title) }

    /**
     * "Make this an activity": a new activity named [title] in [like]'s group, with its emoji and
     * color, on the buttons; every entry with that title becomes a plain entry of it. Returns its id.
     */
    fun makeActivity(ctx: Context, title: String, like: Act?): Long {
        val t = FreeWrite.clean(title) ?: return like?.id ?: otherActivity(ctx)
        val starts = ArrayList<Long>()
        val id = tx(ctx) { d ->
            val newId = saveAct(ctx, null, t, like?.emoji ?: "", like?.color ?: PALETTE[0], like?.group ?: "", show = true)
            val ids = ArrayList<Long>()
            d.rawQuery("SELECT id, start_ms, title FROM entry WHERE title IS NOT NULL", null).use { c ->
                while (c.moveToNext()) {
                    if (FreeWrite.same(c.getString(2), t)) {
                        ids.add(c.getLong(0))
                        starts.add(c.getLong(1))
                    }
                }
            }
            ids.forEach { d.execSQL(StoreSql.ENTRY_TO_ACTIVITY, arrayOf<Any>(newId, it)) }
            newId
        }
        starts.distinctBy { DiaryDay.start(it) }.forEach { dirtyAround(ctx, it) }
        return id
    }

    // --- Backplan plans (the rules are in core/PlanSteps.kt; the records in hub/PROTOCOL.md) ---

    /** Active plans with a deadline after [after] (see [PlanSteps.STALE_MS]). */
    fun plans(ctx: Context, after: Long): List<Plan> = readPlans(ctx, StoreSql.PLANS_ACTIVE, after)

    fun livePlans(ctx: Context, now: Long): List<Plan> = plans(ctx, now - PlanSteps.STALE_MS)

    private fun readPlans(ctx: Context, sql: String, after: Long): List<Plan> {
        val out = ArrayList<Plan>()
        db(ctx).rawQuery(sql, args(after)).use { c ->
            while (c.moveToNext()) {
                @Suppress("UNCHECKED_CAST") val r = try {
                    Json.parse(c.getString(0)) as? Map<String, Any?>
                } catch (e: IllegalArgumentException) {
                    null
                }
                r?.let { PlanSteps.plan(it) }?.let { out.add(it) }
            }
        }
        return out
    }

    /**
     * Closing the day: the plans that ran on the diary day [dayStart, dayEnd), planned against actual
     * ([PlanDay]). Closed plans too (that day still happened); a deleted one is gone.
     */
    fun planDay(ctx: Context, dayStart: Long, dayEnd: Long, now: Long): List<PlanDay.PlanWent> {
        val plans = readPlans(ctx, StoreSql.PLANS_SINCE, dayStart)
        if (plans.isEmpty()) return emptyList()
        val earliest = HashMap<String, Long>()
        db(ctx).rawQuery(StoreSql.STEP_ENTRY_STARTS, null).use { c -> while (c.moveToNext()) earliest[c.getString(0)] = c.getLong(1) }
        val d = db(ctx)
        fun entryStart(st: StepState): Long? =
            st.entryId?.let { id -> d.rawQuery(StoreSql.ENTRY_START, args(id)).use { c -> if (c.moveToFirst()) c.getLong(0) else null } } ?: earliest[st.ref]
        return PlanDay.ofDay(plans, stepStates(ctx), ::entryStart, latest(ctx), dayStart, dayEnd, now)
    }

    /**
     * A step's progress or a plan's times changed: the (now) notes of the days its steps are planned on
     * are written again (here, or by the PC). [refs]: step refs; [planIds]: every step of those plans.
     */
    private fun planDaysChanged(ctx: Context, refs: Collection<String>, planIds: Collection<String> = emptyList(), extra: List<Plan> = emptyList()) {
        if (refs.isEmpty() && planIds.isEmpty()) return
        val days = (readPlans(ctx, StoreSql.PLANS_SINCE, 0L) + extra).flatMap { p ->
            p.steps.filter { p.id in planIds || PlanSteps.ref(p.id, it.key) in refs }.map { DiaryDay.start(it.start) }
        }.distinct()
        if (days.isEmpty()) return
        markDaysDirty(ctx, OBSIDIAN, days)
        markDaysDirty(ctx, HUB_NOTE, days)
        ObsidianExport.changed(ctx)
    }

    /** When a plan last came in from the hub; 0 for never. */
    fun planLastReceived(ctx: Context): Long =
        db(ctx).rawQuery(StoreSql.PLAN_LAST, null).use { c -> if (c.moveToFirst()) c.longOrNull(0) ?: 0L else 0L }

    private fun readStep(c: Cursor) = StepState(
        c.getString(0), c.getString(1), c.getString(2), c.longOrNull(3), c.longOrNull(4), c.longOrNull(5), if (c.isNull(6)) null else c.getString(6),
    )

    /** The progress on every step that has any, by its ref (`<plan id>/<step key>`). */
    fun stepStates(ctx: Context): Map<String, StepState> {
        val out = HashMap<String, StepState>()
        db(ctx).rawQuery(StoreSql.STEPS_ALL, null).use { c -> while (c.moveToNext()) readStep(c).let { out[it.ref] = it } }
        return out
    }

    /** The latest entry, idle included: what the step rules go by. */
    fun latestEntry(ctx: Context): Entry? = latest(ctx)

    /** Writes steps changed here; each goes to the hub with the next sync. */
    private fun writeSteps(ctx: Context, steps: List<StepState>) {
        if (steps.isEmpty()) return
        tx(ctx) { d ->
            steps.forEach { s ->
                val gid = HubRecords.stepId(s.plan, s.step)
                d.execSQL(StoreSql.STEP_ADD, arrayOf<Any>(gid, s.plan, s.step))
                d.compileStatement(StoreSql.STEP_SET).use { st ->
                    st.bindAll(s.status, s.started, s.ended, s.entryId, s.entryGid, gid)
                    st.executeUpdateDelete()
                }
            }
        }
        planDaysChanged(ctx, steps.map { it.ref })
        HubSync.changed(ctx)
    }

    /** After a switch: the step being done is paused, unless what's on now is its own entry. */
    private fun pauseSteps(ctx: Context) = writeSteps(ctx, PlanSteps.pauses(stepStates(ctx), latest(ctx)?.plan))

    /** The "Doing it" that made [cur] less than a minute ago, if a tap now would be putting it right. */
    private fun freshStepStart(ctx: Context, cur: Entry?, now: Long): PlanSteps.Undo? {
        if (cur?.plan == null) return null
        return Prefs.planUndo(ctx)?.takeIf { it.did == PlanSteps.Tap.DO && it.entryId == cur.id && PlanSteps.undoLive(it, cur, now) }
    }

    private fun putBackSteps(ctx: Context, u: PlanSteps.Undo) = writeSteps(ctx, PlanSteps.undone(u, stepStates(ctx)))

    /**
     * Doing it: a new entry with the step's title, on the best activity ([PlanSteps.activity]), with
     * Mom when the step has the mom lane ([PlanSteps.momLink]) and the last place (the check-in after a
     * switch has nothing else to ask). The step before it is finished, any other is paused. False
     * when nothing changed (it's on already, or the plan is gone).
     */
    fun startStep(ctx: Context, ref: String, now: Long = System.currentTimeMillis()): Boolean = beginStep(ctx, ref, now, now, follow = false)

    /**
     * Another device marked [ref] doing and asked to be followed ([PlanFollow]): its entry starts at
     * [at] as Doing it would make it, ending what's on, and the step goes back out with it. No undo:
     * the tap wasn't made here.
     */
    fun followStart(ctx: Context, ref: String, at: Long, now: Long = System.currentTimeMillis()): Boolean = beginStep(ctx, ref, at, now, follow = true)

    /** Another device marked [ref] done or skipped and asked to be followed: its entry, if it's what's on, ends at [at], as Done does. */
    fun followEnd(ctx: Context, ref: String, at: Long): Boolean {
        val did = tx(ctx) {
            val cur = latest(ctx)
            if (cur == null || cur.plan != ref || cur.activityId == IDLE) return@tx false
            insert(ctx, IDLE, maxOf(at, cur.start))
            true
        }
        if (did) {
            lastTapAct = -1L
            Prefs.setPlanUndo(ctx, null)
        }
        return did
    }

    private fun beginStep(ctx: Context, ref: String, at: Long, now: Long, follow: Boolean): Boolean {
        var undo: PlanSteps.Undo? = null
        var putRight = false
        val done = tx(ctx) {
            val plans = livePlans(ctx, now)
            val (_, step) = PlanSteps.find(plans, ref) ?: return@tx false
            var cur = latest(ctx)
            // "Next" by mistake, then the step before again: the mistake goes, and that one runs on.
            val mistake = if (follow) null else freshStepStart(ctx, cur, now)
            if (mistake != null && cur != null && mistake.ref != ref && mistake.changes.any { it.before != null && it.after.ref == ref } && !latestHoldsMoments(ctx, cur)) {
                putBackSteps(ctx, mistake)
                deleteEntry(ctx, cur.id)
                cur = latest(ctx)
                putRight = true
            }
            val states = stepStates(ctx)
            if (cur != null && cur.plan == ref && states[ref]?.status == StepStatus.DOING) return@tx putRight
            val acts = allActs(ctx)
            val byTitle = FreeWrite.category(step.title, acts, FreeWrite.lastActivityFor(step.title, titleUses(ctx)), Prefs.calRules(ctx), NO_OTHER)
                .takeIf { it != NO_OTHER }
            val act = PlanSteps.activity(step, acts, byTitle) ?: otherActivity(ctx)
            val id = insert(ctx, act, at, LogRules.contextForNew(act, lastContext(ctx)), step.title, plan = ref)
            val aliases = vaultAliases(ctx)
            val all = allLinks(ctx)
            val mom = PlanSteps.momLink(step, all.map { LinkEntry(it.id, it.title, it.kind, aliases[it.id].orEmpty(), it.uses, it.archived, it.pinned) })
            val flow = Prefs.flowSettings(ctx)
            val place = if (!flow.where || !flow.keepDefaults) null else CheckInFlow.defaultPlace(
                null, lastPlaceBefore(ctx, Entry(id, act, at)), all.filter { it.kind == LinkKind.PLACE && !it.archived }.map { it.id }.toSet(),
            )
            val links = setOfNotNull(mom, place)
            writeLinks(ctx, id, links)
            val wrote = PlanSteps.start(plans, states, ref, at)
                .map { if (it.ref == ref) it.copy(entryId = id, entryGid = null, started = if (follow) at else it.started) else it }
            writeSteps(ctx, wrote)
            // Starting a later step finishes the one before: Mom's shower or walk among them can be ticked.
            offerTick(ctx, plans, wrote.map { PlanSteps.Change(states[it.ref], it) }, now)
            undo = if (follow) null else PlanSteps.Undo(PlanSteps.Tap.DO, ref, now, id, links, wrote.map { PlanSteps.Change(states[it.ref], it) })
            true
        }
        lastTapAct = -1L
        if (done) Prefs.setPlanUndo(ctx, undo)
        return done
    }

    /** Done or [skip]: the step ends; when its own entry is what's on, nothing is on after it. */
    fun finishStep(ctx: Context, ref: String, skip: Boolean, now: Long = System.currentTimeMillis()): Boolean {
        var undo: PlanSteps.Undo? = null
        tx(ctx) {
            val plans = livePlans(ctx, now)
            val states = stepStates(ctx)
            val wrote = (if (skip) PlanSteps.skip(plans, states, ref, now) else PlanSteps.done(plans, states, ref, now)) ?: return@tx
            writeSteps(ctx, listOf(wrote))
            val cur = latest(ctx)
            val idle = if (cur != null && cur.plan == ref && cur.activityId != IDLE) insert(ctx, IDLE, now) else null
            undo = PlanSteps.Undo(if (skip) PlanSteps.Tap.SKIP else PlanSteps.Tap.DONE, ref, now, idle, emptySet(), listOf(PlanSteps.Change(states[ref], wrote)))
            offerTick(ctx, plans, listOf(PlanSteps.Change(states[ref], wrote)), now)
        }
        lastTapAct = -1L
        val u = undo ?: return false
        Prefs.setPlanUndo(ctx, u)
        return true
    }

    /**
     * Mom's shower or walk among [changes] finished just now ([MommaTick.from]): offered for a few
     * minutes. Only this phone's prefs; nothing about her goes to the hub beyond the plan's own step.
     */
    fun offerTick(ctx: Context, plans: List<Plan>, changes: List<PlanSteps.Change>, now: Long) {
        MommaTick.from(plans, changes, now)?.let { Prefs.setMommaTick(ctx, it) }
    }

    /** Takes the last tap on a step back: every step it changed is as it was, and the entry it made is gone. */
    fun undoStep(ctx: Context, now: Long = System.currentTimeMillis()): Boolean {
        val u = Prefs.planUndo(ctx) ?: return false
        val did = tx(ctx) {
            if (!PlanSteps.undoLive(u, latest(ctx), now)) return@tx false
            Prefs.setMommaTick(ctx, MommaTick.afterUndo(Prefs.mommaTick(ctx), PlanSteps.undone(u, stepStates(ctx))))
            putBackSteps(ctx, u)
            // Anything put on that entry meanwhile goes on the one that covers its time.
            u.entryId?.let { deleteEntry(ctx, it) }
            true
        }
        Prefs.setPlanUndo(ctx, null)
        lastTapAct = -1L
        return did
    }

    /** The recap's Done and Skipped, for a step of a day gone by ([plan] may be stale): at the step's own end. Null: marked already. */
    fun markStep(ctx: Context, plan: Plan, ref: String, skip: Boolean, now: Long = System.currentTimeMillis()): PlanSteps.Change? = tx(ctx) {
        val states = stepStates(ctx)
        val at = minOf(now, PlanSteps.find(listOf(plan), ref)?.second?.end ?: now)
        val wrote = (if (skip) PlanSteps.skip(listOf(plan), states, ref, at) else PlanSteps.done(listOf(plan), states, ref, at)) ?: return@tx null
        writeSteps(ctx, listOf(wrote))
        val c = PlanSteps.Change(states[ref], wrote)
        offerTick(ctx, listOf(plan), listOf(c), now)
        c
    }

    /** Undoes [markStep], unless the step changed since. */
    fun unmarkStep(ctx: Context, c: PlanSteps.Change): Boolean = tx(ctx) {
        val back = PlanSteps.undone(PlanSteps.Undo(PlanSteps.Tap.DONE, c.after.ref, 0L, null, emptySet(), listOf(c)), stepStates(ctx))
        Prefs.setMommaTick(ctx, MommaTick.afterUndo(Prefs.mommaTick(ctx), back))
        writeSteps(ctx, back)
        back.isNotEmpty()
    }

    // The sync's side.

    /** The version this phone has of a plan or step: (v, dev), and for a step whether a change of ours still has to go out. */
    fun planVersion(ctx: Context, gid: String): Pair<Long, String>? =
        db(ctx).rawQuery(StoreSql.PLAN_VERSION, args(gid)).use { c -> if (c.moveToFirst()) c.getLong(0) to c.getString(1) else null }

    fun stepVersion(ctx: Context, gid: String): Triple<Long, String, Boolean>? =
        db(ctx).rawQuery(StoreSql.STEP_VERSION, args(gid)).use { c -> if (c.moveToFirst()) Triple(c.getLong(0), c.getString(1), c.getInt(2) > 0) else null }

    /** A plan as it came in; [plan] null for a deleted (or unreadable) one, which is only remembered. */
    fun hubPutPlan(ctx: Context, gid: String, rec: Map<String, Any?>, plan: Plan?, v: Long, dev: String) {
        // The days of its steps before and after: a re-timed or deleted plan changes those notes.
        HubRecords.planOf(gid)?.let { id -> planDaysChanged(ctx, emptyList(), listOf(id), listOfNotNull(plan)) }
        val json = if (plan == null) "" else HubJson.write(rec.filterKeys { it != "seq" })
        db(ctx).execSQL(StoreSql.PLAN_PUT, arrayOf<Any>(gid, json, if (plan?.active == true) 1 else 0, plan?.deadline ?: 0L, v, dev, System.currentTimeMillis()))
    }

    fun hubPutStep(ctx: Context, s: StepState, v: Long, dev: String) {
        db(ctx).compileStatement(StoreSql.STEP_TAKE).use { st ->
            st.bindAll(HubRecords.stepId(s.plan, s.step), s.plan, s.step, s.status, s.started, s.ended, s.entryId, s.entryGid, v, dev)
            st.executeInsert()
        }
        planDaysChanged(ctx, listOf(s.ref))
    }

    /** A change of ours waits while version [v] came in: it goes out past that one. */
    fun stepPast(ctx: Context, gid: String, v: Long) = db(ctx).execSQL(StoreSql.STEP_PAST, arrayOf<Any>(v, gid))

    /** A step to send: its change counter ([gen]; below 0 when it's only sent again) and the version it had. */
    class StepOut(val gid: String, val state: StepState, val gen: Int, val had: Long)

    fun stepsToSend(ctx: Context): List<StepOut> {
        val out = ArrayList<StepOut>()
        db(ctx).rawQuery(StoreSql.STEPS_DIRTY, null).use { c -> while (c.moveToNext()) out.add(StepOut(c.getString(9), readStep(c), c.getInt(7), c.getLong(8))) }
        return out
    }

    /** It went out as version [v]; a tap made meanwhile still has to. */
    fun stepSent(ctx: Context, gid: String, gen: Int, v: Long, dev: String) =
        db(ctx).execSQL(StoreSql.STEP_SENT, arrayOf<Any>(v, dev, gen, gid))

    /** The hub's re-read fills in the step an entry was made for (an older build left it out). Nothing else about it changed. */
    fun hubFillEntryPlan(ctx: Context, id: Long, plan: String) {
        db(ctx).update("entry", ContentValues().apply { put("plan", plan) }, "id=? AND plan IS NULL", args(id))
    }

    // --- Ranking people and places by his daily notes (the rules are in core/Mentions.kt) ---

    /** The dated notes read so far: doc id to (name, modified). */
    fun dayNoteCache(ctx: Context): Map<String, Pair<String, Long>> {
        val out = HashMap<String, Pair<String, Long>>()
        db(ctx).rawQuery(StoreSql.DAY_NOTES, null).use { c ->
            while (c.moveToNext()) out[c.getString(0)] = c.getString(1) to c.getLong(2)
        }
        return out
    }

    fun dayNoteCount(ctx: Context): Int =
        db(ctx).rawQuery(StoreSql.DAY_NOTE_COUNT, null).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

    /** One dated note as read: its file, its diary day and what it mentions. */
    class DayNoteRead(val docId: String, val name: String, val modified: Long, val day: Long, val mentions: Map<String, Mentions.NoteMention>)

    /** Replaces the mentions of the notes [read] and drops those of the notes [gone], in chunks. */
    fun applyDayNotes(ctx: Context, read: List<DayNoteRead>, gone: Collection<String>) {
        read.chunked(VAULT_CHUNK).forEach { chunk ->
            tx(ctx) { d ->
                chunk.forEach { n ->
                    d.execSQL(StoreSql.MENTIONS_OF_NOTE_CLEAR, arrayOf<Any>(n.docId))
                    n.mentions.forEach { (key, m) ->
                        d.execSQL(StoreSql.MENTION_ADD, arrayOf<Any>(n.docId, key, m.spelled, n.day, if (m.at) 1 else 0, if (m.with) 1 else 0))
                    }
                    d.execSQL(StoreSql.DAY_NOTE_UPSERT, arrayOf<Any>(n.docId, n.name, n.modified, n.day))
                }
            }
        }
        gone.chunked(VAULT_CHUNK).forEach { chunk ->
            tx(ctx) { d ->
                chunk.forEach {
                    d.execSQL(StoreSql.MENTIONS_OF_NOTE_CLEAR, arrayOf<Any>(it))
                    d.execSQL(StoreSql.DAY_NOTE_DELETE, arrayOf<Any>(it))
                }
            }
        }
    }

    /** What re-ranking did. */
    class RankResult(val ranked: Int, val created: Int, val kinded: Int)

    /**
     * Works the mention score of every link out again (it decays with time, so at each scan):
     * targets that are links (by title or alias, any case) get theirs, plus [Mentions.OPEN_BONUS]
     * when the note was opened lately ([lastOpen]); unresolved ones that clearly are people or
     * places become links marked as made by the mentions (no note: they stay plain `[[Name]]`); a
     * scan-made link of an untagged note gets its kind from the mentions, once.
     */
    fun applyRanking(ctx: Context, now: Long, lastOpen: Set<String>): RankResult {
        val d = db(ctx)
        val rows = ArrayList<Mentions.Row>()
        d.rawQuery(StoreSql.MENTIONS_ALL, null).use { c ->
            while (c.moveToNext()) rows.add(Mentions.Row(c.getString(0), c.getString(1), c.getString(2), c.getLong(3), c.getInt(4) != 0, c.getInt(5) != 0))
        }
        val targets = Mentions.targets(rows, now)
        val links = allLinks(ctx)
        val sources = HashMap<Long, String>()
        d.rawQuery(StoreSql.LINK_SOURCES, null).use { c -> while (c.moveToNext()) sources[c.getLong(0)] = c.getString(1) }
        val noteKind = HashMap<Long, String>()
        vaultCache(ctx).values.forEach { r -> r.linkId?.let { noteKind[it] = r.kind } }
        val aliases = vaultAliases(ctx)
        val index = LinkIndex(links.map { LinkEntry(it.id, it.title, it.kind, aliases[it.id].orEmpty(), it.uses, it.archived, it.pinned) })
        val allKinds = setOf(LinkKind.PERSON, LinkKind.PLACE, LinkKind.CONTEXT, LinkKind.OTHER)
        val score = HashMap<Long, Double>()
        var created = 0
        var kinded = 0
        var pos = nextPos(ctx, "link")
        tx(ctx) { tdb ->
            targets.values.forEach { t ->
                val bonus = if (t.key in lastOpen) Mentions.OPEN_BONUS else 0.0
                val link = index.resolve(t.title, allKinds)
                if (link != null) {
                    score[link.id] = (score[link.id] ?: 0.0) + t.score + bonus
                    // 21H: a note, but untagged. Its mentions say place.
                    if (link.kind == LinkKind.OTHER && sources[link.id] == "vault" && noteKind[link.id] != LinkKind.PERSON &&
                        noteKind[link.id] != LinkKind.PLACE) {
                        Mentions.promote(t)?.let { k ->
                            tdb.update("link", ContentValues().apply { put("kind", k) }, "id=?", args(link.id))
                            tdb.execSQL(StoreSql.LINK_KIND_FROM_MENTIONS, arrayOf<Any>(link.id))
                            kinded++
                        }
                    }
                    return@forEach
                }
                val kind = Mentions.promote(t) ?: return@forEach
                val id = tdb.insertOrThrow("link", null, ContentValues().apply {
                    put("title", t.title)
                    put("kind", kind)
                    put("emoji", "")
                    put("pos", pos++)
                    put("pinned", 0)
                    put("archived", 0)
                })
                tdb.execSQL(StoreSql.LINK_SOURCE_MENTIONS, arrayOf<Any>(id))
                score[id] = t.score + bonus
                created++
            }
            // A recently opened note that no daily note mentions still gets its bonus.
            lastOpen.filter { it !in targets }.forEach { k ->
                index.resolve(k, allKinds)?.let { score[it.id] = (score[it.id] ?: 0.0) + Mentions.OPEN_BONUS }
            }
            tdb.execSQL(StoreSql.VAULT_RANK_CLEAR)
            score.forEach { (id, v) -> tdb.execSQL(StoreSql.VAULT_RANK_SET, arrayOf<Any>(id, v)) }
        }
        if (kinded > 0) markWrittenDirty(ctx)
        return RankResult(score.size, created, kinded)
    }

    /** How many vault notes each link follows; above 1 is "2 notes named 21H". */
    fun notesPerLink(ctx: Context): Map<Long, Int> {
        val out = HashMap<Long, Int>()
        db(ctx).rawQuery(StoreSql.NOTES_PER_LINK, null).use { c -> while (c.moveToNext()) out[c.getLong(0)] = c.getInt(1) }
        return out
    }

    /**
     * People and places the mentions pass made with no note, that now have one (the vault is read
     * in all its folders): relabelled, or merged into the note's link ([LinkMerge.plan]). Every
     * entry keeps its people, places and context. Returns how many were merged.
     */
    fun mergeMentionLinks(ctx: Context): Int {
        val links = allLinks(ctx)
        val sources = linkSources(ctx)
        if (sources.values.none { it == "mentions" }) return 0
        val noted = HashSet<Long>()
        vaultCache(ctx).values.forEach { r -> r.linkId?.let { noted.add(it) } }
        noted.addAll(boundNotes(ctx).keys)
        val aliases = vaultAliases(ctx)
        val steps = LinkMerge.plan(links.map {
            LinkMerge.Cand(it.id, it.title, it.kind, it.uses, sources[it.id] == "mentions", it.id in noted, aliases[it.id].orEmpty(), it.archived)
        })
        var merged = 0
        tx(ctx) { d ->
            steps.forEach { st ->
                when (st) {
                    is LinkMerge.Step.Relabel -> d.execSQL(StoreSql.LINK_SOURCE_TO_VAULT, arrayOf<Any>(st.id))
                    is LinkMerge.Step.Merge -> {
                        mergeLinkRows(d, st.keep, st.drop)
                        // The kept one is a note's link now, whichever it was.
                        d.execSQL(StoreSql.LINK_SOURCE_TO_VAULT, arrayOf<Any>(st.keep))
                        merged++
                    }
                }
            }
        }
        if (merged > 0) markWrittenDirty(ctx)
        return merged
    }

    /**
     * A scan-made link of an untagged note (21H at the root) that also has a tagged note of the same
     * name (`_jonoco/Fam/21H.md`) takes the tagged one's kind: the typed note is the one it follows.
     */
    fun adoptNoteKinds(ctx: Context): Int {
        val sources = linkSources(ctx)
        val byLink = HashMap<Long, MutableSet<String>>()
        vaultCache(ctx).values.forEach { r -> r.linkId?.let { byLink.getOrPut(it) { HashSet() }.add(r.kind) } }
        var n = 0
        tx(ctx) { d ->
            allLinks(ctx).filter { it.kind == LinkKind.OTHER && sources[it.id] == "vault" }.forEach { l ->
                val kinds = byLink[l.id].orEmpty() - LinkKind.OTHER
                val k = listOf(LinkKind.PERSON, LinkKind.PLACE, LinkKind.CONTEXT).firstOrNull { it in kinds } ?: return@forEach
                d.update("link", ContentValues().apply { put("kind", k) }, "id=?", args(l.id))
                n++
            }
        }
        if (n > 0) markWrittenDirty(ctx)
        return n
    }

    /** Moves every use of [drop] to [keep] and removes [drop]. */
    private fun mergeLinkRows(d: SQLiteDatabase, keep: Long, drop: Long) {
        val kd = arrayOf<Any>(keep, drop)
        val dd = arrayOf<Any>(drop)
        d.execSQL(StoreSql.MERGE_ENTRY_LINKS, kd)
        d.execSQL(StoreSql.MERGE_ENTRY_LINKS_LEFT, dd)
        d.execSQL(StoreSql.MERGE_CONTEXTS, kd)
        d.execSQL(StoreSql.MERGE_MOMENT_REFS, kd)
        d.execSQL(StoreSql.MERGE_MOMENT_REFS_LEFT, dd)
        d.execSQL(StoreSql.MERGE_VAULT_NOTES, kd)
        d.execSQL(StoreSql.MERGE_LINK_NOTE, kd)
        d.execSQL(StoreSql.MERGE_LINK_NOTE_LEFT, dd)
        d.execSQL(StoreSql.MERGE_SOURCE_LEFT, dd)
        d.execSQL(StoreSql.MERGE_RANK_LEFT, dd)
        d.execSQL(StoreSql.MERGE_LINK_DELETE, dd)
    }

    /** Where each link came from: "vault", "vault-kind", "mentions"; links you made aren't in it. */
    fun linkSources(ctx: Context): Map<Long, String> {
        val out = HashMap<Long, String>()
        db(ctx).rawQuery(StoreSql.LINK_SOURCES, null).use { c -> while (c.moveToNext()) out[c.getLong(0)] = c.getString(1) }
        return out
    }

    /** The vault's mention score per link (empty until the first scan with mentions). */
    fun vaultRanks(ctx: Context): Map<Long, Double> {
        val out = HashMap<Long, Double>()
        db(ctx).rawQuery(StoreSql.VAULT_RANKS, null).use { c -> while (c.moveToNext()) out[c.getLong(0)] = c.getDouble(1) }
        return out
    }

    /**
     * The one ranking for every people and places list: Now use (recency-weighted, ×3) plus the
     * vault's mentions. [except]: an entry whose links don't count (the check-in flow's own).
     */
    fun linkRanks(ctx: Context, now: Long = System.currentTimeMillis(), except: Long = -1L): Map<Long, Double> =
        Mentions.combined(CheckInFlow.scores(linkUses(ctx, now - CheckInFlow.HISTORY_MS, except), now), vaultRanks(ctx))

    /** [items] best first by [linkRanks], then by name. */
    fun rankLinks(ctx: Context, items: List<Link>, ranks: Map<Long, Double> = linkRanks(ctx)): List<Link> =
        Mentions.ranked(items, ranks, { it.id }, { it.title })

    // --- The check-in flow's reads (the rules are in core/CheckInFlow.kt) ---

    /** The place of the latest entry before [e] that has one. */
    fun lastPlaceBefore(ctx: Context, e: Entry): Long? =
        contextQuery(ctx, StoreSql.LAST_PLACE_BEFORE, args(e.start, e.start, e.id))

    /** The last non-idle entry before [e]. */
    fun previousEntry(ctx: Context, e: Entry): Long? = contextQuery(ctx, StoreSql.PREV_NON_IDLE, args(e.start, e.start, e.id))

    /** The people on the last non-idle entry before [e], in your order of links. */
    fun previousPeople(ctx: Context, e: Entry): List<Long> {
        val prev = previousEntry(ctx, e) ?: return emptyList()
        val people = allLinks(ctx).filter { it.kind == LinkKind.PERSON }
        val on = linksFor(ctx, listOf(prev))[prev] ?: emptySet()
        return people.filter { it.id in on }.map { it.id }
    }

    /** The place and people the flow would carry over to [e] by itself. */
    private fun inheritedLinks(ctx: Context, e: Entry): Set<Long> {
        if (e.links.isEmpty()) return emptySet()
        return (listOfNotNull(lastPlaceBefore(ctx, e)) + previousPeople(ctx, e)).toSet()
    }

    /** Link uses since [since], leaving out entry [except] (the one the flow is about). */
    fun linkUses(ctx: Context, since: Long, except: Long): List<CheckInFlow.Use> {
        val out = ArrayList<CheckInFlow.Use>()
        db(ctx).rawQuery(StoreSql.LINK_USES_SINCE, args(since, except)).use { c ->
            while (c.moveToNext()) out.add(CheckInFlow.Use(c.getLong(0), c.getLong(1)))
        }
        return out
    }

    private fun contextQuery(ctx: Context, sql: String, a: Array<String>?): Long? =
        db(ctx).rawQuery(sql, a).use { c -> if (c.moveToFirst()) c.longOrNull(0) else null }

    /** The context a new entry picks up: that of the last non-idle entry. */
    private fun lastContext(ctx: Context): Long? = contextQuery(ctx, StoreSql.LAST_CONTEXT, null)

    /** The context of the last non-idle entry before [e] (what a new entry there would pick up). */
    fun contextBeforeEntry(ctx: Context, e: Entry): Long? = contextBefore(ctx, e)

    private fun contextBefore(ctx: Context, e: Entry): Long? =
        contextQuery(ctx, StoreSql.CONTEXT_BEFORE, args(e.start, e.start, e.id))

    private fun moveBack(ctx: Context, cur: Entry, byMs: Long) {
        val prev = before(ctx, cur)
        val floor = if (prev != null) prev.start + 60_000L else 0L
        val start = maxOf(cur.start - byMs, floor)
        if (start < cur.start) setStart(ctx, cur.id, start)
    }

    // --- Moving the current start (the rules are in core/StartShift.kt) ---

    /** The current entry and the one before it (idle counts), or null when nothing is on. */
    fun currentAndBefore(ctx: Context): Pair<Entry, Entry?>? {
        val cur = current(ctx) ?: return null
        return cur to before(ctx, cur)
    }

    /** What moving the current start by [minutes] would do (nothing is changed). */
    fun previewShift(ctx: Context, minutes: Int, now: Long = System.currentTimeMillis()): StartShift.Shift? =
        currentAndBefore(ctx)?.let { (cur, prev) -> StartShift.by(cur, prev, minutes, now) }

    /** What moving the current start to [target] would do (nothing is changed). */
    fun previewShiftTo(ctx: Context, target: Long, now: Long = System.currentTimeMillis()): StartShift.Shift? =
        currentAndBefore(ctx)?.let { (cur, prev) -> StartShift.to(cur, prev, target, now) }

    /**
     * Applies [s] if the current entry is still the one it was worked out for, with the same start.
     * The entry before is never touched (its end is this start); moments keep their times. Every
     * diary day between the old and new start is marked dirty for all exports. Returns whether it applied.
     */
    fun applyShift(ctx: Context, s: StartShift.Shift): Boolean {
        val cur = current(ctx) ?: return false
        if (cur.id != s.entryId || cur.start != s.oldStart || !s.changed) return false
        setStart(ctx, cur.id, s.newStart)
        val d = db(ctx)
        StartShift.daysTouched(s.oldStart, s.newStart).forEach { markDay(d, it) }
        exportersChanged(ctx)
        lastTapAct = -1L
        return true
    }

    /** Puts the start back where an adjustment found it, if that adjustment is still the last change. */
    fun undoShift(ctx: Context, u: StartShift.Undo, now: Long = System.currentTimeMillis()): Boolean {
        val cur = current(ctx)
        if (!StartShift.undoLive(u, cur, now) || cur == null) return false
        val prev = before(ctx, cur)
        // The same rules: the old start was valid, but don't trust it blindly.
        val back = StartShift.to(cur, prev, u.oldStart, now)
        if (!back.changed) return false
        setStart(ctx, cur.id, back.newStart)
        val d = db(ctx)
        StartShift.daysTouched(u.newStart, back.newStart).forEach { markDay(d, it) }
        exportersChanged(ctx)
        return true
    }

    private fun setStart(ctx: Context, id: Long, start: Long) {
        val old = startOf(ctx, id)
        val v = ContentValues().apply { put("start_ms", start) }
        db(ctx).update("entry", v, "id=?", args(id))
        if (old != null) dirtyAround(ctx, old)
        dirtyAround(ctx, start)
    }

    /**
     * A chip on the widget: mark or unmark a person for what you're doing now. A place replaces
     * any other place, since you're in one place at a time.
     */
    fun toggleLink(ctx: Context, linkId: Long) {
        val cur = current(ctx) ?: return
        val link = allLinks(ctx).firstOrNull { it.id == linkId } ?: return
        if (link.kind == LinkKind.CONTEXT) {
            setContext(ctx, cur.id, if (cur.contextId == linkId) null else linkId)
            return
        }
        if (link.kind == LinkKind.PLACE) {
            setPlace(ctx, cur.id, if (linkId in cur.links) null else linkId)
            return
        }
        val d = db(ctx)
        if (linkId in cur.links) {
            d.delete("entry_link", "entry_id=? AND link_id=?", args(cur.id, linkId))
        } else {
            d.insertWithOnConflict("entry_link", null, ContentValues().apply {
                put("entry_id", cur.id)
                put("link_id", linkId)
            }, SQLiteDatabase.CONFLICT_IGNORE)
        }
        dirtyAround(ctx, cur.start)
    }

    /** Sets where an entry happened: [placeId], or nowhere when null. */
    fun setPlace(ctx: Context, entryId: Long, placeId: Long?) {
        tx(ctx) { d ->
            d.execSQL(
                "DELETE FROM entry_link WHERE entry_id = ? AND link_id IN (SELECT id FROM link WHERE kind = ?)",
                arrayOf<Any>(entryId, LinkKind.PLACE),
            )
            if (placeId != null) {
                d.insertWithOnConflict("entry_link", null, ContentValues().apply {
                    put("entry_id", entryId)
                    put("link_id", placeId)
                }, SQLiteDatabase.CONFLICT_IGNORE)
            }
        }
        startOf(ctx, entryId)?.let { dirtyAround(ctx, it) }
    }

    /** Sets who an entry was with: exactly [people] (person links); places and other links stay. */
    fun setPeople(ctx: Context, entryId: Long, people: Set<Long>) {
        tx(ctx) { d ->
            d.execSQL(
                "DELETE FROM entry_link WHERE entry_id = ? AND link_id IN (SELECT id FROM link WHERE kind = ?)",
                arrayOf<Any>(entryId, LinkKind.PERSON),
            )
            people.forEach { p ->
                d.insertWithOnConflict("entry_link", null, ContentValues().apply {
                    put("entry_id", entryId)
                    put("link_id", p)
                }, SQLiteDatabase.CONFLICT_IGNORE)
            }
        }
        startOf(ctx, entryId)?.let { dirtyAround(ctx, it) }
    }

    fun setContext(ctx: Context, entryId: Long, contextId: Long?) {
        val v = ContentValues().apply { if (contextId != null) put("context_id", contextId) else putNull("context_id") }
        db(ctx).update("entry", v, "id=?", args(entryId))
        startOf(ctx, entryId)?.let { dirtyAround(ctx, it) }
    }

    /** Which one it is ("Game": which game), nothing else about the entry. Blank: just its activity again. */
    fun setTitle(ctx: Context, entryId: Long, title: String?) {
        val t = FreeWrite.clean(title)
        val v = ContentValues().apply { if (t != null) put("title", t) else putNull("title") }
        db(ctx).update("entry", v, "id=?", args(entryId))
        startOf(ctx, entryId)?.let { dirtyAround(ctx, it) }
    }

    /** Returns the new entry's id. */
    fun addEntry(ctx: Context, activityId: Long, start: Long, links: Set<Long>, contextId: Long?, title: String? = null, extras: Set<Long> = emptySet()): Long =
        tx(ctx) {
            val id = insert(ctx, activityId, start, contextId, title)
            writeLinks(ctx, id, links)
            writeExtras(ctx, id, extras - activityId)
            id
        }

    /** [title] null or blank makes it a plain entry of its activity again. Marks every export dirty, like any edit. */
    fun updateEntry(
        ctx: Context, id: Long, activityId: Long, start: Long, links: Set<Long>, contextId: Long?, title: String? = null,
        extras: Set<Long>? = null,
    ) {
        tx(ctx) { d ->
            val old = startOf(ctx, id)
            val t = FreeWrite.clean(title)
            val v = ContentValues().apply {
                put("activity_id", activityId)
                put("start_ms", start)
                if (contextId != null) put("context_id", contextId) else putNull("context_id")
                if (t != null) put("title", t) else putNull("title")
            }
            d.update("entry", v, "id=?", args(id))
            writeLinks(ctx, id, links)
            // null leaves them; the primary is never also an extra.
            val ex = extras ?: (extrasFor(ctx, listOf(id))[id] ?: emptySet())
            writeExtras(ctx, id, ex - activityId)
            // Both the old place in the day and the new one: a move across days marks both.
            if (old != null) dirtyAround(ctx, old)
            dirtyAround(ctx, start)
        }
    }

    private fun writeLinks(ctx: Context, entryId: Long, links: Set<Long>) {
        val d = db(ctx)
        d.delete("entry_link", "entry_id=?", args(entryId))
        links.forEach { l ->
            d.insertOrThrow("entry_link", null, ContentValues().apply {
                put("entry_id", entryId)
                put("link_id", l)
            })
        }
    }

    /**
     * Deletes the entry only, never what's on it: its notes, feelings and readings keep their time
     * and words and go on the entry that now covers that time (or become loose while idle). Every
     * path that drops an entry (undo, a mistaken switch, the timeline, the recap's fill and undo, a
     * deletion from the hub) comes through here; only [deleteMoment] removes a moment.
     */
    fun deleteEntry(ctx: Context, id: Long) {
        tx(ctx) { d ->
            val old = startOf(ctx, id)
            val wasIdle = d.rawQuery("SELECT activity_id FROM entry WHERE id = ?", args(id)).use { c -> c.moveToFirst() && c.getLong(0) == IDLE }
            val times = d.rawQuery(StoreSql.MOMENT_TIMES_OF_ENTRY, args(id)).use { c ->
                val out = ArrayList<Long>()
                while (c.moveToNext()) out.add(c.getLong(0))
                out
            }
            d.execSQL(StoreSql.DELETE_ENTRY_LINKS, arrayOf<Any>(id))
            d.execSQL(StoreSql.DELETE_ENTRY_EXTRAS, arrayOf<Any>(id))
            d.execSQL(StoreSql.DELETE_ENTRY, arrayOf<Any>(id))
            d.execSQL(StoreSql.REATTACH_MOMENTS, arrayOf<Any>(id))
            if (wasIdle && old != null) {
                // An idle stretch's loose notes go on what covers their time now.
                val next = d.rawQuery(StoreSql.NEXT_ENTRY_START, args(old)).use { c -> if (c.moveToFirst()) c.longOrNull(0) else null }
                d.execSQL(StoreSql.REATTACH_LOOSE_IN_SPAN, arrayOf<Any>(old, next ?: Long.MAX_VALUE))
            }
            if (old != null) dirtyAround(ctx, old)
            // Each moved moment's day too (one before the entry's start can be on an earlier day).
            times.map { DiaryDay.start(it) }.distinct().forEach { markDay(d, it) }
            if (times.isNotEmpty()) exportersChanged(ctx)
        }
    }

    private fun startOf(ctx: Context, entryId: Long): Long? =
        db(ctx).rawQuery("SELECT start_ms FROM entry WHERE id = ?", args(entryId)).use { c ->
            if (c.moveToFirst()) c.getLong(0) else null
        }

    /** Each entry's extra activities ("Eat + Family"), in chunks so a long history stays within SQLite's limits. */
    private fun extrasFor(ctx: Context, ids: List<Long>): Map<Long, Set<Long>> {
        if (ids.isEmpty()) return emptyMap()
        val out = HashMap<Long, MutableSet<Long>>()
        ids.chunked(500).forEach { chunk ->
            db(ctx).rawQuery(StoreSql.EXTRAS_FOR + "(" + chunk.joinToString(",") + ")", null).use { c ->
                while (c.moveToNext()) out.getOrPut(c.getLong(0)) { HashSet() }.add(c.getLong(1))
            }
        }
        return out
    }

    /**
     * Add mode in the panel: [act] on or off as an extra of entry [entryId] ([Together.toggle]; the
     * primary stays). Marks the day dirty for every export.
     */
    fun toggleExtra(ctx: Context, entryId: Long, act: Long) {
        val e = (latest(ctx)?.takeIf { it.id == entryId }) ?: return
        val next = Together.toggle(e, act)
        if (next == e.extras) return
        setExtras(ctx, entryId, next)
    }

    /** Sets entry [entryId]'s extras to exactly [extras] (its primary is never one). */
    fun setExtras(ctx: Context, entryId: Long, extras: Set<Long>) {
        val primary = db(ctx).rawQuery("SELECT activity_id FROM entry WHERE id = ?", args(entryId)).use { c ->
            if (c.moveToFirst()) c.getLong(0) else null
        } ?: return
        tx(ctx) { writeExtras(ctx, entryId, extras - primary) }
        startOf(ctx, entryId)?.let { dirtyAround(ctx, it) }
    }

    private fun writeExtras(ctx: Context, entryId: Long, extras: Set<Long>) {
        val d = db(ctx)
        d.execSQL(StoreSql.DELETE_ENTRY_EXTRAS, arrayOf<Any>(entryId))
        extras.filter { it != IDLE }.forEach { d.execSQL(StoreSql.EXTRA_ADD, arrayOf<Any>(entryId, it)) }
    }

    private fun linksFor(ctx: Context, ids: List<Long>): Map<Long, Set<Long>> {
        if (ids.isEmpty()) return emptyMap()
        val out = HashMap<Long, MutableSet<Long>>()
        db(ctx).rawQuery(
            "SELECT entry_id, link_id FROM entry_link WHERE entry_id IN (${ids.joinToString(",")})",
            null,
        ).use { c ->
            while (c.moveToNext()) out.getOrPut(c.getLong(0)) { HashSet() }.add(c.getLong(1))
        }
        return out
    }

    /**
     * The entries behind [spans] for [from, to): the one running at [from], then every one that starts
     * before [to], oldest first, with links and extras. Idle ones are kept (the recap needs them).
     */
    fun dayEntries(ctx: Context, from: Long, to: Long): List<Entry> {
        val rows = ArrayList<Entry>()
        db(ctx).rawQuery(
            "SELECT $ENTRY_COLS FROM entry " +
                "WHERE start_ms >= (SELECT COALESCE(MAX(start_ms), 0) FROM entry WHERE start_ms <= ?) " +
                "AND start_ms < ? ORDER BY start_ms, id",
            args(from, to),
        ).use { c ->
            while (c.moveToNext()) rows.add(readEntry(c))
        }
        return withLinksAndExtras(ctx, rows)
    }

    /** Everything that happened in [from, to), oldest first. An entry runs until the next one starts. */
    fun spans(ctx: Context, from: Long, to: Long): List<Span> {
        val rows = ArrayList<Entry>()
        db(ctx).rawQuery(
            "SELECT $ENTRY_COLS FROM entry " +
                "WHERE start_ms >= (SELECT COALESCE(MAX(start_ms), 0) FROM entry WHERE start_ms <= ?) " +
                "AND start_ms < ? ORDER BY start_ms, id",
            args(from, to),
        ).use { c ->
            while (c.moveToNext()) rows.add(readEntry(c))
        }
        val links = linksFor(ctx, rows.map { it.id })
        val extras = extrasFor(ctx, rows.map { it.id })
        return LogRules.spans(rows.map { it.copy(links = links[it.id] ?: emptySet(), extras = extras[it.id] ?: emptySet()) }, from, to, System.currentTimeMillis())
    }

    // --- Moments: notes and feelings ---

    fun hasMoments(ctx: Context, entryId: Long): Boolean =
        db(ctx).rawQuery("SELECT 1 FROM moment WHERE entry_id = ? LIMIT 1", args(entryId)).use { it.moveToFirst() }

    /**
     * After an entry changed in place (the recap's undo putting an activity back to idle): each of
     * its moments goes on the entry that covers its time now (loose while idle).
     */
    fun reattachMoments(ctx: Context, entryId: Long) {
        tx(ctx) { d ->
            val times = d.rawQuery(StoreSql.MOMENT_TIMES_OF_ENTRY, args(entryId)).use { c ->
                val out = ArrayList<Long>()
                while (c.moveToNext()) out.add(c.getLong(0))
                out
            }
            d.execSQL(StoreSql.REATTACH_MOMENTS, arrayOf<Any>(entryId))
            times.map { DiaryDay.start(it) }.distinct().forEach { markDay(d, it) }
            if (times.isNotEmpty()) exportersChanged(ctx)
        }
    }

    /** The entry (not idle) running at [ts]: where a moment whose own entry is gone belongs. */
    fun coveringEntry(ctx: Context, ts: Long): Long? = entryAt(ctx, ts)

    /** A moment on the latest entry, or a loose one made since it started (an idle stretch's note). */
    private fun latestHoldsMoments(ctx: Context, latest: Entry): Boolean =
        db(ctx).rawQuery(StoreSql.LATEST_HOLDS_MOMENTS, args(latest.id, latest.start)).use { it.moveToFirst() }

    private const val MOMENT_COLS = "id, ts, kind, title, text, mood_id, entry_id, tracker_id, value, amount"

    private fun readMoments(ctx: Context, where: String, a: Array<String>): List<Moment> {
        val rows = ArrayList<Moment>()
        db(ctx).rawQuery("SELECT $MOMENT_COLS FROM moment WHERE $where ORDER BY ts, id", a).use { c ->
            while (c.moveToNext()) {
                rows.add(
                    Moment(
                        c.getLong(0), c.getLong(1), c.getString(2), c.getString(3), c.getString(4),
                        c.longOrNull(5), c.longOrNull(6),
                        trackerId = c.longOrNull(7), value = c.getString(8) ?: "", amount = if (c.isNull(9)) null else c.getDouble(9),
                    )
                )
            }
        }
        if (rows.isEmpty()) return rows
        val tags = HashMap<Long, MutableList<Long>>()
        rows.chunked(500).forEach { chunk ->
            db(ctx).rawQuery(
                "SELECT moment_id, tag_id FROM moment_tag WHERE moment_id IN (${chunk.joinToString(",") { it.id.toString() }})",
                null,
            ).use { c ->
                while (c.moveToNext()) tags.getOrPut(c.getLong(0)) { ArrayList() }.add(c.getLong(1))
            }
        }
        val refs = refsOf(ctx, rows.filter { it.isEvent || it.kind == MomentKind.TRACKER }.map { it.id })
        return rows.map { it.copy(tags = tags[it.id] ?: emptyList(), refs = refs[it.id] ?: emptyList()) }
    }

    /** What each of these moments points to, as (kind, id). */
    private fun refsOf(ctx: Context, ids: List<Long>): Map<Long, List<Pair<String, Long>>> {
        val out = HashMap<Long, MutableList<Pair<String, Long>>>()
        ids.chunked(500).forEach { chunk ->
            db(ctx).rawQuery("SELECT moment_id, kind, ref_id FROM moment_ref WHERE moment_id IN (${chunk.joinToString(",")}) ORDER BY kind, ref_id", null).use { c ->
                while (c.moveToNext()) out.getOrPut(c.getLong(0)) { ArrayList() }.add(c.getString(1) to c.getLong(2))
            }
        }
        return out
    }

    /** Moments in [from, to), oldest first. */
    fun moments(ctx: Context, from: Long, to: Long): List<Moment> =
        readMoments(ctx, "ts >= ? AND ts < ?", args(from, to))

    fun momentById(ctx: Context, id: Long): Moment? = readMoments(ctx, "id = ?", args(id)).firstOrNull()

    fun momentsOf(ctx: Context, entryId: Long): List<Moment> =
        readMoments(ctx, "entry_id = ?", args(entryId))

    fun allFeelings(ctx: Context): List<Moment> =
        readMoments(ctx, "kind = ? AND mood_id IS NOT NULL", args(MomentKind.FEELING))

    /** Activities and links a moment points to (from a Daylio import), as (kind, id). */
    fun refsFor(ctx: Context): Map<Long, List<Pair<String, Long>>> {
        val out = HashMap<Long, MutableList<Pair<String, Long>>>()
        db(ctx).rawQuery("SELECT moment_id, kind, ref_id FROM moment_ref", null).use { c ->
            while (c.moveToNext()) out.getOrPut(c.getLong(0)) { ArrayList() }.add(c.getString(1) to c.getLong(2))
        }
        return out
    }

    /** A feeling when there's a mood or tags; otherwise a note. Returns the new moment's id. */
    fun addMoment(
        ctx: Context,
        ts: Long,
        title: String,
        text: String,
        moodId: Long?,
        tags: Collection<Long>,
        entryId: Long?,
    ): Long = tx(ctx) { d ->
        val v = ContentValues().apply {
            put("ts", ts)
            put("kind", if (moodId != null || tags.isNotEmpty()) MomentKind.FEELING else MomentKind.NOTE)
            put("title", title)
            put("text", text)
            if (moodId != null) put("mood_id", moodId) else putNull("mood_id")
            if (entryId != null) put("entry_id", entryId) else putNull("entry_id")
        }
        val id = d.insertOrThrow("moment", null, v)
        writeTags(d, id, tags)
        dirtyDay(ctx, ts)
        id
    }

    fun updateMoment(ctx: Context, m: Moment, ts: Long, text: String, moodId: Long?, tags: Collection<Long>) {
        // A tracker reading is changed with updateReading, an event with updateEvent; this would make it a note.
        if (m.kind == MomentKind.TRACKER || m.isEvent) return
        tx(ctx) { d ->
            val v = ContentValues().apply {
                put("ts", ts)
                put("kind", if (moodId != null || tags.isNotEmpty()) MomentKind.FEELING else MomentKind.NOTE)
                put("text", text)
                if (moodId != null) put("mood_id", moodId) else putNull("mood_id")
            }
            d.update("moment", v, "id=?", args(m.id))
            d.delete("moment_tag", "moment_id=?", args(m.id))
            writeTags(d, m.id, tags)
            dirtyDay(ctx, m.ts)
            dirtyDay(ctx, ts)
        }
    }

    // --- Events: something that happened while whatever was on went on (the rules are in core/Events.kt) ---

    /** Logs an event at [ts]: never an entry, so what's on stays on. Returns the new moment's id. */
    fun addEvent(ctx: Context, ts: Long, actId: Long?, people: Collection<Long>, text: String): Long = tx(ctx) { d ->
        val on = entryAt(ctx, ts)
        val id = d.insertOrThrow("moment", null, ContentValues().apply {
            put("ts", ts)
            put("kind", MomentKind.EVENT)
            put("title", "")
            put("text", text)
            putNull("mood_id")
            if (on != null) put("entry_id", on) else putNull("entry_id")
        })
        writeRefs(d, id, Events.refs(actId, people))
        dirtyDay(ctx, ts)
        id
    }

    /** Changes event [m]; at another time, it goes on whatever was on then. */
    fun updateEvent(ctx: Context, m: Moment, ts: Long, actId: Long?, people: Collection<Long>, text: String) {
        if (!m.isEvent) return
        tx(ctx) { d ->
            d.update("moment", ContentValues().apply {
                put("ts", ts)
                put("text", text)
                if (ts != m.ts) entryAt(ctx, ts).let { on -> if (on != null) put("entry_id", on) else putNull("entry_id") }
            }, "id=?", args(m.id))
            d.delete("moment_ref", "moment_id=?", args(m.id))
            writeRefs(d, m.id, Events.refs(actId, people))
            dirtyDay(ctx, m.ts)
            dirtyDay(ctx, ts)
        }
    }

    private fun writeRefs(d: SQLiteDatabase, momentId: Long, refs: List<Pair<String, Long>>) =
        refs.forEach { (kind, id) -> d.execSQL(StoreSql.INSERT_MOMENT_REF, arrayOf<Any>(momentId, kind, id)) }

    /** How often each activity ([Events.ACTIVITY]) and person ([Events.LINK]) was on an event. */
    fun eventUses(ctx: Context): Map<Pair<String, Long>, Int> {
        val out = HashMap<Pair<String, Long>, Int>()
        db(ctx).rawQuery(StoreSql.EVENT_USES, null).use { c -> while (c.moveToNext()) out[c.getString(0) to c.getLong(1)] = c.getInt(2) }
        return out
    }

    private fun writeTags(d: SQLiteDatabase, momentId: Long, tags: Collection<Long>) {
        tags.distinct().forEach { t ->
            d.insertOrThrow("moment_tag", null, ContentValues().apply {
                put("moment_id", momentId)
                put("tag_id", t)
            })
        }
    }

    fun momentExists(ctx: Context, id: Long): Boolean =
        db(ctx).rawQuery("SELECT 1 FROM moment WHERE id = ?", args(id)).use { it.moveToFirst() }

    /**
     * The only way a moment is removed. A note or feeling with words is removed only when
     * [confirmedNote]: the user deleted that very one himself (a confirm in the note box or the timeline, or a deletion
     * he made on the PC). Anything else asking to remove one is refused, so no side effect can ever
     * destroy a note. Returns whether it was removed.
     */
    fun deleteMoment(ctx: Context, id: Long, confirmedNote: Boolean): Boolean = tx(ctx) { d ->
        val row = d.rawQuery("SELECT ts, kind, text, tracker_id FROM moment WHERE id = ?", args(id)).use { c ->
            if (c.moveToFirst()) Triple(c.getLong(0), c.getString(1), EntryNote.guarded(c.getString(1), c.getString(2), !c.isNull(3))) else null
        } ?: return@tx false
        if (row.third && !confirmedNote) return@tx false
        if (row.second == MomentKind.TRACKER) dirtyReading(ctx, row.first) else dirtyDay(ctx, row.first)
        d.delete("moment_tag", "moment_id=?", args(id))
        d.delete("moment_ref", "moment_id=?", args(id))
        d.delete("moment", "id=?", args(id))
        true
    }

    // --- Trackers (the rules are in core/Trackers.kt) ---

    /** Every tracker, removed ones too (old readings still need their names), in his order. */
    fun allTrackers(ctx: Context): List<Tracker> {
        val out = ArrayList<Tracker>()
        db(ctx).rawQuery("SELECT id, name, emoji, kind, options, unit, pos, archived, preset FROM tracker ORDER BY pos, id", null).use { c ->
            while (c.moveToNext()) {
                out.add(Tracker(
                    c.getLong(0), c.getString(1), c.getString(2), c.getString(3), Trackers.parseOptions(c.getString(4)),
                    c.getString(5), c.getInt(6), c.getInt(7) != 0, if (c.isNull(8)) null else c.getString(8),
                ))
            }
        }
        return out
    }

    /** Adds or edits a tracker. An edit can change readings already written out, so those days are redone. */
    fun saveTracker(ctx: Context, id: Long?, name: String, emoji: String, kind: String, options: List<String>, unit: String): Long {
        val v = ContentValues().apply {
            put("name", name.trim())
            put("emoji", emoji.trim())
            put("kind", if (kind in TrackerKind.ALL) kind else TrackerKind.TOGGLE)
            put("options", Trackers.optionsText(options))
            put("unit", unit.trim())
        }
        return if (id == null) {
            v.put("pos", nextPos(ctx, "tracker"))
            db(ctx).insertOrThrow("tracker", null, v).also { exportersChanged(ctx) }
        } else {
            db(ctx).update("tracker", v, "id=?", args(id))
            markWrittenDirty(ctx)
            id
        }
    }

    /** The entry running at [ts], if something (not idle) was on then. */
    private fun entryAt(ctx: Context, ts: Long): Long? =
        db(ctx).rawQuery(StoreSql.ENTRY_AT, args(ts)).use { c -> if (c.moveToFirst()) c.longOrNull(0) else null }

    /** Binds [values] in order; null binds NULL. */
    private fun android.database.sqlite.SQLiteStatement.bindAll(vararg values: Any?) {
        clearBindings()
        values.forEachIndexed { i, v ->
            when (v) {
                null -> bindNull(i + 1)
                is Long -> bindLong(i + 1, v)
                is Int -> bindLong(i + 1, v.toLong())
                is Double -> bindDouble(i + 1, v)
                else -> bindString(i + 1, v.toString())
            }
        }
    }

    /** How many readings tracker [id] has. */
    fun readingCount(ctx: Context, id: Long): Int =
        db(ctx).rawQuery(StoreSql.READING_COUNT, args(id)).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

    /**
     * Logs a reading of [t] at [ts]: a tracker moment on whatever was running then (or loose).
     * Value and amount are kept only where the tracker's kind has them. Returns the moment's id.
     */
    fun addReading(ctx: Context, t: Tracker, ts: Long, value: String, amount: Double?, note: String = ""): Long = tx(ctx) { d ->
        val id = d.compileStatement(StoreSql.INSERT_READING).use { st ->
            st.bindAll(ts, ts, t.id, Trackers.valueFor(t, value), Trackers.amountFor(t, amount))
            st.executeInsert()
        }
        if (id == -1L) throw SQLException("Couldn't save the reading")
        val words = note.trim()
        if (words.isNotEmpty()) d.execSQL(StoreSql.SET_READING_TEXT, arrayOf<Any>(words, id))
        dirtyReading(ctx, ts)
        id
    }

    /**
     * A reading's day, and the next one: a Bed reading in the evening is part of the night that ends
     * the next diary day (its sleep line and totals).
     */
    private fun dirtyReading(ctx: Context, ts: Long) {
        markDay(db(ctx), DiaryDay.add(DiaryDay.start(ts), 1))
        dirtyDay(ctx, ts)
    }

    /** Changes a reading's time, value or amount; it moves to whatever was running at its new time. */
    fun updateReading(ctx: Context, m: Moment, t: Tracker?, ts: Long, value: String, amount: Double?, note: String? = null) {
        if (m.kind != MomentKind.TRACKER) return
        val (newValue, newAmount) = Trackers.edited(t, m.value, m.amount, value, amount)
        tx(ctx) { d ->
            // [note] null: the reading's note stays as it is.
            if (note != null && note.trim() != m.text.trim()) d.execSQL(StoreSql.SET_READING_TEXT, arrayOf<Any>(note.trim(), m.id))
            if (ts != m.ts) {
                d.compileStatement(StoreSql.MOVE_READING).use { st ->
                    st.bindAll(ts, ts, newValue, newAmount, m.id)
                    st.executeUpdateDelete()
                }
            } else {
                d.compileStatement(StoreSql.UPDATE_READING).use { st ->
                    st.bindAll(newValue, newAmount, m.id)
                    st.executeUpdateDelete()
                }
            }
            dirtyReading(ctx, m.ts)
            dirtyReading(ctx, ts)
        }
    }

    /** Readings in [from, to), oldest first. */
    fun readings(ctx: Context, from: Long, to: Long): List<Reading> {
        val out = ArrayList<Reading>()
        db(ctx).rawQuery(StoreSql.READINGS_IN, args(from, to)).use { c ->
            while (c.moveToNext()) out.add(Reading(c.getLong(0), c.getLong(1), c.getLong(2), c.getString(3) ?: "", if (c.isNull(4)) null else c.getDouble(4), c.longOrNull(5)))
        }
        return out
    }

    /** The (now) note's tracker totals for the diary day starting at [dayStart] (see [Tallies]). */
    fun dayTallies(ctx: Context, dayStart: Long, trackers: Map<Long, Tracker>): String? =
        Tallies.line(trackers, readings(ctx, dayStart, DiaryDay.add(dayStart, 1)))

    /** Sleep and exercise of one diary day, worked out from entries and readings (nothing stored twice). */
    class DayHealth(val sleep: SleepLine?, val exerciseMs: Long, val exercised: Boolean)

    /**
     * [DayHealth] for each diary day from [firstDay] for [days] days, read in one go. The night is
     * the Sleep activity's run (or the Bed / Woke readings; see [Sleep]); exercise is the Move
     * activity plus Exercise readings (see [Exercise]). Activities are found by name.
     */
    fun dayHealth(ctx: Context, firstDay: Long, days: Int, now: Long = System.currentTimeMillis()): List<DayHealth> {
        if (days <= 0) return emptyList()
        val acts = allActs(ctx)
        val sleepActs = setOfNotNull(roleAct(ctx, acts, "role_sleep_act", SLEEP_NAME))
        // Move and whatever counts toward it (Bike → Move): one exercise total, overlaps once.
        val moveActs = Exercise.moveActs(roleAct(ctx, acts, "role_move_act", MOVE_NAME), actParents(ctx))
        val trackers = allTrackers(ctx).associateBy { it.id }
        val lastEnd = DiaryDay.add(firstDay, days)
        val from = firstDay - Sleep.LOOK_BACK_MS
        val to = minOf(lastEnd + Sleep.WAKE_TO_MS, now + 1)
        val spans = if (to > from) spans(ctx, from, to) else emptyList()
        val running = current(ctx)?.id
        val sleepRuns = Sleep.runs(spans.filter { it.entry.activityId in sleepActs && it.entry.id != running }.map { it.from to it.to })
        val moves = spans.filter { s -> Together.acts(s.entry).any { it in moveActs } }.map { it.from to it.to }
        val rs = readings(ctx, from, maxOf(from, to))
        fun times(preset: String) = rs.filter { trackers[it.trackerId]?.preset == preset }.map { it.ts }
        val beds = times(TrackerPreset.BED)
        val wokes = times(TrackerPreset.WOKE)
        val exercise = rs.filter { trackers[it.trackerId]?.preset == TrackerPreset.EXERCISE }
        val out = ArrayList<DayHealth>()
        var day = firstDay
        repeat(days) {
            val end = DiaryDay.add(day, 1)
            val dayMoves = moves.mapNotNull { (a, b) -> (maxOf(a, day) to minOf(b, end)).takeIf { it.second > it.first } }
            val dayReadings = exercise.filter { it.ts >= day && it.ts < end }.map { it.ts to it.amount }
            out.add(DayHealth(Sleep.forDay(day, sleepRuns, beds, wokes), Exercise.ms(dayMoves, dayReadings), Exercise.did(dayMoves, dayReadings)))
            day = end
        }
        return out
    }

    private const val SLEEP_NAME = "Sleep"

    /**
     * The activity that is Sleep (or Move), kept by id so a rename keeps working: found by its seeded
     * name the first time (or when the remembered one is gone), then remembered.
     */
    private fun roleAct(ctx: Context, acts: List<Act>, key: String, name: String): Long? {
        val p = ctx.getSharedPreferences("now", Context.MODE_PRIVATE)
        val have = p.getLong(key, -1L)
        if (have > 0L && acts.any { it.id == have }) return have
        val found = acts.filter { it.name.trim().equals(name, ignoreCase = true) }.minByOrNull { if (it.archived) 1 else 0 }?.id ?: return null
        p.edit().putLong(key, found).apply()
        return found
    }
    private const val MOVE_NAME = "Move"

    /** The Move activity (the (now) note's Exercise line counts it), or null. */
    fun moveRole(ctx: Context): Long? = roleAct(ctx, allActs(ctx), "role_move_act", MOVE_NAME)

    /** When this evening's first meal ended ([WriteReminder.dinnerEnd]): the Eat activity, or one that counts toward it. */
    fun dinnerEnd(ctx: Context, now: Long): Long? {
        val eat = roleAct(ctx, allActs(ctx), "role_eat_act", "Eat") ?: return null
        val day = DiaryDay.start(now)
        return WriteReminder.dinnerEnd(dayEntries(ctx, day, DiaryDay.add(day, 1)), Categories.descendants(eat, actParents(ctx)) + eat, day)
    }

    // --- Daylio ---

    /**
     * Each Daylio entry becomes one feeling moment at its wall-clock time, never a time span.
     * A stable key per entry (date, time, mood) means importing the same or an overlapping backup
     * again adds nothing. All in one transaction: it all goes in, or none of it does.
     */
    fun importDaylio(
        ctx: Context,
        data: DaylioData,
        targets: Map<Long, TagTarget>,
        progress: (done: Int) -> Unit,
    ): ImportResult = tx(ctx) { d ->
        // Moods: match by name, else add with the Daylio group as the level.
        val moods = allMoods(ctx)
        val moodIds = HashMap<Long, Long>()
        data.moods.forEach { m ->
            val found = moods.firstOrNull { it.name.equals(m.name, ignoreCase = true) }
            val level = m.level ?: 3
            moodIds[m.id] = found?.id ?: saveMood(ctx, null, m.name, levelFace(level), level)
        }

        // Tags: resolved (and created) only when an entry uses them.
        val tagNames = data.tags.associate { it.id to it.name }
        val feelingIds = HashMap<Long, Long>()
        val refIds = HashMap<Long, Pair<String, Long>?>()
        fun resolve(tagId: Long): Pair<String, Long>? {
            if (refIds.containsKey(tagId)) return refIds[tagId]
            val name = tagNames[tagId] ?: return null
            val r: Pair<String, Long>? = when (val t = targets[tagId] ?: TagTarget.Feeling) {
                is TagTarget.Feeling -> "tag" to feelingIds.getOrPut(tagId) { findOrAddTag(ctx, name) }
                is TagTarget.Skip -> null
                is TagTarget.ToActivity -> "activity" to (t.id ?: findOrAddAct(ctx, t.name))
                is TagTarget.ToLink -> "link" to (t.id ?: findOrAddLink(ctx, t.kind, t.name))
            }
            refIds[tagId] = r
            return r
        }

        var added = 0
        var there = 0
        var skipped = data.skipped
        var firstTs: Long? = null
        var lastTs: Long? = null
        val cal = Calendar.getInstance()
        val insertMoment = d.compileStatement(StoreSql.INSERT_IMPORTED)
        val importedDays = LinkedHashSet<Long>()
        data.entries.forEachIndexed { i, e ->
            if (i % 100 == 0) progress(i)
            val mood = data.mood(e.moodId)
            val moodId = moodIds[e.moodId]
            if (mood == null || moodId == null) {
                skipped++
                return@forEachIndexed
            }
            cal.clear()
            cal.set(e.year, e.month - 1, e.day, e.hour, e.minute, 0)
            val ts = cal.timeInMillis
            val plain = Daylio.key(e, mood.name)
            val noteAtKey = d.rawQuery(StoreSql.NOTE_AT_KEY, arrayOf(plain)).use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
            val altTaken = noteAtKey != null && noteAtKey != e.note &&
                d.rawQuery(StoreSql.KEY_TAKEN, arrayOf(Daylio.altKey(e, mood.name))).use { it.moveToFirst() }
            val native = d.rawQuery(StoreSql.NATIVE_FEELING_AT, args(moodId, ts, ts + 60_000L)).use { it.moveToFirst() }
            val key = when (val dec = Daylio.decide(e, mood.name, noteAtKey, altTaken, native)) {
                is Daylio.Decision.Skip -> {
                    there++
                    return@forEachIndexed
                }
                is Daylio.Decision.Insert -> dec.key
            }
            insertMoment.clearBindings()
            insertMoment.bindLong(1, ts)
            insertMoment.bindString(2, e.title)
            insertMoment.bindString(3, e.note)
            insertMoment.bindLong(4, moodId)
            insertMoment.bindString(5, key)
            val id = insertMoment.executeInsert()
            if (id == -1L) throw SQLException("Couldn't save a check-in")
            e.tagIds.distinct().mapNotNull { resolve(it) }.distinct().forEach { (kind, refId) ->
                if (kind == "tag") {
                    d.execSQL(StoreSql.INSERT_MOMENT_TAG, arrayOf<Any>(id, refId))
                } else {
                    d.execSQL(StoreSql.INSERT_MOMENT_REF, arrayOf<Any>(id, kind, refId))
                }
            }
            added++
            importedDays.add(DiaryDay.start(ts))
            firstTs = minOf(firstTs ?: ts, ts)
            lastTs = maxOf(lastTs ?: ts, ts)
        }
        progress(data.entries.size)
        importedDays.forEach { markDay(d, it) }
        if (importedDays.isNotEmpty()) exportersChanged(ctx)
        ImportResult(added, there, skipped, firstTs, lastTs)
    }

    private fun findOrAddAct(ctx: Context, name: String): Long {
        val all = allActs(ctx)
        val found = all.filter { it.name.equals(name.trim(), ignoreCase = true) }.minByOrNull { if (it.archived) 1 else 0 }
        if (found != null) return found.id
        // A new activity from an import gets no button until you choose to show one.
        return saveAct(ctx, null, name.trim(), name.trim().take(1).uppercase(Locale.ROOT),
            PALETTE[all.size % PALETTE.size], "", false)
    }

    /** The earliest and latest thing logged (entry or moment), or null when there's nothing. */
    fun firstAndLast(ctx: Context): Pair<Long, Long>? =
        db(ctx).rawQuery(
            "SELECT MIN(t), MAX(t) FROM (SELECT start_ms AS t FROM entry UNION ALL SELECT ts AS t FROM moment)",
            null,
        ).use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) to c.getLong(1) else null }

    // --- Obsidian export: which days changed ---

    /** Marks the day dirty for every export target (Obsidian, Calendar and Toggl). */
    private fun markDay(d: SQLiteDatabase, dayStart: Long) {
        val (y, m, day) = DiaryDay.date(dayStart)
        TARGETS.forEach { d.execSQL(StoreSql.MARK_DAY_DIRTY, arrayOf<Any>(it, ObsidianDay.key(y, m, day))) }
    }

    /** Tells every exporter that days were marked. Never throws. */
    private fun exportersChanged(ctx: Context) {
        ObsidianExport.changed(ctx)
        CalendarExport.changed(ctx)
        TogglExport.changed(ctx)
        HubSync.changed(ctx)
        GardenWidget.refresh(ctx)
    }

    // --- The people garden's contact log (core/Garden.kt, GardenData) ---

    /**
     * The hidden Contact tracker whose readings are the garden's texts, calls and hangs (each points
     * to its person with a moment ref). Made the first time it's needed, never seeded.
     */
    fun contactTracker(ctx: Context): Tracker {
        allTrackers(ctx).firstOrNull { it.preset == TrackerPreset.CONTACT }?.let { return it }
        val v = ContentValues().apply {
            put("name", "Contact")
            put("emoji", "🌱")
            put("kind", TrackerKind.PICK)
            put("options", Trackers.optionsText(Garden.OPTIONS))
            put("unit", "")
            put("pos", nextPos(ctx, "tracker"))
            put("archived", 0)
            put("preset", TrackerPreset.CONTACT)
        }
        db(ctx).insertOrThrow("tracker", null, v)
        exportersChanged(ctx)
        return allTrackers(ctx).first { it.preset == TrackerPreset.CONTACT }
    }

    /** Logs a text, call or hang with person [linkId] at [ts] (with an optional note). Returns the moment's id. */
    fun addContact(ctx: Context, linkId: Long, kind: String, ts: Long, note: String = ""): Long {
        val t = contactTracker(ctx)
        val id = addReading(ctx, t, ts, Garden.valueOf(kind), null, note)
        db(ctx).insertWithOnConflict("moment_ref", null, ContentValues().apply {
            put("moment_id", id)
            put("kind", "link")
            put("ref_id", linkId)
        }, SQLiteDatabase.CONFLICT_IGNORE)
        dirtyReading(ctx, ts)
        return id
    }

    /** Every contact reading with the person it's for: (time, value, link). Readings with no person are left out. */
    fun contacts(ctx: Context): List<Triple<Long, String, Long>> {
        val t = allTrackers(ctx).firstOrNull { it.preset == TrackerPreset.CONTACT } ?: return emptyList()
        val out = ArrayList<Triple<Long, String, Long>>()
        db(ctx).rawQuery(
            "SELECT m.ts, m.value, r.ref_id FROM moment m JOIN moment_ref r ON r.moment_id = m.id WHERE m.kind = 'tracker' AND m.tracker_id = ? AND r.kind = 'link'",
            args(t.id),
        ).use { c -> while (c.moveToNext()) out.add(Triple(c.getLong(0), c.getString(1) ?: "", c.getLong(2))) }
        return out
    }

    /** The people each contact reading of these moments is for, by moment (for the (now) note's line). */
    fun contactPeople(ctx: Context, momentIds: Collection<Long>): Map<Long, List<Long>> {
        if (momentIds.isEmpty()) return emptyMap()
        val out = HashMap<Long, MutableList<Long>>()
        val inList = momentIds.distinct().joinToString(",")
        db(ctx).rawQuery("SELECT moment_id, ref_id FROM moment_ref WHERE kind = 'link' AND moment_id IN ($inList)", null).use { c ->
            while (c.moveToNext()) out.getOrPut(c.getLong(0)) { ArrayList() }.add(c.getLong(1))
        }
        return out
    }

    /** A change to one moment touches the diary day it sits in. */
    private fun dirtyDay(ctx: Context, ts: Long) {
        markDay(db(ctx), DiaryDay.start(ts))
        exportersChanged(ctx)
    }

    /**
     * Every change to an entry goes through here (insert, move, delete, links, context). The change
     * at [ts] can reach every day from where the entry before it started to where the next one
     * starts (or today), since an entry runs until the next begins.
     */
    private fun dirtyAround(ctx: Context, ts: Long) {
        val d = db(ctx)
        val prev = d.rawQuery(StoreSql.PREV_ENTRY_START, args(ts)).use { c -> if (c.moveToFirst()) c.longOrNull(0) else null }
        val next = d.rawQuery(StoreSql.NEXT_ENTRY_START, args(ts)).use { c -> if (c.moveToFirst()) c.longOrNull(0) else null }
        val last = DiaryDay.start(maxOf(next ?: System.currentTimeMillis(), ts))
        val first = DiaryDay.start(minOf(prev ?: ts, ts))
        DirtyDays.reach(DiaryDay.start(ts), first, last, MAX_DIRTY_DAYS).forEach { markDay(d, it) }
        exportersChanged(ctx)
    }

    /** A rename or regroup can change every note and event already written. */
    private fun markWrittenDirty(ctx: Context) {
        tx(ctx) { d ->
            d.execSQL(StoreSql.MARK_WRITTEN_BUMP, arrayOf<Any>(OBSIDIAN, OBSIDIAN))
            d.execSQL(StoreSql.MARK_WRITTEN_ADD, arrayOf<Any>(OBSIDIAN, OBSIDIAN))
            d.execSQL(StoreSql.MARK_WRITTEN_BUMP, arrayOf<Any>(HUB_NOTE, HUB_NOTE))
            d.execSQL(StoreSql.MARK_WRITTEN_ADD, arrayOf<Any>(HUB_NOTE, HUB_NOTE))
            // Notes this phone wrote itself are in the vault too: with the PC writing, they're redone there.
            d.execSQL(StoreSql.MARK_WRITTEN_BUMP, arrayOf<Any>(HUB_NOTE, OBSIDIAN))
            d.execSQL(StoreSql.MARK_WRITTEN_ADD, arrayOf<Any>(HUB_NOTE, OBSIDIAN))
            d.execSQL(StoreSql.CAL_MARK_WRITTEN_BUMP, arrayOf<Any>(CALENDAR, CALENDAR))
            d.execSQL(StoreSql.CAL_MARK_WRITTEN_ADD, arrayOf<Any>(CALENDAR, CALENDAR))
            d.execSQL(StoreSql.CAL_MARK_WRITTEN_BUMP, arrayOf<Any>(TOGGL, TOGGL))
            d.execSQL(StoreSql.CAL_MARK_WRITTEN_ADD, arrayOf<Any>(TOGGL, TOGGL))
        }
        exportersChanged(ctx)
    }

    /** The Toggl description options changed: every day with sent entries is looked at again (only entries whose text changed are updated). */
    fun markTogglWrittenDirty(ctx: Context) {
        tx(ctx) { d ->
            d.execSQL(StoreSql.CAL_MARK_WRITTEN_BUMP, arrayOf<Any>(TOGGL, TOGGL))
            d.execSQL(StoreSql.CAL_MARK_WRITTEN_ADD, arrayOf<Any>(TOGGL, TOGGL))
        }
        TogglExport.changed(ctx)
    }

    /** A calendar setting changed (log calendar, areas, colors): every day with events is redone. */
    fun markCalendarWrittenDirty(ctx: Context) {
        tx(ctx) { d ->
            d.execSQL(StoreSql.CAL_MARK_WRITTEN_BUMP, arrayOf<Any>(CALENDAR, CALENDAR))
            d.execSQL(StoreSql.CAL_MARK_WRITTEN_ADD, arrayOf<Any>(CALENDAR, CALENDAR))
        }
        CalendarExport.changed(ctx)
    }

    /** Marks today's diary day dirty (its running activity and totals move with the clock). */
    fun markTodayDirty(ctx: Context) {
        markDay(db(ctx), DiaryDay.start(System.currentTimeMillis()))
    }

    fun markDayDirty(ctx: Context, dayStart: Long) {
        markDay(db(ctx), dayStart)
    }

    /** Marks these days dirty for one target only (turning the calendar export on). */
    fun markDaysDirty(ctx: Context, target: String, dayStarts: List<Long>) {
        tx(ctx) { d ->
            dayStarts.forEach { dayStart ->
                val (y, m, day) = DiaryDay.date(dayStart)
                d.execSQL(StoreSql.MARK_DAY_DIRTY, arrayOf<Any>(target, ObsidianDay.key(y, m, day)))
            }
        }
    }

    /** Day keys (`2025-4-9`) waiting to be written, each with its change counter. */
    fun dirtyDays(ctx: Context, target: String = OBSIDIAN): Map<String, Int> {
        val out = LinkedHashMap<String, Int>()
        db(ctx).rawQuery(StoreSql.DIRTY_DAYS, args(target)).use { c ->
            while (c.moveToNext()) out[c.getString(0)] = c.getInt(1)
        }
        return out
    }

    /** The day's change counter: 0 when it's clean. */
    fun dayGen(ctx: Context, key: String, target: String = OBSIDIAN): Int =
        db(ctx).rawQuery(StoreSql.DAY_GEN, args(target, key)).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

    /** Clears the dirty mark only if the day hasn't been marked again since it was at [gen]. */
    fun clearDirtyIf(ctx: Context, key: String, gen: Int, target: String = OBSIDIAN): Boolean {
        val d = db(ctx)
        d.execSQL(StoreSql.CLEAR_DAY_DIRTY, arrayOf<Any>(target, key, gen))
        return dayGen(ctx, key, target) == 0
    }

    // --- Calendar export records (export_state, target 'calendar') ---

    private fun remote(calendarId: Long, eventId: Long) = "$calendarId:$eventId"

    private fun parseRemote(remote: String): Pair<Long, Long>? {
        val parts = remote.split(':')
        val cal = parts.getOrNull(0)?.toLongOrNull() ?: return null
        val ev = parts.getOrNull(1)?.toLongOrNull() ?: return null
        return cal to ev
    }

    /** Rows of (local_key, remote_id, content_hash). [keyFromHash]: the key is in the hash column (left and test records). */
    private fun readRecords(c: Cursor, keyFromHash: Boolean): List<CalRecord> {
        val out = ArrayList<CalRecord>()
        while (c.moveToNext()) {
            val (cal, ev) = parseRemote(c.getString(1)) ?: continue
            out.add(
                if (keyFromHash) CalRecord(c.getString(2), cal, ev, "")
                else CalRecordCodec.read(c.getString(0), cal, ev, c.getString(2))
            )
        }
        return out
    }

    private fun dayRange(dayKey: String) = arrayOf("$dayKey/", "${dayKey}0")

    /** The app's records of the events it wrote for one diary day (`2025-4-9`), pending and suspect ones included. */
    fun calRecords(ctx: Context, dayKey: String): List<CalRecord> =
        db(ctx).rawQuery(StoreSql.CAL_RECORDS_OF_DAY, arrayOf(CALENDAR) + dayRange(dayKey)).use { readRecords(it, false) }

    /** Keys of one day's events that were edited outside Now. */
    fun releasedKeys(ctx: Context, dayKey: String): Set<String> =
        db(ctx).rawQuery(StoreSql.CAL_RECORDS_OF_DAY, arrayOf(CALENDAR_RELEASED) + dayRange(dayKey)).use { c ->
            val out = HashSet<String>()
            while (c.moveToNext()) out.add(c.getString(0))
            out
        }

    fun releasedCount(ctx: Context): Int =
        db(ctx).rawQuery("SELECT COUNT(*) FROM export_state WHERE target = ?", args(CALENDAR_RELEASED)).use { c ->
            if (c.moveToFirst()) c.getInt(0) else 0
        }

    /** Every current record (not the pending ones). */
    fun allCalRecords(ctx: Context): List<CalRecord> =
        db(ctx).rawQuery(StoreSql.CAL_RECORDS_ALL, args(CALENDAR)).use { readRecords(it, false) }.filter { !it.pending }

    fun leftCalRecords(ctx: Context): List<CalRecord> =
        db(ctx).rawQuery(StoreSql.CAL_RECORDS_ALL, args(CALENDAR_LEFT)).use { readRecords(it, true) }

    fun saveCalRecord(ctx: Context, r: CalRecord) {
        db(ctx).execSQL(StoreSql.SAVE_HASH, arrayOf<Any>(CALENDAR, r.key, remote(r.calendarId, r.eventId), CalRecordCodec.hashField(r), System.currentTimeMillis()))
    }

    fun dropCalRecord(ctx: Context, key: String) {
        db(ctx).execSQL(StoreSql.CAL_RECORD_DELETE, arrayOf<Any>(CALENDAR, key))
    }

    /** The event stays where it is; its record moves aside so "Remove log events from …" can still find it. */
    fun leaveCalRecord(ctx: Context, r: CalRecord) {
        tx(ctx) { d ->
            val id = remote(r.calendarId, r.eventId)
            d.execSQL(StoreSql.SAVE_HASH, arrayOf<Any>(CALENDAR_LEFT, id, id, r.key, System.currentTimeMillis()))
            d.execSQL(StoreSql.CAL_RECORD_DELETE, arrayOf<Any>(CALENDAR, r.key))
        }
    }

    /** Edited outside Now: the record moves to the released list, which keeps its key from being written again. */
    fun releaseCalRecord(ctx: Context, r: CalRecord, why: String) {
        tx(ctx) { d ->
            d.execSQL(StoreSql.SAVE_HASH, arrayOf<Any>(CALENDAR_RELEASED, r.key, remote(r.calendarId, r.eventId), why, System.currentTimeMillis()))
            d.execSQL(StoreSql.CAL_RECORD_DELETE, arrayOf<Any>(CALENDAR, r.key))
        }
    }

    fun dropLeftRecord(ctx: Context, r: CalRecord) {
        db(ctx).execSQL(StoreSql.CAL_RECORD_DELETE, arrayOf<Any>(CALENDAR_LEFT, remote(r.calendarId, r.eventId)))
    }

    /** Every "Test calendar" event recorded (each one's key is the marker it was written with). */
    fun testRecords(ctx: Context): List<CalRecord> =
        db(ctx).rawQuery(StoreSql.CAL_RECORDS_ALL, args(CALENDAR_TEST)).use { readRecords(it, true) }

    fun addTestRecord(ctx: Context, r: CalRecord) {
        db(ctx).execSQL(StoreSql.SAVE_HASH, arrayOf<Any>(CALENDAR_TEST, r.key, remote(r.calendarId, r.eventId), r.key, System.currentTimeMillis()))
    }

    fun dropTestRecord(ctx: Context, key: String) {
        db(ctx).execSQL(StoreSql.CAL_RECORD_DELETE, arrayOf<Any>(CALENDAR_TEST, key))
    }

    // --- Toggl export records (export_state, target 'toggl'; remote_id `workspaceId:entryId`, entry 0 while pending) ---

    private fun readTogglRecords(c: Cursor): List<TogglRecord> {
        val out = ArrayList<TogglRecord>()
        while (c.moveToNext()) {
            val (ws, id) = parseRemote(c.getString(1)) ?: continue
            out.add(TogglRecordCodec.read(c.getString(0), ws, id, c.getString(2)))
        }
        return out
    }

    /** The app's records of the Toggl entries it sent for one diary day (`2025-4-9`), pending ones included. */
    fun togglRecords(ctx: Context, dayKey: String): List<TogglRecord> =
        db(ctx).rawQuery(StoreSql.CAL_RECORDS_OF_DAY, arrayOf(TOGGL) + dayRange(dayKey)).use { readTogglRecords(it) }

    /** Keys of one day's entries that were deleted in Toggl. */
    fun togglReleasedKeys(ctx: Context, dayKey: String): Set<String> =
        db(ctx).rawQuery(StoreSql.CAL_RECORDS_OF_DAY, arrayOf(TOGGL_RELEASED) + dayRange(dayKey)).use { c ->
            val out = HashSet<String>()
            while (c.moveToNext()) out.add(c.getString(0))
            out
        }

    /** Every record, pending ones included. */
    fun allTogglRecords(ctx: Context): List<TogglRecord> =
        db(ctx).rawQuery(StoreSql.CAL_RECORDS_ALL, args(TOGGL)).use { readTogglRecords(it) }

    fun saveTogglRecord(ctx: Context, r: TogglRecord) {
        db(ctx).execSQL(StoreSql.SAVE_HASH, arrayOf<Any>(TOGGL, r.key, "${r.workspaceId}:${r.entryId}", TogglRecordCodec.hashField(r), System.currentTimeMillis()))
    }

    fun dropTogglRecord(ctx: Context, key: String) {
        db(ctx).execSQL(StoreSql.CAL_RECORD_DELETE, arrayOf<Any>(TOGGL, key))
    }

    /** Deleted in Toggl: the record moves to the released list, which keeps its key from being sent again. */
    fun releaseTogglRecord(ctx: Context, r: TogglRecord, why: String) {
        tx(ctx) { d ->
            d.execSQL(StoreSql.SAVE_HASH, arrayOf<Any>(TOGGL_RELEASED, r.key, "${r.workspaceId}:${r.entryId}", why, System.currentTimeMillis()))
            d.execSQL(StoreSql.CAL_RECORD_DELETE, arrayOf<Any>(TOGGL, r.key))
        }
    }

    /** Entries recorded as sent (a pending record, entry 0, isn't one). */
    fun togglSentCount(ctx: Context): Int =
        db(ctx).rawQuery(StoreSql.TOGGL_SENT_COUNT, args(TOGGL)).use { c ->
            if (c.moveToFirst()) c.getInt(0) else 0
        }

    /** A different Toggl account, and the old entries are given up on: every Toggl record goes, with no calls to Toggl. */
    fun forgetTogglRecords(ctx: Context) {
        tx(ctx) { d ->
            d.execSQL(StoreSql.DELETE_TARGET, arrayOf<Any>(TOGGL))
            d.execSQL(StoreSql.DELETE_TARGET, arrayOf<Any>(TOGGL_RELEASED))
        }
        Prefs.setTogglUnresolved(ctx, emptySet())
    }

    /** A different Toggl account, and the old entries stay in the old account: their records move aside, never used again by the new token. */
    fun shelveTogglRecords(ctx: Context) {
        tx(ctx) { d ->
            d.execSQL(StoreSql.RETARGET, arrayOf<Any>(TOGGL_OLD, TOGGL))
            d.execSQL(StoreSql.RETARGET, arrayOf<Any>(TOGGL_OLD_RELEASED, TOGGL_RELEASED))
        }
        Prefs.setTogglUnresolved(ctx, emptySet())
    }

    fun togglReleasedCount(ctx: Context): Int =
        db(ctx).rawQuery("SELECT COUNT(*) FROM export_state WHERE target = ?", args(TOGGL_RELEASED)).use { c ->
            if (c.moveToFirst()) c.getInt(0) else 0
        }

    // --- Areas: which of your calendars each group maps to ---

    /** Group ('' for ungrouped) to the calendar it maps to, with its identity; null means no area (no color). */
    fun groupAreas(ctx: Context): Map<String, CalRef?> {
        val out = HashMap<String, CalRef?>()
        db(ctx).rawQuery(StoreSql.GROUP_AREAS, null).use { c ->
            while (c.moveToNext()) out[c.getString(0)] = CalRef.decode(c.getString(1))
        }
        return out
    }

    fun setGroupArea(ctx: Context, group: String, ref: CalRef?) {
        db(ctx).execSQL(StoreSql.GROUP_AREA_SET, arrayOf<Any>(group, ref?.encode() ?: ""))
        // Per-area log calendars of areas nothing maps to any more are dropped.
        Prefs.setCalAreaLogs(ctx, CalendarSetup.prune(Prefs.calAreaLogs(ctx), groupAreas(ctx)))
        markCalendarWrittenDirty(ctx)
    }

    /** How often each activity was started in the last 8 weeks. */
    fun actUses(ctx: Context, now: Long): Map<Long, Int> {
        val out = HashMap<Long, Int>()
        db(ctx).rawQuery(StoreSql.ACT_USES, args(now - 56 * DAY_MS)).use { c ->
            while (c.moveToNext()) out[c.getLong(0)] = c.getInt(1)
        }
        return out
    }

    fun exportHash(ctx: Context, key: String): String? =
        db(ctx).rawQuery(StoreSql.HASH_OF_DAY, args(OBSIDIAN, key)).use { c -> if (c.moveToFirst()) c.getString(0) else null }

    fun exportDocId(ctx: Context, key: String): String? =
        db(ctx).rawQuery(StoreSql.REMOTE_OF_DAY, args(OBSIDIAN, key)).use { c -> if (c.moveToFirst()) c.getString(0).ifEmpty { null } else null }

    fun saveExportHash(ctx: Context, key: String, remoteId: String, hash: String) {
        db(ctx).execSQL(StoreSql.SAVE_HASH, arrayOf<Any>(OBSIDIAN, key, remoteId, hash, System.currentTimeMillis()))
    }

    /** Forget what was written (a different vault, or none): the next write is a full one. */
    fun clearExportState(ctx: Context) {
        db(ctx).execSQL("DELETE FROM export_state WHERE target = ?", arrayOf<Any>(OBSIDIAN))
        db(ctx).execSQL("DELETE FROM export_state WHERE target = ?", arrayOf<Any>(OBSIDIAN_WEEK))
    }

    /** What the phone last wrote as a week's list note, by the note's title (core/WeekNote.kt). */
    class WeekLedger(private val ctx: Context) : WeekNote.Ledger {
        override fun hash(title: String): String? =
            db(ctx).rawQuery(StoreSql.HASH_OF_DAY, args(OBSIDIAN_WEEK, title)).use { c -> if (c.moveToFirst()) c.getString(0) else null }
        override fun docId(title: String): String? =
            db(ctx).rawQuery(StoreSql.REMOTE_OF_DAY, args(OBSIDIAN_WEEK, title)).use { c -> if (c.moveToFirst()) c.getString(0) else null }
        override fun save(title: String, docId: String, hash: String) =
            db(ctx).execSQL(StoreSql.SAVE_HASH, arrayOf<Any>(OBSIDIAN_WEEK, title, docId, hash, System.currentTimeMillis()))
    }

    /** His dated daily notes the vault scan knows, and his weekly ones (`2026-W51`). */
    fun dayNoteFiles(ctx: Context): List<ObsidianUri.Note> = dayNoteCache(ctx).map { (id, n) -> ObsidianUri.Note(id, n.first) }
    fun weekNoteFiles(ctx: Context): List<ObsidianUri.Note> =
        vaultCache(ctx).values.filter { WeekNote.isHisTitle(it.title) }.map { ObsidianUri.Note(it.docId, it.name) }

    /** The note on entry [entryId] (its description, see core/EntryNote.kt); imported moments never count. */
    fun mainNote(ctx: Context, entryId: Long): Moment? {
        val ms = momentsOf(ctx, entryId)
        if (ms.isEmpty()) return null
        return EntryNote.main(ms, entryId, null, importedMomentIds(ctx, ms.first().ts, ms.last().ts + 1))
    }

    /** The idle stretch's note: the latest loose plain note in [since, now]. */
    fun idleNote(ctx: Context, since: Long, now: Long): Moment? =
        EntryNote.main(moments(ctx, since, now + 1), null, since, importedMomentIds(ctx, since, now + 1))

    /** Ids of the moments in [from, to) that came from a Daylio import. */
    fun importedMomentIds(ctx: Context, from: Long, to: Long): Set<Long> {
        val out = HashSet<Long>()
        db(ctx).rawQuery(
            "SELECT id FROM moment WHERE source_key IS NOT NULL AND ts >= ? AND ts < ?", args(from, to),
        ).use { c ->
            while (c.moveToNext()) out.add(c.getLong(0))
        }
        return out
    }

    /** The start of every diary day with something in it, oldest first. Imported check-ins count only when asked. */
    fun activeDays(ctx: Context, includeImported: Boolean): List<Long> {
        val days = java.util.TreeSet<Long>()
        spans(ctx, 0L, System.currentTimeMillis()).forEach { s ->
            var day = DiaryDay.start(s.from)
            val last = DiaryDay.start(maxOf(s.from, s.to - 1))
            var n = 0
            while (day <= last && n < 400) {
                days.add(day)
                day = DiaryDay.add(day, 1)
                n++
            }
        }
        db(ctx).rawQuery("SELECT ts, source_key IS NOT NULL FROM moment", null).use { c ->
            while (c.moveToNext()) {
                if (includeImported || c.getInt(1) == 0) days.add(DiaryDay.start(c.getLong(0)))
            }
        }
        return days.toList()
    }

    // --- The vault index ---

    fun vaultCache(ctx: Context): Map<String, VaultCacheRow> {
        val out = HashMap<String, VaultCacheRow>()
        db(ctx).rawQuery(StoreSql.VAULT_CACHE, null).use { c ->
            while (c.moveToNext()) {
                out[c.getString(0)] = VaultCacheRow(c.getString(0), c.getString(1), c.getLong(2), c.getString(3), c.longOrNull(4), c.getString(5))
            }
        }
        return out
    }

    fun vaultCount(ctx: Context): Int =
        db(ctx).rawQuery("SELECT COUNT(*) FROM vault_note", null).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }

    /** Aliases from the vault notes, by the link each note matched. */
    fun vaultAliases(ctx: Context): Map<Long, List<String>> {
        val out = HashMap<Long, MutableList<String>>()
        db(ctx).rawQuery(StoreSql.VAULT_ALIASES, null).use { c ->
            while (c.moveToNext()) out.getOrPut(c.getLong(0)) { ArrayList() }.addAll(VaultNotes.unpackAliases(c.getString(1)))
        }
        return out
    }

    /** Forget the cache (and with it which links have notes). The links themselves stay. */
    fun clearVaultCache(ctx: Context) {
        db(ctx).execSQL("DELETE FROM vault_note")
        db(ctx).execSQL(StoreSql.LINK_NOTES_CLEAR)
    }

    /** The titles of the notes that links are bound to by alias, by link id. */
    fun boundNotes(ctx: Context): Map<Long, String> {
        val out = HashMap<Long, String>()
        db(ctx).rawQuery(StoreSql.LINK_NOTES, null).use { c ->
            while (c.moveToNext()) out[c.getLong(0)] = c.getString(2)
        }
        return out
    }

    /**
     * Merges what a scan found into the link table, a chunk of notes per transaction (the first scan
     * has thousands). Per note, [LinkBinding.plan] decides: a note renamed in the vault (same document
     * id, new name) renames the link that carried its old title; a title you already have (any case)
     * is matched to that link and the link is left exactly as it is; otherwise a new link is made and
     * marked as made by the vault. Then links that are one note's alias are bound to it. Links are
     * never archived or deleted here, whatever happened to the note. Written notes that this could
     * change (a retitle, a kind change, a new or changed binding) are marked dirty.
     */
    fun applyVaultScan(ctx: Context, upserts: List<VaultUpsert>, removed: Collection<String>): VaultMerge {
        val cache = HashMap(vaultCache(ctx))
        val links = allLinks(ctx)
        val entries = ArrayList<LinkEntry>()
        links.forEach { l -> entries.add(LinkEntry(l.id, l.title, l.kind, emptyList(), l.uses, l.archived, l.pinned)) }
        val scanMade = links.filter { it.fromVault }.associateBy { it.id }
        var pos = nextPos(ctx, "link")
        var created = 0
        var matched = 0
        var changed = false

        upserts.chunked(VAULT_CHUNK).forEach { chunk ->
            tx(ctx) { d ->
                chunk.forEach { u ->
                    val n = u.note
                    // A note moved between folders has a new id: it's still the same note.
                    val old = cache[u.docId] ?: u.movedFrom?.let { cache[it] }
                    val plan = LinkBinding.plan(BindNote(u.docId, n.title, n.aliases), n.kind, old?.title, old?.linkId, entries)
                    val linkId: Long
                    when (plan) {
                        is LinkBinding.Plan.Create -> {
                            linkId = d.insertOrThrow("link", null, ContentValues().apply {
                                put("title", n.title)
                                put("kind", n.kind)
                                put("emoji", "")
                                put("pos", pos++)
                                put("pinned", 0)
                                put("archived", 0)
                            })
                            d.execSQL(StoreSql.LINK_SOURCE_ADD, arrayOf<Any>(linkId))
                            entries.add(LinkEntry(linkId, n.title, n.kind, emptyList(), 0, false, false))
                            created++
                        }
                        is LinkBinding.Plan.Rename -> {
                            linkId = plan.linkId
                            d.execSQL(StoreSql.VAULT_RETITLE, arrayOf<Any>(plan.newTitle, linkId))
                            val i = entries.indexOfFirst { it.id == linkId }
                            entries[i] = entries[i].copy(title = plan.newTitle)
                            changed = true
                            matched++
                        }
                        is LinkBinding.Plan.Match -> {
                            linkId = plan.linkId
                            matched++
                        }
                    }
                    if (plan !is LinkBinding.Plan.Create) {
                        // A scan-made link follows its note's tag while you haven't changed the kind yourself.
                        val made = scanMade[linkId]
                        if (old != null && made != null && old.kind != n.kind && made.kind == old.kind) {
                            d.update("link", ContentValues().apply { put("kind", n.kind) }, "id=?", args(linkId))
                            val i = entries.indexOfFirst { it.id == linkId }
                            entries[i] = entries[i].copy(kind = n.kind)
                            changed = true
                        }
                    }
                    d.execSQL(
                        StoreSql.VAULT_UPSERT,
                        arrayOf<Any>(u.docId, u.name, u.modified, n.title, n.kind, VaultNotes.packAliases(n.aliases), linkId),
                    )
                    cache[u.docId] = VaultCacheRow(u.docId, u.name, u.modified, n.kind, linkId, n.title)
                }
            }
        }
        removed.chunked(VAULT_CHUNK).forEach { chunk ->
            tx(ctx) { d -> chunk.forEach { d.execSQL(StoreSql.VAULT_DELETE, arrayOf<Any>(it)) } }
        }

        if (rebindAliases(ctx, entries, scanMade.keys)) changed = true
        if (changed) markWrittenDirty(ctx)
        return VaultMerge(created, matched, removed.size)
    }

    /** Re-binds links to the notes that have them as an alias. True when the bindings changed. */
    private fun rebindAliases(ctx: Context, entries: List<LinkEntry>, scanMade: Set<Long>): Boolean {
        val notes = ArrayList<BindNote>()
        val titles = HashMap<String, String>()
        db(ctx).rawQuery(StoreSql.VAULT_NOTES, null).use { c ->
            while (c.moveToNext()) {
                notes.add(BindNote(c.getString(0), c.getString(1), VaultNotes.unpackAliases(c.getString(2))))
                titles[c.getString(0)] = c.getString(1)
            }
        }
        val want = LinkBinding.aliasBindings(entries.map { BindLink(it.id, it.title, it.archived, it.id in scanMade) }, notes)
            .mapValues { (_, doc) -> doc to titles.getValue(doc) }
        val now = HashMap<Long, Pair<String, String>>()
        db(ctx).rawQuery(StoreSql.LINK_NOTES, null).use { c ->
            while (c.moveToNext()) now[c.getLong(0)] = c.getString(1) to c.getString(2)
        }
        if (want == now) return false
        tx(ctx) { d ->
            d.execSQL(StoreSql.LINK_NOTES_CLEAR)
            want.forEach { (linkId, b) -> d.execSQL(StoreSql.LINK_NOTE_SET, arrayOf<Any>(linkId, b.first, b.second)) }
        }
        return true
    }

    // --- Smart button order ---

    /**
     * How likely each activity is right now, from the last 8 weeks: starts within an hour of this
     * time of day count most, and it counts for more on the same kind of day (weekday or weekend).
     */
    fun scores(ctx: Context, now: Long): Map<Long, Double> {
        val cal = Calendar.getInstance()
        cal.timeInMillis = now
        val nowMin = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        val nowWeekend = isWeekend(cal)
        val out = HashMap<Long, Double>()
        db(ctx).rawQuery(
            "SELECT activity_id, start_ms FROM entry WHERE start_ms >= ?",
            args(now - 56 * DAY_MS),
        ).use { c ->
            while (c.moveToNext()) {
                cal.timeInMillis = c.getLong(1)
                val m = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
                val raw = Math.abs(m - nowMin)
                val diff = minOf(raw, 1440 - raw)
                var w = if (diff <= 60) 1.0 else if (diff <= 120) 0.5 else 0.0
                if (w > 0.0) {
                    if (isWeekend(cal) == nowWeekend) w *= 1.5
                    val id = c.getLong(0)
                    out[id] = (out[id] ?: 0.0) + w
                }
            }
        }
        return out
    }

    private fun isWeekend(cal: Calendar): Boolean {
        val d = cal.get(Calendar.DAY_OF_WEEK)
        return d == Calendar.SATURDAY || d == Calendar.SUNDAY
    }

    fun picks(all: List<Act>, cur: Act?, n: Int, scores: Map<Long, Double>, smart: Boolean): List<Act> =
        LogRules.picks(all, cur, n, scores, smart)

    // --- The Now hub (hub/PROTOCOL.md; the sync itself is in HubSync.kt) ---
    //
    // export_state, target 'hub': one row per record the hub knows about. local_key is the record's
    // global id; remote_id is "<letter>:<local row id>:<diary day key>" (the day only for entries and
    // moments); content_hash is the hash last sent or applied; synced_at holds its version.

    /** What the sync remembers about one record. [localId] 0 and [hash] "-" for a deleted one. */
    class HubRow(val gid: String, val letter: Char, val localId: Long, val day: String, val hash: String, val v: Long)

    fun hubRows(ctx: Context): Map<String, HubRow> {
        val out = HashMap<String, HubRow>()
        db(ctx).rawQuery("SELECT local_key, remote_id, content_hash, synced_at FROM export_state WHERE target = ?", args(HUB)).use { c ->
            while (c.moveToNext()) {
                val parts = c.getString(1).split(':')
                val letter = parts.getOrNull(0)?.firstOrNull() ?: continue
                val local = parts.getOrNull(1)?.toLongOrNull() ?: continue
                out[c.getString(0)] = HubRow(c.getString(0), letter, local, parts.getOrNull(2) ?: "", c.getString(2), c.getLong(3))
            }
        }
        return out
    }

    fun saveHubRows(ctx: Context, rows: Collection<HubRow>) {
        if (rows.isEmpty()) return
        tx(ctx) { d ->
            rows.forEach { r ->
                d.execSQL(
                    "INSERT OR REPLACE INTO export_state (target, local_key, remote_id, content_hash, synced_at) VALUES (?, ?, ?, ?, ?)",
                    arrayOf<Any>(HUB, r.gid, "${r.letter}:${r.localId}:${r.day}", r.hash, r.v),
                )
            }
        }
    }

    /** export_state, target 'hub-note': local_key the day key, remote_id the record id, content_hash, synced_at the version. */
    fun hubNoteRow(ctx: Context, day: String): HubDayNotes.Sent? =
        db(ctx).rawQuery("SELECT remote_id, content_hash, synced_at FROM export_state WHERE target = ? AND local_key = ?", args(HUB_NOTE, day)).use { c ->
            if (c.moveToFirst()) HubDayNotes.Sent(day, c.getString(0), c.getString(1), c.getLong(2)) else null
        }

    /**
     * Back to "This phone": every day note the PC had moves to 'hub-note-left' (its deletion still to
     * send, its hash kept for the write check) and the 'hub-note' rows are deleted.
     */
    fun handBackHubNotes(ctx: Context) {
        tx(ctx) { d ->
            d.execSQL(StoreSql.HUB_NOTE_HAND_BACK, arrayOf<Any>(HUB_NOTE_LEFT, HUB_NOTE))
            d.execSQL("DELETE FROM export_state WHERE target = ?", arrayOf<Any>(HUB_NOTE))
        }
    }

    /** To the PC again: deletions not sent yet are dropped (the days are sent afresh). */
    fun dropHubNoteRetirements(ctx: Context) {
        db(ctx).execSQL("UPDATE export_state SET remote_id = '' WHERE target = ?", arrayOf<Any>(HUB_NOTE_LEFT))
    }

    /** Day notes whose deletion still has to be sent. */
    fun hubNotesToRetire(ctx: Context): List<HubDayNotes.Sent> {
        val out = ArrayList<HubDayNotes.Sent>()
        db(ctx).rawQuery("SELECT local_key, remote_id, content_hash, synced_at FROM export_state WHERE target = ? AND remote_id <> ''", args(HUB_NOTE_LEFT)).use { c ->
            while (c.moveToNext()) out.add(HubDayNotes.Sent(c.getString(0), c.getString(1), c.getString(2), c.getLong(3)))
        }
        return out
    }

    /** The deletions of these days' notes were sent: the rows stay only for their hash. */
    fun hubNoteRetired(ctx: Context, days: Collection<String>) {
        if (days.isEmpty()) return
        tx(ctx) { d -> days.forEach { d.execSQL("UPDATE export_state SET remote_id = '' WHERE target = ? AND local_key = ?", arrayOf<Any>(HUB_NOTE_LEFT, it)) } }
    }

    /** The last note sent the PC for [day], if the PC ever had it (for DayLedger.handedBack). */
    fun handedBackHash(ctx: Context, day: String): String? =
        db(ctx).rawQuery(StoreSql.HASH_OF_DAY, args(HUB_NOTE_LEFT, day)).use { c -> if (c.moveToFirst()) c.getString(0).ifEmpty { null } else null }

    fun saveHubNoteRows(ctx: Context, rows: Collection<HubDayNotes.Sent>) {
        if (rows.isEmpty()) return
        tx(ctx) { d ->
            rows.forEach { r ->
                d.execSQL(StoreSql.SAVE_HASH, arrayOf<Any>(HUB_NOTE, r.day, r.gid, r.hash, r.v))
            }
        }
    }

    /** Forgets everything the sync knew (a different hub): the next run sends the whole log again. */
    fun forgetHub(ctx: Context) {
        tx(ctx) { d ->
            d.execSQL("DELETE FROM export_state WHERE target = ?", arrayOf<Any>(HUB))
            d.execSQL("DELETE FROM export_day WHERE target = ?", arrayOf<Any>(HUB))
            d.execSQL("DELETE FROM export_state WHERE target = ?", arrayOf<Any>(HUB_NOTE))
            d.execSQL("UPDATE export_state SET remote_id = '' WHERE target = ?", arrayOf<Any>(HUB_NOTE_LEFT))
            d.execSQL(StoreSql.PLANS_UNSENT)
            d.execSQL(StoreSql.STEPS_UNSENT)
        }
    }

    /** Entries that start in [from, to), oldest first, with their links and extras. */
    fun entriesStarting(ctx: Context, from: Long, to: Long): List<Entry> {
        val rows = ArrayList<Entry>()
        db(ctx).rawQuery("SELECT $ENTRY_COLS FROM entry WHERE start_ms >= ? AND start_ms < ? ORDER BY start_ms, id", args(from, to)).use { c ->
            while (c.moveToNext()) rows.add(readEntry(c))
        }
        return withLinksAndExtras(ctx, rows)
    }

    fun entryById(ctx: Context, id: Long): Entry? {
        val e = db(ctx).rawQuery("SELECT $ENTRY_COLS FROM entry WHERE id = ?", args(id)).use { c -> if (c.moveToFirst()) readEntry(c) else null }
            ?: return null
        return withLinksAndExtras(ctx, listOf(e)).first()
    }

    private fun withLinksAndExtras(ctx: Context, rows: List<Entry>): List<Entry> {
        if (rows.isEmpty()) return rows
        val ids = rows.map { it.id }
        val links = HashMap<Long, Set<Long>>()
        ids.chunked(500).forEach { links.putAll(linksFor(ctx, it)) }
        val extras = extrasFor(ctx, ids)
        return rows.map { it.copy(links = links[it.id] ?: emptySet(), extras = extras[it.id] ?: emptySet()) }
    }

    /** A moment with what the hub also carries: its import key and its references, as (kind, id). */
    class HubMoment(val m: Moment, val src: String?, val refs: List<Pair<String, Long>>)

    fun hubMoments(ctx: Context, from: Long, to: Long): List<HubMoment> =
        withSrcAndRefs(ctx, readMoments(ctx, "ts >= ? AND ts < ?", args(from, to)))

    fun hubMomentById(ctx: Context, id: Long): HubMoment? =
        withSrcAndRefs(ctx, readMoments(ctx, "id = ?", args(id))).firstOrNull()

    private fun withSrcAndRefs(ctx: Context, ms: List<Moment>): List<HubMoment> {
        if (ms.isEmpty()) return emptyList()
        val src = HashMap<Long, String>()
        val refs = HashMap<Long, MutableList<Pair<String, Long>>>()
        ms.chunked(500).forEach { chunk ->
            val inList = chunk.joinToString(",") { it.id.toString() }
            db(ctx).rawQuery("SELECT id, source_key FROM moment WHERE source_key IS NOT NULL AND id IN ($inList)", null).use { c ->
                while (c.moveToNext()) src[c.getLong(0)] = c.getString(1)
            }
            db(ctx).rawQuery("SELECT moment_id, kind, ref_id FROM moment_ref WHERE moment_id IN ($inList)", null).use { c ->
                while (c.moveToNext()) refs.getOrPut(c.getLong(0)) { ArrayList() }.add(c.getString(1) to c.getLong(2))
            }
        }
        return ms.map { HubMoment(it, src[it.id], refs[it.id] ?: emptyList()) }
    }

    /**
     * An entry from another device: updates row [id] if it exists, otherwise makes a new one.
     * Returns the row id. Marks the days dirty for every export, like any edit.
     */
    fun hubPutEntry(
        ctx: Context, id: Long?, activityId: Long, start: Long, links: Set<Long>, contextId: Long?, title: String?, extras: Set<Long>,
        atId: Boolean = false, plan: String? = null,
    ): Long {
        if (id != null && startOf(ctx, id) != null) {
            tx(ctx) { d ->
                updateEntry(ctx, id, activityId, start, links, contextId, title, extras)
                d.update("entry", ContentValues().apply { if (plan != null) put("plan", plan) else putNull("plan") }, "id=?", args(id))
            }
            return id
        }
        return tx(ctx) {
            // A restore puts the adopted device's entry back at its own row id ([HubRestore]).
            val nid = insert(ctx, activityId, start, contextId, title, if (atId) id else null, plan)
            writeLinks(ctx, nid, links)
            writeExtras(ctx, nid, extras - activityId)
            nid
        }
    }

    fun hubDeleteEntry(ctx: Context, id: Long) {
        if (startOf(ctx, id) != null) deleteEntry(ctx, id)
    }

    /** A note or feeling from another device: updates row [id] if it exists, otherwise makes one. Returns the row id. */
    fun hubPutMoment(
        ctx: Context, id: Long?, ts: Long, kind: String, title: String, text: String, moodId: Long?, entryId: Long?,
        tags: Collection<Long>, refs: Collection<Pair<String, Long>>, src: String?,
        trackerId: Long? = null, value: String = "", amount: Double? = null, atId: Boolean = false,
    ): Long = tx(ctx) { d ->
        var row = id?.let { i -> d.rawQuery("SELECT ts FROM moment WHERE id = ?", args(i)).use { c -> if (c.moveToFirst()) i to c.getLong(0) else null } }
        if (row == null && src != null) {
            row = d.rawQuery("SELECT id, ts FROM moment WHERE source_key = ?", arrayOf(src)).use { c -> if (c.moveToFirst()) c.getLong(0) to c.getLong(1) else null }
        }
        val v = ContentValues().apply {
            put("ts", ts)
            put("kind", if (kind == MomentKind.FEELING || kind == MomentKind.NOTE || kind == MomentKind.TRACKER || kind == MomentKind.EVENT) kind else MomentKind.NOTE)
            put("title", title)
            put("text", text)
            if (moodId != null) put("mood_id", moodId) else putNull("mood_id")
            if (entryId != null) put("entry_id", entryId) else putNull("entry_id")
            if (src != null) put("source_key", src) else putNull("source_key")
        }
        val mid = if (row != null) {
            d.update("moment", v, "id=?", args(row.first))
            dirtyDay(ctx, row.second)
            row.first
        } else {
            // A restore puts the adopted device's moment back at its own row id ([HubRestore]).
            if (atId && id != null) v.put("id", id)
            d.insertOrThrow("moment", null, v)
        }
        d.delete("moment_tag", "moment_id=?", args(mid))
        writeTags(d, mid, tags)
        d.delete("moment_ref", "moment_id=?", args(mid))
        refs.distinct().forEach { (k, r) -> d.execSQL(StoreSql.INSERT_MOMENT_REF, arrayOf<Any>(mid, k, r)) }
        if (trackerId != null) {
            d.compileStatement(StoreSql.HUB_SET_READING).use { st ->
                st.bindAll(trackerId, value, amount, mid)
                st.executeUpdateDelete()
            }
        } else {
            // No tracker in the record: a row that is a reading keeps its tracker, value and amount.
            d.execSQL(StoreSql.HUB_KEEP_READING, arrayOf<Any>(mid))
        }
        if (trackerId != null) dirtyReading(ctx, ts) else dirtyDay(ctx, ts)
        mid
    }

    fun hubDeleteMoment(ctx: Context, id: Long) {
        val there = db(ctx).rawQuery("SELECT 1 FROM moment WHERE id = ?", args(id)).use { it.moveToFirst() }
        // His own deletion, made on the PC.
        if (there) deleteMoment(ctx, id, confirmedNote = true)
    }

    /**
     * An activity from another device ([HubMerge.act] decided its fields): updates row [id] or makes
     * one. Returns the row id. Never touches "doing nothing" (id 0). A change that shows in what's
     * written out (name, emoji, group, color) redoes the written days, as an edit here does.
     */
    fun hubPutAct(ctx: Context, id: Long?, a: Act): Long {
        val v = ContentValues().apply {
            put("name", a.name)
            put("emoji", a.emoji)
            put("color", a.color)
            put("pos", a.pos)
            put("show_btn", if (a.show) 1 else 0)
            put("grp", a.group)
            put("archived", if (a.archived) 1 else 0)
        }
        val old = id?.takeIf { it != IDLE }?.let { i -> allActs(ctx).firstOrNull { it.id == i } }
        if (old == null) return db(ctx).insertOrThrow("activity", null, v).also { exportersChanged(ctx) }
        db(ctx).update("activity", v, "id=?", args(old.id))
        if (old.name != a.name || old.emoji != a.emoji || old.group != a.group || old.color != a.color) markWrittenDirty(ctx)
        return old.id
    }

    /** A person, place or context from another device ([HubMerge.link]): updates row [id] or makes one. Returns the row id. */
    fun hubPutLink(ctx: Context, id: Long?, l: Link): Long {
        val v = ContentValues().apply {
            put("title", l.title)
            put("kind", l.kind)
            put("emoji", l.emoji)
            put("pos", l.pos)
            put("pinned", if (l.pinned) 1 else 0)
            put("archived", if (l.archived) 1 else 0)
        }
        val old = id?.let { i -> db(ctx).rawQuery("SELECT title, kind, emoji FROM link WHERE id = ?", args(i)).use { c -> if (c.moveToFirst()) Triple(c.getString(0), c.getString(1), c.getString(2)) else null } }
        if (id == null || old == null) return db(ctx).insertOrThrow("link", null, v).also { n -> l.garden?.let { GardenPrefs.set(ctx, n, it) }; exportersChanged(ctx) }
        l.garden?.let { GardenPrefs.set(ctx, id, it) }
        db(ctx).update("link", v, "id=?", args(id))
        if (old != Triple(l.title, l.kind, l.emoji)) markWrittenDirty(ctx)
        return id
    }

    /**
     * A mood from another device ([HubMerge.mood]): updates row [id] or makes one. Returns the row
     * id. Never deletes. A change that shows in what's written out (name, emoji, level) redoes the
     * written days, as an edit here does: feelings already logged with it show at its new level.
     */
    fun hubPutMood(ctx: Context, id: Long?, m: Mood): Long {
        val name = m.name.trim()
        val emoji = m.emoji.trim()
        val level = m.level.coerceIn(1, 5)
        val arch = if (m.archived) 1L else 0L
        val old = id?.let { i -> allMoods(ctx).firstOrNull { it.id == i } }
        if (old == null) {
            // A new one goes after the others of its level, as one added here does (the record's pos isn't used).
            val nid = tx(ctx) { d ->
                val pos = moodRoom(d, level)
                d.compileStatement(StoreSql.HUB_INSERT_MOOD).use { st ->
                    st.bindAll(name, emoji, level.toLong(), pos.toLong(), arch)
                    st.executeInsert()
                }
            }
            exportersChanged(ctx)
            return nid
        }
        db(ctx).compileStatement(StoreSql.HUB_UPDATE_MOOD).use { st ->
            st.bindAll(name, emoji, level.toLong(), m.pos.toLong(), arch, old.id)
            st.executeUpdateDelete()
        }
        if (old.name != name || old.emoji != emoji || old.level != level) markWrittenDirty(ctx)
        return old.id
    }

    /** A feeling word from another device ([HubMerge.tag]): updates row [id] or makes one. Returns the row id. Never deletes. */
    fun hubPutTag(ctx: Context, id: Long?, t: FeelingTag): Long {
        val name = t.name.trim()
        val emoji = t.emoji.trim()
        val arch = if (t.archived) 1L else 0L
        val old = id?.let { i -> allTags(ctx).firstOrNull { it.id == i } }
        if (old == null) {
            val nid = db(ctx).compileStatement(StoreSql.HUB_INSERT_TAG).use { st ->
                st.bindAll(name, emoji, t.pos.toLong(), arch)
                st.executeInsert()
            }
            exportersChanged(ctx)
            return nid
        }
        db(ctx).compileStatement(StoreSql.HUB_UPDATE_TAG).use { st ->
            st.bindAll(name, emoji, t.pos.toLong(), arch, old.id)
            st.executeUpdateDelete()
        }
        if (old.name != name || old.emoji != emoji) markWrittenDirty(ctx)
        return old.id
    }

    /**
     * The one-time re-read fills in a moment taken in earlier without its mood or feeling words
     * ([HubMerge.fill]): a mood only where it has none, words it doesn't have. Marks its day.
     */
    fun hubFillMoment(ctx: Context, id: Long, mood: Long?, tags: Collection<Long>) {
        val ts = tx(ctx) { d ->
            val ts = d.rawQuery("SELECT ts FROM moment WHERE id = ?", args(id)).use { c -> if (c.moveToFirst()) c.getLong(0) else null }
                ?: return@tx null
            if (mood != null) d.execSQL(StoreSql.HUB_FILL_MOOD, arrayOf<Any>(mood, id))
            tags.distinct().forEach { d.execSQL(StoreSql.HUB_FILL_TAG, arrayOf<Any>(id, it)) }
            ts
        }
        if (ts != null) dirtyDay(ctx, ts)
    }

    /**
     * A tracker from another device ([HubMerge.tracker]): updates row [id] or makes one. Returns the
     * row id. Checked again here, in the same transaction as the write: a tracker with readings keeps
     * its kind and unit, and an existing tracker keeps its preset.
     */
    fun hubPutTracker(ctx: Context, id: Long?, t: Tracker): Long {
        var changed = false
        val rid = tx(ctx) { d ->
            val old = id?.let { i -> allTrackers(ctx).firstOrNull { it.id == i } }
            val locked = old != null && readingCount(ctx, old.id) > 0
            val v = ContentValues().apply {
                put("name", t.name.trim())
                put("emoji", t.emoji.trim())
                put("kind", if (locked) old!!.kind else if (t.kind in TrackerKind.ALL) t.kind else TrackerKind.TOGGLE)
                put("options", Trackers.optionsText(t.options))
                put("unit", if (locked) old!!.unit else t.unit.trim())
                put("pos", t.pos)
                put("archived", if (t.archived) 1 else 0)
                val preset = if (old != null) old.preset else t.preset
                if (preset != null) put("preset", preset) else putNull("preset")
            }
            if (old == null) {
                changed = true
                d.insertOrThrow("tracker", null, v)
            } else {
                d.update("tracker", v, "id=?", args(old.id))
                changed = old.name != t.name.trim() || old.emoji != t.emoji.trim() || old.options != t.options || (!locked && (old.kind != t.kind || old.unit != t.unit.trim()))
                old.id
            }
        }
        if (changed) markWrittenDirty(ctx) else exportersChanged(ctx)
        return rid
    }

    // --- Restoring a phone from the hub (HubRestore; the steps are in HubSync.restore) ---

    /** Whether the log has no entry and no moment: a restore is only offered then. */
    fun logEmpty(ctx: Context): Boolean =
        db(ctx).rawQuery(StoreSql.LOG_ANY, null).use { c -> c.moveToFirst() && c.getLong(0) == 0L }

    private fun raiseCounters(d: SQLiteDatabase, nextIds: Map<String, Long>) {
        nextIds.forEach { (table, at) ->
            d.execSQL(StoreSql.RESTORE_SEQ_ADD, arrayOf<Any>(table, table))
            d.execSQL(StoreSql.RESTORE_SEQ_RAISE, arrayOf<Any>(at, table))
        }
    }

    /**
     * The step before a restore adopts the old install's id, in one transaction: only while the log
     * is still empty, the entry and moment counters go above every id the old install used (so a tap
     * from now on never gets one of its ids). False: something was logged meanwhile; nothing changed.
     */
    fun hubRestoreClaim(ctx: Context, nextIds: Map<String, Long>): Boolean = tx(ctx) { d ->
        val empty = d.rawQuery(StoreSql.LOG_ANY, null).use { c -> c.moveToFirst() && c.getLong(0) == 0L }
        if (empty) raiseCounters(d, nextIds)
        empty
    }

    /**
     * A restore's plan, in one transaction (so an interrupted one is either all there or not at
     * all): the sync [rows] (records mapped onto rows here, deletions remembered, rows sent under a
     * fresh id), the rows made ahead for records that are new here ([placeholders]: letter, id),
     * and each table's next id raised to at least [nextIds] (table name → next id).
     * The (now) notes this install sent before (under its old id) are forgotten, and the old
     * install's ([notes]) remembered as sent, so a day that renders the same isn't sent again.
     */
    fun hubRestorePrepare(ctx: Context, rows: Collection<HubRow>, placeholders: Collection<Pair<Char, Long>>, nextIds: Map<String, Long>, notes: Collection<HubDayNotes.Sent>) {
        tx(ctx) { d ->
            raiseCounters(d, nextIds)
            placeholders.forEach { (letter, id) ->
                val sql = when (letter) {
                    HubRecords.ACT -> StoreSql.RESTORE_ACT_ROW
                    HubRecords.LINK -> StoreSql.RESTORE_LINK_ROW
                    HubRecords.MOOD -> StoreSql.RESTORE_MOOD_ROW
                    HubRecords.TAG -> StoreSql.RESTORE_TAG_ROW
                    HubRecords.TRACKER -> StoreSql.RESTORE_TRACKER_ROW
                    else -> throw IllegalArgumentException("letter $letter")
                }
                d.execSQL(sql, arrayOf<Any>(id))
            }
            saveHubRows(ctx, rows)
            d.execSQL("DELETE FROM export_state WHERE target = ?", arrayOf<Any>(HUB_NOTE))
            saveHubNoteRows(ctx, notes)
        }
    }

    /** A tracker a restore made gets the preset its record has (the row made ahead had none). */
    fun hubRestoreTrackerPreset(ctx: Context, id: Long, preset: String) {
        db(ctx).execSQL(StoreSql.RESTORE_TRACKER_PRESET, arrayOf<Any>(preset, id))
    }

    /**
     * After a restore: every day with something on it is written out again (the (now) notes, the
     * calendar, the notes for the PC), each by its own rules, since this install never wrote them.
     */
    fun restoredDaysDirty(ctx: Context) {
        val days = hubAllDays(ctx)
        listOf(OBSIDIAN, CALENDAR, HUB_NOTE).forEach { markDaysDirty(ctx, it, days) }
        exportersChanged(ctx)
    }

    /** Every diary day with an entry or a moment, for the first send of a whole log. */
    fun hubAllDays(ctx: Context): List<Long> {
        val days = java.util.TreeSet<Long>()
        db(ctx).rawQuery("SELECT start_ms FROM entry UNION ALL SELECT ts FROM moment", null).use { c ->
            while (c.moveToNext()) days.add(DiaryDay.start(c.getLong(0)))
        }
        return days.toList()
    }
}

object Prefs {
    private fun p(ctx: Context) = ctx.getSharedPreferences("now", Context.MODE_PRIVATE)

    /** The last tap on a plan's step, while it can be undone; the step "Something else" hides; and whether titles show on the lock screen. */
    /** Mom's shower or walk to tick in Momma Log ([MommaTick]): only while it's offered, never synced. */
    fun mommaTick(ctx: Context): MommaTick.Tick? = MommaTick.Tick.decode(p(ctx).getString("momma_tick", null))
    fun setMommaTick(ctx: Context, t: MommaTick.Tick?) = p(ctx).edit().putString("momma_tick", t?.encode()).commit().let { }

    fun planUndo(ctx: Context): PlanSteps.Undo? = PlanSteps.Undo.decode(p(ctx).getString("plan_undo", null))
    fun setPlanUndo(ctx: Context, u: PlanSteps.Undo?) = p(ctx).edit().putString("plan_undo", u?.encode()).commit().let { }
    /** The step records that acted on Now here ([PlanFollow.key]), so none acts twice. */
    fun planFollowed(ctx: Context): List<String> = p(ctx).getString("plan_followed", null)?.split('\n')?.filter { it.isNotEmpty() }.orEmpty()
    fun setPlanFollowed(ctx: Context, keys: List<String>) = p(ctx).edit().putString("plan_followed", keys.joinToString("\n")).commit().let { }
    fun planHush(ctx: Context): String? = p(ctx).getString("plan_hush", null)
    fun setPlanHush(ctx: Context, key: String?) = p(ctx).edit().putString("plan_hush", key).commit().let { }
    fun planTitlesOnLock(ctx: Context): Boolean = p(ctx).getBoolean("plan_titles_lock", false)
    fun setPlanTitlesOnLock(ctx: Context, on: Boolean) = p(ctx).edit().putBoolean("plan_titles_lock", on).apply()

    /** The widget is just what's on, and opens the ring in Flick. */
    fun flickRing(ctx: Context): Boolean = p(ctx).getBoolean("flick_ring", false)
    fun setFlickRing(ctx: Context, on: Boolean) = p(ctx).edit().putBoolean("flick_ring", on).apply()

    fun lockNotification(ctx: Context): Boolean = p(ctx).getBoolean("notif", true)
    fun setLockNotification(ctx: Context, on: Boolean) = p(ctx).edit().putBoolean("notif", on).apply()

    fun smartOrder(ctx: Context): Boolean = p(ctx).getBoolean("smart", true)
    fun setSmartOrder(ctx: Context, on: Boolean) = p(ctx).edit().putBoolean("smart", on).apply()

    fun stepMinutes(ctx: Context): Int = p(ctx).getInt("tap_again", 0)
    fun setStepMinutes(ctx: Context, v: Int) = p(ctx).edit().putInt("tap_again", v).apply()

    fun lockButtons(ctx: Context): Int = p(ctx).getInt("lock_buttons", 5)
    fun setLockButtons(ctx: Context, v: Int) = p(ctx).edit().putInt("lock_buttons", v).apply()

    /** The check-in flow after a switch: which steps it asks, and whether skipping keeps the defaults. */
    fun flowSettings(ctx: Context): FlowSettings = p(ctx).let {
        FlowSettings(
            where = it.getBoolean("flow_where", true),
            who = it.getBoolean("flow_who", true),
            feeling = it.getBoolean("flow_feeling", true),
            keepDefaults = it.getBoolean("flow_keep", true),
        )
    }
    fun setFlowSetting(ctx: Context, key: String, on: Boolean) = p(ctx).edit().putBoolean(key, on).apply()

    /** Start time: the offset chips (minutes), whether the flow shows them, and when to ask before cutting. */
    fun startOffsets(ctx: Context): List<Int> =
        p(ctx).getString("start_offsets", null)?.let { StartShift.parseOffsets(it) }?.takeIf { it.isNotEmpty() }
            ?: StartShift.DEFAULT_OFFSETS
    fun setStartOffsets(ctx: Context, v: List<Int>) = p(ctx).edit().putString("start_offsets", StartShift.offsetsText(v)).apply()
    fun startInFlow(ctx: Context): Boolean = p(ctx).getBoolean("start_in_flow", true)
    fun setStartInFlow(ctx: Context, on: Boolean) = p(ctx).edit().putBoolean("start_in_flow", on).apply()
    fun askOverMin(ctx: Context): Int = p(ctx).getInt("start_ask_over", 0)
    fun setAskOverMin(ctx: Context, v: Int) = p(ctx).edit().putInt("start_ask_over", v).apply()

    /** The last start adjustment (for Undo and the head line's note) and a ⚠ chip waiting for its second tap. */
    fun shiftUndo(ctx: Context): StartShift.Undo? = StartShift.Undo.decode(p(ctx).getString("start_undo", null))
    fun setShiftUndo(ctx: Context, u: StartShift.Undo?) = p(ctx).edit().putString("start_undo", u?.encode()).commit().let { }
    fun shiftArmed(ctx: Context): StartShift.Armed? = StartShift.Armed.decode(p(ctx).getString("start_armed", null))
    fun setShiftArmed(ctx: Context, a: StartShift.Armed?) = p(ctx).edit().putString("start_armed", a?.encode()).commit().let { }

    /** The running check-in flow (core FlowState.encode), kept across process deaths. */
    fun flowState(ctx: Context): String? = p(ctx).getString("flow_state", null)
    fun setFlowState(ctx: Context, v: String?) {
        // commit: the next tap may come in a new process right after this one dies.
        if (v == null) p(ctx).edit().remove("flow_state").commit() else p(ctx).edit().putString("flow_state", v).commit()
    }

    /** The latest entry you said you were alone on (0: none); people on it say otherwise. */
    fun aloneEntry(ctx: Context): Long = p(ctx).getLong("alone_entry", 0L)
    fun setAloneEntry(ctx: Context, id: Long) = p(ctx).edit().putLong("alone_entry", id).commit().let { }

    // --- Writing reminders and the recap ---

    /** Which reminders are on and when (see [WriteReminder]). The old silent recap notification's on/off choice lives on as [gapHints]. */
    fun writeSettings(ctx: Context): WriteReminder.Settings = p(ctx).let {
        WriteReminder.Settings(
            dayOn = it.getBoolean("write_day_on", true), dayMinute = it.getInt("write_day_time", WriteReminder.DEFAULT_DAY),
            weekOn = it.getBoolean("write_week_on", true), weekMinute = it.getInt("write_week_time", WriteReminder.DEFAULT_WEEK),
        )
    }
    fun setWriteSettings(ctx: Context, s: WriteReminder.Settings) = p(ctx).edit()
        .putBoolean("write_day_on", s.dayOn).putInt("write_day_time", s.dayMinute)
        .putBoolean("write_week_on", s.weekOn).putInt("write_week_time", s.weekMinute).commit().let { }
    /** What was reminded about and what's put off; null until the reminders first ran. */
    fun writeState(ctx: Context): WriteReminder.State? = p(ctx).getString("write_state", null)?.let { WriteReminder.State.decode(it) }
    fun setWriteState(ctx: Context, s: WriteReminder.State) = p(ctx).edit().putString("write_state", s.encode()).commit().let { }

    /** Whether the evening reminder says "2 gaps to fill first". */
    fun gapHints(ctx: Context): Boolean = p(ctx).getBoolean("recap_on", true)
    fun setGapHints(ctx: Context, on: Boolean) = p(ctx).edit().putBoolean("recap_on", on).apply()
    fun recapSettings(ctx: Context): RecapSettings = RecapSettings(
        minGapMinutes = p(ctx).getInt("recap_min_gap", 30),
        countNoPlace = p(ctx).getBoolean("recap_no_place", true),
    )
    fun setRecapMinGap(ctx: Context, v: Int) = p(ctx).edit().putInt("recap_min_gap", v).apply()
    fun setRecapNoPlace(ctx: Context, on: Boolean) = p(ctx).edit().putBoolean("recap_no_place", on).apply()

    // --- Obsidian vault ---

    /** The folder you picked (a document tree URI), the vault's root folder inside it, and its name. */
    fun vaultTree(ctx: Context): String? = p(ctx).getString("vault_tree", null)
    fun vaultRoot(ctx: Context): String? = p(ctx).getString("vault_root", null)
    fun vaultName(ctx: Context): String = p(ctx).getString("vault_name", "") ?: ""

    fun setVault(ctx: Context, tree: String?, root: String?, name: String) = p(ctx).edit()
        .putString("vault_tree", tree).putString("vault_root", root).putString("vault_name", name).apply()

    fun vaultLastExport(ctx: Context): Long = p(ctx).getLong("vault_last_export", 0L)
    fun setVaultLastExport(ctx: Context, v: Long) = p(ctx).edit().putLong("vault_last_export", v).apply()

    /** What went wrong the last time, or blank. */
    fun vaultError(ctx: Context): String = p(ctx).getString("vault_error", "") ?: ""
    fun setVaultError(ctx: Context, v: String) = p(ctx).edit().putString("vault_error", v).apply()

    /** What went wrong the last time the vault was scanned, or blank. */
    fun vaultScanError(ctx: Context): String = p(ctx).getString("vault_scan_error", "") ?: ""
    fun setVaultScanError(ctx: Context, v: String) = p(ctx).edit().putString("vault_scan_error", v).apply()

    fun vaultLastScan(ctx: Context): Long = p(ctx).getLong("vault_last_scan", 0L)

    /** The last scan's whole-vault counts: notes indexed and folders walked. */
    fun indexCounts(ctx: Context): Pair<Int, Int> = p(ctx).getInt("index_notes", 0) to p(ctx).getInt("index_folders", 0)
    fun setIndexCounts(ctx: Context, notes: Int, folders: Int) = p(ctx).edit().putInt("index_notes", notes).putInt("index_folders", folders).apply()

    /** When the daily notes were last read for the people and places ranking. */
    fun rankLastRead(ctx: Context): Long = p(ctx).getLong("rank_last_read", 0L)
    fun setRankLastRead(ctx: Context, v: Long) = p(ctx).edit().putLong("rank_last_read", v).apply()
    fun vaultScanText(ctx: Context): String = p(ctx).getString("vault_scan_text", "") ?: ""
    fun setVaultScan(ctx: Context, at: Long, text: String) = p(ctx).edit()
        .putLong("vault_last_scan", at).putString("vault_scan_text", text).apply()

    /** Days made only of Daylio-imported check-ins are written too (off by default). */
    fun exportImported(ctx: Context): Boolean = p(ctx).getBoolean("export_imported", false)
    fun setExportImported(ctx: Context, on: Boolean) = p(ctx).edit().putBoolean("export_imported", on).apply()

    /**
     * Who writes the (now) notes: false (the default) this phone, into the vault folder; true the PC,
     * from the rendered notes this phone sends through the hub (record kind `day`). While it's the
     * PC, the phone never writes into the vault (it still reads it for the index).
     */
    /** Days the last write run left alone because the PC's note hasn't arrived through Obsidian Sync yet. */
    fun vaultWaiting(ctx: Context): Int = p(ctx).getInt("vault_waiting", 0)
    fun setVaultWaiting(ctx: Context, n: Int) = p(ctx).edit().putInt("vault_waiting", n).apply()

    fun notesByPc(ctx: Context): Boolean = p(ctx).getBoolean("notes_by_pc", false)
    fun setNotesByPc(ctx: Context, on: Boolean) = p(ctx).edit().putBoolean("notes_by_pc", on).apply()

    // --- Calendar ---

    /** Writing the log into the calendar: off until you turn it on. */
    fun calOn(ctx: Context): Boolean = p(ctx).getBoolean("cal_on", false)
    fun setCalOn(ctx: Context, on: Boolean) = p(ctx).edit().putBoolean("cal_on", on).apply()

    /** The log calendar (with one per area, the one for anything that has no area of its own), with its identity. */
    fun calLog(ctx: Context): CalRef? = CalRef.decode(p(ctx).getString("cal_log_ref", null))
    fun setCalLog(ctx: Context, ref: CalRef?) = p(ctx).edit().putString("cal_log_ref", ref?.encode()).apply()

    /** One log calendar per area instead of one for everything. */
    fun calPerArea(ctx: Context): Boolean = p(ctx).getBoolean("cal_per_area", false)
    fun setCalPerArea(ctx: Context, on: Boolean) = p(ctx).edit().putBoolean("cal_per_area", on).apply()

    /** With one log calendar per area: area identity key to its log calendar. */
    fun calAreaLogs(ctx: Context): Map<String, CalRef> = CalendarSetup.decodeAreaLogs(p(ctx).getString("cal_area_logs_v2", ""))
    fun setCalAreaLogs(ctx: Context, m: Map<String, CalRef>) =
        p(ctx).edit().putString("cal_area_logs_v2", CalendarSetup.encodeAreaLogs(m)).apply()

    /** Color keys an account's calendar refused, as "account key<RS>color key": never tried again. */
    fun calRefusedColors(ctx: Context): Set<String> = p(ctx).getStringSet("cal_refused_colors", emptySet())?.toSet() ?: emptySet()
    fun addCalRefusedColor(ctx: Context, accountKey: String, colorKey: String) {
        val next = calRefusedColors(ctx) + (accountKey + CalRef.SEP_PAIR + colorKey)
        p(ctx).edit().putStringSet("cal_refused_colors", next).apply()
    }

    /** Planned events move their activity to the first button. */
    fun calNudge(ctx: Context): Boolean = p(ctx).getBoolean("cal_nudge", true)
    fun setCalNudge(ctx: Context, on: Boolean) = p(ctx).edit().putBoolean("cal_nudge", on).apply()

    fun calRules(ctx: Context): List<KeywordRule> = PlannedNudge.decode(p(ctx).getString("cal_rules", ""))
    fun setCalRules(ctx: Context, rules: List<KeywordRule>) = p(ctx).edit().putString("cal_rules", PlannedNudge.encode(rules)).apply()

    fun calError(ctx: Context): String = p(ctx).getString("cal_error", "") ?: ""
    fun setCalError(ctx: Context, v: String) = p(ctx).edit().putString("cal_error", v).apply()

    fun calLastExport(ctx: Context): Long = p(ctx).getLong("cal_last_export", 0L)
    fun setCalLastExport(ctx: Context, v: Long) = p(ctx).edit().putLong("cal_last_export", v).apply()

    /** The outcome of the last "Remove log events from …", in words. */
    fun calInfo(ctx: Context): String = p(ctx).getString("cal_info", "") ?: ""
    fun setCalInfo(ctx: Context, v: String) = p(ctx).edit().putString("cal_info", v).apply()

    /** What the last "Test calendar" found, in words. */
    fun calTest(ctx: Context): String = p(ctx).getString("cal_test", "") ?: ""
    fun setCalTest(ctx: Context, v: String) = p(ctx).edit().putString("cal_test", v).apply()

    /** Calendar access was asked for at least once (a denial after that needs App info). */
    fun calAsked(ctx: Context): Boolean = p(ctx).getBoolean("cal_asked", false)
    fun setCalAsked(ctx: Context) = p(ctx).edit().putBoolean("cal_asked", true).apply()

    // --- Toggl ---

    /** The API token, in this app's private storage (the app has allowBackup off). Never shown whole, never logged. */
    fun togglToken(ctx: Context): String? = secret(ctx).getString("toggl_token", null)?.takeIf { it.isNotBlank() }
    fun setTogglToken(ctx: Context, v: String?) = secret(ctx).edit().putString("toggl_token", v).commit().let { }

    /** The token has a preferences file of its own, which data_extraction_rules.xml keeps out of device transfers. */
    private fun secret(ctx: Context) = ctx.getSharedPreferences("toggl_secret", Context.MODE_PRIVATE)

    /** Whose Toggl account the token is (the /me id; 0 when not known), to tell a new account from the same one. */
    fun togglUserId(ctx: Context): Long = p(ctx).getLong("toggl_user", 0L)
    fun setTogglUserId(ctx: Context, v: Long) = p(ctx).edit().putLong("toggl_user", v).apply()

    /** Keys of sent entries that couldn't be settled (several matches, or the lookup was refused), for the status line. */
    fun togglUnresolved(ctx: Context): Set<String> = p(ctx).getStringSet("toggl_unresolved", emptySet())?.toSet() ?: emptySet()
    fun setTogglUnresolved(ctx: Context, v: Set<String>) = p(ctx).edit().putStringSet("toggl_unresolved", v).apply()

    /** The workspace entries go to (0: none chosen), and its name. */
    fun togglWorkspace(ctx: Context): Long = p(ctx).getLong("toggl_ws", 0L)
    fun togglWorkspaceName(ctx: Context): String = p(ctx).getString("toggl_ws_name", "") ?: ""
    fun setTogglWorkspace(ctx: Context, id: Long, name: String) = p(ctx).edit().putLong("toggl_ws", id).putString("toggl_ws_name", name).apply()

    /** Sending to Toggl: off until you turn it on. */
    fun togglOn(ctx: Context): Boolean = p(ctx).getBoolean("toggl_on", false)
    fun setTogglOn(ctx: Context, on: Boolean) = p(ctx).edit().putBoolean("toggl_on", on).apply()

    /** Moods and feelings in descriptions: off by default. Notes: on by default. */
    fun togglCheckIns(ctx: Context): Boolean = p(ctx).getBoolean("toggl_checkins", false)
    fun setTogglCheckIns(ctx: Context, on: Boolean) = p(ctx).edit().putBoolean("toggl_checkins", on).apply()
    fun togglNotes(ctx: Context): Boolean = p(ctx).getBoolean("toggl_notes", true)
    fun setTogglNotes(ctx: Context, on: Boolean) = p(ctx).edit().putBoolean("toggl_notes", on).apply()

    /** The first diary day to send (its start, ms); 0 sends everything; -1 is not chosen yet (the day it is turned on). */
    fun togglFrom(ctx: Context): Long = p(ctx).getLong("toggl_from", -1L)
    fun setTogglFrom(ctx: Context, v: Long) = p(ctx).edit().putLong("toggl_from", v).apply()

    fun togglLastSync(ctx: Context): Long = p(ctx).getLong("toggl_last", 0L)
    fun setTogglLastSync(ctx: Context, v: Long) = p(ctx).edit().putLong("toggl_last", v).apply()

    /** What went wrong the last time, or blank. */
    fun togglError(ctx: Context): String = p(ctx).getString("toggl_error", "") ?: ""
    fun setTogglError(ctx: Context, v: String) = p(ctx).edit().putString("toggl_error", v).apply()

    /** Notices from the last run (tags Toggl refused, a plan without projects), or blank. */
    fun togglInfo(ctx: Context): String = p(ctx).getString("toggl_info", "") ?: ""
    fun setTogglInfo(ctx: Context, v: String) = p(ctx).edit().putString("toggl_info", v).apply()

    /** Not before this time (ms) is the next attempt; 0 for none. Kept so a restart doesn't forget a back-off. */
    fun togglNextAt(ctx: Context): Long = p(ctx).getLong("toggl_next", 0L)
    fun setTogglNextAt(ctx: Context, v: Long) = p(ctx).edit().putLong("toggl_next", v).apply()

    /** Failed runs in a row (the quota doesn't count), for the back-off. */
    fun togglFailures(ctx: Context): Int = p(ctx).getInt("toggl_failures", 0)
    fun setTogglFailures(ctx: Context, v: Int) = p(ctx).edit().putInt("toggl_failures", v).apply()

    /** A problem waiting won't fix (token refused, plan): nothing is retried until you ask. Blank when none. */
    fun togglFatal(ctx: Context): String = p(ctx).getString("toggl_fatal", "") ?: ""
    fun setTogglFatal(ctx: Context, v: String) = p(ctx).edit().putString("toggl_fatal", v).apply()

    /** The request count and Toggl's quota words, as [com.jono.nowwidget.core.RequestBudget] writes them. */
    fun togglBudget(ctx: Context): String? = p(ctx).getString("toggl_budget", null)
    fun setTogglBudget(ctx: Context, v: String) = p(ctx).edit().putString("toggl_budget", v).commit().let { }

    /** "Remove sent entries" is under way (it carries on within the quota), and how many it has removed so far. */
    fun togglRemoving(ctx: Context): Boolean = p(ctx).getBoolean("toggl_removing", false)
    fun setTogglRemoving(ctx: Context, v: Boolean) = p(ctx).edit().putBoolean("toggl_removing", v).apply()
    fun togglRemoved(ctx: Context): Int = p(ctx).getInt("toggl_removed", 0)
    fun setTogglRemoved(ctx: Context, v: Int) = p(ctx).edit().putInt("toggl_removed", v).apply()

    /** Projects known in a workspace, lowercase name to id (one `workspace<TAB>id<TAB>name` line each). */
    fun togglProjects(ctx: Context, ws: Long): Map<String, Long> {
        val out = HashMap<String, Long>()
        (p(ctx).getString("toggl_projects", "") ?: "").lines().forEach { line ->
            val f = line.split('\t')
            if (f.size == 3 && f[0] == ws.toString()) f[1].toLongOrNull()?.let { out[f[2]] = it }
        }
        return out
    }

    fun addTogglProjects(ctx: Context, ws: Long, add: Map<String, Long>) {
        val keep = (p(ctx).getString("toggl_projects", "") ?: "").lines().filter { l ->
            val f = l.split('\t')
            f.size == 3 && !(f[0] == ws.toString() && f[2] in add)
        }
        val lines = keep + add.map { (name, id) -> "$ws\t$id\t" + name.replace('\t', ' ').replace('\n', ' ') }
        p(ctx).edit().putString("toggl_projects", lines.joinToString("\n")).apply()
    }

    /** The workspace's projects were listed once, so a missing name is created, not searched for again. */
    fun togglProjectsListed(ctx: Context, ws: Long): Boolean = ws.toString() in (p(ctx).getStringSet("toggl_listed", emptySet()) ?: emptySet())
    fun setTogglProjectsListed(ctx: Context, ws: Long, on: Boolean) {
        val now = p(ctx).getStringSet("toggl_listed", emptySet()) ?: emptySet()
        p(ctx).edit().putStringSet("toggl_listed", if (on) now + ws.toString() else now - ws.toString()).apply()
    }

    fun forgetTogglProject(ctx: Context, ws: Long, key: String) {
        val keep = (p(ctx).getString("toggl_projects", "") ?: "").lines().filter { l ->
            val f = l.split('\t')
            f.size == 3 && !(f[0] == ws.toString() && f[2] == key)
        }
        p(ctx).edit().putString("toggl_projects", keep.joinToString("\n")).apply()
    }

    /** Project names Toggl refused, as `workspace<TAB>lowercase name`: not tried again until "Send now". */
    fun togglRefusedProject(ctx: Context, ws: Long, key: String): Boolean = "$ws\t$key" in (p(ctx).getStringSet("toggl_refused", emptySet()) ?: emptySet())
    fun addTogglRefusedProject(ctx: Context, ws: Long, key: String) =
        p(ctx).edit().putStringSet("toggl_refused", (p(ctx).getStringSet("toggl_refused", emptySet()) ?: emptySet()) + "$ws\t$key").apply()

    /** "Send now" gives refused project names, and a plan that wouldn't make projects, another try. */
    fun clearTogglProjectRefusals(ctx: Context) =
        p(ctx).edit().remove("toggl_refused").remove("toggl_noproj").apply()

    /** Toggl wouldn't make projects on this workspace's plan: entries go without one. */
    fun togglNoProjects(ctx: Context, ws: Long): Boolean = ws.toString() in (p(ctx).getStringSet("toggl_noproj", emptySet()) ?: emptySet())
    fun setTogglNoProjects(ctx: Context, ws: Long) =
        p(ctx).edit().putStringSet("toggl_noproj", (p(ctx).getStringSet("toggl_noproj", emptySet()) ?: emptySet()) + ws.toString()).apply()
}
