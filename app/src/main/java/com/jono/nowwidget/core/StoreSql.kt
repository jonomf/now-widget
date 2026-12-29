package com.jono.nowwidget.core

/**
 * The Store's SQL for the things that can lose or duplicate data, kept here so
 * tools/test_store_sql.py can run the very same statements against SQLite.
 *
 * Same rules as Schema.kt: one plain string literal per line, no templates, no escapes.
 * Placeholders are `?`, bound in order.
 */
object StoreSql {
    // BEGIN STORE_SQL
    /**
     * Deleting an entry never deletes its notes, feelings or readings. Run after DELETE_ENTRY: each
     * of its moments goes on the entry that now covers its time (the latest one starting at or
     * before it), or becomes loose when that's idle or there's none (gone entry id).
     */
    const val REATTACH_MOMENTS = "UPDATE moment SET entry_id = (SELECT CASE WHEN e.activity_id = 0 THEN NULL ELSE e.id END FROM entry e WHERE e.start_ms <= moment.ts ORDER BY e.start_ms DESC, e.id DESC LIMIT 1) WHERE entry_id = ?"
    /**
     * Deleting an idle entry, run after DELETE_ENTRY: the loose moments made in its time (a note
     * while nothing was on) go on the entry that covers them now. Imported ones stay as they are
     * (from, to: the gone entry's start and the next entry's start).
     */
    const val REATTACH_LOOSE_IN_SPAN = "UPDATE moment SET entry_id = (SELECT CASE WHEN e.activity_id = 0 THEN NULL ELSE e.id END FROM entry e WHERE e.start_ms <= moment.ts ORDER BY e.start_ms DESC, e.id DESC LIMIT 1) WHERE entry_id IS NULL AND source_key IS NULL AND ts >= ? AND ts < ?"
    /** The times of an entry's moments, to mark their days before they move (entry id). */
    const val MOMENT_TIMES_OF_ENTRY = "SELECT ts FROM moment WHERE entry_id = ?"
    /**
     * Whether the latest entry holds anything you wrote or logged: a moment on it, or a loose one in
     * its time (a note made while idle). Such an entry is never a mistake to undo (entry id, its start).
     */
    const val LATEST_HOLDS_MOMENTS = "SELECT 1 FROM moment WHERE entry_id = ? OR (entry_id IS NULL AND ts >= ?) LIMIT 1"
    const val DELETE_ENTRY_LINKS = "DELETE FROM entry_link WHERE entry_id = ?"
    const val DELETE_ENTRY = "DELETE FROM entry WHERE id = ?"

    /** Context is sticky: the context of the last non-idle entry. */
    const val LAST_CONTEXT = "SELECT context_id FROM entry WHERE activity_id <> 0 ORDER BY start_ms DESC, id DESC LIMIT 1"

    /** The context of the last non-idle entry before one (start, start, id). */
    const val CONTEXT_BEFORE = "SELECT context_id FROM entry WHERE activity_id <> 0 AND (start_ms < ? OR (start_ms = ? AND id < ?)) ORDER BY start_ms DESC, id DESC LIMIT 1"

    /** Check-in flow: the place of the latest entry with one before an entry (start, start, id). */
    const val LAST_PLACE_BEFORE = "SELECT el.link_id FROM entry e JOIN entry_link el ON el.entry_id = e.id JOIN link l ON l.id = el.link_id WHERE l.kind = 'place' AND (e.start_ms < ? OR (e.start_ms = ? AND e.id < ?)) ORDER BY e.start_ms DESC, e.id DESC, el.link_id LIMIT 1"

    /** Check-in flow: the last non-idle entry before an entry (start, start, id), for its people. */
    const val PREV_NON_IDLE = "SELECT id FROM entry WHERE activity_id <> 0 AND (start_ms < ? OR (start_ms = ? AND id < ?)) ORDER BY start_ms DESC, id DESC LIMIT 1"

    /** Check-in flow ranking: every link use since a time, leaving one entry out (since, entry id). */
    const val LINK_USES_SINCE = "SELECT el.link_id, e.start_ms FROM entry_link el JOIN entry e ON e.id = el.entry_id WHERE e.start_ms >= ? AND e.id <> ?"

    /** Free-written titles, newest first, with their category (for suggestions and categories). */
    const val TITLES_RECENT = "SELECT title, start_ms, activity_id, id FROM entry WHERE title IS NOT NULL AND title <> '' ORDER BY start_ms DESC, id DESC LIMIT 2000"

    /** "Make this an activity": the entries of one title go to the new activity, as plain entries (activity, id). */
    const val ENTRY_TO_ACTIVITY = "UPDATE entry SET activity_id = ?, title = NULL WHERE id = ?"

    /** Mention index (schema v5): the dated notes read, what each mentions, and the score per link. */
    const val DAY_NOTES = "SELECT doc_id, name, modified FROM day_note"
    const val DAY_NOTE_UPSERT = "INSERT OR REPLACE INTO day_note (doc_id, name, modified, day) VALUES (?, ?, ?, ?)"
    const val DAY_NOTE_DELETE = "DELETE FROM day_note WHERE doc_id = ?"
    const val DAY_NOTE_COUNT = "SELECT COUNT(*) FROM day_note"
    const val MENTIONS_OF_NOTE_CLEAR = "DELETE FROM mention WHERE doc_id = ?"
    const val MENTION_ADD = "INSERT OR REPLACE INTO mention (doc_id, target, spelled, day, at_count, w_count) VALUES (?, ?, ?, ?, ?, ?)"
    const val MENTIONS_ALL = "SELECT doc_id, target, spelled, day, at_count, w_count FROM mention"
    const val VAULT_RANK_CLEAR = "DELETE FROM vault_rank"
    const val VAULT_RANK_SET = "INSERT OR REPLACE INTO vault_rank (link_id, score) VALUES (?, ?)"
    const val VAULT_RANKS = "SELECT link_id, score FROM vault_rank"

    /** A person or place the mentions made (it has no note of its own): marked so, like scan-made links. */
    const val LINK_SOURCE_MENTIONS = "INSERT OR IGNORE INTO link_source (link_id, source) VALUES (?, 'mentions')"
    const val LINK_SOURCES = "SELECT link_id, source FROM link_source"
    /** A scan-made link of an untagged note given its kind by the mentions, once (never again, so a change of yours stays). */
    const val LINK_KIND_FROM_MENTIONS = "UPDATE link_source SET source = 'vault-kind' WHERE link_id = ? AND source = 'vault'"

    /**
     * Merging two links for one person or place (keep, drop): every use moves to the kept one; where
     * an entry or moment already has both, the duplicate row goes, so nothing is ever lost.
     */
    const val MERGE_ENTRY_LINKS = "UPDATE OR IGNORE entry_link SET link_id = ? WHERE link_id = ?"
    const val MERGE_ENTRY_LINKS_LEFT = "DELETE FROM entry_link WHERE link_id = ?"
    const val MERGE_CONTEXTS = "UPDATE entry SET context_id = ? WHERE context_id = ?"
    const val MERGE_MOMENT_REFS = "UPDATE OR IGNORE moment_ref SET ref_id = ? WHERE kind = 'link' AND ref_id = ?"
    const val MERGE_MOMENT_REFS_LEFT = "DELETE FROM moment_ref WHERE kind = 'link' AND ref_id = ?"
    const val MERGE_VAULT_NOTES = "UPDATE vault_note SET link_id = ? WHERE link_id = ?"
    const val MERGE_LINK_NOTE = "UPDATE OR IGNORE link_note SET link_id = ? WHERE link_id = ?"
    const val MERGE_LINK_NOTE_LEFT = "DELETE FROM link_note WHERE link_id = ?"
    const val MERGE_SOURCE_LEFT = "DELETE FROM link_source WHERE link_id = ?"
    const val MERGE_RANK_LEFT = "DELETE FROM vault_rank WHERE link_id = ?"
    const val MERGE_LINK_DELETE = "DELETE FROM link WHERE id = ?"
    /** A mention-made link that has a note now is an ordinary vault link. */
    const val LINK_SOURCE_TO_VAULT = "UPDATE link_source SET source = 'vault' WHERE link_id = ? AND source = 'mentions'"
    /** How many notes are bound to each link: more than one is "2 notes named 21H". */
    const val NOTES_PER_LINK = "SELECT link_id, COUNT(*) FROM vault_note WHERE link_id IS NOT NULL GROUP BY link_id"

    /** Extra activities (schema v6). EXTRAS_FOR is followed by "(id, id, …)". */
    const val EXTRA_ADD = "INSERT OR IGNORE INTO entry_activity (entry_id, activity_id) VALUES (?, ?)"
    const val EXTRA_REMOVE = "DELETE FROM entry_activity WHERE entry_id = ? AND activity_id = ?"
    const val DELETE_ENTRY_EXTRAS = "DELETE FROM entry_activity WHERE entry_id = ?"
    const val EXTRAS_FOR = "SELECT entry_id, activity_id FROM entry_activity WHERE entry_id IN "

    /** Activity categories (schema v9): what each activity counts toward. Replacing one's parents is CLEAR then ADD each, in one transaction. */
    const val PARENTS_ALL = "SELECT child_id, parent_id FROM activity_parent ORDER BY child_id, parent_id"
    const val PARENTS_CLEAR = "DELETE FROM activity_parent WHERE child_id = ?"
    const val PARENT_ADD = "INSERT OR IGNORE INTO activity_parent (child_id, parent_id) VALUES (?, ?)"

    /** Import dedupe: the note of the moment with this key, if any. */
    const val NOTE_AT_KEY = "SELECT text FROM moment WHERE source_key = ? LIMIT 1"
    const val KEY_TAKEN = "SELECT 1 FROM moment WHERE source_key = ? LIMIT 1"

    /** A feeling logged in Now (not imported) with this mood in this minute (mood, from, to). */
    const val NATIVE_FEELING_AT = "SELECT 1 FROM moment WHERE source_key IS NULL AND kind = 'feeling' AND mood_id = ? AND ts >= ? AND ts < ? LIMIT 1"

    /** An imported check-in (ts, title, text, mood, key). */
    const val INSERT_IMPORTED = "INSERT INTO moment (ts, kind, title, text, mood_id, entry_id, source_key) VALUES (?, 'feeling', ?, ?, ?, NULL, ?)"
    const val INSERT_MOMENT_TAG = "INSERT INTO moment_tag (moment_id, tag_id) VALUES (?, ?)"
    const val INSERT_MOMENT_REF = "INSERT OR IGNORE INTO moment_ref (moment_id, kind, ref_id) VALUES (?, ?, ?)"

    /**
     * Obsidian export: `dirty` is a change counter. 0 is clean; every change adds one (target, day).
     * A write reads the counter first and clears it only if it is still the same afterwards, so a
     * change that lands during the write keeps the day dirty. (Rows from before the counter hold 0 or 1.)
     */
    const val MARK_DAY_DIRTY = "INSERT INTO export_day (target, day, dirty) VALUES (?, ?, 1) ON CONFLICT (target, day) DO UPDATE SET dirty = dirty + 1"
    const val DAY_GEN = "SELECT dirty FROM export_day WHERE target = ? AND day = ?"
    const val CLEAR_DAY_DIRTY = "UPDATE export_day SET dirty = 0 WHERE target = ? AND day = ? AND dirty = ?"
    const val DIRTY_DAYS = "SELECT day, dirty FROM export_day WHERE target = ? AND dirty > 0"

    /** A rename or regroup can change every note already written: all of them become dirty (target, target), then (target, target). */
    const val MARK_WRITTEN_BUMP = "UPDATE export_day SET dirty = dirty + 1 WHERE target = ? AND day IN (SELECT local_key FROM export_state WHERE target = ?)"
    const val MARK_WRITTEN_ADD = "INSERT OR IGNORE INTO export_day (target, day, dirty) SELECT ?, local_key, 1 FROM export_state WHERE target = ?"
    const val HASH_OF_DAY = "SELECT content_hash FROM export_state WHERE target = ? AND local_key = ?"
    const val REMOTE_OF_DAY = "SELECT remote_id FROM export_state WHERE target = ? AND local_key = ?"
    /** Back to "This phone" (left target, hub-note target): each day note the PC had, kept by day. */
    const val HUB_NOTE_HAND_BACK = "INSERT OR REPLACE INTO export_state (target, local_key, remote_id, content_hash, synced_at) SELECT ?, local_key, remote_id, content_hash, synced_at FROM export_state WHERE target = ?"
    const val SAVE_HASH = "INSERT OR REPLACE INTO export_state (target, local_key, remote_id, content_hash, synced_at) VALUES (?, ?, ?, ?, ?)"

    /** The entry just before and just after a time (ts, ts): which days a change at ts can reach. */
    const val PREV_ENTRY_START = "SELECT MAX(start_ms) FROM entry WHERE start_ms < ?"
    const val NEXT_ENTRY_START = "SELECT MIN(start_ms) FROM entry WHERE start_ms > ?"

    /** Vault index: the cache, and how scan-made links are marked. */
    const val VAULT_CACHE = "SELECT doc_id, name, modified, kind, link_id, title FROM vault_note"
    const val VAULT_UPSERT = "INSERT OR REPLACE INTO vault_note (doc_id, name, modified, title, kind, aliases, link_id) VALUES (?, ?, ?, ?, ?, ?, ?)"
    const val VAULT_DELETE = "DELETE FROM vault_note WHERE doc_id = ?"
    const val VAULT_ALIASES = "SELECT link_id, aliases FROM vault_note WHERE link_id IS NOT NULL AND aliases <> ''"
    const val VAULT_NOTES = "SELECT doc_id, title, aliases FROM vault_note"
    const val VAULT_RETITLE = "UPDATE link SET title = ? WHERE id = ?"
    const val LINK_NOTES = "SELECT link_id, doc_id, note_title FROM link_note"
    const val LINK_NOTES_CLEAR = "DELETE FROM link_note"
    const val LINK_NOTE_SET = "INSERT OR REPLACE INTO link_note (link_id, doc_id, note_title) VALUES (?, ?, ?)"
    const val LINK_SOURCE_ADD = "INSERT OR IGNORE INTO link_source (link_id, source) VALUES (?, 'vault')"
    const val LINK_USES = "SELECT link_id, COUNT(*) FROM entry_link GROUP BY link_id"
    const val CONTEXT_USES = "SELECT context_id, COUNT(*) FROM entry WHERE context_id IS NOT NULL GROUP BY context_id"

    /**
     * Calendar export records live in export_state too: target 'calendar', local_key the event key
     * (`2026-11-18/e42`, the day then the run's first entry), remote_id `calendarId:eventId`. A day's
     * records are the keys from `day/` up to (not including) `day0`, since '0' follows '/' (target, from, to).
     */
    const val CAL_RECORDS_OF_DAY = "SELECT local_key, remote_id, content_hash FROM export_state WHERE target = ? AND local_key >= ? AND local_key < ?"
    const val CAL_RECORDS_ALL = "SELECT local_key, remote_id, content_hash FROM export_state WHERE target = ?"
    const val CAL_RECORD_DELETE = "DELETE FROM export_state WHERE target = ? AND local_key = ?"

    /** A settings change can change every event already written: their days become dirty (target, target), then (target, target). */
    const val CAL_MARK_WRITTEN_BUMP = "UPDATE export_day SET dirty = dirty + 1 WHERE target = ? AND day IN (SELECT substr(local_key, 1, instr(local_key, '/') - 1) FROM export_state WHERE target = ? AND instr(local_key, '/') > 1)"
    const val CAL_MARK_WRITTEN_ADD = "INSERT OR IGNORE INTO export_day (target, day, dirty) SELECT DISTINCT ?, substr(local_key, 1, instr(local_key, '/') - 1), 1 FROM export_state WHERE target = ? AND instr(local_key, '/') > 1"

    /**
     * Toggl records use the same statements with target 'toggl' (and 'toggl-released'): local_key the entry key,
     * remote_id `workspaceId:entryId`, where entry 0 is a pending record (a POST whose answer may be lost).
     * The entries recorded as sent are the ones that aren't pending (target).
     */
    const val DELETE_TARGET = "DELETE FROM export_state WHERE target = ?"

    /** A different Toggl account: keep the old records out of the way, untouched (new target, old target). */
    const val RETARGET = "UPDATE OR REPLACE export_state SET target = ? WHERE target = ?"
    const val TOGGL_SENT_COUNT = "SELECT COUNT(*) FROM export_state WHERE target = ? AND remote_id NOT LIKE '%:0'"

    /** Which of your calendars each activity group maps to (its area); '' is ungrouped, a blank calendar is none. */
    const val GROUP_AREAS = "SELECT grp, calendar FROM group_calendar"
    const val GROUP_AREA_SET = "INSERT OR REPLACE INTO group_calendar (grp, calendar) VALUES (?, ?)"

    /** How often each activity was started since a time (ms), idle left out. */
    const val ACT_USES = "SELECT activity_id, COUNT(*) FROM entry WHERE start_ms >= ? AND activity_id <> 0 GROUP BY activity_id"
    /** Tracker readings in [from, to), oldest first. */
    const val READINGS_IN = "SELECT id, ts, tracker_id, value, amount, entry_id FROM moment WHERE kind = 'tracker' AND tracker_id IS NOT NULL AND ts >= ? AND ts < ? ORDER BY ts, id"

    /** The entry running at a time, or a NULL row when it was idle (no row at all before the first entry). */
    const val ENTRY_AT = "SELECT CASE WHEN activity_id = 0 THEN NULL ELSE id END FROM entry WHERE start_ms <= ? ORDER BY start_ms DESC, id DESC LIMIT 1"

    /** A new reading at ts (bound twice: its time, and to find what was running then), tracker, value, amount. */
    const val INSERT_READING = "INSERT INTO moment (ts, kind, title, text, mood_id, entry_id, tracker_id, value, amount) VALUES (?, 'tracker', '', '', NULL, (SELECT CASE WHEN activity_id = 0 THEN NULL ELSE id END FROM entry WHERE start_ms <= ? ORDER BY start_ms DESC, id DESC LIMIT 1), ?, ?, ?)"

    /** A reading edited at the same time: value, amount, id. It stays on its entry. */
    const val UPDATE_READING = "UPDATE moment SET value = ?, amount = ? WHERE id = ? AND kind = 'tracker'"

    /** A reading moved to another time: ts (twice), value, amount, id. It goes onto whatever was running then. */
    const val MOVE_READING = "UPDATE moment SET ts = ?, entry_id = (SELECT CASE WHEN activity_id = 0 THEN NULL ELSE id END FROM entry WHERE start_ms <= ? ORDER BY start_ms DESC, id DESC LIMIT 1), value = ?, amount = ? WHERE id = ? AND kind = 'tracker'"

    /** A reading's own note ("💊 Meds — with food"): the moment's text (text, id). */
    const val SET_READING_TEXT = "UPDATE moment SET text = ? WHERE id = ? AND kind = 'tracker'"

    /** How often each activity and person was on an event: (ref kind, id, times). */
    const val EVENT_USES = "SELECT r.kind, r.ref_id, COUNT(*) FROM moment m JOIN moment_ref r ON r.moment_id = m.id WHERE m.kind = 'event' GROUP BY r.kind, r.ref_id"

    /** How many readings a tracker has (its kind is locked once it has any). */
    const val READING_COUNT = "SELECT COUNT(*) FROM moment WHERE tracker_id = ?"

    /** A moment from the hub that is a reading: tracker, value, amount, id. */
    const val HUB_SET_READING = "UPDATE moment SET kind = 'tracker', tracker_id = ?, value = ?, amount = ? WHERE id = ?"

    /** A hub record with no tracker for a row that is a reading (an older device's copy): it stays a reading. */
    const val HUB_KEEP_READING = "UPDATE moment SET kind = 'tracker' WHERE id = ? AND tracker_id IS NOT NULL"

    /** A new mood's place: after the others of its level and better (level), so the faces stay in order. */
    const val MOOD_POS_FOR_LEVEL = "SELECT COALESCE(MAX(pos), -1) + 1 FROM mood WHERE level <= ?"

    /** Makes room at that pos for a new mood. */
    const val MOOD_MAKE_ROOM = "UPDATE mood SET pos = pos + 1 WHERE pos >= ?"

    /** A mood from the hub: name, emoji, level, pos, archived. */
    const val HUB_INSERT_MOOD = "INSERT INTO mood (name, emoji, level, pos, archived) VALUES (?, ?, ?, ?, ?)"

    /** A mood from the hub onto its row: name, emoji, level, pos, archived, id. */
    const val HUB_UPDATE_MOOD = "UPDATE mood SET name = ?, emoji = ?, level = ?, pos = ?, archived = ? WHERE id = ?"

    /** A feeling word from the hub: name, emoji, pos, archived. */
    const val HUB_INSERT_TAG = "INSERT INTO feeling_tag (name, emoji, pos, archived) VALUES (?, ?, ?, ?)"

    /** A feeling word from the hub onto its row: name, emoji, pos, archived, id. */
    const val HUB_UPDATE_TAG = "UPDATE feeling_tag SET name = ?, emoji = ?, pos = ?, archived = ? WHERE id = ?"

    /** The re-read fills in a moment's missing mood (mood, id): never replaces one it has. */
    const val HUB_FILL_MOOD = "UPDATE moment SET mood_id = ? WHERE id = ? AND mood_id IS NULL"

    /** The re-read adds a feeling word a moment is missing (moment, tag). */
    const val HUB_FILL_TAG = "INSERT OR IGNORE INTO moment_tag (moment_id, tag_id) VALUES (?, ?)"
    // Restoring a phone from the hub (HubRestore): rows made ahead at the ids the plan gave, archived
    // and blank until their record is taken in, and each table's next id moved above every id the
    // adopted device uses, so a new row here never gets the id of one of its records.

    /** A new activity's row, made ahead at its id (id). */
    const val RESTORE_ACT_ROW = "INSERT OR IGNORE INTO activity (id, name, emoji, color, pos, show_btn, grp, archived) VALUES (?, '', '', 0, 0, 0, '', 1)"

    /** A new link's row, made ahead at its id (id). */
    const val RESTORE_LINK_ROW = "INSERT OR IGNORE INTO link (id, title, kind, emoji, pos, pinned, archived) VALUES (?, '', 'other', '', 0, 0, 1)"

    /** A new mood's row, made ahead at its id (id). */
    const val RESTORE_MOOD_ROW = "INSERT OR IGNORE INTO mood (id, name, level, emoji, pos, archived) VALUES (?, '', 3, '', 0, 1)"

    /** A new feeling word's row, made ahead at its id (id). */
    const val RESTORE_TAG_ROW = "INSERT OR IGNORE INTO feeling_tag (id, name, emoji, pos, archived) VALUES (?, '', '', 0, 1)"

    /** A new tracker's row, made ahead at its id (id). */
    const val RESTORE_TRACKER_ROW = "INSERT OR IGNORE INTO tracker (id, name, emoji, kind, options, unit, pos, archived, preset) VALUES (?, '', '', 'toggle', '', '', 0, 1, NULL)"

    /** A table's next-id counter, made if it has none yet (table, table). */
    const val RESTORE_SEQ_ADD = "INSERT INTO sqlite_sequence (name, seq) SELECT ?, 0 WHERE NOT EXISTS (SELECT 1 FROM sqlite_sequence WHERE name = ?)"

    /** Moves a table's next id above [seq], never back (seq, table). */
    const val RESTORE_SEQ_RAISE = "UPDATE sqlite_sequence SET seq = MAX(seq, ?) WHERE name = ?"

    /** A tracker taken in by a restore gets its preset (preset, id). */
    const val RESTORE_TRACKER_PRESET = "UPDATE tracker SET preset = ? WHERE id = ?"

    /** 1 when the log has any entry or moment (a restore is only for an empty one). */
    const val LOG_ANY = "SELECT EXISTS (SELECT 1 FROM entry) OR EXISTS (SELECT 1 FROM moment)"

    // Backplan plans and their steps (schema v10; core/PlanSteps.kt).

    /** A plan taken in from the hub: gid, json, active, deadline, v, dev, received. */
    const val PLAN_PUT = "INSERT OR REPLACE INTO plan (gid, json, active, deadline, v, dev, received) VALUES (?, ?, ?, ?, ?, ?, ?)"
    const val PLAN_VERSION = "SELECT v, dev FROM plan WHERE gid = ?"
    /** Active plans whose deadline is after a time (the stale limit, or a day being recapped). */
    const val PLANS_ACTIVE = "SELECT json FROM plan WHERE active = 1 AND deadline > ? ORDER BY deadline, gid"
    /** Every plan (active or closed, not deleted) whose deadline is after a time: the plans a past day may have run. */
    const val PLANS_SINCE = "SELECT json FROM plan WHERE json <> '' AND deadline > ? ORDER BY deadline, gid"
    /** Where each step's earliest entry starts (entries made for a step carry its ref in `plan`). */
    const val STEP_ENTRY_STARTS = "SELECT plan, MIN(start_ms) FROM entry WHERE plan IS NOT NULL GROUP BY plan"
    /** One entry's start, for the entry a step was logged as. */
    const val ENTRY_START = "SELECT start_ms FROM entry WHERE id = ?"
    /** When the last plan record came in (NULL: never). */
    const val PLAN_LAST = "SELECT MAX(received) FROM plan"

    const val STEP_VERSION = "SELECT v, dev, dirty FROM plan_step WHERE gid = ?"
    /** Every step with progress: of any plan, since only one may be being done across all of them. */
    const val STEPS_ALL = "SELECT plan, step, status, started, ended, entry_id, entry_gid FROM plan_step"
    /** Steps changed here and not sent yet, with their change counter and the version they had. */
    const val STEPS_DIRTY = "SELECT plan, step, status, started, ended, entry_id, entry_gid, dirty, v, gid FROM plan_step WHERE dirty <> 0 ORDER BY gid"

    /** A step's record from the hub (nothing of ours is left to send): gid, plan, step, status, started, ended, entry_id, entry_gid, v, dev. */
    const val STEP_TAKE = "INSERT OR REPLACE INTO plan_step (gid, plan, step, status, started, ended, entry_id, entry_gid, v, dev, dirty) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0)"

    /** A step changed here (after STEP_ADD made its row if it had none): status, started, ended, entry_id, entry_gid, gid. */
    const val STEP_ADD = "INSERT OR IGNORE INTO plan_step (gid, plan, step, status) VALUES (?, ?, ?, 'todo')"
    const val STEP_SET = "UPDATE plan_step SET status = ?, started = ?, ended = ?, entry_id = ?, entry_gid = ?, dirty = MAX(dirty, 0) + 1 WHERE gid = ?"

    /** A step was sent as version v by dev; it's clean only if it wasn't changed since it was read at that counter (v, dev, counter, gid). */
    const val STEP_SENT = "UPDATE plan_step SET v = ?, dev = ?, dirty = CASE WHEN dirty = ? THEN 0 ELSE dirty END WHERE gid = ?"

    /**
     * Another device's version came in while a change of ours waits: ours goes out past it, even when
     * that device's clock is ahead (v, gid). Else it would lose everywhere but here.
     */
    const val STEP_PAST = "UPDATE plan_step SET v = MAX(v, ?) WHERE gid = ? AND dirty > 0"

    /**
     * The hub was forgotten: the next one may be another, or the same again. Steps known already go out
     * once more at the version they have (dirty -1, see [PlanSteps.sendVersion]), so what was
     * marked elsewhere meanwhile still wins.
     */
    const val PLANS_UNSENT = "UPDATE plan SET v = 0, dev = ''"
    const val STEPS_UNSENT = "UPDATE plan_step SET dirty = -1 WHERE dirty = 0"
    // END STORE_SQL
}
