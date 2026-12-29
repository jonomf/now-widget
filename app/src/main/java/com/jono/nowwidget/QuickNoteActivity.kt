package com.jono.nowwidget

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.jono.nowwidget.core.DiaryDay
import com.jono.nowwidget.core.EntryNote
import com.jono.nowwidget.core.FreeWrite
import com.jono.nowwidget.core.Moment
import com.jono.nowwidget.core.MomentKind

/**
 * The note box, in two modes.
 *
 * **Add** (every 📝 on the widget, the panel's ＋ Add note): the box starts empty and Save adds a
 * new note at the time it's saved, on what's on (a loose one while nothing is). The notes already on
 * the entry show read-only above the box, newest first with their times. Clear only clears the box;
 * saving it empty does nothing. Nothing that was there before is ever changed or removed.
 *
 * **Edit** ([EXTRA_MOMENT]: the panel's note text or its Edit): the box opens on that one note.
 * Save changes it in place (its time is kept); emptied, Save asks "Delete this note?" first.
 *
 * Typed words are never lost: leaving without Save (Close, a tap outside, Back, Home, another app)
 * keeps them ([EntryNote.leave]): a new note in add mode, the changed note in edit mode (emptied, the
 * note stays as it was). A rotation keeps the box open with what's in it, mode included.
 *
 * `[[` suggests links in both.
 */
class QuickNoteActivity : Activity() {
    private lateinit var input: EditText
    private lateinit var dialog: AlertDialog
    /** The entry the note is for (null: the idle stretch since [since]). Fixed when the box opens. */
    private var entryId: Long? = null
    private var since: Long = 0L
    /** Edit mode: the note being edited. Null in add mode. */
    private var editId: Long? = null
    /** Saved, deleted or kept already: leaving doesn't save it again. */
    private var handled = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        open(savedInstanceState)
    }

    /** Tapped again while open (it's singleTask): start over on what's on now. */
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

    /** Never left behind, stale, for a later tap to bring back; a rotation keeps it. */
    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) {
            keep()
            finish()
        }
    }

    private fun open(s: Bundle?) {
        val now = System.currentTimeMillis()
        handled = false
        // The flow's 📝: the flow ends on the widget, and this adds a note on what you just switched to.
        if (s == null && intent.getBooleanExtra(EXTRA_FROM_FLOW, false)) {
            CheckIn.end(this)
            WidgetRenderer.refresh(this)
        }
        editId = if (s != null && s.containsKey(KEY_EDIT)) s.getLong(KEY_EDIT).takeIf { it >= 0 }
        else intent.getLongExtra(EXTRA_MOMENT, -1L).takeIf { it >= 0 }
        val editing = editId?.let { id -> Store.momentById(this, id) }
        if (editId != null && editing == null) {
            // Gone meanwhile (deleted in the timeline or on the PC): add a new one instead.
            editId = null
        }
        val cur = Store.current(this)
        entryId = when {
            s != null && s.containsKey(KEY_ENTRY) -> s.getLong(KEY_ENTRY).takeIf { it >= 0 }
            editing != null -> editing.entryId
            else -> cur?.id
        }
        since = Store.idleSince(this) ?: DiaryDay.start(now)
        val entry = entryId?.let { id -> if (id == cur?.id) cur else Store.entryById(this, id) }
        val act = entry?.let { e -> Store.allActs(this).firstOrNull { it.id == e.activityId } }

        input = EditText(this).apply {
            hint = if (editing != null) "The note" else "What is it? Type or tap the mic"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            minLines = 1
            maxLines = 6
            setText(s?.getString(KEY_TEXT) ?: editing?.text ?: "")
        }
        val rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        NoteLinkAssist(this, input, rows)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            if (editing == null) addEarlier(this, now)
            addView(input)
            // Something that happened, rather than about what's on: the event box, with these words.
            if (editing == null) addView(WrapLayout(this@QuickNoteActivity).apply {
                addView(this@QuickNoteActivity.chip("Make it an event: what, who…", false) {
                    handled = true
                    startActivity(EventActivity.add(this@QuickNoteActivity, text = input.text.toString()))
                    dialog.dismiss()
                }.apply { textSize = 13f })
            })
            addView(ScrollView(this@QuickNoteActivity).apply { addView(rows) })
        }
        val what = if (act == null) "nothing on" else act.emoji + " " + FreeWrite.name(entry?.title, act)
        val title = if (editing != null) "📝 Edit note · " + Fmt.time(this, editing.ts) else if (act == null) "📝 New note · nothing on" else "📝 $what"
        dialog = AlertDialog.Builder(this)
            .setTitle(title)
            .setView(box)
            .setPositiveButton("Save", null)
            .setNeutralButton("Clear", null)
            .setNegativeButton("Close", null)
            .setOnDismissListener {
                keep()
                finish()
            }
            .create()
        dialog.window?.setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        )
        dialog.show()
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener { save() }
        // Clear only empties the box and stays open.
        dialog.getButton(DialogInterface.BUTTON_NEUTRAL).setOnClickListener {
            input.setText("")
            input.requestFocus()
        }
        input.requestFocus()
        input.setSelection(input.text.length)
    }

    /** The notes already on the entry (or the idle stretch), newest first, read-only, above the box. */
    private fun addEarlier(box: LinearLayout, now: Long) {
        val id = entryId
        val ms = if (id != null) Store.momentsOf(this, id) else Store.moments(this, since, now + 1)
        val earlier = EntryNote.earlier(ms, id, since)
        if (earlier.isEmpty()) return
        val shown = earlier.take(MAX_EARLIER)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        shown.forEach { m ->
            list.addView(TextView(this).apply {
                text = Fmt.time(this@QuickNoteActivity, m.ts) + "  " + m.text.trim()
                textSize = 13f
                alpha = 0.75f
                maxLines = 3
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(0, dp(2), 0, dp(2))
            })
        }
        if (earlier.size > shown.size) list.addView(TextView(this).apply {
            text = "+" + (earlier.size - shown.size) + " earlier (in the timeline)"
            textSize = 12f
            alpha = 0.6f
        })
        // Keep the box itself on screen above the keyboard: a long list scrolls in ~4 lines.
        val tall = shown.size > 3 || shown.any { it.text.length > 80 }
        box.addView(ScrollView(this).apply { addView(list) }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, if (tall) dp(96) else LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { bottomMargin = dp(6) })
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putLong(KEY_ENTRY, entryId ?: -1L)
        outState.putLong(KEY_EDIT, editId ?: -1L)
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

    /** Leaving without Save: what was typed is kept (see [EntryNote.leave]); never a delete. Once only. */
    private fun keep() {
        if (handled || !::input.isInitialized) return
        handled = true
        val text = EntryNote.clean(input.text.toString())
        val id = editId
        val note = id?.let { Store.momentById(this, it) }?.takeIf { it.kind != MomentKind.TRACKER }
        when (EntryNote.leave(note, text, editing = id != null)) {
            EntryNote.Save.CREATE -> addNew(text)
            EntryNote.Save.UPDATE -> Store.updateMoment(this, note!!, note.ts, text, note.moodId, note.tags)
            else -> return
        }
        Toast.makeText(this, if (id == null) "Note saved" else "Note change saved", Toast.LENGTH_SHORT).show()
        WidgetRenderer.refresh(this)
    }

    private fun save() {
        val text = EntryNote.clean(input.text.toString())
        val id = editId
        if (id == null) {
            if (EntryNote.add(text) == EntryNote.Save.CREATE) addNew(text)
            done()
            return
        }
        // Read again: the hub or the timeline may have changed or removed it meanwhile.
        val note = Store.momentById(this, id)?.takeIf { it.kind != MomentKind.TRACKER }
        when (EntryNote.edit(note, text)) {
            EntryNote.Save.CREATE -> {
                addNew(text)
                Toast.makeText(this, "That note was removed meanwhile, so this is a new one", Toast.LENGTH_LONG).show()
            }
            EntryNote.Save.UPDATE -> Store.updateMoment(this, note!!, note.ts, text, note.moodId, note.tags)
            EntryNote.Save.ASK_DELETE -> {
                AlertDialog.Builder(this)
                    .setMessage("Delete this note?")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Delete") { _, _ ->
                        handled = true
                        if (Store.deleteMoment(this, id, confirmedNote = true)) {
                            Toast.makeText(this, "Note deleted", Toast.LENGTH_SHORT).show()
                        }
                        done()
                    }
                    .show()
                return
            }
            else -> {}
        }
        done()
    }

    /** A new note at now, on the entry the box was opened for; if that went away, on what's on now. */
    private fun addNew(text: String) {
        val id = entryId
        val gone = id != null && Store.entryById(this, id) == null
        val on = if (gone) Store.current(this)?.id else id
        Store.addMoment(this, System.currentTimeMillis(), "", text, null, emptyList(), on)
        if (gone) Toast.makeText(this, "That activity was removed, so the note went on what's on now", Toast.LENGTH_LONG).show()
    }

    private fun done() {
        handled = true
        WidgetRenderer.refresh(this)
        dialog.dismiss()
    }

    companion object {
        /** Edit this one note (moment id). Without it the box adds a new note. */
        const val EXTRA_MOMENT = "moment"
        /** The check-in flow's 📝: end the flow, then add a note. */
        const val EXTRA_FROM_FLOW = "from_flow"
        private const val KEY_EDIT = "edit"
        private const val KEY_ENTRY = "entry"
        private const val KEY_TEXT = "text"
        private const val MAX_EARLIER = 6

        fun add(ctx: Context): Intent = Intent(ctx, QuickNoteActivity::class.java)

        fun edit(ctx: Context, momentId: Long): Intent =
            Intent(ctx, QuickNoteActivity::class.java).putExtra(EXTRA_MOMENT, momentId)
    }
}
