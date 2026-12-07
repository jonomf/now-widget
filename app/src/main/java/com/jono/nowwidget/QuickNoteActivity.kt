package com.jono.nowwidget

import android.app.Activity
import android.app.AlertDialog
import android.content.DialogInterface
import android.os.Bundle
import android.text.InputType
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import com.jono.nowwidget.core.DiaryDay
import com.jono.nowwidget.core.EntryNote
import com.jono.nowwidget.core.FreeWrite
import com.jono.nowwidget.core.Moment

/**
 * The note on what you're doing: one tap from the widget's 📝 (one-row sizes 3 cells and wider) or
 * the panel's Note row, straight to typing. The note is the activity's description (see
 * [EntryNote]): the box opens on it with all of it selected, so typing replaces it and a tap puts
 * the cursor in to change it. Save updates that note in place (its time is kept); Clear empties the
 * box; saving it empty removes the note. `[[` suggests links. While nothing is on, it's the idle
 * stretch's note. Older notes on the entry are left alone; the 📝 check-in box still reaches them.
 */
class QuickNoteActivity : Activity() {
    private lateinit var input: EditText
    private lateinit var dialog: AlertDialog
    /** The entry the note is for (null: the idle stretch since [since]). Fixed when the box opens. */
    private var entryId: Long? = null
    private var since: Long = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        open(savedInstanceState)
    }

    /** Tapped again while open (it's singleTask): start over on what's on now. */
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (::dialog.isInitialized) {
            dialog.setOnDismissListener(null)
            dialog.dismiss()
        }
        open(null)
    }

    /** Never left behind, stale, for a later tap to bring back; a rotation keeps it. */
    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) finish()
    }

    private fun open(s: Bundle?) {
        val now = System.currentTimeMillis()
        val cur = Store.current(this)
        entryId = if (s != null && s.containsKey(KEY_ENTRY)) s.getLong(KEY_ENTRY).takeIf { it >= 0 } else cur?.id
        since = Store.idleSince(this) ?: DiaryDay.start(now)
        val entry = entryId?.let { id -> if (id == cur?.id) cur else Store.entryById(this, id) }
        val act = entry?.let { e -> Store.allActs(this).firstOrNull { it.id == e.activityId } }
        val main = mainNow()

        input = EditText(this).apply {
            hint = "What is it? Type or tap the mic"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            minLines = 1
            maxLines = 6
            setText(s?.getString(KEY_TEXT) ?: main?.text ?: "")
        }
        val rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        NoteLinkAssist(this, input, rows)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(input)
            addView(ScrollView(this@QuickNoteActivity).apply { addView(rows) })
        }
        val title = if (act == null) "📝 Note · nothing on" else "📝 " + act.emoji + " " + FreeWrite.name(entry?.title, act)
        dialog = AlertDialog.Builder(this)
            .setTitle(title)
            .setView(box)
            .setPositiveButton("Save", null)
            .setNeutralButton("Clear", null)
            .setNegativeButton("Cancel", null)
            .setOnDismissListener { finish() }
            .create()
        dialog.window?.setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        )
        dialog.show()
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener { save() }
        // Clear empties the box and stays open: type the new words (Replace), or Save to remove the note.
        dialog.getButton(DialogInterface.BUTTON_NEUTRAL).setOnClickListener {
            input.setText("")
            input.requestFocus()
        }
        input.requestFocus()
        // All of it selected: typing replaces it, a tap puts the cursor in to change it.
        if (s == null) input.setSelection(0, input.text.length) else input.setSelection(input.text.length)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putLong(KEY_ENTRY, entryId ?: -1L)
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

    /** The note as it is now (read again: the hub or the timeline may have changed it meanwhile). */
    private fun mainNow(): Moment? {
        val id = entryId
        return if (id != null) Store.mainNote(this, id) else Store.idleNote(this, since, System.currentTimeMillis())
    }

    private fun save() {
        // The entry went away while the box was open (deleted in the timeline, or from the PC): the
        // words become a new note on what's on now, and no other note is changed or removed.
        val id = entryId
        val gone = id != null && Store.entryById(this, id) == null
        if (gone) entryId = Store.current(this)?.id
        val text = EntryNote.clean(input.text.toString())
        val main = if (gone) null else mainNow()
        when (EntryNote.save(main, text, entryGone = gone)) {
            EntryNote.Save.CREATE -> {
                Store.addMoment(this, System.currentTimeMillis(), "", text, null, emptyList(), entryId)
                if (gone) Toast.makeText(this, "That activity was removed, so the note went on what's on now", Toast.LENGTH_LONG).show()
            }
            EntryNote.Save.UPDATE -> Store.updateMoment(this, main!!, main.ts, text, null, emptyList())
            EntryNote.Save.DELETE -> {
                Store.deleteMoment(this, main!!.id)
                Toast.makeText(this, "Note removed", Toast.LENGTH_SHORT).show()
            }
            EntryNote.Save.NONE -> {}
        }
        WidgetRenderer.refresh(this)
        dialog.dismiss()
    }

    companion object {
        private const val KEY_ENTRY = "entry"
        private const val KEY_TEXT = "text"
    }
}
