package com.jono.nowwidget

import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.os.Bundle
import android.text.format.DateFormat
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import com.jono.nowwidget.core.EntryNote
import com.jono.nowwidget.core.Events
import com.jono.nowwidget.core.AreaSpan
import com.jono.nowwidget.core.PlannedEvent
import com.jono.nowwidget.core.PlannedVsActual
import com.jono.nowwidget.core.DiaryDay
import com.jono.nowwidget.core.Entry
import com.jono.nowwidget.core.FeelingTag
import com.jono.nowwidget.core.FreeWrite
import com.jono.nowwidget.core.LinkKind
import com.jono.nowwidget.core.Moment
import com.jono.nowwidget.core.Mood
import com.jono.nowwidget.core.Span
import com.jono.nowwidget.core.Together
import com.jono.nowwidget.core.MomentKind
import com.jono.nowwidget.core.Sleep
import com.jono.nowwidget.core.Tracker
import com.jono.nowwidget.core.Trackers
import java.util.Calendar
import java.util.TimeZone

/**
 * One diary day (4am to 4am) at a time: what happened, with notes and feelings under the
 * activity they were noted on, and everything editable.
 */
class TimelineActivity : Activity() {
    private lateinit var dayLabel: TextView
    private lateinit var ribbon: RibbonView
    private lateinit var list: LinearLayout
    private lateinit var sleepLine: TextView
    private lateinit var plannedButton: Button
    private lateinit var plannedRibbon: RibbonView
    private lateinit var plannedBox: LinearLayout
    private var day = Fmt.today()
    private var plannedOn = false
    /** Which load is the latest, so an old one finishing late draws nothing. */
    private var plannedLoad = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = dp(20)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad * 2, pad, pad)
        }

        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        nav.addView(Button(this).apply {
            text = "◀"
            setOnClickListener { go(-1) }
        })
        // Tap the date to jump to any day.
        dayLabel = TextView(this).apply {
            textSize = 18f
            gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, dp(10))
            setOnClickListener { pickDay() }
        }
        nav.addView(dayLabel, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        nav.addView(Button(this).apply {
            text = "▶"
            setOnClickListener { go(1) }
        })
        col.addView(nav)

        val jumps = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        jumps.addView(Button(this).apply {
            text = "First"
            setOnClickListener { Store.firstAndLast(this@TimelineActivity)?.let { jump(it.first) } }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        jumps.addView(Button(this).apply {
            text = "Pick a day"
            setOnClickListener { pickDay() }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        jumps.addView(Button(this).apply {
            text = "Today"
            setOnClickListener { jump(System.currentTimeMillis()) }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        col.addView(jumps)

        plannedButton = Button(this).apply {
            setOnClickListener {
                if (!CalendarAccess.granted(this@TimelineActivity)) {
                    Toast.makeText(this@TimelineActivity, "Turn on calendar access in Settings → Calendar first", Toast.LENGTH_LONG).show()
                    return@setOnClickListener
                }
                plannedOn = !plannedOn
                draw()
            }
        }
        col.addView(plannedButton)
        plannedRibbon = RibbonView(this)
        col.addView(
            plannedRibbon,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(10)).apply { topMargin = dp(8) },
        )
        plannedBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(plannedBox)

        ribbon = RibbonView(this)
        col.addView(
            ribbon,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(18)).apply {
                topMargin = dp(8)
                bottomMargin = dp(8)
            },
        )
        sleepLine = note("")
        col.addView(sleepLine)
        col.addView(Button(this).apply {
            text = "Add something I forgot"
            setOnClickListener { edit(null) }
        })
        // Something that happened at a moment, whatever was on: today at now, another day at noon.
        col.addView(Button(this).apply {
            text = "Add an event"
            setOnClickListener {
                val today = day == Fmt.today()
                startActivity(if (today) EventActivity.add(this@TimelineActivity) else EventActivity.add(this@TimelineActivity, DiaryDay.at(day, 12, 0)))
            }
        })
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(list)
        setContentView(ScrollView(this).apply { addView(col) })

        val asked = intent.getLongExtra(EXTRA_DAY, -1L)
        if (asked >= 0L) day = DiaryDay.start(minOf(asked, System.currentTimeMillis()))
        if (savedInstanceState == null) editFirst = intent.getLongExtra(EXTRA_ENTRY, -1L)
    }

    /** The entry to open for editing as soon as the day shows (from the day panel); -1 for none. */
    private var editFirst = -1L

    /** Opens the diary day containing [ms]. */
    private fun jump(ms: Long) {
        day = DiaryDay.start(minOf(ms, System.currentTimeMillis()))
        draw()
    }

    private fun pickDay() {
        val c = Calendar.getInstance()
        c.timeInMillis = day
        val d = DatePickerDialog(
            this,
            { _, y, m, dom ->
                val pick = Calendar.getInstance()
                pick.clear()
                pick.set(y, m, dom, 12, 0, 0)
                jump(pick.timeInMillis)
            },
            c.get(Calendar.YEAR),
            c.get(Calendar.MONTH),
            c.get(Calendar.DAY_OF_MONTH),
        )
        d.datePicker.maxDate = System.currentTimeMillis()
        d.show()
    }

    override fun onResume() {
        super.onResume()
        draw()
        val first = editFirst
        editFirst = -1L
        if (first > 0L) Store.spans(this, day, DiaryDay.add(day, 1)).firstOrNull { it.entry.id == first }?.let { edit(it.entry) }
    }

    private fun go(delta: Int) {
        val next = DiaryDay.add(day, delta)
        if (next <= System.currentTimeMillis()) {
            day = next
            draw()
        }
    }

    /** Newest first: each span with its moments under it, and moments on their own at their time. */
    private fun draw() {
        val end = DiaryDay.add(day, 1)
        val spans = Store.spans(this, day, end)
        val moments = Store.moments(this, day, end)
        val acts = Store.allActs(this).associateBy { it.id }
        val links = Store.allLinks(this).associateBy { it.id }
        val moods = Store.allMoods(this).associateBy { it.id }
        val tags = Store.allTags(this).associateBy { it.id }
        trackers = Store.allTrackers(this).associateBy { it.id }
        eventActs = acts
        eventLinks = links
        dayLabel.text = Fmt.day(day)
        val health = Store.dayHealth(this, day, 1).firstOrNull()
        val healthParts = listOfNotNull(
            health?.sleep?.let { Sleep.text(it, TimeZone.getDefault()) },
            health?.takeIf { it.exercised }?.let { "🏃 exercise " + Fmt.dur(it.exerciseMs) },
        )
        sleepLine.text = healthParts.joinToString("   ")
        sleepLine.visibility = if (healthParts.isEmpty()) View.GONE else View.VISIBLE
        ribbon.set(spans, acts.mapValues { it.value.color }, day, end)
        drawPlanned(spans, acts)

        val shown = spans.map { it.entry.id }.toSet()
        val byEntry = moments.filter { it.entryId != null && it.entryId in shown }.groupBy { it.entryId }
        val loose = moments.filter { it.entryId == null || it.entryId !in shown }

        // Spans and loose moments, merged newest first by time.
        val items = spans.map { it.from to (it as Any) } + loose.map { it.ts to (it as Any) }
        list.removeAllViews()
        if (items.isEmpty()) list.addView(note("Nothing logged this day."))
        items.sortedByDescending { it.first }.forEach { (_, item) ->
            when (item) {
                is Span -> {
                    list.addView(spanRow(item, acts, links))
                    byEntry[item.entry.id].orEmpty().reversed().forEach { m ->
                        list.addView(momentRow(m, moods, tags, indent = true))
                    }
                }
                is Moment -> list.addView(momentRow(item, moods, tags, indent = false))
            }
        }
    }

    /**
     * Planned vs actual: the day's planned events from your area calendars (read in the background)
     * on a thin ribbon above the actual one, per-area totals and the match figure.
     */
    private fun drawPlanned(spans: List<Span>, acts: Map<Long, com.jono.nowwidget.core.Act>) {
        plannedButton.text = if (plannedOn) "Planned: on" else "Planned: off"
        plannedBox.removeAllViews()
        val load = ++plannedLoad
        if (!plannedOn) {
            plannedRibbon.visibility = View.GONE
            return
        }
        plannedRibbon.visibility = View.VISIBLE
        plannedRibbon.set(emptyList(), emptyMap(), day, DiaryDay.add(day, 1))
        plannedBox.addView(note("Reading your calendars…"))
        val from = day
        val to = DiaryDay.add(day, 1)
        val app = applicationContext
        Thread {
            val result = try {
                val setup = CalSetup(app)
                Triple(setup, CalendarAccess.planned(app, setup.areaCalendars, from, to), "")
            } catch (e: Exception) {
                Triple(null, emptyList(), e.message ?: e.javaClass.simpleName)
            }
            runOnUiThread {
                if (load == plannedLoad && !isFinishing) showPlanned(result.first, result.second, result.third, spans, acts, from, to)
            }
        }.start()
    }

    private fun showPlanned(
        setup: CalSetup?,
        planned: List<PlannedEvent>,
        error: String,
        spans: List<Span>,
        acts: Map<Long, com.jono.nowwidget.core.Act>,
        from: Long,
        to: Long,
    ) {
        plannedBox.removeAllViews()
        if (setup == null) {
            plannedBox.addView(note("Couldn't read your calendars: $error"))
            return
        }
        if (setup.areaCalendars.isEmpty()) {
            plannedBox.addView(note("Map your activity groups to your calendars first (Settings → Calendar → Areas)."))
            return
        }
        val colorOf = { id: Long? -> id?.let { setup.calendars[it]?.color } ?: 0xFF9A9A9A.toInt() }
        // The ribbon: fake entries, one per planned event, colored by its calendar.
        plannedRibbon.set(
            planned.mapIndexed { i, p -> Span(Entry(i.toLong(), i.toLong(), p.from), maxOf(p.from, from), minOf(p.to, to)) },
            planned.mapIndexed { i, p -> i.toLong() to colorOf(p.calendarId) }.toMap(),
            from, to,
        )
        val actual = spans.map { s ->
            val g = acts[s.entry.activityId]?.group ?: ""
            AreaSpan(setup.areaOf(g), s.from, s.to)
        }
        // Today counts only up to now: what's still planned later hasn't been missed yet.
        val now = System.currentTimeMillis()
        val upTo = minOf(to, now)
        val c = PlannedVsActual.compare(planned, actual, from, upTo)
        val match = c.match
        plannedBox.addView(TextView(this).apply {
            text = if (match == null) (if (planned.isEmpty()) "Nothing planned in your area calendars." else "Nothing planned before now.") else
                (if (upTo < to) "So far: planned " else "Planned ") + Fmt.dur(c.plannedMs) + " · as planned " + Fmt.dur(c.matchedMs) +
                    " (" + Math.round(match * 100) + "%)"
            textSize = 15f
            setPadding(0, dp(6), 0, dp(4))
        })
        c.areas.forEach { t ->
            val name = t.area?.let { setup.calendars[it]?.label } ?: "No area"
            plannedBox.addView(TextView(this).apply {
                text = "● " + name + "   planned " + Fmt.dur(t.plannedMs) + " · did " + Fmt.dur(t.actualMs)
                textSize = 13f
                setTextColor(colorOf(t.area))
                setPadding(0, dp(2), 0, dp(2))
            })
        }
        planned.forEach { p ->
            plannedBox.addView(TextView(this).apply {
                text = Fmt.time(this@TimelineActivity, p.from) + "–" + Fmt.time(this@TimelineActivity, p.to) + "  " + p.title +
                    " · " + (setup.calendars[p.calendarId]?.label ?: "")
                textSize = 13f
                alpha = 0.7f
                setPadding(0, dp(2), 0, dp(2))
            })
        }
    }

    private fun spanRow(
        s: Span,
        acts: Map<Long, com.jono.nowwidget.core.Act>,
        links: Map<Long, com.jono.nowwidget.core.Link>,
    ): LinearLayout {
        val a = acts[s.entry.activityId]
        val linked = s.entry.links.mapNotNull { links[it] }
        val who = linked.filter { it.kind == LinkKind.PERSON }.joinToString(", ") { it.title }
        val where = linked.filter { it.kind == LinkKind.PLACE }.joinToString(", ") { "at " + it.title }
        val context = s.entry.contextId?.let { links[it]?.title }?.let { "in $it" } ?: ""
        val details = listOf(
            // A free-written title's category, first.
            if (s.entry.title != null) a?.name ?: "" else "",
            Fmt.time(this, s.from) + "–" + Fmt.time(this, s.to),
            Fmt.dur(s.ms),
            who,
            where,
            context,
        ).filter { it.isNotBlank() }.joinToString(" · ")
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, dp(4))
            setOnClickListener { edit(s.entry) }
            addView(TextView(this@TimelineActivity).apply {
                text = if (a != null) Together.label(FreeWrite.name(s.entry.title, a), a.emoji, Together.acts(s.entry).drop(1).mapNotNull { acts[it] }, emoji = true)
                    else FreeWrite.name(s.entry.title, null)
                textSize = 16f
            })
            addView(TextView(this@TimelineActivity).apply {
                text = details
                textSize = 13f
                alpha = 0.7f
            })
        }
    }

    private var trackers: Map<Long, Tracker> = emptyMap()
    private var eventActs: Map<Long, com.jono.nowwidget.core.Act> = emptyMap()
    private var eventLinks: Map<Long, com.jono.nowwidget.core.Link> = emptyMap()

    private fun momentRow(m: Moment, moods: Map<Long, Mood>, tags: Map<Long, FeelingTag>, indent: Boolean): TextView {
        if (m.kind == MomentKind.TRACKER) {
            return TextView(this).apply {
                text = Fmt.time(this@TimelineActivity, m.ts) + " " + Trackers.label(m.trackerId?.let { trackers[it] }, m.value, m.amount)
                textSize = 14f
                maxLines = 2
                setPadding(if (indent) dp(20) else 0, dp(4), 0, dp(4))
                setOnClickListener { editReading(m) }
            }
        }
        if (m.isEvent) {
            val what = Events.label(m.actId?.let { eventActs[it] }, m.linkIds.mapNotNull { eventLinks[it]?.title })
            return TextView(this).apply {
                text = listOf(Fmt.time(this@TimelineActivity, m.ts) + " " + what, m.text).filter { it.isNotBlank() }.joinToString(" — ")
                textSize = 14f
                maxLines = 6
                setPadding(if (indent) dp(20) else 0, dp(4), 0, dp(4))
                setOnClickListener { startActivity(EventActivity.edit(this@TimelineActivity, m.id)) }
            }
        }
        val parts = listOf(
            Fmt.time(this, m.ts),
            moodFace(m.moodId?.let { moods[it] }),
            m.tags.mapNotNull { tags[it]?.name }.joinToString(", "),
        ).filter { it.isNotBlank() }.joinToString(" ")
        val body = listOf(m.title, m.text).filter { it.isNotBlank() }.joinToString(" — ")
        return TextView(this).apply {
            text = if (body.isBlank()) parts else "$parts  $body"
            textSize = 14f
            maxLines = 6
            setPadding(if (indent) dp(20) else 0, dp(4), 0, dp(4))
            setOnClickListener { editMoment(m) }
        }
    }

    /** A time picked on this diary day: hours before 4am belong to its night. */
    private fun pickTime(start: Long, onPicked: (Long) -> Unit) {
        val c = Calendar.getInstance()
        c.timeInMillis = start
        TimePickerDialog(
            this,
            { _, h, m -> onPicked(minOf(DiaryDay.at(day, h, m), System.currentTimeMillis())) },
            c.get(Calendar.HOUR_OF_DAY),
            c.get(Calendar.MINUTE),
            DateFormat.is24HourFormat(this),
        ).show()
    }

    private fun edit(entry: Entry?) {
        val isToday = day == Fmt.today()
        val acts = Store.allActs(this).filter { !it.archived || it.id == entry?.activityId }
        val allLinks = Store.allLinks(this)
        // Links you made, pinned or have used are listed; any other one (a vault note) is found by typing.
        fun pickable(kind: String) = allLinks.filter {
            it.kind == kind && ((!it.archived && it.chip) || (entry != null && it.id in entry.links))
        }
        val people = pickable(LinkKind.PERSON)
        val places = pickable(LinkKind.PLACE)
        val contexts = allLinks.filter {
            it.kind == LinkKind.CONTEXT && ((!it.archived && it.chip) || it.id == entry?.contextId)
        }
        if (acts.isEmpty()) return

        var start = entry?.start ?: if (isToday) System.currentTimeMillis() - 30 * 60_000L else day + 8 * 3_600_000L

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        val spinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@TimelineActivity,
                android.R.layout.simple_spinner_dropdown_item,
                acts.map { it.emoji + " " + it.name },
            )
            val at = acts.indexOfFirst { it.id == entry?.activityId }
            if (at >= 0) setSelection(at)
        }
        box.addView(spinner)

        // Which game, which movie, or his own words for it, with the activity above as its category. Clear it
        // to make this a plain entry of that activity again.
        val titleLabel = label("Which one?")
        box.addView(titleLabel)
        val titleField = EditText(this).apply {
            hint = "Its name, or your own words (optional)"
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setText(entry?.title ?: "")
        }
        box.addView(titleField)
        val titlePicks = WrapLayout(this)
        box.addView(titlePicks)
        val usedTitles = Store.titleUses(this)
        fun showTitles(act: com.jono.nowwidget.core.Act) {
            titleLabel.text = FreeWrite.ask(act.name)
            titlePicks.removeAllViews()
            FreeWrite.specifics(usedTitles, act.id, 6).forEach { t ->
                titlePicks.addView(chip(t, false) { titleField.setText(t) })
            }
        }
        spinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: android.widget.AdapterView<*>?, v: android.view.View?, at: Int, id: Long) {
                acts.getOrNull(at)?.let { showTitles(it) }
            }
            override fun onNothingSelected(p: android.widget.AdapterView<*>?) {}
        }
        acts.getOrNull(spinner.selectedItemPosition)?.let { showTitles(it) }

        // "Eat + Family": other activities at the same time. Each counts the whole time in the stats.
        box.addView(label("Also doing"))
        val alsoChecks = ArrayList<Pair<Long, CheckBox>>()
        val alsoBox = WrapLayout(this)
        acts.filter { !it.archived || (entry != null && it.id in entry.extras) }.forEach { a ->
            val cb = CheckBox(this).apply {
                text = a.emoji + " " + a.name
                isChecked = entry != null && a.id in entry.extras
            }
            alsoChecks.add(a.id to cb)
            alsoBox.addView(cb)
        }
        box.addView(alsoBox)
        val oldTitle = entry?.title
        var shown: AlertDialog? = null
        if (oldTitle != null && Store.titleCount(this, oldTitle) >= FreeWrite.MAKE_ACTIVITY_AT) {
            box.addView(Button(this).apply {
                text = "Make \"$oldTitle\" an activity"
                setOnClickListener {
                    val like = acts.firstOrNull { it.id == entry.activityId }
                    Store.makeActivity(this@TimelineActivity, oldTitle, like)
                    // The box shows the old title and category: close it, so Save can't put them back.
                    shown?.dismiss()
                    Toast.makeText(this@TimelineActivity, "\"$oldTitle\" is an activity now, with a button", Toast.LENGTH_SHORT).show()
                    changed()
                }
            })
        }

        val timeButton = Button(this).apply { text = "Started " + Fmt.time(this@TimelineActivity, start) }
        timeButton.setOnClickListener {
            pickTime(start) { t ->
                start = t
                timeButton.text = "Started " + Fmt.time(this, start)
            }
        }
        box.addView(timeButton)

        val checks = ArrayList<Pair<Long, CheckBox>>()
        fun addChecks(title: String, items: List<com.jono.nowwidget.core.Link>, kind: String) {
            box.addView(label(title))
            val holder = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            box.addView(holder)
            fun addOne(l: com.jono.nowwidget.core.Link, on: Boolean) {
                val cb = CheckBox(this).apply {
                    text = l.badge + " " + l.title
                    isChecked = on
                }
                holder.addView(cb)
                checks.add(l.id to cb)
            }
            items.forEach { addOne(it, entry != null && it.id in entry.links) }
            box.addView(Button(this).apply {
                text = "Find a " + kindName(kind) + "…"
                setOnClickListener {
                    this@TimelineActivity.pickLink("Find or add a " + kindName(kind), setOf(kind), kind) { id ->
                        val have = checks.firstOrNull { it.first == id }
                        if (have != null) {
                            have.second.isChecked = true
                        } else {
                            Store.allLinks(this@TimelineActivity).firstOrNull { it.id == id }?.let { addOne(it, true) }
                        }
                    }
                }
            })
        }
        addChecks("With", people, LinkKind.PERSON)
        addChecks("Where", places, LinkKind.PLACE)

        val contextItems = ArrayList(contexts)
        val contextSpinner = Spinner(this)
        fun showContexts(selectId: Long?) {
            contextSpinner.adapter = ArrayAdapter(
                this,
                android.R.layout.simple_spinner_dropdown_item,
                listOf("None") + contextItems.map { it.label },
            )
            contextSpinner.setSelection(contextItems.indexOfFirst { it.id == selectId } + 1)
        }
        box.addView(label("Context"))
        showContexts(entry?.contextId)
        box.addView(contextSpinner)
        box.addView(Button(this).apply {
            text = "Find a context…"
            setOnClickListener {
                this@TimelineActivity.pickLink("Find or add a context", pickKinds(LinkKind.CONTEXT), LinkKind.CONTEXT) { id ->
                    if (contextItems.none { it.id == id }) {
                        Store.allLinks(this@TimelineActivity).firstOrNull { it.id == id }?.let { contextItems.add(it) }
                    }
                    showContexts(id)
                }
            }
        })

        val b = AlertDialog.Builder(this)
            .setView(ScrollView(this).apply { addView(box) })
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                val act = acts[spinner.selectedItemPosition].id
                val chosen = checks.filter { it.second.isChecked }.map { it.first }.toSet()
                val ctxId = contextItems.getOrNull(contextSpinner.selectedItemPosition - 1)?.id
                val title = FreeWrite.clean(titleField.text.toString())
                val also = alsoChecks.filter { it.second.isChecked }.map { it.first }.toSet() - act
                if (entry == null) {
                    Store.addEntry(this, act, start, chosen, ctxId, title, also)
                } else {
                    Store.updateEntry(this, entry.id, act, start, chosen, ctxId, title, also)
                }
                changed()
            }
        if (entry != null) {
            b.setNeutralButton("Delete") { _, _ ->
                Store.deleteEntry(this, entry.id)
                changed()
            }
        }
        shown = b.show()
    }

    private fun editMoment(m: Moment) {
        var ts = m.ts
        val timeButton = Button(this).apply { text = "At " + Fmt.time(this@TimelineActivity, ts) }
        timeButton.setOnClickListener {
            pickTime(ts) { t ->
                ts = t
                timeButton.text = "At " + Fmt.time(this, ts)
            }
        }
        val form = CheckInForm(this, m)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(timeButton)
            addView(form.view)
        }
        AlertDialog.Builder(this)
            .setView(ScrollView(this).apply { addView(box) })
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                if (form.hasContent() || m.title.isNotBlank()) {
                    Store.updateMoment(this, m, ts, form.text.text.toString().trim(), form.moodId, form.tags)
                    changed()
                } else if (EntryNote.guarded(m.kind, m.text, m.trackerId != null)) {
                    // A note or feeling with words, emptied: only gone after he says so.
                    AlertDialog.Builder(this)
                        .setMessage(if (m.kind == MomentKind.NOTE) "Delete this note?" else "Delete this check-in?")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Delete") { _, _ ->
                            Store.deleteMoment(this, m.id, confirmedNote = true)
                            changed()
                        }
                        .show()
                } else {
                    Store.deleteMoment(this, m.id, confirmedNote = false)
                    changed()
                }
            }
            .setNeutralButton("Delete") { _, _ ->
                AlertDialog.Builder(this)
                    .setMessage("Delete this?")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Delete") { _, _ ->
                        Store.deleteMoment(this, m.id, confirmedNote = true)
                        changed()
                    }
                    .show()
            }
            .show()
    }

    /** A tracker reading: its time, and what it was (choice, amount, words); Save or Delete. */
    private fun editReading(m: Moment) {
        val t = m.trackerId?.let { trackers[it] }
        var ts = m.ts
        val timeButton = Button(this).apply { text = "At " + Fmt.time(this@TimelineActivity, ts) }
        timeButton.setOnClickListener {
            pickTime(ts) { picked ->
                ts = picked
                timeButton.text = "At " + Fmt.time(this, ts)
            }
        }
        val draft = ReadingDraft(m.value, m.amount?.let { Trackers.number(it) } ?: "", m.text)
        val form = t?.let { ReadingForm(this, it, draft) }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(TextView(this@TimelineActivity).apply {
                text = Trackers.label(t, m.value, m.amount)
                textSize = 16f
            })
            addView(timeButton)
            if (form != null) addView(form.view)
        }
        AlertDialog.Builder(this)
            .setView(ScrollView(this).apply { addView(box) })
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                if (form != null && !form.valid()) {
                    Toast.makeText(this, "Not saved: it needs a choice or a value", Toast.LENGTH_SHORT).show()
                } else {
                    Store.updateReading(
                        this, m, t, ts, form?.value() ?: m.value, if (form != null) form.amount() else m.amount,
                        note = if (t != null && Trackers.hasNote(t)) form?.note() else null,
                    )
                    changed()
                }
            }
            .setNeutralButton("Delete") { _, _ ->
                AlertDialog.Builder(this)
                    .setMessage("Delete this?")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Delete") { _, _ ->
                        Store.deleteMoment(this, m.id, confirmedNote = true)
                        changed()
                    }
                    .show()
            }
            .show()
    }

    private fun changed() {
        WidgetRenderer.refresh(this)
        draw()
    }

    companion object {
        /** Open on the diary day containing this time (ms). */
        const val EXTRA_DAY = "day"
        /** Open this entry (its id) for editing. */
        const val EXTRA_ENTRY = "entry"
    }
}
