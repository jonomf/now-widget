#!/usr/bin/env python3
"""Proves the database upgrades (v1 to v9 → v10) off the phone, with python's sqlite3.

- Builds a v1 database from the exact DDL build 6's Store.kt ran (commit 79494ee), a v2
  database from the exact DDL Phase 1 shipped (commit ab008e3), and a v3 database from the DDL
  builds 7–13 shipped (commit 9f42606), a v4 database (v3 plus entry.title, commit 70632ca) and a
  v5 database (v4 plus the mention index, commit 6a6e610) and a v6 database (v5 plus
  entry_activity, commit cd73b45) and a v7 database (v6 plus trackers, commit 40214a5), all pasted below,
  and a v8 database (v7 plus the four presets build 26 seeded, commit 48dfb3d's SEED_TRACKERS_V8, pasted below)
  and a v9 database (v8 plus activity_parent, NEW_IN_V9 as main ships it, pasted below).
- Fills them with realistic rows.
- Applies the upgrade SQL read straight out of core/Schema.kt (not retyped), the way
  SQLiteOpenHelper does: in one transaction that also sets user_version. Which lists run for
  which old version is checked against Store.kt's onUpgrade.
- Checks that nothing was lost or changed, that the result matches a fresh install,
  that a second open does nothing, and that a failure half way leaves the old database exactly as it was.

Run: python3 tools/test_migration.py   (exit code 0 = pass)
"""
import os, re, sqlite3, sys

REPO = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), '..'))
SCHEMA_KT = os.path.join(REPO, 'app/src/main/java/com/jono/nowwidget/core/Schema.kt')

LIT = r'"((?:[^"\\$]|\\.)*)"'
failures = []


def check(cond, msg):
    if not cond:
        failures.append(msg)
        print('FAIL:', msg)


# --- Reading the SQL out of the Kotlin sources ---

# The five statements build 6 (commit 79494ee, Store.kt onCreate) ran, copied verbatim. This is
# the source of truth for what a v1 database on the phone looks like.
V1_DDL = [
    "CREATE TABLE activity (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, "
    "emoji TEXT NOT NULL, color INTEGER NOT NULL, pos INTEGER NOT NULL, "
    "show_btn INTEGER NOT NULL DEFAULT 1, grp TEXT NOT NULL DEFAULT '', "
    "archived INTEGER NOT NULL DEFAULT 0)",
    "CREATE TABLE person (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, "
    "emoji TEXT NOT NULL DEFAULT '', pos INTEGER NOT NULL, "
    "archived INTEGER NOT NULL DEFAULT 0)",
    "CREATE TABLE entry (id INTEGER PRIMARY KEY AUTOINCREMENT, "
    "activity_id INTEGER NOT NULL, start_ms INTEGER NOT NULL, note TEXT NOT NULL DEFAULT '')",
    "CREATE INDEX entry_start ON entry (start_ms)",
    "CREATE TABLE entry_person (entry_id INTEGER NOT NULL, person_id INTEGER NOT NULL, "
    "PRIMARY KEY (entry_id, person_id))",
]


# Version 2 as Phase 1 shipped it (commit ab008e3: Schema.kt BASE + NEW_IN_V2 + SEED_MOODS), verbatim.
V2_DDL = [
    "CREATE TABLE activity (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, emoji TEXT NOT NULL, color INTEGER NOT NULL, pos INTEGER NOT NULL, show_btn INTEGER NOT NULL DEFAULT 1, grp TEXT NOT NULL DEFAULT '', archived INTEGER NOT NULL DEFAULT 0)",
    "CREATE TABLE person (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, emoji TEXT NOT NULL DEFAULT '', pos INTEGER NOT NULL, archived INTEGER NOT NULL DEFAULT 0)",
    "CREATE TABLE entry (id INTEGER PRIMARY KEY AUTOINCREMENT, activity_id INTEGER NOT NULL, start_ms INTEGER NOT NULL, note TEXT NOT NULL DEFAULT '', context_id INTEGER)",
    'CREATE INDEX entry_start ON entry (start_ms)',
    'CREATE TABLE entry_person (entry_id INTEGER NOT NULL, person_id INTEGER NOT NULL, PRIMARY KEY (entry_id, person_id))',
    "CREATE TABLE link (id INTEGER PRIMARY KEY AUTOINCREMENT, title TEXT NOT NULL, kind TEXT NOT NULL DEFAULT 'person', emoji TEXT NOT NULL DEFAULT '', pos INTEGER NOT NULL DEFAULT 0, pinned INTEGER NOT NULL DEFAULT 0, archived INTEGER NOT NULL DEFAULT 0)",
    'CREATE INDEX link_kind ON link (kind, pos)',
    'CREATE TABLE entry_link (entry_id INTEGER NOT NULL, link_id INTEGER NOT NULL, PRIMARY KEY (entry_id, link_id))',
    'CREATE INDEX entry_link_link ON entry_link (link_id)',
    "CREATE TABLE mood (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, level INTEGER NOT NULL, emoji TEXT NOT NULL DEFAULT '', pos INTEGER NOT NULL DEFAULT 0, archived INTEGER NOT NULL DEFAULT 0)",
    "CREATE TABLE moment (id INTEGER PRIMARY KEY AUTOINCREMENT, ts INTEGER NOT NULL, kind TEXT NOT NULL, title TEXT NOT NULL DEFAULT '', text TEXT NOT NULL DEFAULT '', mood_id INTEGER, entry_id INTEGER, source_key TEXT)",
    'CREATE INDEX moment_ts ON moment (ts)',
    'CREATE INDEX moment_entry ON moment (entry_id)',
    'CREATE UNIQUE INDEX moment_source ON moment (source_key)',
    "CREATE TABLE feeling_tag (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, emoji TEXT NOT NULL DEFAULT '', pos INTEGER NOT NULL DEFAULT 0, archived INTEGER NOT NULL DEFAULT 0)",
    'CREATE TABLE moment_tag (moment_id INTEGER NOT NULL, tag_id INTEGER NOT NULL, PRIMARY KEY (moment_id, tag_id))',
    'CREATE INDEX moment_tag_tag ON moment_tag (tag_id)',
    'CREATE TABLE moment_ref (moment_id INTEGER NOT NULL, kind TEXT NOT NULL, ref_id INTEGER NOT NULL, PRIMARY KEY (moment_id, kind, ref_id))',
    "CREATE TABLE group_calendar (grp TEXT PRIMARY KEY NOT NULL, calendar TEXT NOT NULL DEFAULT '')",
    "CREATE TABLE export_state (target TEXT NOT NULL, local_key TEXT NOT NULL, remote_id TEXT NOT NULL DEFAULT '', content_hash TEXT NOT NULL DEFAULT '', synced_at INTEGER NOT NULL DEFAULT 0, PRIMARY KEY (target, local_key))",
    'CREATE TABLE export_day (target TEXT NOT NULL, day TEXT NOT NULL, dirty INTEGER NOT NULL DEFAULT 1, PRIMARY KEY (target, day))',
    "INSERT INTO mood (name, level, emoji, pos, archived) VALUES ('rad', 1, '😄', 0, 0)",
    "INSERT INTO mood (name, level, emoji, pos, archived) VALUES ('good', 2, '🙂', 1, 0)",
    "INSERT INTO mood (name, level, emoji, pos, archived) VALUES ('meh', 3, '😐', 2, 0)",
    "INSERT INTO mood (name, level, emoji, pos, archived) VALUES ('bad', 4, '🙁', 3, 0)",
    "INSERT INTO mood (name, level, emoji, pos, archived) VALUES ('awful', 5, '😫', 4, 0)",
]


# Version 3 as builds 7–13 shipped it (commit 9f42606: v2 plus Schema.kt NEW_IN_V3), verbatim.
V3_DDL = V2_DDL + [
    "CREATE TABLE vault_note (doc_id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL, modified INTEGER NOT NULL DEFAULT 0, title TEXT NOT NULL, kind TEXT NOT NULL, aliases TEXT NOT NULL DEFAULT '', link_id INTEGER)",
    "CREATE INDEX vault_note_link ON vault_note (link_id)",
    "CREATE TABLE link_source (link_id INTEGER PRIMARY KEY NOT NULL, source TEXT NOT NULL)",
    "CREATE TABLE link_note (link_id INTEGER PRIMARY KEY NOT NULL, doc_id TEXT NOT NULL, note_title TEXT NOT NULL)",
    "CREATE INDEX link_note_doc ON link_note (doc_id)",
]


# Version 4 as commit 70632ca shipped it: v3 plus Schema.kt NEW_IN_V4, verbatim.
V4_DDL = V3_DDL + ["ALTER TABLE entry ADD COLUMN title TEXT"]

# Version 5 as commit 6a6e610 shipped it: v4 plus Schema.kt NEW_IN_V5, verbatim.
V5_DDL = V4_DDL + [
    "CREATE TABLE day_note (doc_id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL, modified INTEGER NOT NULL DEFAULT 0, day INTEGER NOT NULL)",
    "CREATE TABLE mention (doc_id TEXT NOT NULL, target TEXT NOT NULL, spelled TEXT NOT NULL, day INTEGER NOT NULL, at_count INTEGER NOT NULL DEFAULT 0, w_count INTEGER NOT NULL DEFAULT 0, PRIMARY KEY (doc_id, target))",
    "CREATE INDEX mention_target ON mention (target)",
    "CREATE TABLE vault_rank (link_id INTEGER PRIMARY KEY NOT NULL, score REAL NOT NULL DEFAULT 0)",
]

# Version 6 as commit cd73b45 (build 24) shipped it: v5 plus Schema.kt NEW_IN_V6, verbatim.
V6_DDL = V5_DDL + [
    "CREATE TABLE entry_activity (entry_id INTEGER NOT NULL, activity_id INTEGER NOT NULL, PRIMARY KEY (entry_id, activity_id))",
    "CREATE INDEX entry_activity_act ON entry_activity (activity_id)",
]

# Version 7 as commit 40214a5 (build 25) shipped it: v6 plus Schema.kt NEW_IN_V7 and SEED_TRACKERS, verbatim.
V7_DDL = V6_DDL + [
    "CREATE TABLE tracker (id INTEGER PRIMARY KEY AUTOINCREMENT, name TEXT NOT NULL, emoji TEXT NOT NULL DEFAULT '', kind TEXT NOT NULL, options TEXT NOT NULL DEFAULT '', unit TEXT NOT NULL DEFAULT '', pos INTEGER NOT NULL DEFAULT 0, archived INTEGER NOT NULL DEFAULT 0, preset TEXT)",
    "ALTER TABLE moment ADD COLUMN tracker_id INTEGER",
    "ALTER TABLE moment ADD COLUMN value TEXT NOT NULL DEFAULT ''",
    "ALTER TABLE moment ADD COLUMN amount REAL",
    "CREATE INDEX moment_tracker ON moment (tracker_id, ts)",
    "INSERT INTO tracker (name, emoji, kind, options, unit, pos, archived, preset) VALUES ('Bed', '🛏️', 'time', '', '', 0, 0, 'sleep-bed')",
    "INSERT INTO tracker (name, emoji, kind, options, unit, pos, archived, preset) VALUES ('Woke', '😴', 'time', '', '', 1, 0, 'sleep-woke')",
    "INSERT INTO tracker (name, emoji, kind, options, unit, pos, archived, preset) VALUES ('Exercise', '🏃', 'pick', '🚶 Walk' || char(10) || '🏃 Run' || char(10) || '🏋️ Gym' || char(10) || '🚴 Bike' || char(10) || '🧘 Yoga' || char(10) || 'Other', 'min', 2, 0, 'exercise')",
]

# What version 7 adds: the tracker table (seeded with three presets) and the index on moment's new column.
NEW_V7 = ['schema:tracker', 'rows:tracker', 'schema:moment_tracker']

# The presets every v7 database starts with (id, name, emoji, kind, options, unit, pos, archived, preset).
SEEDED_V7 = [
    (1, 'Bed', '🛏️', 'time', '', '', 0, 0, 'sleep-bed'),
    (2, 'Woke', '😴', 'time', '', '', 1, 0, 'sleep-woke'),
    (3, 'Exercise', '🏃', 'pick', '🚶 Walk\n🏃 Run\n🏋️ Gym\n🚴 Bike\n🧘 Yoga\nOther', 'min', 2, 0, 'exercise'),
]

# Version 8's presets, after those (on a fresh install, and on any upgrade from before 7).
SEEDED_V8 = [
    (4, 'Water', '💧', 'number', '', 'glasses', 3, 0, 'water'),
    (5, 'Caffeine', '☕', 'pick', 'Coffee\nTea\nEspresso\nSoda\nOther', 'cups', 4, 0, 'caffeine'),
    (6, 'Meds', '💊', 'toggle', '', '', 5, 0, 'meds'),
    (7, 'Weight', '⚖️', 'number', '', 'lb', 6, 0, 'weight'),
]
SEEDED_TRACKERS = SEEDED_V7 + SEEDED_V8

# Version 8's seed as builds 26–29 ran it (commit 48dfb3d: Schema.kt SEED_TRACKERS_V8), verbatim.
V8_SEED = [
    "INSERT INTO tracker (name, emoji, kind, options, unit, pos, archived, preset) SELECT 'Water', '💧', 'number', '', 'glasses', (SELECT COALESCE(MAX(pos), -1) + 1 FROM tracker), 0, 'water' WHERE NOT EXISTS (SELECT 1 FROM tracker WHERE preset = 'water' OR lower(trim(name)) = 'water')",
    "INSERT INTO tracker (name, emoji, kind, options, unit, pos, archived, preset) SELECT 'Caffeine', '☕', 'pick', 'Coffee' || char(10) || 'Tea' || char(10) || 'Espresso' || char(10) || 'Soda' || char(10) || 'Other', 'cups', (SELECT COALESCE(MAX(pos), -1) + 1 FROM tracker), 0, 'caffeine' WHERE NOT EXISTS (SELECT 1 FROM tracker WHERE preset = 'caffeine' OR lower(trim(name)) = 'caffeine')",
    "INSERT INTO tracker (name, emoji, kind, options, unit, pos, archived, preset) SELECT 'Meds', '💊', 'toggle', '', '', (SELECT COALESCE(MAX(pos), -1) + 1 FROM tracker), 0, 'meds' WHERE NOT EXISTS (SELECT 1 FROM tracker WHERE preset = 'meds' OR lower(trim(name)) = 'meds')",
    "INSERT INTO tracker (name, emoji, kind, options, unit, pos, archived, preset) SELECT 'Weight', '⚖️', 'number', '', 'lb', (SELECT COALESCE(MAX(pos), -1) + 1 FROM tracker), 0, 'weight' WHERE NOT EXISTS (SELECT 1 FROM tracker WHERE preset = 'weight' OR lower(trim(name)) = 'weight')",
]

# What version 9 adds: one table (activity categories) and its primary key's auto-index.
NEW_V9 = ['schema:activity_parent', 'rows:activity_parent', 'schema:sqlite_autoindex_activity_parent_1']

# Version 9 as builds from the categories one on shipped it: v8 plus Schema.kt NEW_IN_V9, verbatim.
V9_NEW = ["CREATE TABLE activity_parent (child_id INTEGER NOT NULL, parent_id INTEGER NOT NULL, PRIMARY KEY (child_id, parent_id))"]

# What version 10 adds beside the entry.plan column: Backplan plans and the progress on their steps.
NEW_V10 = ['schema:plan', 'rows:plan', 'schema:sqlite_autoindex_plan_1',
           'schema:plan_step', 'rows:plan_step', 'schema:sqlite_autoindex_plan_step_1', 'schema:plan_step_plan']

# Keys of dump() that v7 changes in place on an old database: moment gains three columns, and the
# tracker seed adds a row to sqlite_sequence. check_v7_changes looks at them instead.
V7_CHANGED = ('schema:moment', 'rows:moment', 'rows:sqlite_sequence')

# What version 6 adds: one table and its index.
NEW_V6 = ['schema:entry_activity', 'rows:entry_activity', 'schema:sqlite_autoindex_entry_activity_1', 'schema:entry_activity_act']

# The tables, indexes and their auto-indexes version 5 adds (none of them touch an existing table).
NEW_V5 = ['schema:day_note', 'rows:day_note', 'schema:sqlite_autoindex_day_note_1',
          'schema:mention', 'rows:mention', 'schema:sqlite_autoindex_mention_1', 'schema:mention_target',
          'schema:vault_rank', 'rows:vault_rank']


def v1_ddl():
    return V1_DDL


def schema_version():
    src = open(SCHEMA_KT, encoding='utf-8').read()
    return int(re.search(r'const val VERSION = (\d+)', src).group(1))


def schema_list(name):
    src = open(SCHEMA_KT, encoding='utf-8').read()
    m = re.search(r'// BEGIN ' + name + r'\n(.*?)// END ' + name + r'\n', src, re.S)
    assert m, 'no list ' + name
    out = []
    for line in m.group(1).splitlines():
        line = line.strip()
        if not line.startswith('"'):
            continue
        lits = re.findall(LIT, line)
        assert len(lits) == 1 and line.endswith('",'), 'one plain literal per line: ' + line
        assert '\\' not in lits[0] and '$' not in lits[0], 'no escapes or templates: ' + line
        out.append(lits[0])
    assert out, 'empty list ' + name
    return out


def kotlin_function_lists(fn):
    """Which lists Schema.create() / upgradeFrom1() join, in order, so the test follows the code."""
    src = open(SCHEMA_KT, encoding='utf-8').read()
    m = re.search(r'fun ' + fn + r'\(\): List<String> = ([A-Z0-9_ +]+)\n', src)
    assert m, fn
    return [p.strip() for p in m.group(1).split('+')]


def statements(fn):
    return [s for name in kotlin_function_lists(fn) for s in schema_list(name)]


def upgrade_statements(old_version):
    """What Store.kt's onUpgrade runs for a database at old_version: the same gates, same order."""
    store = open(os.path.join(REPO, 'app/src/main/java/com/jono/nowwidget/Store.kt'), encoding='utf-8').read()
    gates = re.findall(r'if \(oldVersion < (\d+)\) Schema\.(\w+)\(\)\.forEach', store)
    assert gates == [('2', 'upgradeFrom1'), ('3', 'upgradeFrom2'), ('4', 'upgradeFrom3'), ('5', 'upgradeFrom4'), ('6', 'upgradeFrom5'), ('7', 'upgradeFrom6'), ('8', 'upgradeFrom7'), ('9', 'upgradeFrom8'), ('10', 'upgradeFrom9')], 'onUpgrade in Store.kt changed: ' + str(gates)
    out = []
    for below, fn in gates:
        if old_version < int(below):
            out += statements(fn)
    return out


# --- A v1 database with realistic rows ---

def make_v1(path):
    if os.path.exists(path):
        os.remove(path)
    db = sqlite3.connect(path, isolation_level=None)
    for s in v1_ddl():
        db.execute(s)
    acts = [('Sleep', '😴', 'Body', 0), ('Work', '💼', 'Work', 0), ('Hobby', '🎨', 'Play', 0),
            ('Old thing', '🗑️', 'Life', 1), ('Other', '✳️', 'Life', 0)]
    for i, (n, e, g, arch) in enumerate(acts):
        db.execute('INSERT INTO activity (name, emoji, color, pos, grp, archived) VALUES (?,?,?,?,?,?)',
                   (n, e, -10777105 + i, i, g, arch))
    db.execute("UPDATE activity SET show_btn = 0 WHERE name = 'Other'")
    people = [('Sam', ''), ('Dulce', '🌸'), ('Mom', '👩'), ('Gone', '')]
    for i, (n, e) in enumerate(people):
        db.execute('INSERT INTO person (name, emoji, pos, archived) VALUES (?,?,?,?)', (n, e, i, 1 if n == 'Gone' else 0))
    # A gap in person ids, as if one had been deleted by hand.
    db.execute("INSERT INTO person (id, name, emoji, pos) VALUES (9, 'Ninth', '', 9)")
    t = 1_731_000_000_000
    notes = [
        '', 'Simple note', 'Line one\nLine two\nLine three', 'He said "hi", then left; it\'s fine',
        '  padded both sides  ', ' \n\t ', '🎉 emoji note', '', 'Comma, separated, words', '',
        'Note on an archived activity', 'x' * 2000,
    ]
    acts_cycle = [1, 2, 3, 0, 2, 1, 3, 0, 4, 2, 4, 5]
    for i, (a, n) in enumerate(zip(acts_cycle, notes)):
        db.execute('INSERT INTO entry (activity_id, start_ms, note) VALUES (?,?,?)', (a, t + i * 1_800_000, n))
    # Two entries at the same start time, as moveBack can leave.
    db.execute("INSERT INTO entry (activity_id, start_ms, note) VALUES (2, ?, 'same time')", (t + 5 * 1_800_000,))
    for e, p in [(2, 1), (2, 2), (3, 1), (5, 3), (7, 9), (9, 4), (12, 2)]:
        db.execute('INSERT INTO entry_person (entry_id, person_id) VALUES (?,?)', (e, p))
    db.execute('PRAGMA user_version = 1')
    return db


def rows(db, sql):
    return db.execute(sql).fetchall()


def dump(db):
    """Every table's rows plus the schema, for exact before/after comparisons."""
    out = {'user_version': db.execute('PRAGMA user_version').fetchone()[0]}
    for (name, sql) in rows(db, "SELECT name, sql FROM sqlite_master ORDER BY type, name"):
        out['schema:' + name] = sql
        if sql and sql.startswith('CREATE TABLE'):
            out['rows:' + name] = rows(db, f'SELECT * FROM "{name}" ORDER BY rowid')
    return out


def schema_shape(db):
    """The schema as SQLite sees it, independent of how the CREATE text was written."""
    shape = {}
    for (name, typ) in rows(db, "SELECT name, type FROM sqlite_master WHERE type IN ('table','index') ORDER BY name"):
        if typ == 'table':
            shape['table:' + name] = rows(db, f'PRAGMA table_info("{name}")')
            shape['fk:' + name] = rows(db, f'PRAGMA foreign_key_list("{name}")')
            shape['indexes:' + name] = sorted(rows(db, f'PRAGMA index_list("{name}")'), key=lambda r: r[1])
        else:
            shape['index:' + name] = rows(db, f'PRAGMA index_xinfo("{name}")')
    return shape


# --- What SQLiteOpenHelper does on open ---

def open_helper(db, fail_after=None):
    """Like SQLiteOpenHelper with the current version: one transaction around onUpgrade and the version bump."""
    version = schema_version()
    v = db.execute('PRAGMA user_version').fetchone()[0]
    if v == version:
        return 'nothing to do'
    assert v in (1, 2, 3, 4, 5, 6, 7, 8, 9), v
    db.execute('BEGIN')
    try:
        stmts = upgrade_statements(v)
        for i, s in enumerate(stmts):
            if fail_after is not None and i == fail_after:
                raise RuntimeError('simulated crash')
            db.execute(s)
        if fail_after is not None and fail_after == len(stmts):
            raise RuntimeError('simulated crash before the version bump')
        db.execute(f'PRAGMA user_version = {version}')
        db.execute('COMMIT')
    except Exception:
        db.execute('ROLLBACK')
        raise
    return 'upgraded'


def make_v2(path):
    """A version 2 database as Phase 1 shipped it, with every v2 table holding rows."""
    if os.path.exists(path):
        os.remove(path)
    db = sqlite3.connect(path, isolation_level=None)
    db.execute('BEGIN')
    for s in V2_DDL:
        db.execute(s)
    db.execute('COMMIT')
    for i, (n, e, g) in enumerate([('Sleep', '😴', 'Body'), ('Work', '💼', 'Work'), ('Hobby', '🎨', 'Play'), ('Eat', '🍽️', 'Body')]):
        db.execute('INSERT INTO activity (name, emoji, color, pos, grp) VALUES (?,?,?,?,?)', (n, e, -1000 - i, i, g))
    links = [('Sam', 'person', '', 0, 1, 0), ('Dulce', 'person', '🌸', 1, 0, 0), ('The Loft', 'place', '', 2, 0, 0),
             ('Tartine', 'place', '', 3, 0, 1), ('2025-4 Trip Home', 'context', '✈️', 4, 1, 0), ('Notes', 'other', '', 5, 0, 0)]
    for t, k, e, p, pin, arch in links:
        db.execute('INSERT INTO link (title, kind, emoji, pos, pinned, archived) VALUES (?,?,?,?,?,?)', (t, k, e, p, pin, arch))
    db.execute("INSERT INTO link (id, title, kind, pos) VALUES (40, 'Gap id', 'person', 40)")
    t0 = 1_731_000_000_000
    for i in range(8):
        db.execute('INSERT INTO entry (activity_id, start_ms, note, context_id) VALUES (?,?,?,?)',
                   ((i % 4) + 1, t0 + i * 1_800_000, 'old note %d' % i if i % 3 == 0 else '', 5 if i > 3 else None))
    for e, l in [(1, 1), (1, 3), (2, 2), (5, 1), (6, 4), (8, 40)]:
        db.execute('INSERT INTO entry_link (entry_id, link_id) VALUES (?,?)', (e, l))
    db.execute("INSERT INTO feeling_tag (name, emoji, pos) VALUES ('tired', '', 0), ('calm', '🍃', 1)")
    db.execute("INSERT INTO mood (name, level, emoji, pos) VALUES ('Up and Down', 3, '🎢', 5)")
    for i, (kind, mood, entry, key) in enumerate([('note', None, 1, None), ('feeling', 2, 1, None), ('feeling', 6, None, 'daylio:2020-01-04 09:30:good'),
                                                  ('note', None, None, None), ('feeling', 1, 3, None)]):
        db.execute('INSERT INTO moment (ts, kind, title, text, mood_id, entry_id, source_key) VALUES (?,?,?,?,?,?,?)',
                   (t0 + i * 600_000, kind, 'T%d' % i if i == 2 else '', 'moment text %d\nline two' % i, mood, entry, key))
    db.execute('INSERT INTO moment_tag (moment_id, tag_id) VALUES (2,1), (2,2), (3,1)')
    db.execute("INSERT INTO moment_ref (moment_id, kind, ref_id) VALUES (3, 'link', 1), (3, 'activity', 2)")
    db.execute("INSERT INTO group_calendar (grp, calendar) VALUES ('Work', 'Work cal')")
    db.execute("INSERT INTO export_state (target, local_key, remote_id, content_hash, synced_at) VALUES ('obsidian', '2025-4-9', 'doc1', 'abc', 5)")
    db.execute("INSERT INTO export_day (target, day, dirty) VALUES ('obsidian', '2025-4-9', 1), ('obsidian', '2025-4-8', 0)")
    db.execute('PRAGMA user_version = 2')
    return db


def make_v3(path):
    """A version 3 database as builds 7–13 left it: the v2 rows, plus vault index rows and export records."""
    if os.path.exists(path):
        os.remove(path)
    db = make_v2(path)
    db.execute('BEGIN')
    for s in V3_DDL[len(V2_DDL):]:
        db.execute(s)
    db.execute('COMMIT')
    db.execute("INSERT INTO vault_note (doc_id, name, modified, title, kind, aliases, link_id) VALUES ('d1', 'Sam.md', 5, 'Sam', 'person', 'Sammy', 1), ('d2', 'Loft.md', 6, 'The Loft', 'place', '', 3)")
    db.execute("INSERT INTO link_source (link_id, source) VALUES (3, 'vault')")
    db.execute("INSERT INTO link_note (link_id, doc_id, note_title) VALUES (1, 'd1', 'Samuel')")
    db.execute("INSERT INTO export_state (target, local_key, remote_id, content_hash, synced_at) VALUES ('calendar', '2025-4-9/e1', '3:77', 'h', 9), ('toggl', '2025-4-9/e1', '555', 'h2', 9)")
    db.execute("INSERT INTO export_day (target, day, dirty) VALUES ('calendar', '2025-4-9', 2), ('toggl', '2025-4-9', 0)")
    db.execute('PRAGMA user_version = 3')
    return db


def make_v4(path):
    """A version 4 database: the v3 rows, plus free-written titles on some entries."""
    if os.path.exists(path):
        os.remove(path)
    db = make_v3(path)
    db.execute('BEGIN')
    for s in V4_DDL[len(V3_DDL):]:
        db.execute(s)
    db.execute('COMMIT')
    db.execute("UPDATE entry SET title = 'fixing the bike' WHERE id IN (2, 5)")
    db.execute("INSERT INTO entry (activity_id, start_ms, title) VALUES (4, 1731100000000, 'Tax forms')")
    db.execute('PRAGMA user_version = 4')
    return db


def make_v5(path):
    """A version 5 database: the v4 rows, plus a mention index with rows in all three tables."""
    if os.path.exists(path):
        os.remove(path)
    db = make_v4(path)
    db.execute('BEGIN')
    for s in V5_DDL[len(V4_DDL):]:
        db.execute(s)
    db.execute('COMMIT')
    db.execute("INSERT INTO day_note (doc_id, name, modified, day) VALUES ('n1', '2025-4-9.md', 5, 1744200000000)")
    db.execute("INSERT INTO mention (doc_id, target, spelled, day, at_count, w_count) VALUES ('n1', 'mom', 'Mom', 1744200000000, 0, 1)")
    db.execute("INSERT INTO vault_rank (link_id, score) VALUES (1, 2.5)")
    db.execute('PRAGMA user_version = 5')
    return db


def make_v6(path):
    """A version 6 database: the v5 rows, plus extra activities on two entries."""
    if os.path.exists(path):
        os.remove(path)
    db = make_v5(path)
    db.execute('BEGIN')
    for s in V6_DDL[len(V5_DDL):]:
        db.execute(s)
    db.execute('COMMIT')
    db.execute('INSERT INTO entry_activity (entry_id, activity_id) VALUES (1, 2), (1, 3), (4, 1)')
    db.execute("INSERT INTO moment (ts, kind, title, text, mood_id, entry_id, source_key) VALUES (1731200000000, 'note', '', 'a v6 note', NULL, 4, NULL)")
    db.execute('PRAGMA user_version = 6')
    return db


def make_v7(path):
    """A version 7 database as build 25 left it: the v6 rows, plus readings, a hand-made tracker, a
    deleted preset (Woke), and a hand-made "water" tracker, which version 8 must not double."""
    if os.path.exists(path):
        os.remove(path)
    db = make_v6(path)
    db.execute('BEGIN')
    for s in V7_DDL[len(V6_DDL):]:
        db.execute(s)
    db.execute('COMMIT')
    db.execute("DELETE FROM tracker WHERE preset = 'sleep-woke'")
    db.execute("INSERT INTO tracker (name, emoji, kind, options, unit, pos, archived, preset) VALUES ('Reading', '📖', 'text', '', '', 9, 0, NULL)")
    db.execute("INSERT INTO tracker (name, emoji, kind, options, unit, pos, archived, preset) VALUES (' WATER ', '🚰', 'toggle', '', '', 4, 1, NULL)")
    db.execute("INSERT INTO moment (ts, kind, title, text, tracker_id, value, amount) VALUES (1731300000000, 'tracker', '', '', 3, '🚶 Walk', 30.0)")
    db.execute("INSERT INTO moment (ts, kind, title, text, tracker_id, value, amount) VALUES (1731300060000, 'tracker', '', '', 4, 'Dune', NULL)")
    db.execute("INSERT INTO export_state (target, local_key, remote_id, content_hash, synced_at) VALUES ('hub', 'ph-abc123:k:3', 'k:3:', 'hh', 7)")
    db.execute('PRAGMA user_version = 7')
    return db


def make_v8(path):
    """A version 8 database as builds 26–29 left it: the v7 rows (his own "water", a deleted Woke),
    the v8 presets as that seed added them, readings on them, activities with buttons off, and hub
    records of activities (which version 9 must leave exactly as they are)."""
    if os.path.exists(path):
        os.remove(path)
    db = make_v7(path)
    db.execute('BEGIN')
    for s in V8_SEED:
        db.execute(s)
    db.execute('COMMIT')
    db.execute("INSERT INTO moment (ts, kind, title, text, tracker_id, value, amount) VALUES (1731400000000, 'tracker', '', '', 7, '1', NULL)")
    db.execute("INSERT INTO activity (name, emoji, color, pos, show_btn, grp) VALUES ('Exercise', '🏃', -5, 9, 0, 'Body'), ('Bike', '🚴', -6, 10, 1, 'Body')")
    db.execute("INSERT INTO export_state (target, local_key, remote_id, content_hash, synced_at) VALUES ('hub', 'ph-abc123:a:2', 'a:2:', 'b7c6249d79478e50d274faa679bb35f1', 8)")
    db.execute('PRAGMA user_version = 8')
    return db


def make_v9(path):
    """A version 9 database: the v8 rows, plus what activities count toward, and hub records of an entry and a note."""
    if os.path.exists(path):
        os.remove(path)
    db = make_v8(path)
    db.execute('BEGIN')
    for s in V9_NEW:
        db.execute(s)
    db.execute('COMMIT')
    db.execute('INSERT INTO activity_parent (child_id, parent_id) VALUES (6, 5), (3, 5)')
    db.execute("INSERT INTO export_state (target, local_key, remote_id, content_hash, synced_at) VALUES ('hub', 'ph-abc123:e:2', 'e:2:2024-11-7', '0123456789abcdef0123456789abcdef', 8), ('hub', 'pc-abc123:e:x', 'e:3:2024-11-7', 'fedcba9876543210fedcba9876543210', 9)")
    db.execute('PRAGMA user_version = 9')
    return db


def before_v10(d, label):
    """A dump() after the upgrade with version 10's own changes checked and taken out, so the rest can
    be compared with what the older version had: entry gains a last column `plan`, NULL on every
    row, and there are two new empty tables."""
    out = {k: v for k, v in d.items() if k not in NEW_V10}
    check(set(NEW_V10) <= set(d), f'{label}: plan and plan_step are there')
    check(d.get('rows:plan') == [] and d.get('rows:plan_step') == [], f'{label}: plan and plan_step start empty')
    check(out['schema:entry'].endswith(', plan TEXT)'), f'{label}: entry.plan is the last column: {out["schema:entry"]}')
    check(all(r[-1] is None for r in out['rows:entry']), f'{label}: old entries belong to no plan')
    out['schema:entry'] = out['schema:entry'][:-len(', plan TEXT)')] + ')'
    out['rows:entry'] = [r[:-1] for r in out['rows:entry']]
    return out


def check_v10_tables(db, label):
    """The plan tables take what the hub sends and what taps write (StoreSql's shapes): one row per id, defaults for the rest."""
    db.execute("INSERT OR REPLACE INTO plan (gid, json, active, deadline, v, dev, received) VALUES ('backplan:p:x', '{}', 1, 5, 1, 'bp-abc123', 1)")
    db.execute("INSERT OR REPLACE INTO plan (gid, json, active, deadline, v, dev, received) VALUES ('backplan:p:x', '{}', 0, 6, 2, 'bp-abc123', 2)")
    check(rows(db, 'SELECT gid, active, deadline, v FROM plan') == [('backplan:p:x', 0, 6, 2)], f'{label}: a newer plan replaces it')
    db.execute("INSERT OR IGNORE INTO plan_step (gid, plan, step, status) VALUES ('backplan:s:x/a', 'x', 'a', 'todo')")
    db.execute("INSERT OR IGNORE INTO plan_step (gid, plan, step, status) VALUES ('backplan:s:x/a', 'x', 'a', 'done')")
    check(rows(db, 'SELECT gid, plan, step, status, started, ended, entry_id, entry_gid, v, dev, dirty FROM plan_step') ==
          [('backplan:s:x/a', 'x', 'a', 'todo', None, None, None, None, 0, '', 0)], f'{label}: one row per step, empty but for its status')
    db.execute("INSERT INTO entry (activity_id, start_ms, title, plan) VALUES (1, 9, 'Pack', 'x/a')")
    check(rows(db, 'SELECT title, plan FROM entry WHERE start_ms = 9') == [('Pack', 'x/a')], f'{label}: an entry keeps its step')
    db.execute('DELETE FROM entry WHERE start_ms = 9')
    db.execute('DELETE FROM plan')
    db.execute('DELETE FROM plan_step')


def check_v9_table(db, label):
    """activity_parent starts empty (nothing seeded, even with Bike and Exercise there), takes several
    parents per activity and several children per parent, once each, keyed (child, parent)."""
    check(rows(db, 'SELECT COUNT(*) FROM activity_parent') == [(0,)], f'{label}: activity_parent starts empty')
    db.execute('INSERT OR IGNORE INTO activity_parent (child_id, parent_id) VALUES (1, 2), (1, 3), (4, 2), (1, 2)')
    check(rows(db, 'SELECT child_id, parent_id FROM activity_parent ORDER BY child_id, parent_id') == [(1, 2), (1, 3), (4, 2)], f'{label}: one row per child and parent')
    try:
        db.execute('INSERT INTO activity_parent (child_id, parent_id) VALUES (1, 2)')
        check(False, f'{label}: a repeated pair should be refused')
    except sqlite3.IntegrityError:
        pass
    try:
        db.execute('INSERT INTO activity_parent (child_id) VALUES (5)')
        check(False, f'{label}: a parent is required')
    except sqlite3.IntegrityError:
        pass
    db.execute('DELETE FROM activity_parent')


def check_v7_changes(before, after, label):
    """moment keeps every row and value, gaining three columns that say "not a reading"; the
    seed's only other mark is its own sqlite_sequence row; tracker holds exactly the presets."""
    old_m, new_m = before['rows:moment'], after['rows:moment']
    check([r[:-3] for r in new_m] == old_m, f'{label}: moment rows unchanged but for the new columns')
    check(all(r[-3:] == (None, '', None) for r in new_m), f'{label}: old moments are not readings (NULL, \'\', NULL)')
    check(len(old_m) > 0, f'{label}: the fixture had moments')
    seq_old = set(before.get('rows:sqlite_sequence', []))
    seq_new = set(after.get('rows:sqlite_sequence', []))
    check(seq_new - seq_old == {('tracker', len(SEEDED_TRACKERS))} and seq_old <= seq_new, f'{label}: sqlite_sequence only gained the tracker seed: {seq_new - seq_old}')
    check(after['rows:tracker'] == SEEDED_TRACKERS, f'{label}: tracker seeded with the presets: {after["rows:tracker"]}')


def check_v7_tables(db, label):
    """A reading is a moment with tracker_id, value and amount; the index serves "readings of one tracker by time"."""
    db.execute("INSERT INTO moment (ts, kind, text, tracker_id, value, amount) VALUES (5, 'tracker', '', 3, '🚶 Walk', 30.0)")
    db.execute("INSERT INTO moment (ts, kind, text, tracker_id) VALUES (6, 'tracker', '', 2)")
    check(rows(db, "SELECT tracker_id, value, amount FROM moment WHERE kind = 'tracker' AND ts < 9 ORDER BY ts") == [(3, '🚶 Walk', 30.0), (2, '', None)],
          f'{label}: readings keep their value and amount; value defaults to empty')
    plan = ' '.join(str(r) for r in rows(db, "EXPLAIN QUERY PLAN SELECT id FROM moment WHERE tracker_id = 2 AND ts >= 0 AND ts < 9"))
    check('moment_tracker' in plan, f'{label}: readings by tracker use the index: {plan}')
    db.execute("DELETE FROM moment WHERE kind = 'tracker' AND ts < 9")
    nxt = db.execute('SELECT MAX(id) FROM tracker').fetchone()[0] + 1
    db.execute("INSERT INTO tracker (name, kind) VALUES ('Mood ring', 'number')")
    check(rows(db, "SELECT id, emoji, options, unit, pos, archived, preset FROM tracker WHERE name = 'Mood ring'") == [(nxt, '', '', '', 0, 0, None)],
          f'{label}: a new tracker gets the defaults and the next id')
    db.execute("DELETE FROM tracker WHERE name = 'Mood ring'")


def check_v6_table(db, label):
    """entry_activity starts empty, takes an entry's extras once each, and is keyed (entry, activity)."""
    check(rows(db, 'SELECT COUNT(*) FROM entry_activity') == [(0,)], f'{label}: entry_activity starts empty')
    db.execute('INSERT OR IGNORE INTO entry_activity (entry_id, activity_id) VALUES (1, 2), (1, 3), (1, 2)')
    check(rows(db, 'SELECT entry_id, activity_id FROM entry_activity ORDER BY activity_id') == [(1, 2), (1, 3)], f'{label}: one row per extra')
    db.execute('DELETE FROM entry_activity')


def check_v5_tables(db, label):
    """The v5 tables start empty and take the rows the mention scan writes (StoreSql's shapes)."""
    for t in ('day_note', 'mention', 'vault_rank'):
        check(rows(db, f'SELECT COUNT(*) FROM {t}') == [(0,)], f'{label}: {t} starts empty')
    db.execute("INSERT OR REPLACE INTO day_note (doc_id, name, modified, day) VALUES ('n1', '2025-4-9.md', 5, 1744200000000)")
    db.execute("INSERT OR REPLACE INTO day_note (doc_id, name, modified, day) VALUES ('n1', '2025-4-9.md', 6, 1744200000000)")
    check(rows(db, 'SELECT COUNT(*), MAX(modified) FROM day_note') == [(1, 6)], f'{label}: day_note upsert replaces by doc_id')
    db.execute("INSERT OR REPLACE INTO mention (doc_id, target, spelled, day, at_count, w_count) VALUES ('n1', 'the loft', 'The Loft', 1744200000000, 1, 0)")
    db.execute("INSERT OR REPLACE INTO mention (doc_id, target, spelled, day, at_count, w_count) VALUES ('n1', 'the loft', 'The loft', 1744200000000, 1, 0)")
    check(rows(db, "SELECT COUNT(*), MAX(spelled) FROM mention") == [(1, 'The loft')], f'{label}: one mention per note and target')
    db.execute("INSERT OR REPLACE INTO vault_rank (link_id, score) VALUES (1, 2.5)")
    check(rows(db, 'SELECT score FROM vault_rank') == [(2.5,)], f'{label}: vault_rank takes a score')
    for t in ('day_note', 'mention', 'vault_rank'):
        db.execute(f'DELETE FROM {t}')


NEW_V3_TABLES = ('vault_note', 'link_source', 'link_note')


def strip_title(rows_):
    """Entry rows without the v4 title column (the last one)."""
    return [r[:-1] for r in rows_]


def check_title_column(db, label):
    """entry.title is a nullable TEXT column (before v10's plan), NULL on every old row, and takes free text."""
    cols = rows(db, 'PRAGMA table_info(entry)')
    check(cols[-2][1:] == ('title', 'TEXT', 0, None, 0), f'{label}: entry.title is a nullable TEXT column: {cols[-2]}')
    check(cols[-1][1:] == ('plan', 'TEXT', 0, None, 0), f'{label}: entry.plan is the last, nullable TEXT column: {cols[-1]}')
    check(rows(db, 'SELECT COUNT(*) FROM entry WHERE title IS NOT NULL') == [(0,)], f'{label}: old entries have no title')
    db.execute("INSERT INTO entry (activity_id, start_ms, title) VALUES (1, 9, 'fixing the bike, \"properly\"')")
    check(rows(db, 'SELECT title FROM entry WHERE start_ms = 9') == [('fixing the bike, "properly"',)], f'{label}: title stores free text')
    db.execute('DELETE FROM entry WHERE start_ms = 9')


def check_fresh_equals(db, label):
    """The upgraded schema equals a fresh install, and AUTOINCREMENT survived on every table that asked."""
    tmp = os.path.dirname(db.execute('PRAGMA database_list').fetchone()[2])
    fresh_path = tmp + '/fresh-%s.db' % label
    if os.path.exists(fresh_path):
        os.remove(fresh_path)
    fresh = sqlite3.connect(fresh_path, isolation_level=None)
    fresh.execute('BEGIN')
    for s in statements('create'):
        fresh.execute(s)
    fresh.execute(f'PRAGMA user_version = {schema_version()}')
    fresh.execute('COMMIT')
    a, b = schema_shape(db), schema_shape(fresh)
    for k in sorted(set(a) | set(b)):
        check(a.get(k) == b.get(k), f'{label}: schema differs at {k}: upgraded={a.get(k)} fresh={b.get(k)}')
    check(db.execute('PRAGMA user_version').fetchone()[0] == fresh.execute('PRAGMA user_version').fetchone()[0], f'{label}: user_version equals a fresh install')

    def auto_tables(stmts):
        return {re.match(r'CREATE TABLE (\w+)', x).group(1) for x in stmts
                if x.startswith('CREATE TABLE') and 'AUTOINCREMENT' in x}
    want = auto_tables(V1_DDL) | auto_tables(statements('create'))
    check({'activity', 'person', 'entry', 'link', 'mood', 'moment', 'feeling_tag'} <= want, f'AUTOINCREMENT tables: {want}')
    for name, conn in (('upgraded', db), ('fresh', fresh)):
        for t in sorted(want):
            sql = conn.execute("SELECT sql FROM sqlite_master WHERE type='table' AND name=?", (t,)).fetchone()
            check(sql is not None and 'AUTOINCREMENT' in sql[0], f'{label}: {name}: {t} lost AUTOINCREMENT')
    check(rows(fresh, 'SELECT name, level, emoji, pos FROM mood ORDER BY id')[:5] ==
          rows(db, 'SELECT name, level, emoji, pos FROM mood ORDER BY id')[:5], f'{label}: same mood seed both ways')
    return fresh


def check_new_tables_work(db, label):
    """The v3 tables take the rows the vault scan writes (same shapes as StoreSql.VAULT_UPSERT)."""
    for t in NEW_V3_TABLES:
        check(rows(db, f'SELECT COUNT(*) FROM {t}') == [(0,)], f'{label}: {t} starts empty')
    db.execute("INSERT OR REPLACE INTO vault_note (doc_id, name, modified, title, kind, aliases, link_id) VALUES ('d1', 'Sam.md', 5, 'Sam', 'person', 'Sammy\nS', 1)")
    db.execute("INSERT OR REPLACE INTO vault_note (doc_id, name, modified, title, kind, aliases, link_id) VALUES ('d1', 'Sam.md', 6, 'Sam', 'person', '', NULL)")
    check(rows(db, 'SELECT COUNT(*), MAX(modified) FROM vault_note') == [(1, 6)], f'{label}: vault_note upsert replaces by doc_id')
    db.execute("INSERT OR IGNORE INTO link_source (link_id, source) VALUES (1, 'vault')")
    db.execute("INSERT OR IGNORE INTO link_source (link_id, source) VALUES (1, 'vault')")
    check(rows(db, 'SELECT COUNT(*) FROM link_source') == [(1,)], f'{label}: link_source marks a link once')
    db.execute('DELETE FROM vault_note')
    db.execute('DELETE FROM link_source')
    db.execute("INSERT OR REPLACE INTO link_note (link_id, doc_id, note_title) VALUES (1, 'd1', 'Samuel')")
    db.execute("INSERT OR REPLACE INTO link_note (link_id, doc_id, note_title) VALUES (1, 'd1', 'Sam Q')")
    check(rows(db, 'SELECT COUNT(*), MAX(note_title) FROM link_note') == [(1, 'Sam Q')], f'{label}: link_note binds a link to one note')
    db.execute('DELETE FROM link_note')


def check_crash_safe(make, label, up_len):
    path = '/tmp/now-migration-test/crash-%s.db' % label
    db = make(path)
    before = dump(db)
    for k in range(1, up_len + 1):  # after every statement, the last one included
        try:
            open_helper(db, fail_after=k)
            check(False, f'{label}: simulated crash did not raise')
        except RuntimeError:
            pass
        check(dump(db) == before, f'{label}: crash after {k} statements changed the old database')
    check(open_helper(db) == 'upgraded', f'{label}: upgrade after a crash')
    db.close()


def main():
    tmp = '/tmp/now-migration-test'
    os.makedirs(tmp, exist_ok=True)
    version = schema_version()
    check(version == 10, f'Schema.VERSION is {version}')
    up1 = upgrade_statements(1)
    up2 = upgrade_statements(2)
    up3 = upgrade_statements(3)
    up4 = upgrade_statements(4)
    up5 = upgrade_statements(5)
    up6 = upgrade_statements(6)
    up7 = upgrade_statements(7)
    up8 = upgrade_statements(8)
    up9 = upgrade_statements(9)
    s9 = statements('upgradeFrom9')
    s8 = statements('upgradeFrom8') + s9
    s7 = statements('upgradeFrom7') + s8
    s6 = statements('upgradeFrom6') + s7
    s5 = statements('upgradeFrom5') + s6
    s4 = statements('upgradeFrom4') + s5
    check(up9 == s9 and up8 == s8 and up7 == s7 and up6 == s6 and up5 == s5 and up4 == s4 and
          up3 == statements('upgradeFrom3') + s4 and
          up2 == statements('upgradeFrom2') + statements('upgradeFrom3') + s4 and
          up1 == statements('upgradeFrom1') + statements('upgradeFrom2') + statements('upgradeFrom3') + s4,
          'v1 runs all nine upgrade lists in order, v2 the last eight, and so on; v9 only the last')
    print(f'v1 DDL: {len(v1_ddl())} statements (build 6); v2 DDL: {len(V2_DDL)}; v3 DDL: {len(V3_DDL)}; v4 DDL: {len(V4_DDL)}; '
          f'upgrade from v1: {len(up1)} statements; from v2: {len(up2)}; from v3: {len(up3)}; from v4: {len(up4)}; from v5: {len(up5)}; from v6: {len(up6)}; from v7: {len(up7)}; from v8: {len(up8)}; from v9: {len(up9)}')

    # === From v1 (build 6) ===

    # 1. A crash half way through leaves the v1 database exactly as it was.
    check_crash_safe(make_v1, 'v1', len(up1))

    # 2. The real upgrade.
    db = make_v1(tmp + '/v1.db')
    old = {t: rows(db, f'SELECT * FROM {t} ORDER BY rowid') for t in ('activity', 'person', 'entry', 'entry_person')}
    entries_with_notes = rows(db, "SELECT id, start_ms, note FROM entry WHERE trim(note, ' ' || char(9) || char(10) || char(13)) <> '' ORDER BY id")
    check(open_helper(db) == 'upgraded', 'upgrade ran')
    check(db.execute('PRAGMA user_version').fetchone()[0] == version, f'user_version is {version}')

    # Old tables untouched (entry only gains the new, empty context_id column).
    check(rows(db, 'SELECT * FROM activity ORDER BY rowid') == old['activity'], 'activity unchanged')
    check(rows(db, 'SELECT * FROM person ORDER BY rowid') == old['person'], 'person unchanged')
    check(rows(db, 'SELECT * FROM entry_person ORDER BY rowid') == old['entry_person'], 'entry_person unchanged')
    check(rows(db, 'SELECT id, activity_id, start_ms, note FROM entry ORDER BY rowid') == old['entry'], 'entry rows and notes unchanged')
    check(rows(db, 'SELECT COUNT(*) FROM entry WHERE context_id IS NOT NULL') == [(0,)], 'context_id starts empty')

    # People became person links with the same ids, names, emoji, order and archived flag.
    links = rows(db, 'SELECT id, title, kind, emoji, pos, pinned, archived FROM link ORDER BY id')
    check(links == [(i, n, 'person', e, p, 0, a) for (i, n, e, p, a) in old['person']], 'person → link, same ids')
    check(sorted(rows(db, 'SELECT entry_id, link_id FROM entry_link')) == sorted(old['entry_person']), 'entry_person → entry_link')

    # Every note became exactly one note moment, whole text, at its entry's start.
    moments = rows(db, 'SELECT entry_id, ts, kind, title, text, mood_id, source_key FROM moment ORDER BY entry_id')
    check(len(moments) == len(entries_with_notes), f'{len(moments)} moments for {len(entries_with_notes)} notes')
    check(moments == [(i, s, 'note', '', n, None, None) for (i, s, n) in entries_with_notes], 'moments match notes exactly')
    check(rows(db, 'SELECT COUNT(*) FROM (SELECT entry_id FROM moment GROUP BY entry_id HAVING COUNT(*) > 1)') == [(0,)], 'one moment per entry')
    blank = rows(db, "SELECT COUNT(*) FROM moment m JOIN entry e ON e.id = m.entry_id WHERE e.note = ' ' || char(10) || char(9) || ' '")
    check(blank == [(0,)], 'a whitespace-only note makes no moment')

    # Moods seeded, other new tables empty.
    check(rows(db, 'SELECT name, level, pos, archived FROM mood ORDER BY id') ==
          [('rad', 1, 0, 0), ('good', 2, 1, 0), ('meh', 3, 2, 0), ('bad', 4, 3, 0), ('awful', 5, 4, 0)], 'moods seeded')
    for t in ('feeling_tag', 'moment_tag', 'moment_ref', 'group_calendar', 'export_state', 'export_day'):
        check(rows(db, f'SELECT COUNT(*) FROM {t}') == [(0,)], t + ' empty')

    # A new link gets a fresh id, never one a person already has.
    db.execute("INSERT INTO link (title, kind) VALUES ('The Loft', 'place')")
    new_id = db.execute('SELECT MAX(id) FROM link').fetchone()[0]
    check(new_id > max(p[0] for p in old['person']), 'new link ids come after migrated ones')
    db.execute('DELETE FROM link WHERE id = ?', (new_id,))

    # 3. Opening again does nothing; running the upgrade SQL again by force fails and changes nothing.
    after = dump(db)
    check(open_helper(db) == 'nothing to do', 'second open is a no-op')
    check(dump(db) == after, 'second open changed nothing')
    db.execute('BEGIN')
    try:
        for s in up1:
            db.execute(s)
        check(False, 'forced second upgrade should fail')
        db.execute('ROLLBACK')
    except sqlite3.OperationalError:
        db.execute('ROLLBACK')
    check(dump(db) == after, 'a forced second upgrade rolled back cleanly (no duplicates)')

    # 4. The upgraded schema equals a fresh install.
    fresh = check_fresh_equals(db, 'v1→v10')
    v1 = make_v1(tmp + '/v1-auto.db')
    for t in ('activity', 'person', 'entry'):
        sql = v1.execute("SELECT sql FROM sqlite_master WHERE name=?", (t,)).fetchone()[0]
        check('AUTOINCREMENT' in sql, f'v1: {t} has no AUTOINCREMENT')
    v1.close()

    # 5. The unique source key: NULLs repeat freely, real keys can't.
    db.execute("INSERT INTO moment (ts, kind, source_key) VALUES (1, 'feeling', 'daylio:2020-01-04 09:30:rad')")
    db.execute("INSERT OR IGNORE INTO moment (ts, kind, source_key) VALUES (1, 'feeling', 'daylio:2020-01-04 09:30:rad')")
    check(rows(db, "SELECT COUNT(*) FROM moment WHERE source_key IS NOT NULL") == [(1,)], 'source_key dedupes')
    check_new_tables_work(db, 'v1→v4')
    check_title_column(db, 'v1→v4')
    db.close()
    fresh.close()

    # === From v2 (Phase 1) ===

    check_crash_safe(make_v2, 'v2', len(up2))
    db = make_v2(tmp + '/v2.db')
    check(rows(db, 'PRAGMA user_version') == [(2,)], 'the v2 fixture is version 2')
    before = dump(db)
    n_tables_before = len([k for k in before if k.startswith('rows:')])
    check(open_helper(db) == 'upgraded', 'v2 upgrade ran')
    check(db.execute('PRAGMA user_version').fetchone()[0] == version, f'v2: user_version is {version}')
    after = before_v10(dump(db), 'v2')
    # Every v2 table has exactly the rows and schema it had; only the new tables, the new
    # entry.title column (NULL on every row) and user_version differ.
    for k, v in before.items():
        if k in ('user_version', 'schema:entry', 'rows:entry') + V7_CHANGED:
            continue
        check(after.get(k) == v, f'v2 upgrade changed {k}')
    check_v7_changes(before, after, 'v2')
    check(strip_title(after['rows:entry']) == before['rows:entry'], 'v2: entry rows unchanged but for the new column')
    check(all(r[-1] is None for r in after['rows:entry']), 'v2: entry.title starts NULL')
    added = sorted(set(after) - set(before))
    check(added == sorted(['schema:vault_note', 'rows:vault_note', 'schema:vault_note_link', 'schema:sqlite_autoindex_vault_note_1',
                           'schema:link_source', 'rows:link_source', 'schema:link_note', 'rows:link_note',
                           'schema:link_note_doc'] + NEW_V5 + NEW_V6 + NEW_V7 + NEW_V9),
          f'v2 upgrade added exactly the new tables and index: {added}')
    check(n_tables_before > 10, 'the v2 fixture filled the tables')
    for t in ('link', 'entry', 'entry_link', 'moment', 'moment_tag', 'moment_ref', 'feeling_tag', 'mood', 'export_state', 'export_day', 'group_calendar'):
        check(len(after['rows:' + t]) > 0, f'v2 fixture had rows in {t}')
    check_new_tables_work(db, 'v2→v4')
    after2 = dump(db)
    check(open_helper(db) == 'nothing to do', 'v2: second open is a no-op')
    check(dump(db) == after2, 'v2: second open changed nothing')
    db.execute('BEGIN')
    try:
        for s in up2:
            db.execute(s)
        check(False, 'v2: forced second upgrade should fail')
        db.execute('ROLLBACK')
    except sqlite3.OperationalError:
        db.execute('ROLLBACK')
    check(dump(db) == after2, 'v2: a forced second upgrade rolled back cleanly')
    fresh2 = check_fresh_equals(db, 'v2→v10')
    # The dirty flag and hash the export keeps survive, so Phase 2 doesn't rewrite what it already wrote.
    check(rows(db, "SELECT local_key, content_hash FROM export_state") == [('2025-4-9', 'abc')], 'v2: export_state kept')
    check(rows(db, "SELECT day, dirty FROM export_day ORDER BY day") == [('2025-4-8', 0), ('2025-4-9', 1)], 'v2: export_day kept')
    check_title_column(db, 'v2→v4')
    db.close()
    fresh2.close()

    # === From v3 (builds 7–13) ===

    check_crash_safe(make_v3, 'v3', len(up3))
    db = make_v3(tmp + '/v3.db')
    check(rows(db, 'PRAGMA user_version') == [(3,)], 'the v3 fixture is version 3')
    before = dump(db)
    check(open_helper(db) == 'upgraded', 'v3 upgrade ran')
    check(db.execute('PRAGMA user_version').fetchone()[0] == version, f'v3: user_version is {version}')
    after = before_v10(dump(db), 'v3')
    for k, v in before.items():
        if k in ('user_version', 'schema:entry', 'rows:entry') + V7_CHANGED:
            continue
        check(after.get(k) == v, f'v3 upgrade changed {k}')
    check_v7_changes(before, after, 'v3')
    check(sorted(set(after) - set(before)) == sorted(NEW_V5 + NEW_V6 + NEW_V7 + NEW_V9), f'v3 upgrade added only the v5, v6, v7 and v9 tables: {sorted(set(after) - set(before))}')
    check(strip_title(after['rows:entry']) == before['rows:entry'], 'v3: entry rows unchanged but for the new column')
    check(all(r[-1] is None for r in after['rows:entry']), 'v3: entry.title starts NULL')
    for t in ('vault_note', 'link_source', 'link_note', 'export_state', 'export_day'):
        check(len(after['rows:' + t]) > 0 and after['rows:' + t] == before['rows:' + t], f'v3: {t} kept')
    after3 = dump(db)
    check(open_helper(db) == 'nothing to do', 'v3: second open is a no-op')
    check(dump(db) == after3, 'v3: second open changed nothing')
    db.execute('BEGIN')
    try:
        for s in up3:
            db.execute(s)
        check(False, 'v3: forced second upgrade should fail')
        db.execute('ROLLBACK')
    except sqlite3.OperationalError:
        db.execute('ROLLBACK')
    check(dump(db) == after3, 'v3: a forced second upgrade rolled back cleanly')
    fresh3 = check_fresh_equals(db, 'v3→v10')
    check_title_column(db, 'v3→v4')
    check_title_column(fresh3, 'fresh v5')
    check_v5_tables(db, 'v3→v10')
    db.close()
    fresh3.close()

    # === From v4 (free-written titles) ===

    check_crash_safe(make_v4, 'v4', len(up4))
    db = make_v4(tmp + '/v4.db')
    check(rows(db, 'PRAGMA user_version') == [(4,)], 'the v4 fixture is version 4')
    before = dump(db)
    check(open_helper(db) == 'upgraded', 'v4 upgrade ran')
    check(db.execute('PRAGMA user_version').fetchone()[0] == version, f'v4: user_version is {version}')
    after = before_v10(dump(db), 'v4')
    for k, v in before.items():
        if k in ('user_version',) + V7_CHANGED:
            continue
        check(after.get(k) == v, f'v4 upgrade changed {k}')
    check_v7_changes(before, after, 'v4')
    check(sorted(set(after) - set(before)) == sorted(NEW_V5 + NEW_V6 + NEW_V7 + NEW_V9), f'v4 upgrade added exactly the v5, v6, v7 and v9 tables: {sorted(set(after) - set(before))}')
    check(rows(db, "SELECT COUNT(*) FROM entry WHERE title IS NOT NULL") == [(3,)], 'v4: free-written titles kept')
    after4 = dump(db)
    check(open_helper(db) == 'nothing to do', 'v4: second open is a no-op')
    check(dump(db) == after4, 'v4: second open changed nothing')
    db.execute('BEGIN')
    try:
        for s in up4:
            db.execute(s)
        check(False, 'v4: forced second upgrade should fail')
        db.execute('ROLLBACK')
    except sqlite3.OperationalError:
        db.execute('ROLLBACK')
    check(dump(db) == after4, 'v4: a forced second upgrade rolled back cleanly')
    fresh4 = check_fresh_equals(db, 'v4→v10')
    check_v5_tables(db, 'v4→v10')
    check_v5_tables(fresh4, 'fresh v7')
    db.close()
    fresh4.close()

    # === From v5 (the mention index) ===

    check_crash_safe(make_v5, 'v5', len(up5))
    db = make_v5(tmp + '/v5.db')
    check(rows(db, 'PRAGMA user_version') == [(5,)], 'the v5 fixture is version 5')
    before = dump(db)
    check(open_helper(db) == 'upgraded', 'v5 upgrade ran')
    check(db.execute('PRAGMA user_version').fetchone()[0] == version, f'v5: user_version is {version}')
    after = before_v10(dump(db), 'v5')
    for k, v in before.items():
        if k in ('user_version',) + V7_CHANGED:
            continue
        check(after.get(k) == v, f'v5 upgrade changed {k}')
    check_v7_changes(before, after, 'v5')
    check(sorted(set(after) - set(before)) == sorted(NEW_V6 + NEW_V7 + NEW_V9), f'v5 upgrade added exactly entry_activity, the tracker table and activity_parent: {sorted(set(after) - set(before))}')
    for t in ('day_note', 'mention', 'vault_rank'):
        check(len(after['rows:' + t]) == 1, f'v5: {t} kept')
    after5 = dump(db)
    check(open_helper(db) == 'nothing to do', 'v5: second open is a no-op')
    check(dump(db) == after5, 'v5: second open changed nothing')
    db.execute('BEGIN')
    try:
        for s in up5:
            db.execute(s)
        check(False, 'v5: forced second upgrade should fail')
        db.execute('ROLLBACK')
    except sqlite3.OperationalError:
        db.execute('ROLLBACK')
    check(dump(db) == after5, 'v5: a forced second upgrade rolled back cleanly')
    fresh5 = check_fresh_equals(db, 'v5→v10')
    check_v6_table(db, 'v5→v10')
    check_v6_table(fresh5, 'fresh v7')
    db.close()
    fresh5.close()

    # === From v6 (extra activities; build 24) ===

    check_crash_safe(make_v6, 'v6', len(up6))
    db = make_v6(tmp + '/v6.db')
    check(rows(db, 'PRAGMA user_version') == [(6,)], 'the v6 fixture is version 6')
    before = dump(db)
    check(open_helper(db) == 'upgraded', 'v6 upgrade ran')
    check(db.execute('PRAGMA user_version').fetchone()[0] == version, f'v6: user_version is {version}')
    after = before_v10(dump(db), 'v6')
    for k, v in before.items():
        if k in ('user_version',) + V7_CHANGED:
            continue
        check(after.get(k) == v, f'v6 upgrade changed {k}')
    check_v7_changes(before, after, 'v6')
    check(sorted(set(after) - set(before)) == sorted(NEW_V7 + NEW_V9), f'v6 upgrade added exactly the tracker table and index and activity_parent: {sorted(set(after) - set(before))}')
    check(len(after['rows:entry_activity']) == 3, 'v6: extra activities kept')
    after6 = dump(db)
    check(open_helper(db) == 'nothing to do', 'v6: second open is a no-op')
    check(dump(db) == after6, 'v6: second open changed nothing')
    db.execute('BEGIN')
    try:
        for s in up6:
            db.execute(s)
        check(False, 'v6: forced second upgrade should fail')
        db.execute('ROLLBACK')
    except sqlite3.OperationalError:
        db.execute('ROLLBACK')
    check(dump(db) == after6, 'v6: a forced second upgrade rolled back cleanly (no second set of presets)')
    fresh6 = check_fresh_equals(db, 'v6→v10')
    check(rows(fresh6, 'SELECT * FROM tracker ORDER BY id') == SEEDED_TRACKERS, 'fresh v7: the same presets')
    check_v7_tables(db, 'v6→v10')
    check_v7_tables(fresh6, 'fresh v7')
    db.close()
    fresh6.close()

    # === From v7 (trackers; build 25) ===

    check_crash_safe(make_v7, 'v7', len(up7))
    db = make_v7(tmp + '/v7.db')
    check(rows(db, 'PRAGMA user_version') == [(7,)], 'the v7 fixture is version 7')
    before = dump(db)
    check(open_helper(db) == 'upgraded', 'v7 upgrade ran')
    check(db.execute('PRAGMA user_version').fetchone()[0] == version, f'v7: user_version is {version}')
    after = before_v10(dump(db), 'v7')
    for k, v in before.items():
        if k in ('user_version', 'rows:tracker', 'rows:sqlite_sequence'):
            continue
        check(after.get(k) == v, f'v7 upgrade changed {k}')
    check(sorted(set(after) - set(before)) == sorted(NEW_V9) and set(before) <= set(after), f'v7 upgrade added only activity_parent: {sorted(set(after) ^ set(before))}')
    old_t, new_t = before['rows:tracker'], after['rows:tracker']
    check(new_t[:len(old_t)] == old_t, 'v7: every tracker kept as it was (the deleted preset stays deleted)')
    # Water is skipped (a hand-made "water" exists); the others go after the highest pos (9), with new ids.
    check(new_t[len(old_t):] == [
        (6, 'Caffeine', '☕', 'pick', 'Coffee\nTea\nEspresso\nSoda\nOther', 'cups', 10, 0, 'caffeine'),
        (7, 'Meds', '💊', 'toggle', '', '', 11, 0, 'meds'),
        (8, 'Weight', '⚖️', 'number', '', 'lb', 12, 0, 'weight'),
    ], f'v7: the new presets, after the others, Water skipped: {new_t[len(old_t):]}')
    check(rows(db, "SELECT COUNT(*) FROM tracker WHERE preset = 'sleep-woke'") == [(0,)], 'v7: a deleted preset is not brought back')
    seq_old = set(before['rows:sqlite_sequence'])
    seq_new = set(after['rows:sqlite_sequence'])
    check(seq_new - seq_old == {('tracker', 8)}, f'v7: sqlite_sequence only moved for tracker: {seq_new - seq_old}')
    check(after['rows:moment'] == before['rows:moment'], 'v7: readings and every moment kept')
    after7 = dump(db)
    check(open_helper(db) == 'nothing to do', 'v7: second open is a no-op')
    check(dump(db) == after7, 'v7: second open changed nothing')
    # The v8 seed is rows only, so forcing it again succeeds: it must add nothing (each preset is there now).
    db.execute('BEGIN')
    for s in statements('upgradeFrom7'):
        db.execute(s)
    db.execute('COMMIT')
    check(dump(db) == after7, 'v7: a forced second upgrade adds no second set of presets')
    fresh7 = check_fresh_equals(db, 'v7→v10')
    check(rows(fresh7, 'SELECT * FROM tracker ORDER BY id') == SEEDED_TRACKERS, 'fresh v8: all seven presets, in order')
    check_v7_tables(db, 'v7→v10')
    db.close()
    fresh7.close()

    # A v7 database with only the three presets gets all four, at pos 3–6 (as a fresh install has them).
    db = make_v6(tmp + '/v7-plain.db')
    db.execute('BEGIN')
    for s in V7_DDL[len(V6_DDL):]:
        db.execute(s)
    db.execute('PRAGMA user_version = 7')
    db.execute('COMMIT')
    check(open_helper(db) == 'upgraded', 'plain v7 upgrade ran')
    check(rows(db, 'SELECT * FROM tracker ORDER BY id') == SEEDED_TRACKERS, f'plain v7: the same seven presets as a fresh install: {rows(db, "SELECT * FROM tracker ORDER BY id")}')
    db.close()

    # === From v8 (more presets; builds 26–29) ===

    check_crash_safe(make_v8, 'v8', len(up8))
    db = make_v8(tmp + '/v8.db')
    check(rows(db, 'PRAGMA user_version') == [(8,)], 'the v8 fixture is version 8')
    before = dump(db)
    check(open_helper(db) == 'upgraded', 'v8 upgrade ran')
    check(db.execute('PRAGMA user_version').fetchone()[0] == version, f'v8: user_version is {version}')
    after = before_v10(dump(db), 'v8')
    for k, v in before.items():
        if k == 'user_version':
            continue
        check(after.get(k) == v, f'v8 upgrade changed {k}')
    check(sorted(set(after) - set(before)) == sorted(NEW_V9), f'v8 upgrade added exactly activity_parent: {sorted(set(after) - set(before))}')
    check(rows(db, "SELECT name, show_btn FROM activity WHERE name IN ('Exercise', 'Bike') ORDER BY name") == [('Bike', 1), ('Exercise', 0)], 'v8: buttons on and off kept')
    check(rows(db, "SELECT content_hash FROM export_state WHERE target = 'hub' AND local_key LIKE '%:a:%'") == [('b7c6249d79478e50d274faa679bb35f1',)], 'v8: hub records of activities kept')
    after8 = dump(db)
    check(open_helper(db) == 'nothing to do', 'v8: second open is a no-op')
    check(dump(db) == after8, 'v8: second open changed nothing')
    db.execute('BEGIN')
    try:
        for s in up8:
            db.execute(s)
        check(False, 'v8: forced second upgrade should fail')
        db.execute('ROLLBACK')
    except sqlite3.OperationalError:
        db.execute('ROLLBACK')
    check(dump(db) == after8, 'v8: a forced second upgrade rolled back cleanly')
    fresh8 = check_fresh_equals(db, 'v8→v10')
    check(rows(fresh8, 'SELECT * FROM tracker ORDER BY id') == SEEDED_TRACKERS, 'fresh v10: the same seven presets')
    check_v9_table(db, 'v8→v10')
    check_v9_table(fresh8, 'fresh v10')
    db.close()
    fresh8.close()

    # === From v9 (activity categories) ===

    check_crash_safe(make_v9, 'v9', len(up9))
    db = make_v9(tmp + '/v9.db')
    check(rows(db, 'PRAGMA user_version') == [(9,)], 'the v9 fixture is version 9')
    before = dump(db)
    check(open_helper(db) == 'upgraded', 'v9 upgrade ran')
    check(db.execute('PRAGMA user_version').fetchone()[0] == version, f'v9: user_version is {version}')
    after = before_v10(dump(db), 'v9')
    for k, v in before.items():
        if k == 'user_version':
            continue
        check(after.get(k) == v, f'v9 upgrade changed {k}')
    check(set(after) == set(before), f'v9 upgrade added exactly the plan tables: {sorted(set(after) ^ set(before))}')
    check(len(after['rows:activity_parent']) == 2, 'v9: what activities count toward is kept')
    check(len(rows(db, "SELECT 1 FROM export_state WHERE target = 'hub' AND local_key LIKE '%:e:%'")) == 2, 'v9: hub records of entries kept (their hashes still hold: no plan, no key)')
    after9 = dump(db)
    check(open_helper(db) == 'nothing to do', 'v9: second open is a no-op')
    check(dump(db) == after9, 'v9: second open changed nothing')
    db.execute('BEGIN')
    try:
        for s in up9:
            db.execute(s)
        check(False, 'v9: forced second upgrade should fail')
        db.execute('ROLLBACK')
    except sqlite3.OperationalError:
        db.execute('ROLLBACK')
    check(dump(db) == after9, 'v9: a forced second upgrade rolled back cleanly')
    fresh9 = check_fresh_equals(db, 'v9→v10')
    check_v10_tables(db, 'v9→v10')
    check_v10_tables(fresh9, 'fresh v10')
    db.close()
    fresh9.close()

    # Every earlier version reaches an empty activity_parent too.
    for make, label in ((make_v1, 'v1'), (make_v2, 'v2'), (make_v3, 'v3'), (make_v4, 'v4'), (make_v5, 'v5'), (make_v6, 'v6'), (make_v7, 'v7')):
        db = make(tmp + '/%s-to-v10.db' % label)
        check(open_helper(db) == 'upgraded', f'{label} → v10 ran')
        check_v9_table(db, f'{label}→v10')
        check_v10_tables(db, f'{label}→v10')
        db.close()

    print(f'{len(failures)} failures' if failures else
          f'PASS: v1 → v{version} ({len(old["entry"])} entries, {len(old["person"])} people, {len(entries_with_notes)} notes → moments), '
          f'v2 → v{version} (every v2 table unchanged), v3 → v{version} (every v3 row kept, entry.title added NULL) '
          f'v4 → v{version} (every v4 table and row unchanged, the new tables), v5 → v{version} (every v5 row kept, entry_activity added) '
          f'v6 → v{version} (every v6 row kept, moments gain empty reading columns, trackers seeded once) '
          f'v7 → v{version} (the new presets after his own, none doubled or brought back) '
          f'v8 → v{version} (every v8 row kept, activity_parent added empty) '
          f'and v9 → v{version} (every v9 row kept, entries gain an empty plan, plan and plan_step added empty); '
          f'all equal a fresh install; crash-safe at every step; second open is a no-op')
    sys.exit(1 if failures else 0)


if __name__ == '__main__':
    main()
