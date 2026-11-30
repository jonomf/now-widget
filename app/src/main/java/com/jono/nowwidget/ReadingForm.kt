package com.jono.nowwidget

import android.content.Context
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.jono.nowwidget.core.Tracker
import com.jono.nowwidget.core.TrackerKind
import com.jono.nowwidget.core.Trackers

/** What's typed or chosen for one reading, kept outside the views so a redraw doesn't lose it. */
class ReadingDraft(var value: String = "", var amountText: String = "", var note: String = "")

/**
 * The inputs for one reading of [t], in plain views: a pick's choice chips (and its amount, when it
 * has a unit), a number's − field ＋, a text's field. A toggle or a time needs nothing here. Every
 * change goes into [draft] at once, so the panel can redraw without losing it.
 */
class ReadingForm(private val ctx: Context, private val t: Tracker, private val draft: ReadingDraft) {
    val view: LinearLayout = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

    /** Whether there's anything to fill in at all. */
    val hasInputs: Boolean get() = t.kind == TrackerKind.PICK || t.kind == TrackerKind.NUMBER || t.kind == TrackerKind.TEXT || Trackers.hasNote(t)

    init {
        when (t.kind) {
            TrackerKind.PICK -> {
                pick()
                if (Trackers.hasAmount(t)) amount(step = Trackers.amountStep(t), hint = t.unit.trim() + " (optional)")
            }
            TrackerKind.NUMBER -> amount(step = Trackers.amountStep(t), hint = t.unit.trim().ifEmpty { "number" })
            TrackerKind.TEXT -> text()
        }
        if (Trackers.hasNote(t)) noteField()
    }

    /** The reading's own note (a toggle's: "with food"); "" for none. */
    fun note(): String = draft.note.trim()

    fun value(): String = draft.value

    fun amount(): Double? = Trackers.parseAmount(draft.amountText)

    fun valid(): Boolean = Trackers.valid(t, value(), amount())

    private fun pick() {
        val wrap = WrapLayout(ctx)
        val chips = ArrayList<Pair<String, TextView>>()
        // A value no longer among the options (renamed since) still shows, chosen.
        val options = if (draft.value.isNotBlank() && t.options.none { it == draft.value }) t.options + draft.value else t.options
        options.forEach { o ->
            val c = ctx.chip(o, o == draft.value) {
                draft.value = if (draft.value == o) "" else o
                chips.forEach { (name, v) -> ctx.setChipOn(v, name == draft.value) }
            }
            chips.add(o to c)
            wrap.addView(c)
        }
        if (options.isEmpty()) view.addView(ctx.note("No choices yet: add some in Settings → Trackers."))
        view.addView(wrap)
    }

    private fun amount(step: Int, hint: String) {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val field = EditText(ctx).apply {
            this.hint = hint
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
            setText(draft.amountText)
            gravity = Gravity.CENTER
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    draft.amountText = s?.toString() ?: ""
                }
            })
        }
        fun bump(by: Int) {
            val min = if (t.kind == TrackerKind.PICK) 0.0 else null
            val next = Trackers.number(Trackers.step(Trackers.parseAmount(draft.amountText), by, min))
            field.setText(next)
            field.setSelection(next.length)
        }
        row.addView(ctx.chip("−$step", false) { bump(-step) })
        row.addView(field, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(ctx.chip("＋$step", false) { bump(step) })
        if (t.unit.isNotBlank()) row.addView(TextView(ctx).apply {
            text = t.unit
            textSize = 14f
            setPadding(ctx.dp(8), 0, 0, 0)
        })
        view.addView(row)
    }

    private fun noteField() {
        view.addView(EditText(ctx).apply {
            hint = "Note (optional)"
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setText(draft.note)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    draft.note = s?.toString() ?: ""
                }
            })
        })
    }

    private fun text() {
        view.addView(EditText(ctx).apply {
            hint = t.name
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setText(draft.value)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    draft.value = s?.toString() ?: ""
                }
            })
        })
    }
}
