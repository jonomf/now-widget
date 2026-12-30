package com.jono.nowwidget

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.text.format.DateFormat
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.jono.nowwidget.core.Cell
import com.jono.nowwidget.core.DiaryDay
import com.jono.nowwidget.core.Garden
import java.util.Date
import kotlin.math.max

/**
 * The people garden, full screen (docs/GARDEN.md). Opens on a card per person (the widget's cells,
 * with words); "Garden" shows the plants themselves. Tap someone to text, call, hang out, plan a hang,
 * rest them or change their rhythms. "Add people" lists the people you've linked in Now.
 */
class GardenActivity : Activity() {
    private enum class Mode { CARDS, PLANTS, ADD }

    private var mode = Mode.CARDS
    private var selected: Long? = null
    /** The last touch, for Undo: (moment id, words, when). */
    private var last: Triple<Long, String, Long>? = null
    private var openPart: String? = null
    private var people: List<GardenData.Person> = emptyList()
    private var search = ""

    private lateinit var summary: TextView
    private lateinit var modeBtn: TextView
    private lateinit var body: LinearLayout
    private lateinit var actions: LinearLayout
    private lateinit var scroll: ScrollView
    private val redraw: () -> Unit = { runOnUiThread { render() } }

    private val d: Float get() = resources.displayMetrics.density
    private fun px(v: Int) = (v * d).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = GardenArt.BG
        window.navigationBarColor = GardenArt.BG
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(GardenArt.BG)
            setPadding(px(16), px(12), px(16), px(8))
            fitsSystemWindows = true
        }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(TextView(this).apply {
            text = "People garden"
            textSize = 26f
            typeface = Typeface.create(Typeface.SERIF, Typeface.NORMAL)
            setTextColor(GardenArt.LIGHT)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        modeBtn = button("Garden") {
            mode = if (mode == Mode.CARDS) Mode.PLANTS else Mode.CARDS
            render()
        }
        top.addView(modeBtn)
        top.addView(button("Close") { finish() }, margin(start = 6))
        root.addView(top)
        summary = TextView(this).apply { textSize = 15f; setTextColor(GardenArt.LIGHT); alpha = 0.85f; setPadding(0, px(2), 0, px(8)) }
        root.addView(summary)
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll = ScrollView(this).apply { addView(body); isFillViewport = true }
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        actions = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, px(8), 0, 0) }
        root.addView(actions)
        setContentView(root)
        if (savedInstanceState == null) show(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        show(intent) // onResume draws it
    }

    /** Someone tapped on Flick's garden bar: their card, with what you can do. */
    private fun show(i: Intent?) {
        val id = i?.getLongExtra(EXTRA_PERSON, 0L)?.takeIf { it > 0 } ?: return
        selected = id
        openPart = null
        mode = Mode.CARDS
    }

    companion object {
        /** The link id of who to open on. */
        const val EXTRA_PERSON = "person"
    }

    override fun onResume() {
        super.onResume()
        GardenData.listeners.add(redraw)
        WidgetRenderer.listeners.add(redraw)
        render()
    }

    override fun onPause() {
        super.onPause()
        GardenData.listeners.remove(redraw)
        WidgetRenderer.listeners.remove(redraw)
    }

    // --- Drawing the screen ---

    private fun render() {
        val now = System.currentTimeMillis()
        people = GardenData.people(this, now)
        if (people.isEmpty() && mode != Mode.ADD) mode = Mode.ADD
        if (selected != null && people.none { it.link.id == selected }) selected = null
        summary.text = when {
            mode == Mode.ADD -> "Pick who to keep in touch with. Time you log with them in Now counts on its own."
            else -> Garden.summary(people.map { it.state })
        }
        modeBtn.text = if (mode == Mode.CARDS) "Garden" else "Cards"
        modeBtn.visibility = if (people.isEmpty()) View.GONE else View.VISIBLE
        body.removeAllViews()
        when (mode) {
            Mode.CARDS -> cards(now)
            Mode.PLANTS -> body.addView(PlantsView(this), ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            Mode.ADD -> addList()
        }
        renderActions(now)
    }

    private fun cards(now: Long) {
        val w = resources.displayMetrics.widthPixels - px(32)
        val cols = max(2, (w / (150 * d)).toInt())
        val gap = px(8)
        val cw = (w - (cols - 1) * gap) / cols
        val grid = WrapLayout(this)
        people.forEach { p ->
            val cell = Garden.cell(p.state)
            val ink = GardenArt.ink(cell)
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(px(10), px(10), px(10), px(10))
                background = GradientDrawable().apply {
                    cornerRadius = 18 * d
                    setColor(GardenArt.color(cell))
                    when {
                        p.link.id == selected -> setStroke(px(3), GardenArt.LIGHT)
                        cell == Cell.PLAN -> setStroke(px(2), GardenArt.GOLD)
                    }
                }
                setOnClickListener {
                    selected = if (selected == p.link.id) null else p.link.id
                    openPart = null
                    render()
                }
                contentDescription = "${p.link.title}: ${Garden.short(p.state)}"
            }
            card.addView(GlyphView(this, cell, p.hue), LinearLayout.LayoutParams(px(36), px(36)))
            card.addView(text(p.link.title, 17f, ink, bold = true))
            card.addView(text(Garden.words(p.state, p.tend, now, ::day), 13f, ink))
            card.addView(text("Contact ${Garden.ago(p.state.lastContact, now)} · hang ${Garden.ago(p.state.lastHang, now)}", 13f, ink).apply { alpha = 0.85f })
            grid.addView(card, ViewGroup.LayoutParams(cw, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        body.addView(grid)
        body.addView(button("Add people") { mode = Mode.ADD; render() }, margin(top = 12).apply { width = ViewGroup.LayoutParams.WRAP_CONTENT })
        val order = GardenPrefs.byNeed(this)
        body.addView(button(if (order) "Order: most ready first" else "Order: fixed spots") {
            GardenPrefs.setByNeed(this, !order)
            GardenData.changed(this)
        }, margin(top = 8).apply { width = ViewGroup.LayoutParams.WRAP_CONTENT })
    }

    private fun addList() {
        val box = EditText(this).apply {
            hint = "Search people"
            setText(search)
            textSize = 16f
            setTextColor(GardenArt.LIGHT)
            setHintTextColor(0x99F3F7EF.toInt())
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_DONE
        }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun fill() {
            list.removeAllViews()
            val all = GardenData.candidates(this)
            val q = box.text.toString().trim().lowercase()
            val shown = all.filter { q.isEmpty() || it.title.lowercase().contains(q) }.take(80)
            if (shown.isEmpty()) list.addView(text(if (all.isEmpty()) "Everyone you've linked as a person is in the garden." else "Nobody by that name.", 15f, GardenArt.LIGHT))
            shown.forEach { l ->
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, px(6), 0, px(6)) }
                val words = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                words.addView(text(l.label, 17f, GardenArt.LIGHT, bold = true))
                val sub = listOfNotNull(
                    if (l.uses == 0) "Not on an entry yet" else "On ${l.uses} entries",
                    l.garden?.let { "was in the garden" },
                ).joinToString(" · ")
                words.addView(text(sub, 13f, GardenArt.LIGHT).apply { alpha = 0.75f })
                row.addView(words, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                row.addView(button("Add", main = true) {
                    GardenData.add(this, l)
                    selected = l.id
                    mode = Mode.CARDS
                    search = ""
                    render()
                })
                list.addView(row)
            }
        }
        box.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                search = s?.toString() ?: ""
                fill()
            }
        })
        body.addView(box)
        body.addView(list)
        fill()
        if (people.isNotEmpty()) body.addView(button("Done") { mode = Mode.CARDS; render() }, margin(top = 12).apply { width = ViewGroup.LayoutParams.WRAP_CONTENT })
    }

    // --- The selected person's actions ---

    private fun renderActions(now: Long) {
        actions.removeAllViews()
        val undo = last?.takeIf { now - it.third < 60_000L }
        if (undo != null) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            row.addView(text(undo.second, 14f, GardenArt.LIGHT), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(button("Undo") {
                last = null
                GardenData.undo(this, undo.first)
            })
            actions.addView(row)
        }
        val p = people.firstOrNull { it.link.id == selected } ?: return
        if (mode == Mode.ADD) return
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(14), px(12), px(14), px(12))
            background = GradientDrawable().apply { cornerRadius = 20 * d; setColor(0xFF1F3A29.toInt()) }
        }
        panel.addView(text(p.link.title, 22f, GardenArt.LIGHT, bold = true))
        panel.addView(text(Garden.words(p.state, p.tend, now, ::day), 15f, GardenArt.LIGHT))
        panel.addView(text(
            "Last contact ${Garden.ago(p.state.lastContact, now)} · last hang ${Garden.ago(p.state.lastHang, now)} · " +
                "text every ${days(p.tend.textDays)}, hang every ${days(p.tend.hangDays)}",
            13f, GardenArt.LIGHT,
        ).apply { alpha = 0.8f })
        p.state.passed?.let { at ->
            panel.addView(text("You planned a hang for ${day(at)}. Did it happen?", 14f, GardenArt.LIGHT).apply { setPadding(0, px(8), 0, 0) })
            panel.addView(row(
                button("It happened", main = true) { touch(p, Garden.HANG, at + 4 * 60 * 60_000L) },
                button("It didn't") { GardenData.update(this, p.link) { it.copy(plan = null) } },
            ))
        }
        val note = EditText(this).apply {
            hint = "Note for a hang-out (goes in that day's note)"
            textSize = 16f
            setTextColor(GardenArt.LIGHT)
            setHintTextColor(0x99F3F7EF.toInt())
            setSingleLine(true)
        }
        panel.addView(note)
        panel.addView(row(
            button("Hung out", main = true) { touch(p, Garden.HANG, System.currentTimeMillis(), note.text.toString()) },
            button("Called") { touch(p, Garden.CALL, System.currentTimeMillis()) },
            button("Texted") { touch(p, Garden.TEXT, System.currentTimeMillis()) },
        ))
        panel.addView(row(
            button(if (openPart == "plan") "Plan a hang ▴" else "Plan a hang ▾") { openPart = if (openPart == "plan") null else "plan"; render() },
            button(if (p.state.resting) "Wake" else "Rest") { GardenData.update(this, p.link) { Garden.toggleRest(it, System.currentTimeMillis()) } },
            button(if (openPart == "rhythm") "Rhythm ▴" else "Rhythm ▾") { openPart = if (openPart == "rhythm") null else "rhythm"; render() },
        ))
        when (openPart) {
            "plan" -> {
                val wrap = WrapLayout(this).apply { setPadding(0, px(6), 0, 0) }
                listOf(1 to "Tomorrow", 3 to "In 3 days", 7 to "In a week", 14 to "In 2 weeks", 30 to "In a month").forEach { (n, label) ->
                    wrap.addView(button(label) {
                        val at = DiaryDay.add(DiaryDay.start(System.currentTimeMillis()), n) + 8 * 60 * 60_000L
                        openPart = null
                        GardenData.update(this, p.link) { it.copy(plan = at) }
                    })
                }
                if (p.tend.plan != null) wrap.addView(button("Clear plan") { openPart = null; GardenData.update(this, p.link) { it.copy(plan = null) } })
                panel.addView(wrap)
            }
            "rhythm" -> {
                panel.addView(stepper("Text or call every", p.tend.textDays) { up -> GardenData.update(this, p.link) { it.copy(textDays = Garden.step(it.textDays, up)) } })
                panel.addView(stepper("Hang out every", p.tend.hangDays) { up -> GardenData.update(this, p.link) { it.copy(hangDays = Garden.step(it.hangDays, up)) } })
                panel.addView(button("Take ${p.link.title} out of the garden") {
                    selected = null
                    openPart = null
                    GardenData.update(this, p.link) { it.copy(on = false) }
                }, margin(top = 6).apply { width = ViewGroup.LayoutParams.WRAP_CONTENT })
            }
        }
        actions.addView(panel)
    }

    private fun touch(p: GardenData.Person, kind: String, ts: Long, note: String = "") {
        val id = GardenData.touch(this, p.link, kind, note.trim(), ts)
        val verb = when (kind) { Garden.HANG -> "Hung out with"; Garden.CALL -> "Called"; else -> "Texted" }
        last = Triple(id, "$verb ${p.link.title}", System.currentTimeMillis())
        render()
    }

    // --- Small parts ---

    private fun day(ts: Long): String = DateFormat.format("EEE, MMM d", Date(ts)).toString()

    private fun days(n: Int): String = if (n == 1) "day" else "$n days"

    private fun text(s: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = s
        textSize = size
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun button(label: String, main: Boolean = false, onTap: () -> Unit) = TextView(this).apply {
        text = label
        textSize = 15f
        gravity = Gravity.CENTER
        minHeight = px(44)
        setPadding(px(14), px(8), px(14), px(8))
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(if (main) 0xFF2B2208.toInt() else GardenArt.LIGHT)
        background = GradientDrawable().apply {
            cornerRadius = 22 * d
            if (main) setColor(GardenArt.GOLD) else {
                setColor(0x1AFFFFFF)
                setStroke(px(1), 0x40FFFFFF)
            }
        }
        isClickable = true
        setOnClickListener { onTap() }
    }

    private fun row(vararg views: View) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(0, px(6), 0, 0)
        views.forEachIndexed { i, v -> addView(v, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { if (i > 0) marginStart = px(6) }) }
    }

    private fun stepper(label: String, value: Int, onStep: (Boolean) -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, px(6), 0, 0)
        addView(text("$label ${days(value)}", 15f, GardenArt.LIGHT), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(button("−") { onStep(false) })
        addView(button("+") { onStep(true) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = px(6) })
    }

    private fun margin(top: Int = 0, start: Int = 0) =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = px(top)
            marginStart = px(start)
            if (start > 0) width = ViewGroup.LayoutParams.WRAP_CONTENT
        }

    /** A card's symbol. */
    private class GlyphView(ctx: Context, private val cell: Cell, private val hue: Int) : View(ctx) {
        override fun onDraw(canvas: Canvas) {
            val s = minOf(width, height).toFloat()
            GardenArt.glyph(canvas, cell, hue, width / 2f, height / 2f, s)
        }
    }

    /** The full garden: everyone as a plant in rows of soil, named underneath. Tap one to tend it. */
    private inner class PlantsView(ctx: Context) : View(ctx) {
        private val rowH = 220 * d
        private val name = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = GardenArt.LIGHT; textSize = 16 * d; typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER }
        private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = GardenArt.LIGHT; alpha = 200; textSize = 13 * d; textAlign = Paint.Align.CENTER }
        private val soil = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = GardenArt.SOIL }
        private val lawn = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = GardenArt.LAWN }
        private val pick = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x1AFFFFFF }

        private fun cols(w: Int) = (w / (130 * d)).toInt().coerceIn(2, 6)

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val w = MeasureSpec.getSize(widthMeasureSpec)
            val rows = (people.size + cols(w) - 1) / cols(w)
            setMeasuredDimension(w, (rows * rowH + 8 * d).toInt())
        }

        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            val cols = cols(width)
            val cw = w / cols
            val k = (cw / (150 * d)).coerceIn(0.72f, 1.15f) * d
            c.drawRoundRect(0f, 0f, w, height.toFloat(), 20 * d, 20 * d, lawn)
            val rows = (people.size + cols - 1) / cols
            for (r in 0 until rows) {
                val y = r * rowH + 150 * d
                c.drawRoundRect(4 * d, y - 14 * d, w - 4 * d, y + 20 * d, 17 * d, 17 * d, soil)
            }
            people.forEachIndexed { i, p ->
                val x = (i % cols) * cw + cw / 2
                val y = (i / cols) * rowH + 150 * d
                if (p.link.id == selected) c.drawRoundRect(x - cw / 2 + 4 * d, y - 145 * d, x + cw / 2 - 4 * d, y + 68 * d, 16 * d, 16 * d, pick)
                GardenArt.plant(c, x, y, k, p.state, p.hue, if (i % 2 == 1) 1 else -1)
                c.drawText(ellipsize(p.link.title, cw - 8 * d, name), x, y + 40 * d, name)
                c.drawText(Garden.short(p.state), x, y + 58 * d, small)
            }
        }

        private fun ellipsize(s: String, max: Float, paint: Paint): String {
            if (paint.measureText(s) <= max) return s
            var t = s
            while (t.length > 1 && paint.measureText("$t…") > max) t = t.dropLast(1)
            return "$t…"
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (e.action == MotionEvent.ACTION_UP) {
                val cols = cols(width)
                val col = (e.x / (width.toFloat() / cols)).toInt()
                val row = (e.y / rowH).toInt()
                val i = row * cols + col
                people.getOrNull(i)?.let {
                    selected = if (selected == it.link.id) null else it.link.id
                    openPart = null
                    render()
                }
                performClick()
            }
            return true
        }

        override fun performClick(): Boolean = super.performClick()
    }
}
