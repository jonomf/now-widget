# Now hub: one log, every device equal

The phone app and the Windows Now widget each keep a full copy of the log and work offline. They
share it through the **hub**: a Google Sheet with a small Apps Script web app (`Code.gs`). Neither
device outranks the other; the hub is just where changes meet. Obsidian, Calendar and (if it ever
comes back) Toggl are outputs made from the log, never sources.

## Records

Everything in the log is a **record**, a JSON object. Each has:

| field | meaning |
|---|---|
| `k` | kind: `act`, `link`, `mood`, `tag`, `tracker`, `entry`, `moment`, `day`, `plan`, `step` |
| `id` | global id, never reused: `<device>:<letter>:<local id or uuid>` (letters `a l m t k e n d`) |
| `v` | version: milliseconds when this version was made; a newer `v` wins |
| `dev` | the device that made this version |
| `del` | `true` for a deletion (then only `k id v dev del` are set) |

`<device>` is `ph-xxxxxx` (the phone app, a random suffix per install, or an old install's taken on by a restore: see "Restoring a phone") or `pc-xxxxxx` (the Windows
widget). The phone uses its database ids (`ph-3f9a1c:e:812`), so it needs no id table for its own
records; a record from another device gets a local row, mapped by its global id.

Fields by kind (ids of other records are global ids; the "doing nothing" activity is `"idle"`):

- `act`: `name emoji color pos show group archived` (`color` is ARGB as a signed 32-bit int), plus
  `parents` only when it has some: [act ids] it counts toward (categories: Bike → Exercise and
  Commute, Exercise → Body), sorted, never itself or `"idle"`. No `parents` key means none, so an
  activity with none has exactly the record and hash it had before categories. `show: false` is an
  activity with no button: a category-only name (Exercise), still addable to an entry as an extra.
  Parents can have parents; a loop is never allowed (a device refuses a choice that would make one).
  A category's time is the union of the time of every entry with an activity that is it or counts
  toward it (primary or extras), so overlaps never count twice; idle never counts.
- `link`: `title kind emoji pos pinned archived` (`kind`: `person place context other`), plus `garden` only
  for a person ever added to the people garden (docs/GARDEN.md): `{on, since, text, hang, rest, plan}`:
  `on` (false: taken out, rhythms kept), `since` (ms, when added), `text` and `hang` (rhythms in days),
  `rest` ([[from, to or null]] in ms), `plan` (ms of a planned hang, or null). No `garden` key means none,
  so every other link has exactly the record and hash it had before. A device that rebuilds a link
  without the key leaves the phone's garden as it is (the phone sends its version back). Garden
  contact (texts, calls, hangs) is tracker readings of the tracker with preset `contact` (a pick:
  `💬 Texted`, `📞 Called`, `🤝 Hung out`), each with one ref `["link", <person id>]`.
- `mood`: `name level emoji pos archived` (level 1 best … 5 worst, as in Daylio)
- `tag`: `name emoji pos archived` (feeling words)
- `tracker`: `name emoji kind options unit pos archived preset`. `kind` `toggle`/`pick`/`number`/`text`/`time`;
  `options` a pick's choices, one per line (`\n`); `unit` a number's unit, or a pick's optional amount unit
  (`min`); `preset` `sleep-bed`, `sleep-woke`, `exercise`, `water`, `caffeine`, `meds`, `weight` or null
  (the built-in ones, found by this, not by name), or `contact` (the people garden's texts, calls and hangs;
  made by the phone when first needed, hidden from the lists of trackers to log)
- `entry`: `act start links ctx title extras`. An entry runs until the next one starts.
  `start` ms; `links` [ids]; `ctx` id or null; `title` free-written words or null; `extras` [act ids]
- `moment`: `ts kind title text mood entry tags refs src`. `kind` `note`/`feeling`/`tracker`/`event`; `mood`, `entry`
  id or null; `tags` [ids]; `refs` [[kind, id]] (`activity`/`link`); `src` an import's dedupe key or null.
  A tracker reading (`kind` `tracker`) also has `tracker` (a tracker id), `value` (a pick's choice, a
  text's words, `"1"` for a toggle, `""` for a time or a number) and `amount` (a number or null: a
  number tracker's value, a pick's minutes). A time tracker's time is the moment's `ts`. Notes and
  feelings never have these three keys. A device that doesn't know trackers can skip `tracker`
  records and moments of kind `tracker`; it must keep them if it rewrites the sheet (it never does).
  An event (`kind` `event`) is something that happened at `ts` while whatever was on went on ("messaged Sam"):
  `refs` has at most one `["activity", <act id>]` (what it was) and a `["link", <person id>]` for each person,
  `text` its note (may be `""`), `entry` what was on then or null; `title` is `""`, `mood` null, `tags` `[]`. It never
  starts, ends or changes an entry and adds no time to anything. A device that doesn't know events skips them.
- `day`: `day text hash prev`. One diary day's rendered `YYYY-M-D (now).md` note, for the PC to write into
  the vault (only sent while the phone's Settings → Obsidian says the PC writes the notes). Id
  `<device>:d:<day>`, so each day has one record per device and a newer version replaces the text.
  `day` is the unpadded day key (`2026-11-9`, the file name without ` (now).md`); `text` the whole
  note exactly as the phone renders it (UTF-8, LF line endings, ends with a newline); `hash` the
  SHA-256 of the text's UTF-8 bytes, lowercase hex; `prev` the hash of the note the phone believes
  is in the vault for that day (the last `day` text it sent, else the note it wrote itself; `""` for
  none). A writer checks `hash` before writing (the hub cuts a record over 50,000 characters short,
  which breaks it), writes the text byte for byte (no BOM, no line-ending changes), and only when the
  file is missing or blank (the whole file is whitespace), or its current bytes hash to `prev` or to
  what that writer itself last wrote there; anything else was changed elsewhere and is left alone.
  When the phone goes back to writing the notes itself it sends a deletion (`del`) for every `day`
  record it made, and a writer stops writing a day whose newest record is a deletion. Only the phone
  makes them. The phone ignores `day` records from other devices.

- `plan`: a Backplan plan being worked through. Id `backplan:p:<plan id>`, the same from every device, so
  the newest version replaces it. `name`; `tz` (IANA, for showing times); `deadline` (ms); `state`
  `active` or `closed`; `steps`, in time order: `[{key, title, start, end, kind, who}]` (`key` is unique in
  the plan and stays the same when the plan is re-timed; `start`/`end` ms; `kind` `task`, `checklist`,
  `wait`, `buffer` or `leg`; `who` a list of lane names, `me` for the user). No notes, addresses or
  checklist items: they stay in Backplan. Made by Backplan (`dev` `bp-xxxxxx`, a random id per browser).
- `step`: progress on one step. Id `backplan:s:<plan id>/<step key>`. `plan` (plan id), `step` (step key),
  `status` `todo`, `doing`, `paused`, `done` or `skipped`; `started` and `ended` (ms or null); `entry` (the
  global id of the Now entry it was logged as, or null). Made by Now and by Backplan; the newest
  version wins. No record means `todo`.
- `follow` (optional, on a `step` record): `true` when the device that marked it wants the phone's Now to
  follow: for `doing`, switch what's on to this step; for `done` or `skipped`, end this step's entry if
  it's what's on. Backplan sets it; the phone never does. Missing means `false`.
- An `entry` made for a step also has `plan`: `"<plan id>/<step key>"`. Entries without a step leave the key
  out, so their records and hashes are what they were before plans.

Plans and progress, the rules every device follows:

- Only one step is `doing` at a time, across all plans.
- **Done** finishes the step: `done`, with `ended`.
- Starting a later step of the same plan also finishes the `doing` or `paused` step before it. The device
  that takes the tap writes both records, and undo puts both back.
- Switching to an activity outside the plan makes the `doing` step `paused`, never `done`.
- A step nobody marked stays without a record: "unmarked". Nothing ever marks it done by itself.
- Steps whose `who` doesn't include `me` aren't offered as something to do. `buffer` steps aren't either.
- A device that doesn't know `plan` and `step` skips them. It must keep them if it rewrites the sheet.
- A plan is stale 12 hours after its `deadline`: devices stop offering it, whatever its `state`.

Following another device's taps (the phone only):

- On taking in a `step` record from another device whose status differs from the phone's last one, with
  `follow: true`, and `v` at most 30 minutes old:
  - `doing`: unless what's on is already this step's entry, start the step's entry as if Doing it was
    tapped, from `started` (or the end of what's on, if that's later; never in the future). Write the
    step record back with `entry` set.
  - `done` or `skipped`: if what's on is this step's entry, end it at `ended` (not before its start)
    and go idle, as Done does.
  - `paused`, `todo`: nothing.
- It never prompts: Backplan asks before setting `follow` when something else is on.
- While a plan is live (active, not stale, a step of `me` due or starting within the hour), the phone
  pulls about every two minutes instead of every 15.

Who makes what: entries and moments come from every device. Activities, links, trackers, moods and
feeling words (`tag`) are made on the phone and can be edited on the PC (copy the latest version, change only the edited
fields); the phone applies another device's version by its own rules and, when it keeps something
back, sends its own version back so every device ends up with it: nothing is ever deleted (a
deletion archives), a link that's a vault note keeps its `title`, a tracker with readings keeps its
`kind` and `unit`, an existing tracker keeps its `preset`, a new tracker gets a `preset` only if no
tracker has it yet, a mood's `level` must be 1–5 (another keeps the phone's; a new mood with none gets 3;
a changed level is taken, so feelings already logged with it show at the new level), and a new record
whose name is already taken on the phone (moods and feeling words: any case) becomes that row, or
shares it when another record already names it; a phone install's other than the phone's own isn't
taken in. An
activity's `parents` are taken after every record of the batch (so a parent made in the same sync
is found), oldest version first; one that would make a loop is tried again after the others (another
record of the batch may undo it). Ids the phone doesn't have are left out, and a choice that still
loops keeps the phone's parents; either way the phone sends its version back. A phone build that first takes in moods and feeling
words reads the hub again from the start once, so edits an older build skipped come in.

Unknown keys: both devices ignore a key they don't know. Builds from before categories (phone build
29, PC build 15) take an `act` with `parents` as if it had none and don't send anything back for it
(the phone compares only the keys it writes; the PC edits by copying the whole latest record, so it
keeps `parents`). An older phone that later changes that activity itself sends it without
`parents`, which then wins as the newer version: update both before setting categories up.


### People's pictures

`doc`, id `jonodash:doc:faces/<16 hex digits>` (the start of the SHA-256 of the person's name in lowercase): a small square
picture of a person, for Jono Dash. `c` is `{n, m, p}`: the name as in the log, `webp`, `png` or `jpeg`, and the picture in base64
(96 px, about 4 KB; never over 30,000 bytes). The phone writes them from the ones Flick has, only for people in the log; it
deletes one when its person leaves the log, and all of them when the setting is turned off. The deletion wins at once, and the
picture itself goes from the sheet with the next compaction. Other `doc` records are Jono Dash's own, except photos.

### Photos

Shared to Now on the phone, shown on Jono Dash's shelves.

- `doc`, id `jonodash:doc:photos/<uuid>`: a small copy. `c` is `{ts, w, h, m, p, t}`: the moment it belongs to (when it was
  taken, or when it was shared: it goes with whatever was on then), its size in pixels (480 at most), `webp`, `png` or `jpeg`,
  the picture in base64 (26,000 bytes at most) and a few words (left out when there are none).
- `doc`, id `jonodash:doc:photos/<uuid>/full`: `c` is `{ts, f}`, `f` the full photo's file id in Drive. A record of its own, so it
  arriving late never brings back a photo that was taken off a shelf (which deletes both records; the file in Drive stays).
- The full photo goes through the hub's script: a request with `photo: {id, name, type, data}` (base64), answered `{ok, file}`. It's
  saved in a private folder, "Now photos"; the same `name` again answers the same file. A script from before this answers as to an
  empty sync, without `file`: the phone keeps the full photo until the script is updated. Send `since`, `limit: 1` and `epoch` along.
- Both copies are re-made from the pixels, so a photo's location isn't in them.

## Merging

For each `id`, the version with the highest `v` wins (ties: the higher `dev` string). A device
applies a record only if it's newer than what it has. Because every device keeps the winner of each
id, they all end up with the same log, whatever order changes arrive in. Concurrent edits to the
same record: the later one wins. Different records never conflict (two devices logging at the same
time just interleave by start).

## The hub API

One endpoint: `POST <web app url>` with a JSON body. Google answers a POST with a redirect; follow
it with a GET to read the answer.

```json
{ "key": "…", "dev": "pc-1a2b3c", "push": [ records… ], "since": 120, "limit": 500, "epoch": 1 }
```

The hub appends the pushed records to the `log` sheet (one row each; a row's number is its `seq`),
then answers with the rows after `since`:

```json
{ "ok": true, "seq": 245, "last": 245, "more": false, "changes": [ records…, each with "seq" ],
  "epoch": 1, "sheetUrl": "https://docs.google.com/spreadsheets/d/…" }
```

`sheetUrl` is the hub's own Google Sheet, so a device can link to it (hubs deployed before it was
added leave it out; the Windows widget then takes a pasted link).

Store `seq` as the next `since`, and `epoch` beside it; ask again while `more` is true. Changes
include your own pushes: skip records whose `dev` is yours. A wrong key answers
`{ "ok": false, "error": "wrong key" }`; a compaction under way answers `"busy …"` (try again later,
keeping what you were sending). Any `ok: false` means nothing was pushed: keep the changes for the
next sync.

Between compactions the sheet is append-only. Never sort or delete its rows by hand: `seq` is the
row position.

## Backplan data (tabs beside the log)

Backplan keeps its places, routines, lists, plans and remembered trips in tabs of the hub's own
spreadsheet, readable and editable by hand (on the phone too). They are not records and never go
in the log. Every cell is plain text; row 1 is the header; a row's first cell says what it belongs
to; blank rows are ignored.

| tab | columns | one row per |
|---|---|---|
| `Places` | `name address notes` | named place (`home` is where plans start) |
| `Routines` | `routine step minutes notes more` | step, in order. `step` is the title, with `wait: `, `buffer: `, `checklist: `, `include: ` or `leg: ` in front for those kinds; `more` holds any other keys of the step as a YAML map (`who: [me, mom]`, `use: bag`) |
| `Lists` | `list item` | checklist item, in order |
| `Plans` | `id name date YAML` | plan: its whole YAML in one cell; `name` and `date` are for reading only |
| `Trips` | `from to mode minutes source entered` | remembered trip time |

Same endpoint and key, with `data` in place of a sync:

```json
{ "key": "…", "data": { "op": "get" } }
→ { "ok": true, "tabs": { "Places": [[…], …], "Routines": […], "Lists": […], "Plans": […], "Trips": […] }, "sheetUrl": "…" }

{ "key": "…", "data": { "op": "put", "tab": "Routines", "key": "leaving-house", "rows": [[…], …], "base": "1a2b3c4d" } }
→ { "ok": true, "hash": "…" }
```

- `get` answers every tab's rows without the header (a tab not made yet is `[]`).
- `put` replaces the rows whose first cell is `key` with `rows` (their first cell is set to `key`),
  where the first of them was, or at the end. `key: null` replaces the whole tab. `rows: []` removes
  the group. A missing tab is made.
- `base` is `rowsHash` of those rows as the device last read them (`[]` when new); if they have
  changed since, the answer is `{ "ok": false, "error": "changed: …" }` and nothing is written.
  `"*"` skips the check.
- `rowsHash(rows)`: djb2 over `JSON.stringify(rows)` (rows of strings, as wide as the header):
  `h = 5381; for each UTF-16 unit c: h = ((h * 33) ^ c) >>> 0`, as lowercase hex.
- Data requests take the same script lock, need no `epoch`, and push nothing.
- A hub from before this answers a data request as if it were a sync (no `tabs`): the device then
  knows the script needs updating. Backplan sends `limit: 1`, `epoch: -1` and no `push` with it,
  so that answer is one row at most and changes nothing.

## Compaction and the epoch

The log grows with every version of every record (a `day` record carries a whole note each time a
day changes). `compact` (run from the script editor, or weekly by a trigger) keeps only the newest
version of each id, by the merge rule above (deletions too: a device that hasn't seen a deletion yet
still needs it), in the order they were written:

- It runs under the same script lock as the web app, so no sync happens meanwhile (a sync that
  can't get the lock in 25 s is answered `busy`).
- It writes the compacted rows into a new sheet, then swaps it in for `log`; the old sheet stays as
  `log before compaction <date>` (the one before that is deleted). Rows that don't parse are left
  out (devices skip them anyway).
- It moves the **epoch** on (Script Property `EPOCH`, 0 before any compaction). Row positions mean
  something new, so every cursor from before is void.
- If it dies part way, the next `compact` finishes it (a complete new sheet) or throws the
  unfinished one away (the log was never touched). With no `log` sheet the web app refuses rather
  than make an empty one.

Devices send the `epoch` of their cursor (0 if they never got one) with every request. When it
isn't the hub's, the hub ignores `since` and answers from the start of the log, with its epoch; the
device stores both. Reading a record again changes nothing (only a newer version is applied), so
nothing is re-sent or rewritten. This also covers a device part way through paging (`more`) when
the log is compacted: its next page comes from the start of the new log.

Apps from before epochs send none. Until the first compaction they work as before. After it, the hub
refuses them (`"this hub was compacted: update this app …"`) and takes none of their pushes: with
the old cursor they would otherwise skip whatever was pushed after the compaction. They keep their
changes and send them once updated. A hub deployed before epochs sends none either; devices then
keep their stored epoch.

## Restoring a phone

A reinstall is a new device (`ph-` with a new suffix), so the old install's records would otherwise
only ever be another phone's (its activities and links aren't taken in). While a new install has
logged nothing (no entries, no moments; the activities, moods and trackers it seeds don't count), it
can take on an old install's device id. Only the phone changes; the PC and the hub need nothing. It's
meant to be done before turning on syncing (the phone says so when it connects).

- **Choosing.** The phone reads the whole log from row 0 (500 rows a page while `more`; of `day`
  rows it keeps only `id`, `dev`, `v`, `del`, `day` and `hash`) and lists the `ph-`
  devices other than itself by the ids of their records (`<device>:` prefix; newest version of each,
  deletions and `day` records not counted), with when each last wrote (its highest `v` among rows
  whose `dev` is it). One that wrote in the last 24 hours gets a warning: two phones with one id
  overwrite each other; the confirm always says to uninstall the old phone's app or stop it syncing.
  The phone never adopts an id without that confirm.
- **Adopting.** Right after the read, in one transaction, the log is checked to be still empty and
  the entry and moment counters are raised (below); then the id, a "restoring" mark and "sync on" are
  saved together, and the cursor goes back to 0. Until the restore is done every sync carries it on instead of syncing, so an interrupted one
  finishes at the next sync; reading again is harmless (newest version wins, rows already taken are
  skipped by version).
- **Ids.** The phone's record ids are its row ids, so it keeps them: entries and moments go back in at
  their own row ids (free: the log is empty). A definition lands on a row the new install already has
  by the same name (any case; a link also by kind), its own id first; then (activities, moods,
  trackers only: they're seeded alike on every install) on the seeded row with its own id (a seed
  the old install renamed or deleted; deleted means archived here); else on a new row at its own id
  when free, else above every id in use. A row the new install has that no record names, whose own
  id the hub already uses for another record, is sent under a fresh id instead, so a stale seed is
  never sent over a hub record. Each table's next id is moved above every id the adopted device used
  (deletions too) plus 1,000,000, so no new row ever reuses one of its ids, even if the old install
  somehow keeps running under the same id. Plan, rows made ahead and next ids are written in one
  transaction. A planned row (a record mapped onto a row, not taken in yet) is never sent; a row a
  carried-on restore already gave a record is never handed to another.
- **Taking in.** Every record, any device's (the adopted id's own too, which a sync otherwise skips),
  newest version of each, definitions first (`act link mood tag tracker`), then entries, then
  moments, the adopted id's own first within each kind; activities' `parents` in the second pass as
  in any sync. `day` records aren't taken in, but the adopted id's newest ones are remembered as sent
  (id, hash, version), so a day whose note renders the same isn't sent to the PC again. Each record
  is remembered at the hub's version with the hash of what the phone now has, so nothing is sent
  back, not even a record the phone tidied. One of the adopted id's own records that can't be taken
  in is remembered as the phone has it (never sent over the hub's), and the restore isn't finished:
  the next sync tries again. Settings → Hub → Cancel restore gives up (what's in stays, planned rows
  are kept as they stand, syncing turns off; clearing the app's data starts over).
- **Afterwards.** Every record the new install sent under its own earlier id gets a deletion (so the
  PC drops those copies of the seeds); the cursor is where the read ended; every day is marked for the
  (now) notes, the calendar and the notes for the PC, which then write by their usual rules.
- **Known limits (left as they are).** A PC entry made against one of the new install's own copies
  (between its first sync and the restore) doesn't come in: those copies are deleted, not mapped.
  The calendar export of a restored phone doesn't know the old phone's events, so if it's turned on
  they can be written a second time. Disconnecting doesn't cancel a restore under way.

## Sync order

Push first, then pull, in the same request: local edits get their `v` when they're pushed, so a
remote version made before that loses to the local edit.
