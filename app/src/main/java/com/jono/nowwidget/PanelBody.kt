package com.jono.nowwidget

import android.app.Activity
import android.app.TimePickerDialog
import android.content.Intent
import android.text.format.DateFormat
import android.widget.Toast
import android.widget.LinearLayout
import android.widget.TextView
import com.jono.nowwidget.core.Events
import com.jono.nowwidget.core.FreeWrite
import com.jono.nowwidget.core.LinkKind
import com.jono.nowwidget.core.Link
import com.jono.nowwidget.core.Moment
import com.jono.nowwidget.core.PanelSections
import com.jono.nowwidget.core.PlanSteps
import com.jono.nowwidget.core.PanelSections.Section
import com.jono.nowwidget.core.StartShift
import com.jono.nowwidget.core.Together
import com.jono.nowwidget.core.DiaryDay
import com.jono.nowwidget.core.Tracker
import com.jono.nowwidget.core.TrackerKind
import com.jono.nowwidget.core.Trackers
import java.util.Calendar

/**
 * The expand panel's sections, top to bottom, as ordinary views (so they scroll):
 * - **Planned**: the Backplan step that's due or being done, with its buttons (only when there is one).
 * - **Doing**: what's on (emoji, title, its category), how long and since when, the Started row
 *   (offsets, ＋5, Undo, Set time…), and the activity buttons with ＋ Write at the end.
 * - **Note**: what you're doing, in your words (the entry's latest note, see core/EntryNote.kt; the
 *   idle stretch's when nothing is on). Tap the words (or Edit) to change that note; ＋ Add note
 *   adds a new one at now.
 * - **At**: the place (highlighted), ranked places, ＋; then the context ("in …") the same way.
 * - **With**: the people on it (highlighted), ranked people, ＋.
 * - **Feeling**: the latest feeling, the mood faces (a tap saves a feeling), the top feeling tags
 *   for that feeling, and Check-ins… for the full 📝 box (past check-ins, where, context).
 * - **Track**: one chip per tracker. A toggle logs at a tap; the others open a small editor under
 *   the chips (choices, − number ＋, a field; a time's Now / −15 / −30 / Set time…). Readings go on
 *   today's diary day at now (or the chosen time), never on the lock screen.
 * Every change goes through the Store and redraws the widget, which redraws this.
 */
class PanelBody(
    private val a: Activity,
    private val s: Snapshot,
    private val setTime: () -> Unit,
    private val addLink: (String) -> Unit,
    /** "Tap to: Switch · Add": in Add mode an activity tap adds or removes it as an extra. */
    private val addMode: Boolean = false,
    private val setAddMode: (Boolean) -> Unit = {},
    /** The Track section's open editor, kept by the panel across redraws. */
    private val track: TrackState = TrackState(),
    private val redraw: () -> Unit = {},
) {
    /** Which tracker's editor is open, and what's in it so far. */
    class TrackState(var open: Long? = null, var draft: ReadingDraft = ReadingDraft())

    private val trackers: List<Tracker> = Trackers.shown(Store.allTrackers(a))

    val view: LinearLayout = LinearLayout(a).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(a.dp(16), a.dp(4), a.dp(16), a.dp(16))
    }

    init {
        s.planInPanel?.let { planned(it) }
        PanelSections.visible(idle = s.cur == null, flowRunning = s.flow != null, tracking = trackers.isNotEmpty()).forEach { sec ->
            when (sec) {
                Section.DOING -> doing()
                Section.NOTE -> note()
                Section.AT -> at()
                Section.WITH -> with()
                Section.FEELING -> feeling()
                Section.TRACK -> track()
            }
        }
    }

    private fun changed() = WidgetRenderer.refresh(a)

    private fun wrap(): WrapLayout = WrapLayout(a).also { view.addView(it) }

    private fun line(text: String, size: Float, alpha: Float = 1f) = TextView(a).apply {
        this.text = text
        textSize = size
        this.alpha = alpha
    }.also { view.addView(it) }

    // --- Planned ---

    private fun planned(o: PlanSteps.Offer) {
        view.addView(a.label("Planned"))
        line(o.line, 17f)
        val row = wrap()
        o.buttons.forEach { b ->
            row.addView(a.chip(b.label, b.main) {
                PlanControls.tap(a, b.tap, b.ref)
                changed()
            })
        }
    }

    // --- Doing ---

    private fun doing() {
        view.addView(a.label("Doing"))
        val cur = s.cur
        val act = s.act
        if (cur == null) {
            line("⭕ Nothing", 20f)
            if (s.sinceText.isNotBlank()) line(s.sinceText, 13f, 0.7f)
        } else {
            // "🍽️ Eat + 🏡 Family"
            line(Together.label(s.name, act?.emoji ?: "", s.extras, emoji = true), 20f)
            val parts = listOfNotNull(
                if (cur.title != null) act?.name else null,
                Fmt.dur(s.now - cur.start),
                s.sinceText,
                s.shiftNote,
            )
            line(parts.joinToString(" · "), 13f, 0.7f)
            if (act != null && cur.plan == null) which(wrap())
            // "Also doing": each extra with ✕ to take it off.
            if (s.extras.isNotEmpty()) {
                val also = wrap()
                also.addView(TextView(a).apply {
                    text = "Also doing"
                    textSize = 13f
                    alpha = 0.7f
                })
                s.extras.forEach { x ->
                    also.addView(a.chip(x.emoji + " " + x.name + "  ✕", false) {
                        Store.toggleExtra(a, cur.id, x.id)
                        changed()
                    }.apply { a.setChipLight(this) })
                }
            }
            started(cur.id)
            // Tap to: Switch (the default) · Add (several at once).
            val mode = wrap()
            mode.addView(TextView(a).apply {
                text = "Tap to:"
                textSize = 13f
                alpha = 0.7f
            })
            mode.addView(a.chip("Switch", !addMode) { setAddMode(false) })
            mode.addView(a.chip("Add", addMode) { setAddMode(true) })
        }
        val grid = wrap()
        val adding = addMode && cur != null
        val extraIds = s.extras.map { it.id }.toSet()
        s.picks(29).forEach { b ->
            val primary = b.id == s.act?.id
            grid.addView(a.chip(b.emoji + " " + b.name, primary) {
                if (adding && cur != null) {
                    // Add mode: on or off as an extra; the primary stays.
                    if (!primary) Store.toggleExtra(a, cur.id, b.id)
                } else {
                    Store.tap(a, b.id)?.let { CheckIn.start(a, it) }
                }
                changed()
            }.apply { if (!primary && b.id in extraIds) a.setChipLight(this) })
        }
        // Add mode also offers the activities with no button (a category-only name like Exercise,
        // or Commute for just this ride), after the buttons.
        if (adding && cur != null) {
            val shown = s.picks(29).map { it.id }.toSet()
            Store.allActs(a).filter { !it.archived && it.id !in shown && it.id != s.act?.id }.forEach { b ->
                grid.addView(a.chip(b.emoji + " " + b.name, false) {
                    Store.toggleExtra(a, cur.id, b.id)
                    changed()
                }.apply { if (b.id in extraIds) a.setChipLight(this) })
            }
        }
        grid.addView(a.chip("＋ Write", false) {
            a.startActivity(Intent(a, FreeWriteActivity::class.java))
        })
        // The evening recap, small, on its own line so it's never mistaken for an activity.
        val more = wrap()
        more.addView(a.chip("Recap", false) {
            a.startActivity(Intent(a, RecapActivity::class.java))
        }.apply {
            textSize = 12f
            setPadding(a.dp(10), a.dp(4), a.dp(10), a.dp(4))
        })
    }

    /** Which game, which movie: the one it is (tap to change it), else the last few with this activity, then the box. */
    private fun which(row: WrapLayout) {
        val cur = s.cur ?: return
        val act = s.act ?: return
        cur.title?.let { t ->
            row.addView(a.chip("✎ $t", false) { a.startActivity(TitleActivity.of(a, cur.id)) }
                .apply { contentDescription = "Change which one it is: $t" })
            return
        }
        row.addView(a.chip("✎ " + FreeWrite.ask(act.name), false) { a.startActivity(TitleActivity.of(a, cur.id)) })
        FreeWrite.specifics(Store.titleUses(a), act.id, 4).forEach { t ->
            row.addView(a.chip(t, false) {
                Store.setTitle(a, cur.id, t)
                changed()
            }.apply { a.setChipLight(this) })
        }
    }

    /** "Started 2:30p (45m ago) · Eat now 25m", then −5 −15 … ＋5, Undo, Set time…. */
    private fun started(entryId: Long) {
        val cur = s.cur ?: return
        line("Started " + Fmt.time(a, cur.start) + " (" + Fmt.dur(s.now - cur.start) + " ago)" +
            (s.prevLength?.let { " · $it" } ?: ""), 13f, 0.7f)
        val row = wrap()
        (s.offsets + 5).distinct().forEach { m ->
            val p = s.previews[m] ?: return@forEach
            if (!p.changed && m > 0) return@forEach
            val armed = StartShift.isArmed(s.armed, entryId, m, s.now)
            row.addView(a.chip(StartShift.chipLabel(m, p, s.askOverMin, armed), armed) {
                StartControls.tap(a, entryId, m)
                changed()
            })
        }
        if (s.undo != null) row.addView(a.chip("Undo", false) {
            StartControls.undo(a, entryId)
            changed()
        })
        row.addView(a.chip("Set time…", false) { setTime() })
    }

    // --- Note ---

    /**
     * The latest note's words (tap them to edit that note), then ＋ Add note (a new note at now,
     * nothing before it changed) and Edit. With no note yet, one ＋ Add note row.
     */
    private fun note() {
        view.addView(a.label("Note"))
        val n = s.note
        if (n == null) {
            view.addView(noteRow(if (s.cur == null) "＋ Add a note on now" else "＋ Add note: what is it?", 0.7f, "Add a note") {
                a.startActivity(QuickNoteActivity.add(a))
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            events(wrap())
            return
        }
        view.addView(noteRow(n.text, 1f, "Edit this note") {
            a.startActivity(QuickNoteActivity.edit(a, n.id))
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        val row = wrap()
        row.addView(a.chip("＋ Add note", false) { a.startActivity(QuickNoteActivity.add(a)) })
        row.addView(a.chip("Edit", false) { a.startActivity(QuickNoteActivity.edit(a, n.id)) })
        events(row)
    }

    /** ＋ Event in [row] (what's on stays on), then today's latest events, newest first: tap one to change it. */
    private fun events(row: WrapLayout) {
        row.addView(a.chip("＋ Event", false) { a.startActivity(EventActivity.add(a)) })
        val today = Store.moments(a, DiaryDay.start(s.now), s.now + 1).filter { it.isEvent }.takeLast(4).reversed()
        if (today.isEmpty()) return
        val acts = Store.allActs(a).associateBy { it.id }
        val links = Store.allLinks(a).associateBy { it.id }
        val list = wrap()
        today.forEach { m ->
            val what = Events.label(m.actId?.let { acts[it] }, m.linkIds.mapNotNull { links[it]?.title })
            list.addView(a.chip(Fmt.time(a, m.ts) + " " + what + (if (m.text.isBlank()) "" else " …"), false) {
                a.startActivity(EventActivity.edit(a, m.id))
            }.apply { textSize = 13f })
        }
    }

    private fun noteRow(words: String, alphaV: Float, desc: String, onTap: () -> Unit) = TextView(a).apply {
        text = words
        textSize = 15f
        maxLines = 5
        ellipsize = android.text.TextUtils.TruncateAt.END
        alpha = alphaV
        minHeight = a.dp(44)
        gravity = android.view.Gravity.CENTER_VERTICAL
        setPadding(a.dp(12), a.dp(8), a.dp(12), a.dp(8))
        a.setChipOn(this, false)
        contentDescription = desc
        setOnClickListener { onTap() }
    }

    // --- At and With ---

    /** The ones on the entry first (highlighted), then the ranked rest, then ＋. */
    private fun linkChips(items: List<Link>, on: (Link) -> Boolean, kind: String, max: Int, first: android.view.View? = null) {
        val row = wrap()
        first?.let { row.addView(it) }
        val shown = (items.filter(on) + items.filter { !on(it) }).distinctBy { it.id }.take(max)
        shown.forEach { l ->
            row.addView(a.chip(l.label, on(l)) {
                Store.toggleLink(a, l.id)
                changed()
            })
        }
        row.addView(a.chip("＋", false) { addLink(kind) })
    }

    private fun at() {
        val cur = s.cur ?: return
        view.addView(a.label("At"))
        val places = listOfNotNull(s.place) + s.places
        linkChips(places, { it.id in cur.links }, LinkKind.PLACE, 10)
        // Context is "where" too: a trip, an event.
        val contexts = listOfNotNull(s.context) + s.contexts
        line("In", 12f, 0.6f)
        linkChips(contexts, { it.id == cur.contextId }, LinkKind.CONTEXT, 6)
    }

    private fun with() {
        val cur = s.cur ?: return
        view.addView(a.label("With"))
        // "Alone" is said, not guessed: nobody chosen only means it wasn't filled in.
        val alone = Prefs.aloneEntry(a) == cur.id && s.people.none { it.id in cur.links }
        val chip = a.chip("✕ Alone", alone) {
            if (!alone) Store.setPeople(a, cur.id, emptySet())
            Prefs.setAloneEntry(a, if (alone) 0L else cur.id)
            changed()
        }
        linkChips(s.people, { it.id in cur.links }, LinkKind.PERSON, 12, first = chip)
    }

    // --- Feeling ---

    private fun feeling() {
        view.addView(a.label("Feeling"))
        val cur = s.cur
        val day = com.jono.nowwidget.core.DiaryDay.start(s.now)
        val from = minOf(cur?.start ?: s.idleSince ?: day, day)
        val moments = if (cur != null) Store.momentsOf(a, cur.id) else Store.moments(a, from, s.now + 1)
        // The note is the activity's description, never this: a feeling word tapped here must not turn it into a feeling.
        val latest: Moment? = PanelSections.latestFeeling(moments, cur?.id, s.idleSince)
        val moods = Store.allMoods(a)
        val tags = Store.allTags(a)
        if (latest != null) {
            val m = moods.firstOrNull { it.id == latest.moodId }
            val parts = listOf(
                Fmt.time(a, latest.ts),
                if (m != null) moodFace(m) + " " + m.name else "",
                latest.tags.mapNotNull { id -> tags.firstOrNull { it.id == id }?.name }.joinToString(", "),
            ).filter { it.isNotBlank() }
            line(parts.joinToString(" · "), 14f)
        }
        // A face saves a new feeling on what's on now (or a loose one when nothing is), and is then the latest.
        val faces = wrap()
        moods.filter { !it.archived }.sortedWith(compareBy({ it.level }, { it.pos })).forEach { mood ->
            faces.addView(a.chip(moodFace(mood), latest?.moodId == mood.id) {
                Store.addMoment(a, System.currentTimeMillis(), "", "", mood.id, emptyList(), cur?.id)
                changed()
            }.apply { contentDescription = mood.name; textSize = 22f })
        }
        // Tags for that check-in; with none yet, a tag starts one.
        val on = latest?.tags.orEmpty()
        val tagRow = wrap()
        PanelSections.topTags(tags, Store.tagUses(a), on).forEach { t ->
            tagRow.addView(a.chip(t.label, t.id in on) {
                if (latest == null) {
                    Store.addMoment(a, System.currentTimeMillis(), "", "", null, listOf(t.id), cur?.id)
                } else {
                    val next = PanelSections.toggle(latest.tags, t.id)
                    // The last word off a check-in with nothing else on it: it's gone, not left empty.
                    if (PanelSections.emptyAfter(latest, next)) Store.deleteMoment(a, latest.id, confirmedNote = false)
                    else Store.updateMoment(a, latest, latest.ts, latest.text, latest.moodId, next)
                }
                changed()
            })
        }
        // The full 📝 box: past check-ins (‹ ›), where and context. Small, on its own line.
        val more = wrap()
        more.addView(a.chip("Check-ins…", false) {
            a.startActivity(Intent(a, NoteActivity::class.java))
        }.apply {
            textSize = 12f
            setPadding(a.dp(10), a.dp(4), a.dp(10), a.dp(4))
        })
    }

    // --- Track ---

    private fun track() {
        view.addView(a.label("Track"))
        val day = DiaryDay.start(s.now)
        val today = Store.readings(a, day, DiaryDay.add(day, 1))
        val byId = Store.allTrackers(a).associateBy { it.id }
        val logged = today.map { it.trackerId }.toSet()
        if (track.open != null && trackers.none { it.id == track.open }) track.open = null
        val row = wrap()
        fun toggleEditor(t: Tracker) {
            if (track.open == t.id) {
                track.open = null
            } else {
                track.open = t.id
                track.draft = ReadingDraft()
            }
            redraw()
        }
        trackers.forEach { t ->
            val quick = Trackers.quickAmount(t)
            // A toggle logs at a tap, and Water adds 1 ("+1 glass"); holding either opens the editor
            // (a toggle's note, another amount). The others open it at a tap.
            val label = if (quick != null) t.label + " ＋" + Trackers.number(quick) else t.label
            row.addView(a.chip(label, track.open == t.id) {
                when {
                    t.kind == TrackerKind.TOGGLE -> {
                        track.open = null
                        save(t, System.currentTimeMillis(), "", null)
                    }
                    quick != null -> {
                        track.open = null
                        save(t, System.currentTimeMillis(), "", quick)
                    }
                    else -> toggleEditor(t)
                }
            }.apply {
                if (track.open != t.id && t.id in logged) a.setChipLight(this)
                if (t.kind == TrackerKind.TOGGLE || quick != null) {
                    setOnLongClickListener {
                        toggleEditor(t)
                        true
                    }
                }
            })
        }
        trackers.firstOrNull { it.id == track.open }?.let { editor(it) }
        // Today's readings, newest first, so a tap shows it took.
        if (today.isNotEmpty()) {
            line(today.takeLast(6).reversed().joinToString(" · ") { r ->
                Fmt.time(a, r.ts) + " " + Trackers.label(byId[r.trackerId], r.value, r.amount)
            }, 12f, 0.7f)
        }
    }

    private fun save(t: Tracker, ts: Long, value: String, amount: Double?, note: String = "") {
        Store.addReading(a, t, ts, value, amount, note)
        track.open = null
        track.draft = ReadingDraft()
        changed()
    }

    private fun editor(t: Tracker) {
        if (t.kind == TrackerKind.TIME) {
            val row = wrap()
            Trackers.timeChoices(System.currentTimeMillis()).forEach { (label, ts) ->
                row.addView(a.chip(label, false) { save(t, ts, "", null) })
            }
            row.addView(a.chip("Set time…", false) {
                val c = Calendar.getInstance()
                TimePickerDialog(a, { _, h, m ->
                    save(t, Trackers.pickedTime(System.currentTimeMillis(), h, m), "", null)
                }, c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), DateFormat.is24HourFormat(a)).show()
            })
            return
        }
        val form = ReadingForm(a, t, track.draft)
        view.addView(form.view)
        val actions = wrap()
        actions.addView(a.chip("Save", true) {
            if (!form.valid()) {
                Toast.makeText(a, if (t.kind == TrackerKind.PICK) "Pick one first" else "Fill it in first", Toast.LENGTH_SHORT).show()
            } else {
                save(t, System.currentTimeMillis(), form.value(), form.amount(), form.note())
            }
        })
        actions.addView(a.chip("Cancel", false) {
            track.open = null
            redraw()
        })
    }
}
