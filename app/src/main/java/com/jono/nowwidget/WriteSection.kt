package com.jono.nowwidget

import android.app.Activity
import android.app.TimePickerDialog
import android.content.Intent
import android.text.format.DateFormat
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.Toast
import com.jono.nowwidget.core.Recap
import com.jono.nowwidget.core.WriteReminder
import java.util.Calendar

/** Settings → "Writing reminders": every evening and Sunday (on/off, time), and what the recap counts as a gap. */
class WriteSection(private val a: Activity) {
    val view: LinearLayout = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
    private val dayTime = Button(a)
    private val weekTime = Button(a)
    private val gap = Button(a)

    init {
        view.addView(a.heading("Writing reminders"))
        view.addView(a.note(
            "One gentle notification every evening, and one on Sunday for the week. Write opens your own note in Obsidian; Later asks again in an hour. " +
                "They never show what you did, who with or how you felt. Change the sound in Android's settings, under \"Writing reminders\"."
        ))
        view.addView(switch("Write about today, every evening", Prefs.writeSettings(a).dayOn) { on -> change { it.copy(dayOn = on) } })
        dayTime.setOnClickListener { pick(Prefs.writeSettings(a).dayMinute) { m -> change { it.copy(dayMinute = m) } } }
        view.addView(dayTime)
        view.addView(switch("Write about your week, on Sunday", Prefs.writeSettings(a).weekOn) { on -> change { it.copy(weekOn = on) } })
        weekTime.setOnClickListener { pick(Prefs.writeSettings(a).weekMinute) { m -> change { it.copy(weekMinute = m) } } }
        view.addView(weekTime)
        view.addView(a.note("It comes when your dinner (Eat, started after 5pm) ends, or at this time if it hasn't by then."))
        view.addView(Button(a).apply {
            text = "Show it now"
            setOnClickListener { showNow() }
        })

        view.addView(a.label("Recap"))
        view.addView(switch("Say when there are gaps to fill first", Prefs.gapHints(a)) { on -> Prefs.setGapHints(a, on) })
        view.addView(a.note("\"2 gaps to fill first\" on the evening reminder: a tap on it then opens the recap. Counts only."))
        gap.setOnClickListener {
            val c = Recap.GAP_CHOICES
            val now = Prefs.recapSettings(a).minGapMinutes
            Prefs.setRecapMinGap(a, c[(c.indexOf(now) + 1) % c.size])
            refresh()
        }
        view.addView(gap)
        view.addView(switch("Count entries without a place", Prefs.recapSettings(a).countNoPlace) { on ->
            Prefs.setRecapNoPlace(a, on)
        })
        view.addView(a.note("Entries of 30 minutes or more with no place count as unlabelled."))
        view.addView(Button(a).apply {
            text = "Open recap"
            setOnClickListener { a.startActivity(Intent(a, RecapActivity::class.java)) }
        })
        refresh()
    }

    fun refresh() {
        val s = Prefs.writeSettings(a)
        dayTime.text = "Every evening at " + clock(s.dayMinute)
        weekTime.text = "Sunday after dinner, or at " + clock(s.weekMinute)
        gap.text = "Minimum gap: " + Prefs.recapSettings(a).minGapMinutes + " min"
    }

    private fun clock(m: Int): String = Fmt.time(a, Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, m / 60)
        set(Calendar.MINUTE, m % 60)
    }.timeInMillis)

    private fun change(f: (WriteReminder.Settings) -> WriteReminder.Settings) {
        Prefs.setWriteSettings(a, f(Prefs.writeSettings(a)))
        WriteNotice.schedule(a, settle = true)
        refresh()
    }

    private fun pick(m: Int, onPicked: (Int) -> Unit) {
        TimePickerDialog(a, { _, h, min -> onPicked(h * 60 + min) }, m / 60, m % 60, DateFormat.is24HourFormat(a)).show()
    }

    private fun showNow() {
        if (WriteNotice.blocked(a)) {
            Toast.makeText(a, "Notifications are off for Now. Turn them on in App info.", Toast.LENGTH_LONG).show()
            return
        }
        val app = a.applicationContext
        Thread {
            try {
                WriteNotice.test(app)
            } catch (e: RuntimeException) {
                // Nothing shown.
            }
        }.start()
    }

    private fun switch(label: String, on: Boolean, onChange: (Boolean) -> Unit) = Switch(a).apply {
        text = label
        textSize = 16f
        isChecked = on
        setPadding(0, a.dp(10), 0, a.dp(10))
        setOnCheckedChangeListener { _, checked -> onChange(checked) }
    }
}
