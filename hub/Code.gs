/**
 * Now hub: the shared log for the phone app and the Windows Now widget (see PROTOCOL.md).
 *
 * Setup (once):
 *  1. Make a new Google Sheet (any name, e.g. "Now hub"), then Extensions → Apps Script.
 *  2. Replace Code.gs with this file and save.
 *  3. Choose the function "setup" at the top and click Run. Allow access when asked (it's your own
 *     sheet). Then View → Logs (or the execution log) shows your hub key.
 *  4. Deploy → New deployment → type "Web app". Execute as: Me. Who has access: Anyone.
 *     Deploy, and copy the web app URL (it ends in /exec).
 *  5. Paste the URL and the key into the phone app (Settings → Hub) and the Windows Now widget (⚙).
 *
 * "Anyone" means anyone with the URL can reach it, but nothing happens without the key.
 * After changing this script: Deploy → Manage deployments → ✏️ (edit) → Version: New version → Deploy.
 * The URL stays the same.
 *
 * Compacting (the log grows with every version of every record):
 *  - Update the phone app and the Windows widget first (builds that send "epoch"). An older app
 *    keeps working until the first compaction; after it, it shows "update this app" and keeps its
 *    changes until it's updated (nothing is lost, nothing is skipped).
 *  - Choose "compact" at the top and click Run. It keeps the newest version of every record
 *    (deletions too), in a new "log" sheet; the old one stays as "log before compaction <date>"
 *    (the one before that is deleted). Every device then reads the log from the start once.
 *  - "tidy" trims empty rows and columns from the log and its backup (no data changes); compact does it too.
 *  - Optional: run "turnOnWeeklyCompaction" once (Sunday around 4am; it skips a week when there's
 *    little to gain). "turnOffWeeklyCompaction" stops it.
 *
 * Photos shared to Now are saved in a private folder of your Drive, "Now photos":
 *  - Updating a hub from before photos: paste this file over the old one and save, choose
 *    "allowPhotos" at the top and click Run, and allow access when asked. Only then deploy a new
 *    version (Manage deployments, as above). In that order: a version deployed before you allowed
 *    access stops answering your devices until you do.
 *
 * Backplan data (places, routines, lists, plans, trips) lives in its own tabs (see "Backplan data"
 * below). To fill them once from another sheet: put that sheet's link in IMPORT_FROM, choose
 * "importBackplanData" at the top and click Run, then set IMPORT_FROM back to ''.
 *
 * The "log" sheet is append-only between compactions: never sort or delete its rows by hand (a
 * row's position is its seq).
 */

const SHEET = 'log';
const TEMP = 'log-compacting';
const BACKUP = 'log before compaction ';
const HEADER = ['received', 'device', 'id', 'kind', 'version', 'deleted', 'record'];
/** The weekly run skips a week that would drop fewer rows than this. */
const WEEKLY_MIN_DROP = 2000;
const WRITE_CHUNK = 5000;

function doPost(e) {
  let req;
  try {
    req = JSON.parse(e.postData.contents);
  } catch (err) {
    return reply({ ok: false, error: 'bad request' });
  }
  const props = PropertiesService.getScriptProperties();
  const key = props.getProperty('KEY');
  if (!key || req.key !== key) return reply({ ok: false, error: 'wrong key' });

  // A photo for Drive has nothing to do with the log: no lock, so a big one never holds up a sync.
  if (req.photo) return reply(savePhoto(props, req.photo));

  const lock = LockService.getScriptLock();
  // A compaction holds the lock for a while: say so rather than fail with an error page.
  if (!lock.tryLock(25000)) return reply({ ok: false, error: 'busy (compacting?): it will sync again shortly' });
  try {
    // Backplan's places, routines, lists, plans and trips: readable tabs beside the log.
    if (req.data) return reply(dataRequest(req.data));
    const epoch = currentEpoch(props);
    // Apps from before compaction don't send an epoch: their cursor means nothing in a compacted
    // log, so they're stopped (with their changes kept on the device) rather than skip records.
    const knows = typeof req.epoch === 'number';
    if (!knows && epoch > 0) {
      return reply({ ok: false, error: 'this hub was compacted: update this app to keep syncing (your changes are kept until then)' });
    }
    const sh = SpreadsheetApp.getActiveSpreadsheet().getSheetByName(SHEET);
    if (!sh) return reply({ ok: false, error: 'the hub has no log sheet: open its script and run compact (or setup)' });

    const push = Array.isArray(req.push) ? req.push : [];
    if (push.length) {
      const now = new Date();
      const rows = push
        .filter(r => r && r.id && r.k)
        .map(r => [now, String(r.dev || req.dev || ''), String(r.id), String(r.k), Number(r.v || 0), r.del ? 1 : 0, fit(r)]);
      if (rows.length) {
        // The grid doesn't grow by itself: writing past its last row fails, so add exactly the rows needed.
        const at = sh.getLastRow() + 1;
        const short = at + rows.length - 1 - sh.getMaxRows();
        if (short > 0) sh.insertRowsAfter(sh.getMaxRows(), short);
        sh.getRange(at, 1, rows.length, HEADER.length).setValues(rows);
      }
    }

    const last = sh.getLastRow() - 1; // data rows; row (seq + 1) holds seq
    // A device that last read another epoch reads this log from the start (newest version wins, so
    // reading a record again changes nothing).
    const from = knows && req.epoch !== epoch ? 0 : Number(req.since || 0);
    const since = Math.max(0, Math.min(last, from));
    const limit = Math.min(1000, Math.max(1, Number(req.limit || 500)));
    const n = Math.min(limit, last - since);
    const changes = [];
    if (n > 0) {
      const vals = sh.getRange(since + 2, 7, n, 1).getValues();
      for (let i = 0; i < vals.length; i++) {
        try {
          const r = JSON.parse(vals[i][0]);
          r.seq = since + 1 + i;
          changes.push(r);
        } catch (err) {
          // A hand-edited cell: skip it.
        }
      }
    }
    const seq = since + Math.max(0, n);
    return reply({
      ok: true, seq: seq, last: last, more: seq < last, changes: changes, epoch: epoch,
      sheetUrl: SpreadsheetApp.getActiveSpreadsheet().getUrl(),
    });
  } finally {
    lock.releaseLock();
  }
}

function doGet() {
  return ContentService.createTextOutput('The Now hub is running. Devices talk to it with POST.');
}

/** Run once from the editor: makes the log sheet and a key, and shows the key in the log. */
function setup() {
  const props = PropertiesService.getScriptProperties();
  let key = props.getProperty('KEY');
  if (!key) {
    key = Utilities.getUuid().replace(/-/g, '') + Utilities.getUuid().replace(/-/g, '').slice(0, 8);
    props.setProperty('KEY', key);
  }
  const ss = SpreadsheetApp.getActiveSpreadsheet();
  if (!ss.getSheetByName(SHEET) && ss.getSheetByName(TEMP)) {
    Logger.log('A compaction was interrupted: run compact to finish it.');
  } else if (!ss.getSheetByName(SHEET)) {
    // First, where devices and readers of the sheet expect it.
    makeLogSheet(ss, 0);
    // A new, empty log after compactions: every device starts reading it from the start.
    if (props.getProperty('EPOCH')) props.setProperty('EPOCH', String(currentEpoch(props) + 1));
  }
  Logger.log('Your hub key: ' + key);
}

function makeLogSheet(ss, index) {
  const sh = index == null ? ss.insertSheet(SHEET) : ss.insertSheet(SHEET, index);
  sh.getRange(1, 1, 1, HEADER.length).setValues([HEADER]);
  sh.setFrozenRows(1);
  trimColumns(sh);
  return sh;
}

/** New sheets come with 26 columns; the log uses 7. Empty columns make the sheet slower to open. */
function trimColumns(sh) {
  const extra = sh.getMaxColumns() - HEADER.length;
  if (extra > 0) sh.deleteColumns(HEADER.length + 1, extra);
}

/** Drops the empty rows below the last one in use (keeps one, so the sheet never runs out of unfrozen rows). */
function trimRows(sh) {
  const keep = Math.max(sh.getLastRow(), 1) + 1;
  if (sh.getMaxRows() > keep) sh.deleteRows(keep + 1, sh.getMaxRows() - keep);
}

/** Run from the editor: trims empty rows and columns from the log and its backup (no data changes). */
function tidy() {
  const lock = LockService.getScriptLock();
  lock.waitLock(120000);
  try {
    SpreadsheetApp.getActiveSpreadsheet().getSheets()
      .filter(s => s.getName() === SHEET || s.getName().indexOf(BACKUP) === 0)
      .forEach(s => { trimColumns(s); trimRows(s); });
    Logger.log('Tidied.');
  } finally {
    lock.releaseLock();
  }
}

function currentEpoch(props) {
  return Number(props.getProperty('EPOCH') || 0);
}

// ------------------------------------------------------------------ compaction

/** Run from the editor: keeps only the newest version of every record. */
function compact() {
  return compactLog(false);
}

/** The weekly trigger's run: the same, but only when it would drop enough rows to be worth it. */
function weeklyCompact() {
  return compactLog(true);
}

function turnOnWeeklyCompaction() {
  turnOffWeeklyCompaction();
  ScriptApp.newTrigger('weeklyCompact').timeBased().onWeekDay(ScriptApp.WeekDay.SUNDAY).atHour(4).create();
  Logger.log('Weekly compaction is on (Sundays around 4am).');
}

function turnOffWeeklyCompaction() {
  ScriptApp.getProjectTriggers().filter(t => t.getHandlerFunction() === 'weeklyCompact').forEach(t => ScriptApp.deleteTrigger(t));
}

/**
 * Newest version of each record, by the same rule the devices use: the higher `v` wins; on a tie the
 * higher `dev`; the same version again (a re-send) keeps the later row. Deletions are kept like any
 * version (a device that hasn't seen one yet still needs it). Rows that don't parse are dropped
 * (devices skip them too; the backup sheet keeps them). Returns the rows to keep, in their order.
 */
function compactRows(rows) {
  const best = new Map();
  let bad = 0;
  for (let i = 0; i < rows.length; i++) {
    let r;
    try {
      r = JSON.parse(rows[i][6]);
    } catch (err) {
      bad++;
      continue;
    }
    if (!r || typeof r !== 'object' || !r.id) {
      bad++;
      continue;
    }
    const id = String(r.id);
    const v = Number(r.v != null ? r.v : rows[i][4]) || 0;
    const dev = String(r.dev != null ? r.dev : rows[i][1] || '');
    const have = best.get(id);
    if (!have || v > have.v || (v === have.v && dev >= have.dev)) best.set(id, { i: i, v: v, dev: dev });
  }
  const keep = Array.from(best.values()).map(b => b.i).sort((a, b) => a - b);
  return { rows: keep.map(i => rows[i]), dropped: rows.length - keep.length, bad: bad };
}

/**
 * Writes the compacted log into a new sheet, then swaps it in for "log" under the script lock (no
 * sync runs meanwhile), bumping the epoch so every device reads it from the start. Order matters if
 * the run dies part way: the epoch goes up before the swap (devices re-reading the old log is
 * harmless), and the new sheet is marked complete before either; [recover] finishes the rest.
 */
function compactLog(onlyIfWorthIt) {
  const lock = LockService.getScriptLock();
  lock.waitLock(120000);
  try {
    const ss = SpreadsheetApp.getActiveSpreadsheet();
    const props = PropertiesService.getScriptProperties();
    const fixed = recover(ss, props);
    if (fixed) Logger.log(fixed);
    const sh = ss.getSheetByName(SHEET);
    if (!sh) throw new Error('No "log" sheet: run setup first.');
    const total = sh.getLastRow() - 1;
    if (total <= 0) {
      Logger.log('The log is empty: nothing to compact.');
      return 'empty';
    }
    const plan = compactRows(sh.getRange(2, 1, total, HEADER.length).getValues());
    if (plan.dropped === 0 || (onlyIfWorthIt && plan.dropped < WEEKLY_MIN_DROP)) {
      Logger.log('Skipped: it would drop only ' + plan.dropped + ' of ' + total + ' rows.');
      return 'skipped';
    }

    const tmp = ss.insertSheet(TEMP, sh.getIndex() - 1);
    const need = plan.rows.length + 1;
    if (tmp.getMaxRows() < need) tmp.insertRowsAfter(tmp.getMaxRows(), need - tmp.getMaxRows());
    tmp.getRange(1, 1, 1, HEADER.length).setValues([HEADER]);
    tmp.setFrozenRows(1);
    for (let at = 0; at < plan.rows.length; at += WRITE_CHUNK) {
      const part = plan.rows.slice(at, at + WRITE_CHUNK);
      tmp.getRange(at + 2, 1, part.length, HEADER.length).setValues(part);
    }
    SpreadsheetApp.flush();
    if (tmp.getLastRow() - 1 !== plan.rows.length) throw new Error('The new sheet came out short; the log is unchanged.');
    trimColumns(tmp);
    trimRows(tmp);
    props.setProperty('COMPACT_READY', String(plan.rows.length));
    props.setProperty('EPOCH', String(currentEpoch(props) + 1));

    ss.getSheets().filter(s => s.getName().indexOf(BACKUP) === 0).forEach(s => ss.deleteSheet(s));
    const stamp = Utilities.formatDate(new Date(), Session.getScriptTimeZone(), 'yyyy-MM-dd HH:mm');
    sh.setName(BACKUP + stamp);
    tmp.setName(SHEET);
    props.deleteProperty('COMPACT_READY');
    trimColumns(sh);
    trimRows(sh);
    SpreadsheetApp.flush();
    const msg = 'Compacted: ' + total + ' rows → ' + plan.rows.length + ' (one per record' +
      (plan.bad ? '; ' + plan.bad + ' unreadable rows left out' : '') + '). Epoch ' + currentEpoch(props) +
      '. The old rows are in "' + BACKUP + stamp + '".';
    Logger.log(msg);
    return msg;
  } finally {
    lock.releaseLock();
  }
}

/**
 * Finishes or undoes a compaction that died part way (call with the lock held). Returns what it
 * did, or null. A complete new sheet with no "log" beside it becomes "log"; an unfinished one is
 * deleted (the log was never touched).
 */
function recover(ss, props) {
  const tmp = ss.getSheetByName(TEMP);
  if (!tmp) {
    props.deleteProperty('COMPACT_READY');
    return null;
  }
  const ready = props.getProperty('COMPACT_READY');
  const log = ss.getSheetByName(SHEET);
  if (!log && ready != null && tmp.getLastRow() - 1 === Number(ready)) {
    tmp.setName(SHEET);
    props.setProperty('EPOCH', String(currentEpoch(props) + 1));
    props.deleteProperty('COMPACT_READY');
    return 'Finished an interrupted compaction.';
  }
  if (log) {
    ss.deleteSheet(tmp);
    props.deleteProperty('COMPACT_READY');
    return 'Removed an unfinished compaction (the log was unchanged).';
  }
  throw new Error('"' + TEMP + '" is incomplete and there is no "log" sheet: rename the newest "' + BACKUP + '…" sheet back to "log", delete "' + TEMP + '", then run compact again.');
}

/** A sheet cell holds at most 50,000 characters: a very long note is cut to fit rather than blocking the sync. */
function fit(r) {
  let s = JSON.stringify(r);
  if (s.length > 49000 && typeof r.text === 'string') {
    r.text = r.text.slice(0, Math.max(0, r.text.length - (s.length - 48000))) + ' …';
    s = JSON.stringify(r);
  }
  return s;
}

function reply(o) {
  return ContentService.createTextOutput(JSON.stringify(o)).setMimeType(ContentService.MimeType.JSON);
}

// ------------------------------------------------------------------ photos

const PHOTO_FOLDER = 'Now photos';

/** Run once from the editor: makes the folder, which is when Google asks for access to Drive. */
function allowPhotos() {
  const f = photoFolder(PropertiesService.getScriptProperties());
  Logger.log('Photos go to "' + f.getName() + '" in your Drive: ' + f.getUrl());
}

/** The folder, wherever it was moved or whatever it's called now; a new one if it's gone. Private, as anything new in Drive. */
function photoFolder(props) {
  const id = props.getProperty('PHOTOS');
  if (id) {
    try {
      const f = DriveApp.getFolderById(id);
      if (!f.isTrashed()) return f;
    } catch (err) {
      // Deleted for good.
    }
  }
  const f = DriveApp.createFolder(PHOTO_FOLDER);
  props.setProperty('PHOTOS', f.getId());
  return f;
}

/** { id, name, type, data (base64) } → { file }: its id in Drive. Sent again (the answer got lost), it's the same file. */
function savePhoto(props, p) {
  const name = String(p.name || '').slice(0, 200);
  if (!name || !/^image\/(jpeg|png|webp)$/.test(String(p.type)) || typeof p.data !== 'string' || !p.data) return { ok: false, error: 'not a photo' };
  try {
    const folder = photoFolder(props);
    const had = folder.getFilesByName(name);
    const file = had.hasNext() ? had.next() : folder.createFile(Utilities.newBlob(Utilities.base64Decode(p.data), p.type, name));
    return { ok: true, file: file.getId() };
  } catch (err) {
    return { ok: false, error: 'couldn\'t save the photo to Drive: ' + (err && err.message || err) };
  }
}

// ------------------------------------------------------------------ Backplan data

/**
 * Tabs Backplan keeps here, for reading and editing by hand (on the phone too). One row per thing:
 * a routine has one row per step, in order; a list one row per item; a plan one row holding its
 * whole YAML. Every cell is plain text. Rows can be edited, added or removed freely; a row's first
 * cell says what it belongs to.
 */
const DATA_TABS = {
  Places: ['name', 'address', 'notes'],
  Routines: ['routine', 'step', 'minutes', 'notes', 'more'],
  Lists: ['list', 'item'],
  Plans: ['id', 'name', 'date', 'YAML'],
  Trips: ['from', 'to', 'mode', 'minutes', 'source', 'entered'],
};
/** A sheet's link or id, only while running importBackplanData. Leave it '' otherwise. */
const IMPORT_FROM = '';

/**
 * { op: "get" } answers every tab's rows (header left out). { op: "put", tab, key, rows, base }
 * replaces the rows whose first cell is `key` (every row when `key` is null) with `rows`, if they
 * still hash to `base` (rowsHash of what the device read; "*" skips the check).
 */
function dataRequest(d) {
  const ss = SpreadsheetApp.getActiveSpreadsheet();
  if (d.op === 'get') {
    const tabs = {};
    Object.keys(DATA_TABS).forEach(name => {
      const sh = ss.getSheetByName(name);
      tabs[name] = sh ? readTab(sh, DATA_TABS[name].length) : [];
    });
    return { ok: true, tabs: tabs, sheetUrl: ss.getUrl() };
  }
  if (d.op === 'put') {
    const head = DATA_TABS[d.tab];
    if (!head) return { ok: false, error: 'bad request: no tab ' + d.tab };
    if (!Array.isArray(d.rows)) return { ok: false, error: 'bad request: rows' };
    const key = d.key == null ? null : String(d.key);
    const sh = ss.getSheetByName(d.tab) || makeDataTab(ss, d.tab);
    const all = readTab(sh, head.length);
    const mine = r => key === null || r[0] === key;
    if (d.base !== '*' && rowsHash(all.filter(mine)) !== d.base) {
      return { ok: false, error: 'changed: ' + d.tab + (key === null ? '' : ' / ' + key) + ' was changed elsewhere' };
    }
    const rows = cleanRows(d.rows, head.length).map(r => (key === null ? r : [key].concat(r.slice(1))));
    let at = all.findIndex(mine);
    if (at < 0) at = all.length;
    const next = all.slice(0, at).filter(r => !mine(r)).concat(rows, all.slice(at).filter(r => !mine(r)));
    writeTab(sh, all.length, next, head.length);
    return { ok: true, hash: rowsHash(rows) };
  }
  return { ok: false, error: 'bad request: op' };
}

/** Rows as plain strings, as wide as the header; blank rows left out. */
function cleanRows(rows, width) {
  return rows.map(r => {
    const out = [];
    for (let i = 0; i < width; i++) out.push(r && r[i] != null ? String(r[i]).replace(/\r\n?/g, '\n') : '');
    return out;
  }).filter(r => r.some(c => c.trim() !== ''));
}

function readTab(sh, width) {
  const n = sh.getLastRow() - 1;
  if (n <= 0) return [];
  return cleanRows(sh.getRange(2, 1, n, width).getDisplayValues(), width);
}

function writeTab(sh, had, rows, width) {
  const used = Math.max(had, sh.getLastRow() - 1);
  if (used > 0) sh.getRange(2, 1, used, width).clearContent();
  if (!rows.length) return;
  const short = rows.length + 1 - sh.getMaxRows();
  if (short > 0) sh.insertRowsAfter(sh.getMaxRows(), short);
  const range = sh.getRange(2, 1, rows.length, width);
  range.setNumberFormat('@');
  range.setValues(rows);
}

function makeDataTab(ss, name) {
  const head = DATA_TABS[name];
  const sh = ss.insertSheet(name);
  sh.getRange(1, 1, 1, head.length).setValues([head]);
  sh.setFrozenRows(1);
  const extra = sh.getMaxColumns() - head.length;
  if (extra > 0) sh.deleteColumns(head.length + 1, extra);
  return sh;
}

/** Short fingerprint of some rows (the same function is in Backplan): devices send it back as `base`. */
function rowsHash(rows) {
  const s = JSON.stringify(rows);
  let h = 5381;
  for (let i = 0; i < s.length; i++) h = ((h * 33) ^ s.charCodeAt(i)) >>> 0;
  return h.toString(16);
}

/** Run once from the editor, with IMPORT_FROM set: copies each Backplan tab of that sheet into an empty tab here. */
function importBackplanData() {
  if (!IMPORT_FROM) throw new Error('Put the link of the sheet to import from in IMPORT_FROM first.');
  const m = /\/d\/([\w-]+)/.exec(IMPORT_FROM);
  const from = SpreadsheetApp.openById(m ? m[1] : IMPORT_FROM);
  const ss = SpreadsheetApp.getActiveSpreadsheet();
  const lock = LockService.getScriptLock();
  lock.waitLock(120000);
  try {
    const done = [];
    Object.keys(DATA_TABS).forEach(name => {
      const src = from.getSheetByName(name);
      if (!src) return;
      const width = DATA_TABS[name].length;
      const rows = readTab(src, width);
      const sh = ss.getSheetByName(name) || makeDataTab(ss, name);
      const had = readTab(sh, width).length;
      if (had) { done.push(name + ': kept (already has ' + had + ' rows)'); return; }
      writeTab(sh, 0, rows, width);
      done.push(name + ': ' + rows.length + ' rows');
    });
    Logger.log('Imported. ' + done.join('; ') + '. Set IMPORT_FROM back to \'\' and you can delete the other sheet.');
  } finally {
    lock.releaseLock();
  }
}
