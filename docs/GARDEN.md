# People garden

A way to keep up with the people you care about, drawn as a garden. Each person is a plant.

- **Time since you last hung out** grows it: sprout, then bud, then a **bloom** when a hang is due ("ready to pick").
- **Time since any contact** (a text, a call, a hang) makes it **droop** when it's past your texting rhythm ("thirsty").
- Left too long, it fades (petals drop), then goes **dormant**. It never dies: one contact revives it.
- **Resting** (a glass cover) pauses their clocks, for travel or a busy stretch. A **planned hang** (a flag) stops the nudging until its day.
- It grows bigger with the number of hangs over the years, and never shrinks.

There are no notifications, streaks or scores.

## Where contact comes from

- **Now's own log, on its own:** time logged with someone (they're on the entry, and you're doing something) is contact, and a stretch of 30 minutes or more (entries with them less than 10 minutes apart add up) is a hang. Everything since you started using Now counts.
- **The garden's buttons:** Texted, Called and Hung out (with an optional note). Each is a reading of a hidden **Contact** tracker (preset `contact`) that points to the person (a moment ref, kind `link`). They sync through the hub like any reading, show in the timeline, and go in that day's (now) note as a line like `💬 Texted [[Sam]]`, with the note under it. The tracker stays out of the panel's Track section and Customize.

## Rhythms and settings

Each person has a text rhythm (default every 14 days) and a hang rhythm (default every 30 days), stepped through 1, 2, 3, 4, 5, 7, 10, 14, 21, 30, 45, 60, 90, 120, 180, 270 and 365 days. They're kept on the person's link, as the hub record's `garden` key (hub/PROTOCOL.md), so every device has them.

The timing, as shares of the person's rhythms (core/Garden.kt `Tune`, to be tuned with use): a bloom lasts 0.6 of the hang rhythm, fading takes 1.0, and a faded plant goes dormant once contact is 2× the text rhythm overdue.

## The widget and the panel

- **Garden widget** (a second widget in Now): one cell per person, coloured by what they need: gold ready to pick, orange past bloom, khaki thirsty, brown dormant, pale blue resting, outlined in gold for a planned hang, greens for growing and budding. 1×1 shows dots; from 2×1 a summary line ("2 ready · 3 thirsty"); 2×2 adds a symbol per cell; then first letters; from about 4×4 names and a few words. Most ready first (top left), or fixed spots (a setting in the panel). It's drawn as one picture at its size.
- **Tap it** for the garden, full screen: a card per person; **Garden** shows the plants themselves. Tap someone for Texted, Called, Hung out, Plan a hang, Rest and Rhythm. **Add people** lists the people you've linked in Now, most used first. Also in Now's settings: **People garden**.

- **On Flick:** the first-touch widget has a bar with a plant per person on top (docs/FLICK.md, "The garden"). Tap one to open the garden on them.

## Still to come

- Logging texts and calls from Flick's People folder, with undo.
- "Plan a hang" opening a Backplan plan; finishing it is the harvest.
- One quiet line in the evening recap.
- The Windows widget: hiding the Contact tracker, and maybe a garden view.
- Importing the old "When did I last talk with people?" sheet for history.
- A web garden page, and AR.
