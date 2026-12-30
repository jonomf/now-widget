# Now and Flick: the "what are you doing?" ring

Flick (com.jono.flick) is the front door: two flicks, first **what you're doing** (this file), then **which app**
(Flick's own menu). Now (com.jono.nowwidget) owns the answer. Flick never stores activities or the log; it
shows what Now hands it and sends back what was picked. Both apps work alone if the other isn't installed.

## Who may talk

The two apps are signed with different keys, so each pins the other: a call or broadcast is accepted only
from the expected package whose signing certificate SHA-256 matches the value pinned in the code (taken
from the other repo's committed keystore). Anything else is ignored. Everything is explicit (package set),
never implicit broadcasts.

Pins in practice: Flick's receiver requires the permission `com.jono.flick.permission.RING`
(`signature|knownSigner`, Now's certificate listed), so Now declares
`<uses-permission android:name="com.jono.flick.permission.RING"/>`. On Android 14+ Now sends RING with
`BroadcastOptions.setShareIdentityEnabled(true)`. DOING requires `com.jono.nowwidget.permission.DOING` (`signature|knownSigner`, Flick's certificate listed), which Flick declares. Certificates: Now
`4C87AE7C4427F5906EAC2B5C025C9F704CBA56BB0FBBE02E98817912DC2590B8`, Flick
`3F89159BCC57A8125131B6D49511BE9D54010D77B560B7450EEEC2681D140579`.

## Now → Flick: the ring, ready-made

Now builds a small JSON "ring" and pushes it whenever it changes (activity started or ended, step offered,
plan record in, activities edited, the next step boundary), as an explicit broadcast
`com.jono.flick.action.RING` with extra `ring` (String, JSON) to package com.jono.flick. Flick caches it and
never waits for Now when it opens. Flick can also ask for a fresh copy: explicit broadcast
`com.jono.nowwidget.action.RING_REQUEST` to package com.jono.nowwidget.

    {
      "v": 1, "at": <ms when built>,
      "on": {"act": <id>, "name": "Chores", "emoji": "🧹", "title": "Pack bags" | null, "ask": "Which game?" | null, "since": <ms>,
             "also": [{"name": "Family", "emoji": "🏡"}],          // the other activities on it
             "with": [{"name": "Ana", "emoji": ""}],               // who's there
             "alone": true|false,                                   // said there's no one; false with an empty "with": not said
             "place": {"name": "Home", "emoji": "🏠"} | null, "context": {…} | null} | null,
      "day": [                      // today so far (from 4am), oldest first, without idle stretches
        {"at": <ms>, "to": <ms> | null, "acts": [{"name", "emoji"}, …], "with": [{"name", "emoji"}, …],   // to: null = going on
         "mood": {"face": 4, "emoji": "🙂"} | null} ],
      "events": [                   // today's one-off events, oldest first: "just messaged Sam", while what's on goes on
        {"at": <ms>, "act": {"name": "Phone", "emoji": "📱"} | null, "with": [{"name", "emoji"}, …], "note": "her new number" | null} ],
      "lastPlace": {"name", "emoji"} | null,   // when "on" (or nothing on) has no place: the last one said in the past day
      "idle": <ms> | null,         // nothing on: since when
      "up": {                      // the planned step, or null: Flick's Up direction
        "ref": "plan/step", "title": "Pack bags", "line": "until 5:20" | "due 3:10" | "at 6:05",
        "phase": "CURRENT|LATE|PAUSED|DOING|FINISHED|NEXT",
        "tap": "DO|DONE|RESUME|NEXT"      // what Up does (Now's main button for that phase)
      } | null,
      "lock": true|false,           // step titles allowed on the lock screen (Flick may be over it)
      "groups": [                   // 5 at most, in Now's order: Flick lays them clockwise after Up
        {"name": "Body", "acts": [{"id": 3, "name": "Eat", "emoji": "🍽"}, ...]}, ...
      ],
      "spare": ["NOTHING", "NOTE"],  // the two remaining directions
      "mood": {"face": 4, "name": "good", "at": <ms>,   // last feeling in the past day: 1 frown to 5 smile
               "emoji": "🙂", "tags": [{"name": "calm", "emoji": "🌊"}]} | null
    }

`on.title` says which one it is (the game, the movie, his own words), or is the planned step's. `on.ask` is how to ask for it,
null for a planned step: Flick may offer it, and opens `com.jono.nowwidget.action.TITLE` (an activity, like PANEL), Now's box
for the title of what's on. The hub's `entry` records have the same `title`.

`events` also has the people garden's texts, calls and hangs. An event's `note` (200 characters at most) is for a panel
opened on purpose: at a glance, or over the lock screen, only show that there is one ("…").

`day`, `events`, `also`, `with`, `alone`, `place`, `lastPlace`, `context`, `idle` and the mood's `emoji` and `tags` are only shown (Flick's touch spot draws
them); an older Flick ignores them. Pictures of people are Flick's own, matched by name.

## Now → Flick: open the ring

Now's 2×1 widget has a button for the wheel: an explicit activity start of `com.jono.flick/.NowWheel` with
action `com.jono.flick.action.WHEEL`, which requires `com.jono.flick.permission.RING` like the ring itself.
The launcher adds the button's place on screen (the intent's source bounds, so the PendingIntent is mutable).
Flick opens the doing ring at once, in the middle of the screen's width and level with the button (moved
only as far as needed to stay on screen), even with "Always start with the Now wheel" off. Now shows the button
only when the installed Flick takes it.

## Flick → Now: the answer

Explicit broadcast `com.jono.nowwidget.action.DOING` to package com.jono.nowwidget, extras:

- `pick`: `UP` | `ACT` | `NOTHING` | `NOTE` | `FEEL`
- `act` (Long) for ACT; `ref` and `tap` echoed from `up` for UP (Now ignores them if the offer changed meanwhile)
- `feel` (Int 1–5) for FEEL, about what's on now: 1 is the frown, 5 the smile. Now turns it into its own mood level (1 best, 5 worst) as `6 - feel`.
- `at` (Long ms): when the flick ended

Now applies it exactly as its own widget buttons would (same rules for steps, Mom link, undo), and pushes
a new ring. Nothing is sent for "just an app".

NOTE isn't a broadcast (Android blocks a receiver from opening a screen): Flick, while in front, starts
Now's exported activity with explicit action `com.jono.nowwidget.action.NOTE` (extra `at`), which opens
Now's note entry and accepts only when the caller (referrer / calling package) is com.jono.flick with
Flick's certificate.

EVENT is another, the same way: `com.jono.nowwidget.action.EVENT` opens Now's event box (what, who, a note).
It logs a moment and never changes what's on. A Now that has it sends `events` in the ring, even when empty.

## The full panel

The centre of Flick's Now wheel opens `com.jono.nowwidget.action.PANEL` (an activity, like NOTE; only from Flick): Now's full panel.

## The day

The centre of Flick's feeling ring (or a flick down in it) opens `com.jono.nowwidget.action.DAY` (an activity, like
PANEL; only from Flick): the day so far as a pop-up timeline, with ‹ › to other days. Flick may send along its people's
pictures, since Now has none: extra `pictures`, a Bundle of name → small WebP (about 96px; 60 at most, 400 KB together).
Now matches them by name and keeps them in memory; those of people in its log also go to the hub, for Jono Dash
(Settings → Hub → People's pictures; `hub/PROTOCOL.md`).

## The garden

Flick's first-touch widget has a bar with the people garden (docs/GARDEN.md) on top. Now sends it like the ring (same
permission, only when it changed, and with every RING_REQUEST): `com.jono.flick.action.GARDEN`, extra `garden`:

    {"v": 1, "at": <ms>, "count": 14,                // everyone in it; `people` has the first 24
     "people": [{"id": 3, "name": "Sam", "emoji": "", // in the garden's own order (most ready first, or fixed spots)
                 "state": "BLOOM|WILT|DORMANT|THIRSTY|PLAN|REST|BUD|GROW",
                 "hue": 210,                          // the petals
                 "grown": 7}]}                        // 0-10, towards a bloom

Notes, dates and rhythms stay in Now. A tap opens `com.jono.nowwidget.action.GARDEN` (an activity, like PANEL), with the
extra `person` (Long, the `id`) to open on someone.

NOTE, EVENT, TITLE, PANEL, DAY and GARDEN are aliases of Now's own screens, behind `com.jono.nowwidget.permission.DOING` (only Flick's certificate has it).
