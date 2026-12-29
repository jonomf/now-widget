package com.jono.nowwidget

import android.app.Activity
import android.app.AlertDialog
import android.app.TimePickerDialog
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.text.format.DateFormat
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.jono.nowwidget.core.Act
import com.jono.nowwidget.core.DiaryDay
import com.jono.nowwidget.core.EntryNote
import com.jono.nowwidget.core.Events
import com.jono.nowwidget.core.Link
import com.jono.nowwidget.core.LinkKind
import java.util.Calendar

/**
 * The event box: something that happened ("just messaged Ted"), while what's on goes on. What it
 * was (one activity), who, and a note; any of them will do. Adds a new one at now (or [EXTRA_AT]), or
 * changes the one in [EXTRA_MOMENT]. The keyboard stays down until the note is tapped.
 *
 * Typed words are never lost: leaving any way but Cancel keeps an event that has some.
 */
class EventActivity : Activity() {
    private lateinit var input: EditText
    private lateinit var dialog: AlertDialog
    private lateinit var timeChip: TextView
    private lateinit var whatRow: WrapLayout
    private lateinit var whoRow: WrapLayout
    private var editId: Long? = null
    /** The chosen time; null is now, whenever it's saved. */
    private var at: Long? = null
    private var act: Long? = null
    private val people = LinkedHashSet<Long>()
    private var moreActs = false
    private var acts: List<Act> = emptyList()
    private var links: List<Link> = emptyList()
    private var uses: Map<Pair<String, Long>, Int> = emptyMap()
    /** Saved, deleted, cancelled or kept already. */
    private var handled = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        open(savedInstanceState)
    }

    /** Asked for again while open (it's singleTask): what's there is kept, then it starts over. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (::dialog.isInitialized) {
            keep()
            dialog.setOnDismissListener(null)
            dialog.dismiss()
        }
        open(null)
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) {
            keep()
            finish()
        }
    }

    private fun open(s: Bundle?) {
        handled = false
        moreActs = false
        people.clear()
        val asked = if (s != null) s.getLong(KEY_EDIT, -1L) else intent.getLongExtra(EXTRA_MOMENT, -1L)
        val editing = asked.takeIf { it >= 0 }?.let { Store.momentById(this, it) }?.takeIf { it.isEvent }
        if (asked >= 0 && editing == null) {
            Toast.makeText(this, "That event is gone", Toast.LENGTH_SHORT).show()
            handled = true
            finish()
            return
        }
        editId = editing?.id
        if (s != null) {
            at = s.getLong(KEY_AT, -1L).takeIf { it >= 0 }
            act = s.getLong(KEY_ACT, -1L).takeIf { it >= 0 }
            s.getLongArray(KEY_PEOPLE)?.forEach { people.add(it) }
        } else {
            at = editing?.ts ?: intent.getLongExtra(EXTRA_AT, -1L).takeIf { it >= 0 }
            act = editing?.actId
            editing?.linkIds?.let { people.addAll(it) }
        }
        acts = Store.allActs(this)
        uses = Store.eventUses(this)
        loadLinks()

        timeChip = chip("", false) { pickTime() }.apply { textSize = 13f }
        whatRow = WrapLayout(this)
        whoRow = WrapLayout(this)
        input = EditText(this).apply {
            hint = "Note (optional)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            maxLines = 5
            setText(s?.getString(KEY_TEXT) ?: editing?.text ?: intent.getStringExtra(EXTRA_TEXT) ?: "")
        }
        val rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        NoteLinkAssist(this, input, rows)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
            // Takes the focus, so the note doesn't (and the keyboard stays down).
            isFocusableInTouchMode = true
            addView(WrapLayout(this@EventActivity).apply { addView(timeChip) })
            addView(label("What"))
            addView(whatRow)
            addView(label("With"))
            addView(whoRow)
            addView(input)
            addView(rows)
        }
        draw()
        val b = AlertDialog.Builder(this)
            .setTitle(if (editing != null) "Edit event" else "What just happened?")
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel") { _, _ -> handled = true }
            .setOnDismissListener {
                keep()
                finish()
            }
        if (editing != null) b.setNeutralButton("Delete", null)
        dialog = b.create()
        dialog.setCanceledOnTouchOutside(false)
        dialog.window?.setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        )
        dialog.show()
        // An AlertDialog with a text field in it may otherwise not let the keyboard up.
        dialog.window?.clearFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener { save() }
        dialog.getButton(DialogInterface.BUTTON_NEUTRAL)?.setOnClickListener { confirmDelete() }
        box.requestFocus()
    }

    private fun loadLinks() {
        links = Store.rankLinks(this, Store.allLinks(this).filter { it.kind == LinkKind.PERSON })
    }

    private fun draw() {
        timeChip.text = at?.let { "At " + (if (DiaryDay.start(it) == Fmt.today()) "" else Fmt.day(it) + ", ") + Fmt.time(this, it) } ?: "Now"
        whatRow.removeAllViews()
        val can = acts.filter { (!it.archived && it.show) || it.id == act }
        val shown = Events.offered(can.sortedByDescending { Events.likely(it) }, { uses[Events.ACTIVITY to it.id] ?: 0 }, { it.id == act }, if (moreActs) can.size else ACTS)
        shown.forEach { a ->
            whatRow.addView(chip((a.emoji + " " + a.name).trim(), a.id == act) {
                act = if (act == a.id) null else a.id
                draw()
            })
        }
        if (can.size > shown.size) whatRow.addView(chip("More…", false) {
            moreActs = true
            draw()
        })
        whoRow.removeAllViews()
        val who = links.filter { it.id in people || (!it.archived && (it.chip || uses.containsKey(Events.LINK to it.id))) }
        Events.offered(who, { uses[Events.LINK to it.id] ?: 0 }, { it.id in people }, PEOPLE).forEach { l ->
            whoRow.addView(chip(l.label, l.id in people) {
                if (!people.remove(l.id)) people.add(l.id)
                draw()
            })
        }
        whoRow.addView(chip("＋", false) {
            pickLink("Find or add a person", setOf(LinkKind.PERSON), LinkKind.PERSON) { id ->
                people.add(id)
                loadLinks()
                draw()
            }
        })
    }

    /** A time on the event's own diary day (before 4am is its night), never later than now. */
    private fun pickTime() {
        val now = System.currentTimeMillis()
        val from = at ?: now
        val c = Calendar.getInstance().apply { timeInMillis = from }
        TimePickerDialog(this, { _, h, m ->
            at = minOf(DiaryDay.at(DiaryDay.start(from), h, m), System.currentTimeMillis())
            draw()
        }, c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), DateFormat.is24HourFormat(this)).show()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (!::input.isInitialized) return
        outState.putLong(KEY_EDIT, editId ?: -1L)
        outState.putLong(KEY_AT, at ?: -1L)
        outState.putLong(KEY_ACT, act ?: -1L)
        outState.putLongArray(KEY_PEOPLE, people.toLongArray())
        outState.putString(KEY_TEXT, input.text.toString())
    }

    override fun onDestroy() {
        // A recreated box (rotation) must not finish the new one when the old one goes away.
        if (::dialog.isInitialized) {
            dialog.setOnDismissListener(null)
            dialog.dismiss()
        }
        super.onDestroy()
    }

    /** Leaving without Save or Cancel: an event with words is kept; without any, it wasn't meant. */
    private fun keep() {
        if (handled || !::input.isInitialized) return
        handled = true
        if (EntryNote.clean(input.text.toString()).isEmpty()) return
        write()
        Toast.makeText(this, "Event saved", Toast.LENGTH_SHORT).show()
    }

    private fun save() {
        if (!Events.hasContent(act, people, input.text.toString())) {
            Toast.makeText(this, "Pick what or who, or write a note", Toast.LENGTH_SHORT).show()
            return
        }
        handled = true
        write()
        dialog.dismiss()
    }

    private fun write() {
        val text = EntryNote.clean(input.text.toString())
        // Read again: the hub or the timeline may have changed or removed it meanwhile.
        val old = editId?.let { Store.momentById(this, it) }?.takeIf { it.isEvent }
        if (old != null) Store.updateEvent(this, old, at ?: old.ts, act, people, text)
        else Store.addEvent(this, at ?: System.currentTimeMillis(), act, people, text)
        WidgetRenderer.refresh(this)
    }

    private fun confirmDelete() {
        val id = editId ?: return
        AlertDialog.Builder(this)
            .setMessage("Delete this event?")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ ->
                handled = true
                Store.deleteMoment(this, id, confirmedNote = true)
                WidgetRenderer.refresh(this)
                dialog.dismiss()
            }
            .show()
    }

    companion object {
        /** Change this event (moment id). Without it the box adds one. */
        const val EXTRA_MOMENT = "moment"
        /** When a new one happened (ms); left out: now. (Flick's `at` isn't it: that's when you flicked.) */
        const val EXTRA_AT = "event_at"
        /** Words to start with. */
        const val EXTRA_TEXT = "text"
        private const val KEY_EDIT = "edit"
        private const val KEY_AT = "at"
        private const val KEY_ACT = "act"
        private const val KEY_PEOPLE = "people"
        private const val KEY_TEXT = "text"
        private const val ACTS = 12
        private const val PEOPLE = 10

        fun add(ctx: Context, at: Long? = null, text: String = ""): Intent = Intent(ctx, EventActivity::class.java).apply {
            if (at != null) putExtra(EXTRA_AT, at)
            if (text.isNotBlank()) putExtra(EXTRA_TEXT, text)
        }

        fun edit(ctx: Context, momentId: Long): Intent = Intent(ctx, EventActivity::class.java).putExtra(EXTRA_MOMENT, momentId)
    }
}
