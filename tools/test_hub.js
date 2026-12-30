#!/usr/bin/env node
// Tests hub/Code.gs (the Now hub's Apps Script) under node, with small stand-ins for the Apps Script
// services: compaction keeps the newest version of every id (deletions too), devices that read an
// older epoch start from 0 and converge, old apps (no epoch) are stopped after a compaction instead
// of skipping records, a push during compaction waits (busy) and lands after it, a device part way
// through paging carries on correctly, and a compaction that dies part way is finished or undone.
//   node tools/test_hub.js
'use strict';
const fs = require('fs');
const path = require('path');
const vm = require('vm');
const assert = require('assert');

const CODE = fs.readFileSync(path.join(__dirname, '..', 'hub', 'Code.gs'), 'utf8');

// ------------------------------------------------------------------ Apps Script stand-ins

function makeWorld(code = CODE) {
  const w = { others: {}, props: new Map(), sheets: [], lockHeld: false, triggers: [], hooks: {} };
  function sheet(name) {
    const s = {
      name, rows: [], maxRows: 1000, frozen: 0,
      getName: () => s.name,
      setName: n => {
        if (w.hooks.beforeRename) w.hooks.beforeRename(s, n);
        if (w.sheets.some(o => o !== s && o.name === n)) throw new Error('name taken: ' + n);
        s.name = n;
      },
      getIndex: () => w.sheets.indexOf(s) + 1,
      getLastRow: () => s.rows.length,
      getMaxRows: () => s.maxRows,
      insertRowsAfter: (after, n) => { s.maxRows += n; },
      maxCols: 26,
      getMaxColumns: () => s.maxCols,
      deleteColumns: (at, n) => {
        const width = s.name === 'log' || s.name.indexOf('log') === 0 ? 7 : (s.rows[0] || []).length;
        assert.ok(at > width && at + n - 1 <= s.maxCols, 'deletes only spare columns');
        s.maxCols -= n;
      },
      deleteRows: (at, n) => {
        assert.ok(at > s.rows.length && at + n - 1 <= s.maxRows, 'deletes only empty rows');
        assert.ok(s.maxRows - n > s.frozen, 'keeps an unfrozen row');
        s.maxRows -= n;
      },
      setFrozenRows: n => { s.frozen = n; },
      getRange: (r, c, nr, nc) => {
        if (r + nr - 1 > s.maxRows && !w.autoExpand) throw new Error('range outside the sheet');
        return {
          getValues: () => {
            const out = [];
            for (let i = 0; i < nr; i++) {
              const row = s.rows[r - 1 + i] || [];
              const o = [];
              for (let j = 0; j < nc; j++) o.push(row[c - 1 + j] === undefined ? '' : row[c - 1 + j]);
              out.push(o);
            }
            return out;
          },
          getDisplayValues: () => {
            const out = [];
            for (let i = 0; i < nr; i++) {
              const row = s.rows[r - 1 + i] || [];
              const o = [];
              for (let j = 0; j < nc; j++) o.push(row[c - 1 + j] == null ? '' : String(row[c - 1 + j]));
              out.push(o);
            }
            return out;
          },
          clearContent: () => {
            for (let i = 0; i < nr; i++) {
              const row = s.rows[r - 1 + i];
              if (row) for (let j = 0; j < nc; j++) row[c - 1 + j] = '';
            }
            while (s.rows.length && s.rows[s.rows.length - 1].every(x => x === '' || x === undefined)) s.rows.pop();
          },
          setNumberFormat: f => { s.format = f; },
          setValues: vals => {
            if (w.hooks.beforeWrite) w.hooks.beforeWrite(s, r, vals);
            for (let i = 0; i < nr; i++) {
              const row = s.rows[r - 1 + i] || (s.rows[r - 1 + i] = []);
              for (let j = 0; j < nc; j++) row[c - 1 + j] = vals[i][j];
            }
          },
        };
      },
    };
    return s;
  }
  const ss = {
    getSheetByName: n => w.sheets.find(s => s.name === n) || null,
    insertSheet: (n, idx) => {
      if (w.sheets.some(s => s.name === n)) throw new Error('name taken: ' + n);
      const s = sheet(n);
      if (idx == null) w.sheets.push(s); else w.sheets.splice(idx, 0, s);
      return s;
    },
    deleteSheet: s => { w.sheets = w.sheets.filter(x => x !== s); },
    getSheets: () => w.sheets.slice(),
    getUrl: () => 'https://docs.google.com/spreadsheets/d/test',
  };
  w.ss = ss;
  const lock = {
    tryLock: () => { if (w.lockHeld) return false; w.lockHeld = true; return true; },
    waitLock: () => { if (w.lockHeld) throw new Error('lock timeout'); w.lockHeld = true; },
    releaseLock: () => { w.lockHeld = false; },
  };
  w.folders = [];
  function folder(name) {
    const f = { files: [], trashed: false, id: 'folder' + w.folders.length };
    return Object.assign(f, {
      getId: () => f.id, getName: () => name, getUrl: () => 'https://drive.google.com/' + f.id, isTrashed: () => f.trashed,
      getFilesByName: n => { const hits = f.files.filter(x => x.name === n); return { hasNext: () => hits.length > 0, next: () => hits.shift() }; },
      createFile: b => { const x = Object.assign({ getId: () => f.id + '-file' + f.files.indexOf(x) }, b); f.files.push(x); return x; },
    });
  }
  w.ctx = {
    SpreadsheetApp: { getActiveSpreadsheet: () => ss, flush: () => {}, openById: id => w.others[id] },
    PropertiesService: {
      getScriptProperties: () => ({
        getProperty: k => (w.props.has(k) ? w.props.get(k) : null),
        setProperty: (k, v) => w.props.set(k, String(v)),
        deleteProperty: k => w.props.delete(k),
      }),
    },
    LockService: { getScriptLock: () => lock },
    ContentService: {
      createTextOutput: s => ({ text: s, setMimeType() { return this; } }),
      MimeType: { JSON: 'json' },
    },
    Utilities: {
      getUuid: () => require('crypto').randomUUID(),
      base64Decode: s => Array.from(Buffer.from(s, 'base64')),
      newBlob: (bytes, type, name) => ({ bytes, type, name }),
      formatDate: (d) => d.toISOString().slice(0, 16).replace('T', ' '),
    },
    Session: { getScriptTimeZone: () => 'UTC' },
    Logger: { log: m => { w.logged = m; } },
    ScriptApp: {
      newTrigger: fn => ({ timeBased: () => ({ onWeekDay: () => ({ atHour: () => ({ create: () => w.triggers.push(fn) }) }) }) }),
      getProjectTriggers: () => w.triggers.map(fn => ({ getHandlerFunction: () => fn })),
      deleteTrigger: t => { w.triggers = w.triggers.filter(fn => fn !== t.getHandlerFunction()); },
      WeekDay: { SUNDAY: 'SUNDAY' },
    },
    DriveApp: {
      createFolder: n => { const f = folder(n); w.folders.push(f); return f; },
      getFolderById: id => { const f = w.folders.find(x => x.getId() === id); if (!f) throw new Error('no such folder'); return f; },
    },
    JSON, Math, Number, String, Array, Map, Date, Error,
  };
  vm.createContext(w.ctx);
  vm.runInContext(code, w.ctx);
  w.ctx.PropertiesService.getScriptProperties().setProperty('KEY', 'k');
  w.ctx.setup();
  w.post = body => JSON.parse(w.ctx.doPost({ postData: { contents: JSON.stringify(Object.assign({ key: 'k' }, body)) } }).text);
  w.log = () => ss.getSheetByName('log');
  return w;
}

// ------------------------------------------------------------------ devices

/** A device as the phone and the PC sync: an outbox, a cursor, an epoch, newest version wins. */
class Device {
  constructor(w, dev, { old = false, limit = 500 } = {}) {
    Object.assign(this, { w, dev, old, limit, cursor: 0, epoch: 0, store: new Map(), outbox: new Set(), clock: 0 });
  }
  wins(a, b) { return !b || (a.v !== b.v ? a.v > b.v : a.dev > b.dev); }
  edit(id, fields) {
    const have = this.store.get(id);
    const v = Math.max(Date.now() * 1000 + (this.clock++), have ? have.v + 1 : 0);
    const r = Object.assign({ k: 'entry', id }, fields, { v, dev: this.dev });
    this.store.set(id, r);
    this.outbox.add(id);
    return r;
  }
  del(id) { const have = this.store.get(id); return this.edit(id, { k: have ? have.k : 'entry', del: true }); }
  /** One request: push up to 3, pull a page. Returns the reply. */
  step() {
    const sending = Array.from(this.outbox).slice(0, 3).map(id => this.store.get(id));
    const body = { dev: this.dev, push: sending, since: this.cursor, limit: this.limit };
    if (!this.old) body.epoch = this.epoch;
    const res = this.w.post(body);
    if (!res.ok) return res;
    sending.forEach(r => { if (this.store.get(r.id).v === r.v) this.outbox.delete(r.id); });
    for (const c of res.changes) {
      if (c.dev === this.dev) continue;
      const r = Object.assign({}, c);
      delete r.seq;
      if (this.wins(r, this.store.get(r.id))) this.store.set(r.id, r);
    }
    this.cursor = res.seq;
    if (typeof res.epoch === 'number') this.epoch = res.epoch;
    return res;
  }
  sync() {
    for (let i = 0; i < 10000; i++) {
      const res = this.step();
      if (!res.ok) return res;
      if (!res.more && this.outbox.size === 0) return res;
    }
    throw new Error('sync never finished');
  }
}

function newestOf(rows) {
  const m = new Map();
  for (const row of rows) {
    const r = JSON.parse(row[6]);
    const h = m.get(r.id);
    if (!h || r.v > h.v || (r.v === h.v && r.dev >= h.dev)) m.set(r.id, r);
  }
  return m;
}

const strip = r => { const o = Object.assign({}, r); delete o.seq; return JSON.stringify(o, Object.keys(o).sort()); };
function sameStore(a, b, what) {
  const ka = Array.from(a.keys()).sort(), kb = Array.from(b.keys()).sort();
  assert.deepStrictEqual(ka, kb, what + ': same ids');
  for (const k of ka) assert.strictEqual(strip(a.get(k)), strip(b.get(k)), what + ': same newest version of ' + k);
}

let passed = 0;
const tests = [];
function test(name, fn) { tests.push([name, fn]); }
function runTest(name, fn) {
  try { fn(); passed++; console.log('ok: ' + name); } catch (e) { console.log('FAIL: ' + name + '\n  ' + (e.stack || e)); process.exitCode = 1; }
}

// ------------------------------------------------------------------ tests

test('compactRows keeps the newest version per id, ties by device, a re-send keeps the later row', () => {
  const { compactRows } = makeWorld().ctx;
  const row = (id, v, dev, extra) => [new Date(0), dev, id, 'entry', v, 0, JSON.stringify(Object.assign({ k: 'entry', id, v, dev }, extra || {}))];
  const rows = [
    row('a', 1, 'ph-1', { x: 1 }), row('b', 5, 'pc-1'), row('a', 3, 'ph-1', { x: 3 }), row('a', 2, 'pc-1', { x: 2 }),
    row('c', 7, 'ph-1'), row('c', 7, 'pc-1'), // tie: pc-1 < ph-1, ph-1 stays
    row('d', 4, 'ph-1', { n: 'first' }), row('d', 4, 'ph-1', { n: 'again' }), // a re-send: the later row
    [new Date(0), 'x', 'e', 'entry', 1, 0, '{not json'],
    row('b', 6, 'pc-1', { del: true }),
  ];
  const out = compactRows(rows);
  const ids = out.rows.map(r => JSON.parse(r[6]));
  assert.deepStrictEqual(ids.map(r => r.id + ':' + r.v + ':' + r.dev), ['a:3:ph-1', 'c:7:ph-1', 'd:4:ph-1', 'b:6:pc-1']);
  assert.strictEqual(ids[2].n, 'again');
  assert.strictEqual(ids[3].del, true, 'a deletion is kept as the newest version');
  assert.strictEqual(out.dropped, 6);
  assert.strictEqual(out.bad, 1);
  assert.strictEqual(out.rows[0][6], rows[2][6], 'the cell text is kept byte for byte');
});

test('compact: one row per record, epoch up, backup kept, devices re-read and converge without resending', () => {
  const w = makeWorld();
  const ph = new Device(w, 'ph-aaaaaa'), pc = new Device(w, 'pc-bbbbbb');
  for (let i = 0; i < 20; i++) { ph.edit('ph:e:' + (i % 5), { start: i }); ph.sync(); }
  for (let i = 0; i < 10; i++) { pc.edit('pc:e:' + (i % 3), { start: 100 + i }); pc.sync(); }
  pc.del('ph:e:4');
  pc.sync();
  ph.sync();
  const before = w.log().rows.length;
  const hubBefore = newestOf(w.log().rows.slice(1));
  const msg = w.ctx.compact();
  assert.ok(/Compacted/.test(msg), msg);
  assert.strictEqual(w.props.get('EPOCH'), '1');
  assert.strictEqual(w.log().rows.length - 1, hubBefore.size, 'one row per id');
  assert.ok(w.log().rows.length < before);
  sameStore(newestOf(w.log().rows.slice(1)), hubBefore, 'compacted log');
  const backups = w.sheets.filter(s => s.name.startsWith('log before compaction '));
  assert.strictEqual(backups.length, 1);
  assert.strictEqual(backups[0].rows.length, before, 'the backup is the old log, whole');
  assert.strictEqual(w.sheets[0].name, 'log', 'the new log takes the old one\'s place');
  assert.strictEqual(w.log().frozen, 1);
  assert.strictEqual(JSON.parse(w.log().rows.find(r => r[2] === 'ph:e:4')[6]).del, true, 'tombstone kept');

  const phStore = new Map(ph.store);
  const res = ph.step();
  assert.strictEqual(res.epoch, 1);
  assert.ok(res.changes.length > 0 && res.changes[0].seq === 1, 'read from the start after a new epoch');
  ph.sync();
  sameStore(ph.store, phStore, 'nothing changes on a re-read');
  assert.strictEqual(ph.outbox.size, 0, 'nothing to resend');
  pc.sync();
  sameStore(ph.store, pc.store, 'phone and PC');
  sameStore(ph.store, newestOf(w.log().rows.slice(1)), 'phone and hub');
  // Again: the old backup goes, the new one stays.
  ph.edit('ph:e:0', { start: 999 });
  ph.sync();
  w.ctx.compact();
  assert.strictEqual(w.props.get('EPOCH'), '2');
  assert.strictEqual(w.sheets.filter(s => s.name.startsWith('log before compaction ')).length, 1);
});

test('the log grows past its grid (1000 rows) and compaction/tidy trim spare rows and columns', () => {
  const w = makeWorld();
  const ph = new Device(w, 'ph-aaaaaa');
  for (let i = 0; i < 1300; i++) {
    ph.edit('ph:e:' + (i % 400), { start: i });
    if (i % 400 === 399 || i === 1299) assert.ok(ph.sync().ok, 'a sync past row 1000 works');
  }
  assert.strictEqual(w.log().rows.length, 1301);
  assert.strictEqual(w.log().maxRows, 1301, 'grew by exactly what was needed');
  ph.edit('ph:e:1', { start: -1 }); assert.ok(ph.sync().ok);
  assert.ok(/Compacted/.test(w.ctx.compact()));
  assert.strictEqual(w.log().rows.length, 401);
  assert.strictEqual(w.log().maxRows, 402, 'the new log keeps one spare row');
  assert.strictEqual(w.log().maxCols, 7);
  const backup = w.sheets.find(s => s.name.startsWith('log before compaction '));
  assert.strictEqual(backup.maxCols, 7);
  assert.ok(backup.maxRows <= backup.rows.length + 1, 'no spare grid on the backup');
  ph.edit('ph:e:2', { start: -2 }); assert.ok(ph.sync().ok, 'syncs after a trim');
  assert.strictEqual(w.log().rows.length, 402);
  const fresh = makeWorld();
  assert.strictEqual(fresh.log().maxCols, 7, 'setup makes a 7-column log');
  fresh.log().maxCols = 26;
  fresh.ctx.tidy();
  assert.strictEqual(fresh.log().maxCols, 7);
  assert.strictEqual(fresh.log().maxRows, 2, 'header plus one spare row');
});

test('nothing to drop: no compaction, no epoch change; weekly skips a small gain', () => {
  const w = makeWorld();
  const ph = new Device(w, 'ph-aaaaaa');
  ph.edit('a', { s: 1 }); ph.edit('b', { s: 1 }); ph.sync();
  assert.strictEqual(w.ctx.compact(), 'skipped');
  assert.ok(!w.props.has('EPOCH'));
  ph.edit('a', { s: 2 }); ph.sync();
  assert.strictEqual(w.ctx.weeklyCompact(), 'skipped');
  assert.ok(/Compacted/.test(w.ctx.compact()));
  w.ctx.turnOnWeeklyCompaction(); w.ctx.turnOnWeeklyCompaction();
  assert.deepStrictEqual(w.triggers, ['weeklyCompact'], 'one trigger, however often it is turned on');
  w.ctx.turnOffWeeklyCompaction();
  assert.deepStrictEqual(w.triggers, []);
});

test('old apps (no epoch): fine before any compaction, stopped after it with their changes kept', () => {
  const w = makeWorld();
  const oldPc = new Device(w, 'pc-old', { old: true }), ph = new Device(w, 'ph-new');
  oldPc.edit('x', { s: 1 });
  assert.ok(oldPc.sync().ok, 'the hub works for old apps until it is compacted');
  ph.edit('y', { s: 1 }); ph.sync(); ph.edit('y', { s: 2 }); ph.sync();
  w.ctx.compact();
  oldPc.edit('x', { s: 2 });
  const rows = w.log().rows.length;
  const res = oldPc.sync();
  assert.strictEqual(res.ok, false);
  assert.ok(/compacted: update this app/.test(res.error), res.error);
  assert.strictEqual(w.log().rows.length, rows, 'its push was not taken');
  assert.ok(oldPc.outbox.has('x'), 'still in its outbox');
  // Updated: it sends an epoch (0, from before), reads from the start, and pushes what it kept.
  oldPc.old = false;
  assert.ok(oldPc.sync().ok);
  ph.sync();
  assert.strictEqual(ph.store.get('x').s, 2);
  sameStore(ph.store, oldPc.store, 'converged');
});

test('a push during compaction waits (busy), keeps its changes, and lands after it', () => {
  const w = makeWorld();
  const ph = new Device(w, 'ph-a'), pc = new Device(w, 'pc-b');
  for (let i = 0; i < 6; i++) { ph.edit('n' + (i % 2), { s: i }); ph.sync(); }
  pc.sync();
  let during;
  w.hooks.beforeWrite = (s) => {
    if (s.name !== 'log-compacting' || during) return;
    pc.edit('pc-new', { s: 1 });
    during = pc.step();
  };
  w.ctx.compact();
  w.hooks.beforeWrite = null;
  assert.strictEqual(during.ok, false);
  assert.ok(/busy/.test(during.error));
  assert.ok(pc.outbox.has('pc-new'));
  pc.sync();
  ph.sync();
  assert.strictEqual(ph.store.get('pc-new').s, 1, 'the phone gets it');
  assert.ok(w.log().rows.some(r => r[2] === 'pc-new'), 'it is in the compacted log');
  sameStore(ph.store, pc.store, 'converged');
});

test('a device part way through paging (more) when the log is compacted carries on from the start', () => {
  const w = makeWorld();
  const ph = new Device(w, 'ph-a'), pc = new Device(w, 'pc-b', { limit: 4 });
  for (let i = 0; i < 30; i++) { ph.edit('id' + (i % 12), { s: i }); ph.sync(); }
  let res = pc.step();
  assert.ok(res.more && pc.cursor === 4);
  res = pc.step();
  assert.ok(res.more && pc.cursor === 8);
  w.ctx.compact();
  ph.edit('id0', { s: 'after' });
  ph.sync();
  res = pc.step();
  assert.strictEqual(res.epoch, 1);
  assert.strictEqual(res.changes[0].seq, 1, 'the next page starts the new log from the start');
  pc.sync();
  sameStore(pc.store, ph.store, 'nothing skipped');
  assert.strictEqual(pc.store.get('id0').s, 'after');
});

test('an old app part way through paging is stopped, not served the wrong rows', () => {
  const w = makeWorld();
  const ph = new Device(w, 'ph-a'), old = new Device(w, 'pc-old', { old: true, limit: 4 });
  for (let i = 0; i < 30; i++) { ph.edit('id' + (i % 12), { s: i }); ph.sync(); }
  old.step();
  w.ctx.compact();
  const res = old.step();
  assert.strictEqual(res.ok, false);
  assert.strictEqual(old.cursor, 4, 'its cursor did not move');
});

test('a compaction that dies part way: finished or undone by the next run; devices converge', () => {
  for (const when of ['write', 'renameOld', 'renameNew']) {
    const w = makeWorld();
    const ph = new Device(w, 'ph-a'), pc = new Device(w, 'pc-b');
    for (let i = 0; i < 20; i++) { const d = i % 2 ? ph : pc; d.edit('r' + (i % 7), { s: i }); d.sync(); }
    ph.sync(); pc.sync(); ph.sync();
    const truth = newestOf(w.log().rows.slice(1));
    let fired = false;
    if (when === 'write') w.hooks.beforeWrite = s => { if (s.name === 'log-compacting' && !fired) { fired = true; throw new Error('died'); } };
    if (when === 'renameOld') w.hooks.beforeRename = (s, n) => { if (s.name === 'log' && !fired) { fired = true; throw new Error('died'); } };
    if (when === 'renameNew') w.hooks.beforeRename = (s, n) => { if (s.name === 'log-compacting' && !fired) { fired = true; throw new Error('died'); } };
    assert.throws(() => w.ctx.compact(), /died/);
    w.lockHeld = false; // the dead run's lock is released by Apps Script
    w.hooks = {};
    const res = ph.step();
    if (when === 'renameNew') {
      assert.strictEqual(res.ok, false, 'no log sheet: refused, not recreated empty');
      assert.ok(/no log sheet/.test(res.error));
      assert.ok(!w.log(), 'no empty log was made');
    } else {
      assert.ok(res.ok, when + ': the old log still serves');
    }
    w.ctx.compact();
    assert.ok(!w.sheets.some(s => s.name === 'log-compacting'), when + ': no leftover sheet');
    sameStore(newestOf(w.log().rows.slice(1)), truth, when + ': nothing lost');
    ph.sync(); pc.sync(); ph.sync();
    sameStore(ph.store, pc.store, when + ': converged');
    sameStore(ph.store, truth, when + ': devices hold the truth');
  }
});

test('setup after compactions with the log gone makes a fresh log and moves the epoch on', () => {
  const w = makeWorld();
  const ph = new Device(w, 'ph-a');
  ph.edit('a', { s: 1 }); ph.sync(); ph.edit('a', { s: 2 }); ph.sync();
  w.ctx.compact();
  const ss = w.ctx.SpreadsheetApp.getActiveSpreadsheet();
  ss.insertSheet('Notes');
  ss.deleteSheet(w.log());
  w.ctx.setup();
  assert.ok(w.log());
  assert.strictEqual(w.sheets[0].name, 'log', 'the new log is the first sheet: ' + w.sheets.map(s => s.name).join(', '));
  assert.strictEqual(w.log().frozen, 1);
  assert.strictEqual(w.props.get('EPOCH'), '2');
});

test('plans and steps: ids shared by every device keep their newest version through a compaction', () => {
  const w = makeWorld();
  const bp = new Device(w, 'bp-a'), ph = new Device(w, 'ph-b');
  const plan = 'backplan:p:x', step = 'backplan:s:x/a';
  bp.edit(plan, { k: 'plan', name: 'Trip', state: 'active', steps: [{ key: 'a', title: 'Pack', start: 1, end: 2, kind: 'task', who: ['me'] }] });
  bp.edit(step, { k: 'step', plan: 'x', step: 'a', status: 'todo', started: null, ended: null, entry: null });
  bp.sync(); ph.sync();
  ph.edit('ph-b:e:1', { k: 'entry', act: 'idle', start: 1, plan: 'x/a' });
  ph.edit(step, { k: 'step', plan: 'x', step: 'a', status: 'doing', started: 1, ended: null, entry: 'ph-b:e:1' });
  ph.sync();
  ph.edit(step, { k: 'step', plan: 'x', step: 'a', status: 'done', started: 1, ended: 2, entry: 'ph-b:e:1' });
  ph.sync();
  w.ctx.compact();
  const late = new Device(w, 'pc-c');
  late.sync(); bp.sync();
  for (const d of [late, bp]) {
    assert.strictEqual(d.store.get(step).status, 'done');
    assert.strictEqual(d.store.get(step).entry, 'ph-b:e:1');
    assert.strictEqual(d.store.get('ph-b:e:1').plan, 'x/a');
    assert.deepStrictEqual(Object.keys(d.store.get(plan).steps[0]).sort(), ['end', 'key', 'kind', 'start', 'title', 'who']);
  }
  assert.strictEqual(w.log().rows.filter(r => r[2] === step).length, 1, 'one row left per step');
});

test('random: three devices, edits, deletions, paging and compactions in any order converge on the newest of everything', () => {
  let seed = 12345;
  const rnd = n => { seed = (seed * 1103515245 + 12345) & 0x7fffffff; return seed % n; };
  let compactions = 0;
  for (let round = 0; round < 60; round++) {
    const w = makeWorld();
    const devs = [new Device(w, 'ph-a', { limit: 1 + rnd(6) }), new Device(w, 'pc-b', { limit: 1 + rnd(6) }), new Device(w, 'pc-c', { limit: 1 + rnd(6) })];
    const truth = new Map();
    const note = r => { const h = truth.get(r.id); if (!h || r.v > h.v || (r.v === h.v && r.dev > h.dev)) truth.set(r.id, r); };
    for (let step = 0; step < 200; step++) {
      const d = devs[rnd(3)];
      const x = rnd(10);
      if (x < 4) note(d.edit('id' + rnd(15), { s: step, by: d.dev }));
      else if (x < 5 && d.store.size) note(d.del(Array.from(d.store.keys())[rnd(d.store.size)]));
      else if (x < 9) d.step();
      else if (/Compacted/.test(w.ctx.compact())) compactions++;
    }
    for (let i = 0; i < 3; i++) devs.forEach(d => d.sync());
    for (const d of devs) sameStore(d.store, truth, 'round ' + round + ' ' + d.dev);
    sameStore(newestOf(w.log().rows.slice(1)), truth, 'round ' + round + ' hub');
  }
  assert.ok(compactions > 10, 'compactions actually ran: ' + compactions);
});

// ------------------------------------------------------------------ Backplan data tabs

const hashOf = rows => { const s = JSON.stringify(rows); let h = 5381; for (let i = 0; i < s.length; i++) h = ((h * 33) ^ s.charCodeAt(i)) >>> 0; return h.toString(16); };

test('backplan data: get answers empty tabs before any are made, and needs the key', () => {
  const w = makeWorld();
  assert.strictEqual(w.post({ key: 'nope', data: { op: 'get' } }).error, 'wrong key');
  const r = w.post({ data: { op: 'get' } });
  assert.ok(r.ok);
  assert.deepStrictEqual(Object.keys(r.tabs), ['Places', 'Routines', 'Lists', 'Plans', 'Trips']);
  Object.values(r.tabs).forEach(t => assert.deepStrictEqual(t, []));
  assert.ok(w.ss.getSheetByName('log'), 'the log is untouched');
  assert.strictEqual(w.log().rows.length, 1, 'nothing pushed to the log');
});

test('backplan data: put makes the tab with its header, replaces one group in place, checks base', () => {
  const w = makeWorld();
  const put = (tab, key, rows, base) => w.post({ data: { op: 'put', tab, key, rows, base } });
  let r = put('Routines', 'a', [['a', 'Step 1', '10', '', ''], ['x', 'Step 2', 5, null]], hashOf([]));
  assert.ok(r.ok, JSON.stringify(r));
  assert.strictEqual(r.hash, hashOf([['a', 'Step 1', '10', '', ''], ['a', 'Step 2', '5', '', '']]));
  put('Routines', 'b', [['b', 'Other', '', 'n', '']], hashOf([]));
  const sh = w.ss.getSheetByName('Routines');
  assert.deepStrictEqual(sh.rows[0], ['routine', 'step', 'minutes', 'notes', 'more']);
  assert.strictEqual(sh.frozen, 1);
  assert.strictEqual(sh.format, '@', 'plain text cells');
  // a stale base is refused and changes nothing
  r = put('Routines', 'a', [['a', 'Lost', '', '', '']], hashOf([]));
  assert.ok(!r.ok && /^changed/.test(r.error));
  // the right base replaces only that group, where it was
  r = put('Routines', 'a', [['a', 'New 1', '', '', ''], ['a', 'New 2', '', '', ''], ['a', 'New 3', '', '', '']], hashOf([['a', 'Step 1', '10', '', ''], ['a', 'Step 2', '5', '', '']]));
  assert.ok(r.ok);
  const got = w.post({ data: { op: 'get' } }).tabs.Routines;
  assert.deepStrictEqual(got.map(x => x[0] + ':' + x[1]), ['a:New 1', 'a:New 2', 'a:New 3', 'b:Other']);
  // shrinking leaves no old rows behind; an empty group is a deletion
  assert.ok(put('Routines', 'a', [], '*').ok);
  assert.deepStrictEqual(w.post({ data: { op: 'get' } }).tabs.Routines, [['b', 'Other', '', 'n', '']]);
});

test('backplan data: whole-tab puts (key null), multi-line cells, blank rows dropped, bad requests', () => {
  const w = makeWorld();
  const yaml = 'target:\n  title: x\r\nsteps: []';
  let r = w.post({ data: { op: 'put', tab: 'Plans', key: 'p1', rows: [['p1', 'X', '2027-01-02', yaml]], base: hashOf([]) } });
  assert.ok(r.ok);
  assert.strictEqual(w.post({ data: { op: 'get' } }).tabs.Plans[0][3], 'target:\n  title: x\nsteps: []');
  r = w.post({ data: { op: 'put', tab: 'Places', key: null, rows: [['home', '1 A St', ''], ['', '', ''], ['work', '2 B St', 'x']], base: hashOf([]) } });
  assert.ok(r.ok);
  r = w.post({ data: { op: 'put', tab: 'Places', key: null, rows: [['home', '3 C St', '']], base: r.hash } });
  assert.ok(r.ok);
  assert.deepStrictEqual(w.post({ data: { op: 'get' } }).tabs.Places, [['home', '3 C St', '']]);
  assert.ok(/^bad request/.test(w.post({ data: { op: 'put', tab: 'log', key: null, rows: [], base: '*' } }).error));
  assert.ok(/^bad request/.test(w.post({ data: { op: 'nope' } }).error));
  assert.strictEqual(w.log().rows.length, 1, 'the log is untouched');
});

test('backplan data: a data request works after a compaction from any app, and syncing still works', () => {
  const w = makeWorld();
  const d = new Device(w, 'ph-a');
  d.edit('ph-a:e:1', { start: 1 }); d.sync(); d.edit('ph-a:e:1', { start: 2 }); d.sync();
  w.ctx.compact();
  assert.ok(w.post({ data: { op: 'get' } }).ok, 'no epoch needed for data');
  assert.ok(d.sync().ok);
});

test('importBackplanData copies tabs into empty ones only', () => {
  const code = CODE.replace("const IMPORT_FROM = '';", "const IMPORT_FROM = 'https://docs.google.com/spreadsheets/d/src/edit';");
  const w = makeWorld(code);
  const other = makeWorld();
  other.post({ data: { op: 'put', tab: 'Places', key: null, rows: [['home', '1 A St', '']], base: '*' } });
  other.post({ data: { op: 'put', tab: 'Lists', key: 'bag', rows: [['bag', 'Keys'], ['bag', 'Phone']], base: '*' } });
  w.post({ data: { op: 'put', tab: 'Lists', key: 'mine', rows: [['mine', 'Kept']], base: '*' } });
  w.others.src = other.ss;
  w.ctx.importBackplanData();
  const tabs = w.post({ data: { op: 'get' } }).tabs;
  assert.deepStrictEqual(tabs.Places, [['home', '1 A St', '']]);
  assert.deepStrictEqual(tabs.Lists, [['mine', 'Kept']]);
  assert.ok(!/1 A St|Keys/.test(w.logged), 'the log message names no values');
});

test('a photo is saved once, in one private folder, without touching the log or waiting for it', () => {
  const w = makeWorld();
  const photo = { id: 'u', name: '2026-06-10 11.45 Walk u.jpg', type: 'image/jpeg', data: Buffer.from('pretend').toString('base64') };
  w.lockHeld = true;
  const a = w.post({ photo, since: 0, limit: 1, epoch: 0 });
  assert.ok(a.ok && a.file);
  assert.strictEqual(w.post({ photo }).file, a.file, 'sent again: the same file');
  assert.strictEqual(w.folders.length, 1);
  assert.strictEqual(Buffer.from(w.folders[0].files[0].bytes).toString(), 'pretend');
  assert.strictEqual(w.log().rows.length, 1, 'only the header');
  w.folders[0].trashed = true;
  assert.ok(w.post({ photo }).ok);
  assert.strictEqual(w.folders.length, 2, 'the folder was thrown away: a new one');
});

test('a photo needs the key, and has to be one', () => {
  const w = makeWorld();
  assert.strictEqual(w.post({ key: 'x', photo: { name: 'a.jpg', type: 'image/jpeg', data: 'aa' } }).error, 'wrong key');
  assert.strictEqual(w.post({ photo: { name: 'a.html', type: 'text/html', data: 'aa' } }).ok, false);
  assert.strictEqual(w.folders.length, 0);
});

module.exports = { makeWorld, Device };
if (require.main === module) {
  for (const [name, fn] of tests) runTest(name, fn);
  console.log(process.exitCode ? 'FAILED' : `PASS (${passed} tests)`);
}
