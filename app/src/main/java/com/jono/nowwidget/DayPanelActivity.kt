package com.jono.nowwidget

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.jono.nowwidget.core.DayStory
import com.jono.nowwidget.core.DiaryDay
import com.jono.nowwidget.core.Faces
import com.jono.nowwidget.core.Link
import kotlin.math.min

/**
 * The day as a pop-up panel over the home screen: Flick's emoji timeline, opened up. Oldest at the top,
 * open at the latest: what you did (the emoji in a pile, taller when it went on longer), who was there,
 * and the feelings and notes along the way. ‹ and › go to other days; a tap on something opens it in the
 * full timeline to change it. Tap outside to close.
 *
 * Flick opens it (docs/FLICK.md, "The day") and sends its people's pictures along; they're only kept in memory
 * here, and passed on to the hub for Jono Dash ([FaceSync]).
 */
class DayPanelActivity : Activity() {
    private lateinit var card: LinearLayout
    private lateinit var title: TextView
    private lateinit var sub: TextView
    private lateinit var next: TextView
    private lateinit var ribbon: RibbonView
    private lateinit var list: LinearLayout
    private lateinit var scroll: ScrollView
    private var day = Fmt.today()
    /** Notes opened to read in full, by row start and time. */
    private val open = HashSet<Long>()
    private val redraw: () -> Unit = { runOnUiThread { if (!isFinishing) draw(false) } }
    private val tick = object : Runnable {
        override fun run() {
            draw(false)
            card.postDelayed(this, 60_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        takePictures(this, intent)
        savedInstanceState?.getLong(KEY_DAY)?.takeIf { it > 0 }?.let { day = it }

        val m = windowManager.currentWindowMetrics
        val bars = m.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        val w = min(m.bounds.width() - bars.left - bars.right - dp(24), dp(460))
        val h = min(((m.bounds.height() - bars.top - bars.bottom) * 0.82f).toInt(), dp(760))

        // As tall as its day, up to most of the screen.
        card = object : LinearLayout(this) {
            override fun onMeasure(ws: Int, hs: Int) = super.onMeasure(ws, MeasureSpec.makeMeasureSpec(h, MeasureSpec.AT_MOST))
        }.apply {
            minimumHeight = h / 2
            orientation = LinearLayout.VERTICAL
            isClickable = true // taps inside don't close it
            setBackgroundResource(R.drawable.widget_bg)
            clipToOutline = true
        }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            isBaselineAligned = false
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(8), dp(4), dp(4))
        }
        head.addView(arrow("‹", "The day before") { go(-1) })
        val middle = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setOnClickListener { if (day != Fmt.today()) { day = Fmt.today(); draw(true) } }
        }
        title = words(17f, R.color.widget_text, bold = true).apply { gravity = Gravity.CENTER }
        sub = words(12f, R.color.widget_subtext).apply { gravity = Gravity.CENTER }
        middle.addView(title)
        middle.addView(sub)
        head.addView(middle, LinearLayout.LayoutParams(0, -2, 1f))
        next = arrow("›", "The day after") { go(1) }
        head.addView(next)
        card.addView(head)
        ribbon = RibbonView(this)
        card.addView(ribbon, LinearLayout.LayoutParams(-1, dp(6)).apply { setMargins(dp(16), dp(2), dp(16), dp(6)) })
        list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(4), dp(12), dp(16))
        }
        scroll = ScrollView(this).apply { addView(list) }
        card.addView(scroll, LinearLayout.LayoutParams(-1, -2))

        setContentView(FrameLayout(this).apply {
            setOnClickListener { finish() }
            addView(card, FrameLayout.LayoutParams(w, -2, Gravity.CENTER))
        })
        draw(true)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        takePictures(this, intent)
        day = Fmt.today()
        draw(true)
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putLong(KEY_DAY, day)
    }

    override fun onResume() {
        super.onResume()
        draw(false) // an event may have been added or changed on top of it
        WidgetRenderer.listeners.add(redraw)
        card.postDelayed(tick, 60_000L)
    }

    override fun onPause() {
        WidgetRenderer.listeners.remove(redraw)
        card.removeCallbacks(tick)
        super.onPause()
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) finish() // you left, or opened something from it
    }

    private fun go(by: Int) {
        val to = DiaryDay.add(day, by)
        if (to > System.currentTimeMillis()) return
        day = to
        draw(true)
    }

    // ---------------------------------------------------------------- drawing

    /** [fresh]: another day (or just opened), so go to where it's at: the latest today, the start of any other. */
    private fun draw(fresh: Boolean) {
        val end = DiaryDay.add(day, 1)
        val today = day == Fmt.today()
        val spans = Store.spans(this, day, end)
        val acts = Store.allActs(this).associateBy { it.id }
        val rows = DayStory.rows(
            spans, if (today) Store.current(this)?.id else null, Store.moments(this, day, end), acts,
            Store.allLinks(this).associateBy { it.id },
            DayStory.Words(
                Store.allMoods(this).associateBy { it.id }, Store.allTags(this).associateBy { it.id },
                Store.allTrackers(this).associateBy { it.id },
            ),
        )
        title.text = if (today) "Today" else Fmt.day(day)
        sub.text = listOf(
            if (today) Fmt.day(day) else "",
            DayStory.logged(rows).takeIf { it > 0 }?.let { Fmt.dur(it) + " logged" } ?: "",
        ).filter { it.isNotEmpty() }.joinToString(" · ")
        sub.visibility = if (sub.text.isEmpty()) View.GONE else View.VISIBLE
        next.alpha = if (today) 0.25f else 1f
        next.isEnabled = !today
        ribbon.set(spans.filter { it.entry.activityId != 0L }, acts.mapValues { it.value.color }, day, end)

        list.removeAllViews()
        if (rows.isEmpty()) {
            list.addView(words(14f, R.color.widget_subtext).apply {
                text = "Nothing logged this day."
                gravity = Gravity.CENTER
                setPadding(0, dp(40), 0, dp(40))
            })
        }
        rows.forEach { list.addView(row(it)) }
        list.addView(words(13f, R.color.accent_text).apply {
            text = "＋ Something that happened"
            gravity = Gravity.CENTER_VERTICAL
            minHeight = dp(44)
            setPadding(dp(72), 0, 0, 0)
            setOnClickListener {
                startActivity(if (today) EventActivity.add(this@DayPanelActivity) else EventActivity.add(this@DayPanelActivity, DiaryDay.at(day, 12, 0)))
            }
        })
        if (fresh) scroll.post { if (today) scroll.fullScroll(View.FOCUS_DOWN) else scroll.scrollTo(0, 0) }
    }

    private fun row(r: DayStory.Row): View {
        val line = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            isBaselineAligned = false
            minimumHeight = if (r.entry == null) 0 else dp((if (r.quiet) 22 else 48) + DayStory.extraHeight(r.ms) / (if (r.quiet) 2 else 1))
        }
        line.addView(words(11f, if (r.running) R.color.accent_text else R.color.widget_subtext).apply {
            text = if (r.entry == null) "" else Fmt.time(this@DayPanelActivity, r.from)
            gravity = Gravity.END
            setPadding(0, dp(if (r.quiet) 2 else 10), dp(6), 0)
        }, LinearLayout.LayoutParams(dp(58), -2))
        line.addView(
            TrackView(this, if (r.entry == null || r.quiet) null else r.acts.firstOrNull()?.color, r.running),
            LinearLayout.LayoutParams(dp(8), -1),
        )

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(6), dp(if (r.quiet) 0 else 3), 0, dp(4))
        }
        if (r.quiet) {
            body.addView(words(12f, R.color.widget_subtext).apply {
                text = "nothing in particular · " + Fmt.dur(r.ms)
                alpha = 0.7f
            })
        } else if (r.entry != null) {
            val top = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            isBaselineAligned = false
                gravity = Gravity.CENTER_VERTICAL
            }
            top.addView(PileView(this, r.acts.map { it.emoji.ifBlank { it.name.take(1).uppercase() } }, r.felt?.emoji.orEmpty()))
            val text = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(6), 0, dp(4), 0)
            }
            text.addView(words(15f, R.color.widget_text, bold = true).apply {
                this.text = (listOf(r.name) + r.acts.drop(1).map { it.name }).joinToString(" + ")
            })
            val detail = listOf(
                // "Chess" is a Game: its activity by name too.
                r.acts.firstOrNull()?.name?.takeIf { it != r.name } ?: "",
                if (r.running) Fmt.dur(r.ms) + " so far" else Fmt.dur(r.ms),
                r.place?.label ?: "", r.context?.label ?: "", r.people.joinToString(", ") { it.title },
            ).filter { it.isNotBlank() }.joinToString(" · ")
            text.addView(words(12f, if (r.running) R.color.accent_text else R.color.widget_subtext).apply { this.text = detail })
            top.addView(text, LinearLayout.LayoutParams(0, -2, 1f))
            if (r.people.isNotEmpty()) top.addView(FacesView(this, r.people, dp(28)))
            body.addView(top)
            line.setOnClickListener { edit(r) }
        }
        r.marks.forEach { body.addView(mark(it)) }
        line.addView(body, LinearLayout.LayoutParams(0, -2, 1f))
        return line
    }

    /** Something at one moment: its time, its emoji and words, who, and "⋯" when there's a note (tap to read it all). */
    private fun mark(m: DayStory.Mark): View {
        val full = m.ts in open
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            isBaselineAligned = false
            gravity = Gravity.TOP
            setPadding(dp(2), dp(4), 0, dp(4))
        }
        box.addView(words(11f, R.color.widget_subtext).apply {
            text = Fmt.time(this@DayPanelActivity, m.ts)
            setPadding(0, dp(2), dp(6), 0)
        })
        if (m.people.isNotEmpty()) {
            if (m.emoji.isNotBlank()) box.addView(words(16f, R.color.widget_text).apply { text = m.emoji; setPadding(0, 0, dp(3), 0) })
            box.addView(FacesView(this, m.people, dp(20)))
        }
        val said = listOf(if (m.people.isEmpty()) m.emoji else "", m.words).filter { it.isNotBlank() }.joinToString(" ")
        val note = if (full) m.note else m.note.replace('\n', ' ')
        box.addView(words(13f, R.color.widget_text).apply {
            text = listOf(said, note).filter { it.isNotBlank() }.joinToString(if (full && said.isNotBlank()) "\n" else "  ")
            if (full) {
                isSingleLine = false
                maxLines = Int.MAX_VALUE
            }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        if (m.note.isNotEmpty()) {
            box.addView(TextView(this).apply {
                text = "⋯"
                textSize = 13f
                includeFontPadding = false
                contentDescription = if (full) "Close the note" else "Read the note"
                setTextColor(getColor(R.color.btn_text))
                setPadding(dp(8), dp(2), dp(8), dp(2))
                background = GradientDrawable().apply {
                    cornerRadius = dp(9).toFloat()
                    setColor(getColor(R.color.btn_bg))
                }
                if (m.event != null) setOnClickListener { toggle(m) }
            }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(6) })
            box.setOnClickListener { toggle(m) }
        }
        // An event itself opens to be changed; its ⋯ still opens the note.
        m.event?.let { id -> box.setOnClickListener { startActivity(EventActivity.edit(this, id)) } }
        return box
    }

    private fun toggle(m: DayStory.Mark) {
        if (!open.remove(m.ts)) open.add(m.ts)
        draw(false)
    }

    private fun edit(r: DayStory.Row) {
        startActivity(
            Intent(this, TimelineActivity::class.java)
                .putExtra(TimelineActivity.EXTRA_DAY, day).putExtra(TimelineActivity.EXTRA_ENTRY, r.entry?.id ?: -1L),
        )
    }

    private fun words(size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        textSize = size
        setTextColor(getColor(color))
        includeFontPadding = false
        isSingleLine = true
        ellipsize = TextUtils.TruncateAt.END
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    private fun arrow(label: String, says: String, tap: () -> Unit) = TextView(this).apply {
        text = label
        textSize = 26f
        gravity = Gravity.CENTER
        includeFontPadding = false
        contentDescription = says
        setTextColor(getColor(R.color.widget_text))
        minWidth = dp(48)
        minHeight = dp(44)
        setOnClickListener { tap() }
    }

    companion object {
        private const val KEY_DAY = "day"
        /** Flick's pictures: a Bundle of name to a small WebP or PNG. */
        const val EXTRA_PICTURES = "pictures"
        private const val MAX_PICTURES = 60

        /** The last pictures Flick sent, for as long as Now runs. */
        @Volatile private var pictures: Map<String, Bitmap> = emptyMap()

        fun picture(name: String): Bitmap? = pictures.let { p -> Faces.match(name, p.keys)?.let { p[it] } }

        private fun takePictures(ctx: Context, i: Intent?) {
            val b = runCatching { i?.getBundleExtra(EXTRA_PICTURES) }.getOrNull() ?: return
            pictures = runCatching {
                b.keySet().take(MAX_PICTURES).mapNotNull { name ->
                    b.getByteArray(name)?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }?.let { name to it }
                }.toMap()
            }.getOrDefault(pictures)
            runCatching { FaceSync.take(ctx, b.keySet().take(MAX_PICTURES).mapNotNull { n -> b.getByteArray(n)?.let { n to it } }.toMap()) }
        }
    }
}

/** The line down the side of the day, in the activity's own colour; dots where nothing was on. */
private class TrackView(ctx: Context, private val color: Int?, private val running: Boolean) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(c: Canvas) {
        val x = width / 2f
        val r = context.dp(2).toFloat()
        if (color == null) {
            p.color = context.getColor(R.color.widget_subtext)
            p.alpha = 90
            var y = r * 2
            while (y < height) {
                c.drawCircle(x, y, r * 0.6f, p)
                y += r * 4
            }
            return
        }
        p.color = color
        c.drawRoundRect(x - r, r, x + r, height - r, r, r, p)
        if (running) c.drawCircle(x, height - r * 2, r * 2, p)
    }
}

/** What was on, as Flick's timeline draws it: the emoji in a pile, the feeling on its corner. */
private class PileView(ctx: Context, private val emoji: List<String>, private val felt: String) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        color = ctx.getColor(R.color.widget_text)
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(context.dp(52), context.dp(42))

    override fun onDraw(c: Canvas) {
        val u = height / 42f
        emoji.getOrNull(2)?.let { glyph(c, it, 40 * u, 26 * u, 17 * u) }
        emoji.getOrNull(1)?.let { glyph(c, it, 34 * u, 13 * u, 19 * u) }
        emoji.getOrNull(0)?.let { glyph(c, it, (if (emoji.size > 1) 19 else 24) * u, 23 * u, 28 * u) }
        if (felt.isNotBlank()) glyph(c, felt, 44 * u, 34 * u, 15 * u)
    }

    private fun glyph(c: Canvas, s: String, x: Float, y: Float, size: Float) {
        p.textSize = size
        val f = p.fontMetrics
        c.drawText(s, x, y - (f.ascent + f.descent) / 2, p)
    }
}

/** People as round pictures over each other: Flick's photo, else their emoji, else initials. */
private class FacesView(ctx: Context, private val people: List<Link>, private val size: Int) : View(ctx) {
    private val shown = people.take(if (people.size > MAX) MAX - 1 else MAX)
    private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val step = size * 0.68f
    private val count = shown.size + if (people.size > shown.size) 1 else 0

    init {
        contentDescription = people.joinToString(", ") { it.title }
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension((step * (count - 1) + size).toInt() + context.dp(4), size)

    override fun onDraw(c: Canvas) {
        for (i in count - 1 downTo 0) {
            val l = shown.getOrNull(i)
            val x = step * i + size / 2f
            val y = size / 2f
            p.color = context.getColor(R.color.widget_bg)
            c.drawCircle(x, y, size / 2f, p)
            val r = size / 2f - context.dp(1)
            val photo = l?.let { DayPanelActivity.picture(it.title) }
            if (photo != null) {
                c.save()
                c.clipPath(Path().apply { addCircle(x, y, r, Path.Direction.CW) })
                val side = min(photo.width, photo.height)
                val sx = (photo.width - side) / 2
                val sy = (photo.height - side) / 2
                c.drawBitmap(photo, android.graphics.Rect(sx, sy, sx + side, sy + side), RectF(x - r, y - r, x + r, y + r), p)
                c.restore()
                continue
            }
            val emoji = l?.emoji.orEmpty()
            p.color = if (l == null || emoji.isNotBlank()) context.getColor(R.color.chip_off_bg) else Faces.color(l.title)
            c.drawCircle(x, y, r, p)
            p.color = if (l == null) context.getColor(R.color.chip_off_text) else android.graphics.Color.WHITE
            p.textSize = r * (if (emoji.isNotBlank()) 1.2f else 0.85f)
            val f = p.fontMetrics
            c.drawText(if (l == null) "+" + (people.size - shown.size) else emoji.ifBlank { Faces.initials(l.title) }, x, y - (f.ascent + f.descent) / 2, p)
        }
    }

    private companion object {
        const val MAX = 4
    }
}
