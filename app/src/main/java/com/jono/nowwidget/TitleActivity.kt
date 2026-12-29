package com.jono.nowwidget

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import com.jono.nowwidget.core.FreeWrite
import com.jono.nowwidget.core.IDLE

/**
 * "Which game?": what exactly the activity is, on the entry that's on (or [EXTRA_ENTRY]). It fills in the
 * entry's title; the activity, its people and its time stay as they are. The titles used with the same
 * activity before are a tap away. Saved empty, the entry is just its activity again.
 */
class TitleActivity : Activity() {
    private lateinit var input: EditText
    private lateinit var picks: WrapLayout
    private lateinit var dialog: AlertDialog
    private var entryId = -1L
    private var recent: List<String> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        open(savedInstanceState)
    }

    /** Asked for again while open (it's singleTask): start over on what's on now. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        close()
        open(null)
    }

    private fun open(s: Bundle?) {
        val asked = s?.getLong(KEY_ENTRY) ?: intent.getLongExtra(EXTRA_ENTRY, -1L)
        val e = if (asked >= 0) Store.entryById(this, asked) else Store.current(this)
        val act = e?.takeIf { it.activityId != IDLE }?.let { x -> Store.allActs(this).firstOrNull { it.id == x.activityId } }
        if (e == null || act == null) {
            Toast.makeText(this, "Nothing's on right now", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        entryId = e.id
        recent = FreeWrite.specifics(Store.titleUses(this), act.id)
        input = EditText(this).apply {
            hint = "Its name"
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setImeOptions(EditorInfo.IME_ACTION_DONE)
            setText(s?.getString(KEY_TEXT) ?: e.title ?: "")
            setSelection(text.length)
            setOnEditorActionListener { _, action, _ ->
                if (action == EditorInfo.IME_ACTION_DONE) {
                    save(text.toString())
                    true
                } else false
            }
        }
        picks = WrapLayout(this)
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) = suggest(e.title)
        })
        suggest(e.title)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(input)
            addView(ScrollView(this@TitleActivity).apply { addView(picks) })
        }
        dialog = AlertDialog.Builder(this)
            .setTitle((act.emoji + " " + FreeWrite.ask(act.name)).trim())
            .setView(box)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save", null)
            .setOnDismissListener { finish() }
            .create()
        dialog.window?.setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        )
        dialog.show()
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener { save(input.text.toString()) }
        input.requestFocus()
    }

    /** The earlier ones that match what's typed; all of them while it's still what it was. */
    private fun suggest(was: String?) {
        picks.removeAllViews()
        val typed = input.text.toString()
        FreeWrite.matching(recent, if (FreeWrite.same(typed, was)) "" else typed).forEach { t ->
            picks.addView(chip(t, FreeWrite.same(t, was)) { save(t) })
        }
    }

    private fun save(text: String) {
        Store.setTitle(this, entryId, text)
        WidgetRenderer.refresh(this)
        dialog.dismiss()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (!::input.isInitialized) return
        outState.putLong(KEY_ENTRY, entryId)
        outState.putString(KEY_TEXT, input.text.toString())
    }

    private fun close() {
        if (::dialog.isInitialized) {
            dialog.setOnDismissListener(null)
            dialog.dismiss()
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) finish()
    }

    override fun onDestroy() {
        close()
        super.onDestroy()
    }

    companion object {
        /** The entry (its id); left out: what's on now. */
        const val EXTRA_ENTRY = "entry"
        private const val KEY_ENTRY = "entry"
        private const val KEY_TEXT = "text"

        fun of(ctx: Context, entryId: Long): Intent = Intent(ctx, TitleActivity::class.java).putExtra(EXTRA_ENTRY, entryId)
    }
}
