package com.jono.nowwidget

import android.app.Activity
import android.app.AlertDialog
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import com.jono.nowwidget.core.Act
import com.jono.nowwidget.core.Categories
import com.jono.nowwidget.core.FeelingTag
import com.jono.nowwidget.core.Link
import com.jono.nowwidget.core.LinkKind
import com.jono.nowwidget.core.Mood
import com.jono.nowwidget.core.PALETTE
import com.jono.nowwidget.core.Tracker
import com.jono.nowwidget.core.TrackerKind
import com.jono.nowwidget.core.TrackerPreset
import com.jono.nowwidget.core.Trackers

/** Add, edit, reorder and remove activities, links (people, places, contexts), moods or feelings. */
class ManageActivity : Activity() {
    private lateinit var list: LinearLayout
    private lateinit var kindTabs: LinearLayout
    private lateinit var addButton: Button
    private lateinit var hint: TextView
    private val mode: String get() = intent.getStringExtra(EXTRA_MODE) ?: MODE_ACTIVITIES
    private var kind = LinkKind.PERSON

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = dp(20)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad * 2, pad, pad)
        }
        col.addView(TextView(this).apply {
            text = when (mode) {
                MODE_LINKS -> "People, places and contexts"
                MODE_MOODS -> "Moods"
                MODE_TAGS -> "Feelings"
                MODE_TRACKERS -> "Trackers"
                else -> "Activities"
            }
            textSize = 24f
        })
        kindTabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        if (mode == MODE_LINKS) {
            listOf(LinkKind.PERSON to "People", LinkKind.PLACE to "Places", LinkKind.CONTEXT to "Contexts").forEach { (k, label) ->
                kindTabs.addView(Button(this).apply {
                    text = label
                    setOnClickListener {
                        kind = k
                        draw()
                    }
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            }
            col.addView(kindTabs)
        }
        hint = note("")
        col.addView(hint)
        addButton = Button(this).apply {
            setOnClickListener {
                when (mode) {
                    MODE_LINKS -> editLink(null)
                    MODE_MOODS -> editMood(null)
                    MODE_TAGS -> editTag(null)
                    MODE_TRACKERS -> editTracker(null)
                    else -> editAct(null)
                }
            }
        }
        col.addView(addButton)
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(list)
        setContentView(ScrollView(this).apply { addView(col) })
        draw()
    }

    private fun draw() {
        list.removeAllViews()
        when (mode) {
            MODE_LINKS -> {
                val kinds = listOf(LinkKind.PERSON, LinkKind.PLACE, LinkKind.CONTEXT)
                for (i in 0 until kindTabs.childCount) kindTabs.getChildAt(i).alpha = if (kinds[i] == kind) 1f else 0.55f
                hint.text = when (kind) {
                    LinkKind.PLACE -> "Where you are. Pick one in the 📝 box, the timeline, or on the biggest widget and the expanded panel."
                    LinkKind.CONTEXT -> "What a stretch of time is part of, like a trip or an event. It carries on to each new activity until you clear it. Set it in the 📝 box, the expand panel or the timeline."
                    else -> "On larger widgets and the expanded notification, tap someone to mark that you're with them."
                }
                addButton.text = "Add " + kindName(kind)
                // People and places in their ranking (Now use and the vault's mentions); contexts in your order.
                val all = Store.allLinks(this).filter { it.kind == kind && !it.archived }
                val ranked = kind != LinkKind.CONTEXT
                val items = if (ranked) Store.rankLinks(this, all) else all
                val ids = items.map { it.id }
                val sources = Store.linkSources(this)
                val noteCounts = if (ObsidianExport.configured(this)) Store.notesPerLink(this) else emptyMap()
                val vault = ObsidianExport.configured(this)
                val bound = if (vault) Store.boundNotes(this) else emptyMap()
                items.forEachIndexed { i, l ->
                    val sub = listOfNotNull(
                        if (!vault) null
                        else if (bound[l.id] != null) "note \"" + bound[l.id] + "\" (by alias)"
                        else if (l.inVault) "note in your vault"
                        else "no note yet",
                        if (l.fromVault && !l.chip) "not on the widget" else null,
                        if (sources[l.id] == "mentions") "from your daily notes (no note)" else null,
                        noteCounts[l.id]?.takeIf { it > 1 }?.let { "$it notes named " + l.title },
                    ).joinToString(" · ")
                    // Ranked lists have no ▲▼: the order comes from use.
                    list.addView(row(l.badge + " " + l.title, sub, null, if (ranked) 0 else i, if (ranked) listOf(l.id) else ids, "link") { editLink(l) })
                }
            }
            MODE_MOODS -> {
                hint.text = "The faces in the 📝 box, in this order. Level 1 is the best, 5 the worst; several moods can share a level."
                addButton.text = "Add mood"
                val items = Store.allMoods(this).filter { !it.archived }
                val ids = items.map { it.id }
                items.forEachIndexed { i, m ->
                    list.addView(row(moodFace(m) + " " + m.name, "Level ${m.level}", null, i, ids, "mood") { editMood(m) })
                }
            }
            MODE_TAGS -> {
                hint.text = "Words for how you feel. The 📝 box shows the ones you use most first; \"+\" there adds one too."
                addButton.text = "Add feeling"
                val uses = Store.tagUses(this)
                val items = Store.allTags(this).filter { !it.archived }
                val ids = items.map { it.id }
                items.forEachIndexed { i, t ->
                    val n = uses[t.id] ?: 0
                    list.addView(row(t.label, if (n == 0) "" else "Used $n times", null, i, ids, "feeling_tag") { editTag(t) })
                }
            }
            MODE_TRACKERS -> {
                hint.text = "Things to log now and then, from the Track section of the expand panel. Bed and Woke fill in your sleep when you forgot to tap 😴 Sleep; Exercise adds to 🏃 Move. Your order is the panel's."
                addButton.text = "Add tracker"
                val items = Store.allTrackers(this).filter { !it.archived && it.preset != TrackerPreset.CONTACT }
                val ids = items.map { it.id }
                items.forEachIndexed { i, t ->
                    val sub = listOfNotNull(
                        TrackerKind.label(t.kind),
                        t.options.takeIf { t.kind == TrackerKind.PICK && it.isNotEmpty() }?.joinToString(", "),
                        t.unit.takeIf { it.isNotBlank() },
                    ).joinToString(" · ")
                    list.addView(row(t.label, sub, null, i, ids, "tracker") { editTracker(t) })
                }
            }
            else -> {
                hint.text = "Tap one to edit it. Your order sets where its button goes. An activity can count toward others (Bike → Exercise), for their totals in Stats and the (now) notes."
                addButton.text = "Add activity"
                val all = Store.allActs(this)
                val names = all.associate { it.id to it.name }
                val parents = Store.actParents(this)
                val items = all.filter { !it.archived }
                val ids = items.map { it.id }
                items.forEachIndexed { i, a ->
                    val label = a.emoji + " " + a.name + if (a.show) "" else " (no button)"
                    val toward = parents[a.id].orEmpty().mapNotNull { names[it] }.sorted()
                    val sub = listOfNotNull(a.group.ifBlank { null }, if (toward.isEmpty()) null else "→ " + toward.joinToString(", ")).joinToString(" · ")
                    list.addView(row(label, sub, a.color, i, ids, "activity") { editAct(a) })
                }
            }
        }
    }

    private fun row(
        label: String,
        sub: String,
        color: Int?,
        index: Int,
        ids: List<Long>,
        table: String,
        onTap: () -> Unit,
    ): View {
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        if (color != null) {
            r.addView(View(this).apply { background = dot(color, dp(12)) }, LinearLayout.LayoutParams(dp(12), dp(12)).apply {
                marginEnd = dp(10)
            })
        }
        val text = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, dp(10))
            setOnClickListener { onTap() }
            addView(TextView(this@ManageActivity).apply {
                this.text = label
                textSize = 16f
            })
            if (sub.isNotBlank()) {
                addView(TextView(this@ManageActivity).apply {
                    this.text = sub
                    textSize = 12f
                    alpha = 0.7f
                })
            }
        }
        r.addView(text, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        r.addView(moveButton("▲", index > 0) { swap(ids, index, index - 1, table) })
        r.addView(moveButton("▼", index < ids.size - 1) { swap(ids, index, index + 1, table) })
        return r
    }

    private fun moveButton(label: String, enabled: Boolean, onTap: () -> Unit) = Button(this).apply {
        text = label
        minWidth = dp(44)
        minimumWidth = dp(44)
        isEnabled = enabled
        setOnClickListener { onTap() }
    }

    private fun swap(ids: List<Long>, a: Int, b: Int, table: String) {
        val next = ids.toMutableList()
        next[a] = ids[b]
        next[b] = ids[a]
        Store.setOrder(this, table, next)
        changed()
    }

    private fun changed() {
        WidgetRenderer.refresh(this)
        draw()
    }

    private fun dot(color: Int, size: Int) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
        setSize(size, size)
    }

    private fun field(hintText: String, value: String) = EditText(this).apply {
        hint = hintText
        setText(value)
        setSingleLine(true)
    }

    private fun dialogBox() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(8), dp(20), 0)
    }

    private fun editAct(a: Act?) {
        val box = dialogBox()
        val name = field("Name", a?.name ?: "")
        val emoji = field("Emoji", a?.emoji ?: "")
        val group = field("Group (like Work or Play)", a?.group ?: "")
        val show = CheckBox(this).apply {
            text = "Show as a button"
            isChecked = a?.show ?: true
        }
        box.addView(name)
        box.addView(emoji)
        box.addView(group)
        box.addView(show)
        box.addView(note("Off for a name that only gathers others, like Exercise: it still adds up their time, and Doing → Add in the expand panel can put it on an entry."))

        // Counts toward: other activities (several allowed), never one that already counts toward this one.
        val acts = Store.allActs(this)
        val graph = Store.actParents(this)
        val mine = a?.let { graph[it.id] }.orEmpty()
        val byId = acts.associateBy { it.id }
        val choices = Categories.choices(a?.id, acts.filter { !it.archived || it.id in mine }.map { it.id }, graph)
        val toward = ArrayList<Pair<Long, CheckBox>>()
        box.addView(label("Counts toward"))
        box.addView(note("Its time also counts for these. Bike → Exercise and Commute: every ride is both. Only sometimes a commute? Leave Commute off and add it to that ride with Doing → Add."))
        choices.mapNotNull { byId[it] }.forEach { c ->
            val cb = CheckBox(this).apply {
                text = c.emoji + " " + c.name + (if (c.archived) " (removed)" else if (!c.show) " (no button)" else "")
                isChecked = c.id in mine
            }
            box.addView(cb)
            toward.add(c.id to cb)
        }
        if (a != null) {
            val below = Categories.descendants(a.id, graph).mapNotNull { byId[it]?.name }.sorted()
            if (below.isNotEmpty()) box.addView(note("Counted here: " + below.joinToString(", ") + ". These can't be picked above (that would go round in a loop)."))
        }

        var color = a?.color ?: PALETTE[Store.allActs(this).size % PALETTE.size]
        val swatches = ArrayList<Pair<View, Int>>()
        fun mark() = swatches.forEach { (v, c) -> v.alpha = if (c == color) 1f else 0.35f }
        val grid = GridLayout(this).apply {
            columnCount = 6
            setPadding(0, dp(8), 0, dp(8))
        }
        PALETTE.forEach { c ->
            val v = View(this).apply {
                background = dot(c, dp(32))
                setOnClickListener {
                    color = c
                    mark()
                }
            }
            grid.addView(v, GridLayout.LayoutParams().apply {
                width = dp(32)
                height = dp(32)
                setMargins(dp(5), dp(5), dp(5), dp(5))
            })
            swatches.add(v to c)
        }
        mark()
        box.addView(grid)

        val b = AlertDialog.Builder(this)
            .setView(ScrollView(this).apply { addView(box) })
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                val n = name.text.toString().trim()
                if (n.isNotEmpty()) {
                    val e = Fmt.firstGrapheme(emoji.text.toString()).ifBlank { n.take(1).uppercase() }
                    val id = Store.saveAct(this, a?.id, n, e, color, group.text.toString().trim(), show.isChecked)
                    val wanted = toward.filter { it.second.isChecked }.map { it.first }
                    val saved = Store.setParents(this, id, wanted)
                    if (saved.size < wanted.size) Toast.makeText(this, "Left out what would go round in a loop", Toast.LENGTH_SHORT).show()
                    changed()
                }
            }
        if (a != null) {
            b.setNeutralButton("Remove") { _, _ ->
                Store.archive(this, "activity", a.id)
                changed()
            }
        }
        b.show()
    }

    private fun editLink(l: Link?) {
        val box = dialogBox()
        val name = field("Name (as in your notes)", l?.title ?: "")
        val emoji = field("Emoji (optional)", l?.emoji ?: "")
        box.addView(name)
        box.addView(emoji)
        val kinds = LinkKind.ALL
        val kindSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@ManageActivity,
                android.R.layout.simple_spinner_dropdown_item,
                listOf("Person", "Place", "Context"),
            )
            setSelection(kinds.indexOf(l?.kind ?: kind).coerceAtLeast(0))
        }
        box.addView(kindSpinner)
        if (l == null) {
            // A new one: matches from the vault come up as you type; choosing one fills in its title and kind.
            val rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            box.addView(rows)
            LinkSuggester(this, name, rows, kinds.toSet(), 5) { id ->
                Store.allLinks(this).firstOrNull { it.id == id }?.let { found ->
                    name.setText(found.title)
                    name.setSelection(found.title.length)
                    kindSpinner.setSelection(kinds.indexOf(found.kind).coerceAtLeast(0))
                }
            }
        }
        // A link the vault made stays off the widget until you use it; this keeps it there.
        val pinned = CheckBox(this).apply {
            text = "Always show on the widget and in the 📝 box"
            isChecked = l?.pinned ?: true
        }
        if (l != null && l.fromVault) box.addView(pinned)

        val b = AlertDialog.Builder(this)
            .setView(box)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                val n = name.text.toString().trim()
                if (n.isNotEmpty()) {
                    val k = kinds.getOrElse(kindSpinner.selectedItemPosition) { kind }
                    val e = Fmt.firstGrapheme(emoji.text.toString())
                    if (l == null) {
                        Store.addLink(this, n, k, e)
                    } else {
                        Store.saveLink(this, l.id, n, k, e, if (l.fromVault) pinned.isChecked else null)
                    }
                    changed()
                }
            }
        if (l != null) {
            b.setNeutralButton("Remove") { _, _ ->
                Store.archive(this, "link", l.id)
                changed()
            }
        }
        b.show()
    }

    private fun editMood(m: Mood?) {
        val box = dialogBox()
        val name = field("Name", m?.name ?: "")
        val emoji = field("Face (emoji)", m?.emoji ?: "")
        box.addView(name)
        box.addView(emoji)
        box.addView(label("Level"))
        val levels = listOf("1 · best", "2", "3", "4", "5 · worst")
        val levelSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@ManageActivity, android.R.layout.simple_spinner_dropdown_item, levels)
            setSelection(((m?.level ?: 3) - 1).coerceIn(0, 4))
        }
        box.addView(levelSpinner)

        val b = AlertDialog.Builder(this)
            .setView(box)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                val n = name.text.toString().trim()
                if (n.isNotEmpty()) {
                    Store.saveMood(this, m?.id, n, Fmt.firstGrapheme(emoji.text.toString()), levelSpinner.selectedItemPosition + 1)
                    changed()
                }
            }
        if (m != null) {
            b.setNeutralButton("Remove") { _, _ ->
                Store.archive(this, "mood", m.id)
                changed()
            }
        }
        b.show()
    }

    private fun editTag(t: FeelingTag?) {
        val box = dialogBox()
        val name = field("Name", t?.name ?: "")
        val emoji = field("Emoji (optional)", t?.emoji ?: "")
        box.addView(name)
        box.addView(emoji)

        val b = AlertDialog.Builder(this)
            .setView(box)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                val n = name.text.toString().trim()
                if (n.isNotEmpty()) {
                    Store.saveTag(this, t?.id, n, Fmt.firstGrapheme(emoji.text.toString()))
                    changed()
                }
            }
        if (t != null) {
            b.setNeutralButton("Remove") { _, _ ->
                Store.archive(this, "feeling_tag", t.id)
                changed()
            }
        }
        b.show()
    }

    private fun editTracker(t: Tracker?) {
        val box = dialogBox()
        val name = field("Name", t?.name ?: "")
        val emoji = field("Emoji (optional)", t?.emoji ?: "")
        box.addView(name)
        box.addView(emoji)
        box.addView(label("Kind"))
        val kinds = TrackerKind.ALL
        val kindSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(this@ManageActivity, android.R.layout.simple_spinner_dropdown_item, kinds.map { TrackerKind.label(it) })
            setSelection(kinds.indexOf(t?.kind ?: TrackerKind.TOGGLE).coerceAtLeast(0))
        }
        box.addView(kindSpinner)
        // Once it has readings, its kind and unit stay as they are: the readings were made for them.
        val readings = if (t != null) Store.readingCount(this, t.id) else 0
        val locked = readings > 0
        val optionsLabel = label("Choices, one per line (start with an emoji to show it)")
        val options = EditText(this).apply {
            hint = "🚶 Walk\n🏃 Run"
            setText(Trackers.optionsText(t?.options ?: emptyList()))
            minLines = 3
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        val unitLabel = label("")
        val unit = field("Unit, like kg or min", t?.unit ?: "")
        if (locked) {
            kindSpinner.isEnabled = false
            unit.isEnabled = false
            box.addView(note("Kind and unit are fixed: it has $readings reading" + (if (readings == 1) "" else "s") + ". Add a new tracker for a different kind."))
        }
        box.addView(optionsLabel)
        box.addView(options)
        box.addView(unitLabel)
        box.addView(unit)
        fun showFor(kind: String) {
            val pick = kind == TrackerKind.PICK
            optionsLabel.visibility = if (pick) View.VISIBLE else View.GONE
            options.visibility = if (pick) View.VISIBLE else View.GONE
            val hasUnit = pick || kind == TrackerKind.NUMBER
            unitLabel.text = if (pick) "Amount unit (optional; with one, each choice can have an amount, like 30 min)" else "Unit (optional)"
            unitLabel.visibility = if (hasUnit) View.VISIBLE else View.GONE
            unit.visibility = if (hasUnit) View.VISIBLE else View.GONE
        }
        showFor(t?.kind ?: TrackerKind.TOGGLE)
        kindSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                showFor(kinds.getOrElse(position) { TrackerKind.TOGGLE })
            }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
        }
        if (t?.preset != null) box.addView(note(when (t.preset) {
            TrackerPreset.BED, TrackerPreset.WOKE -> "Built in: it fills in your sleep line when there's no 😴 Sleep entry, or corrects one. Renaming it is fine."
            TrackerPreset.EXERCISE -> "Built in: it counts as exercise, with 🏃 Move. Renaming it is fine."
            TrackerPreset.WATER -> "Built in: one tap on the panel adds 1 (hold it for another amount); the (now) note counts the day's total. Renaming it is fine."
            TrackerPreset.CAFFEINE -> "Built in: the (now) note counts the day's drinks (a drink with cups counts that many). Renaming it is fine."
            TrackerPreset.MEDS -> "Built in: a tap logs it as taken (hold it to add a note); the (now) note shows ✓ on days you logged it. Renaming it is fine."
            TrackerPreset.WEIGHT -> "Built in: the (now) note shows the day's last reading. Renaming it is fine."
            else -> "Built in. Renaming it is fine."
        }))

        val b = AlertDialog.Builder(this)
            .setView(ScrollView(this).apply { addView(box) })
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                val n = name.text.toString().trim()
                if (n.isNotEmpty()) {
                    val k = if (locked && t != null) t.kind else kinds.getOrElse(kindSpinner.selectedItemPosition) { TrackerKind.TOGGLE }
                    val opts = if (k == TrackerKind.PICK) Trackers.parseOptions(options.text.toString()) else emptyList()
                    val u = if (locked && t != null) t.unit else if (k == TrackerKind.PICK || k == TrackerKind.NUMBER) unit.text.toString().trim() else ""
                    Store.saveTracker(this, t?.id, n, Fmt.firstGrapheme(emoji.text.toString()), k, opts, u)
                    changed()
                }
            }
        if (t != null) {
            b.setNeutralButton("Remove") { _, _ ->
                // Its readings stay in the log, under its name.
                Store.archive(this, "tracker", t.id)
                changed()
            }
        }
        b.show()
    }

    companion object {
        const val MODE_TRACKERS = "trackers"
        const val EXTRA_MODE = "mode"
        const val MODE_ACTIVITIES = "activities"
        const val MODE_LINKS = "links"
        const val MODE_MOODS = "moods"
        const val MODE_TAGS = "tags"
    }
}
