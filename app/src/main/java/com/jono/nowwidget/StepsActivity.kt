package com.jono.nowwidget

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.jono.nowwidget.core.DiaryDay
import com.jono.nowwidget.core.ObsidianDay
import com.jono.nowwidget.core.PlanDay
import com.jono.nowwidget.core.PlanSteps
import com.jono.nowwidget.core.WriteReminder

/**
 * Closing the day, from "Write about today": the day's plan steps that still need a mark
 * ([PlanDay.unmarked]: never started, or started and left), each with Done and Skipped, then Write.
 * A mark is the recap's ([Store.markStep]): it goes to the hub as usual, and Undo takes it back while
 * this is open. Nothing is ever marked by itself.
 */
class StepsActivity : Activity() {
    private var day = 0L
    private lateinit var list: LinearLayout
    /** Marked here, by ref: what Undo puts back. */
    private val marked = LinkedHashMap<String, Pair<String, PlanSteps.Change>>()
    private var steps: List<Pair<PlanDay.PlanWent, PlanDay.StepWent>> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val now = System.currentTimeMillis()
        val asked = intent.getLongExtra(EXTRA_DAY, -1L)
        day = DiaryDay.start(if (asked >= 0L) minOf(asked, now) else now)

        val pad = dp(20)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.widget_bg)
            setPadding(pad, pad, pad, pad)
        }
        col.addView(heading("Steps to mark").apply { setPadding(0, 0, 0, dp(6)) })
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(ScrollView(this).apply { addView(list) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val bottom = WrapLayout(this)
        bottom.addView(chip("Write", true) { write() })
        bottom.addView(chip("Close", false) { finish() })
        col.addView(bottom)
        setContentView(FrameLayout(this).apply {
            setPadding(dp(16), dp(48), dp(16), dp(48))
            addView(col, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        })
        load()
    }

    private fun load() {
        val app = applicationContext
        Thread {
            val now = System.currentTimeMillis()
            val found = try {
                PlanDay.unmarked(Store.planDay(app, day, DiaryDay.add(day, 1), now))
            } catch (e: Exception) {
                emptyList()
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                steps = found
                draw()
            }
        }.start()
    }

    private fun draw() {
        list.removeAllViews()
        val open = steps.filter { (pw, s) -> PlanSteps.ref(pw.plan.id, s.key) !in marked }
        if (open.isEmpty() && marked.isEmpty()) list.addView(note("Every step of the day is marked."))
        open.forEach { (pw, s) ->
            val ref = PlanSteps.ref(pw.plan.id, s.key)
            val tz = PlanDay.zone(pw.plan, s.plannedStart, java.util.TimeZone.getDefault())
            list.addView(TextView(this).apply {
                text = ObsidianDay.time(s.plannedStart, tz) + "–" + ObsidianDay.time(s.plannedEnd, tz) + " " + s.title
                textSize = 15f
                setPadding(dp(4), dp(8), dp(4), dp(0))
            })
            list.addView(TextView(this).apply {
                text = pw.plan.name + (if (s.went == PlanDay.Went.STARTED) " · started, not finished" else "")
                textSize = 13f
                alpha = 0.7f
                setPadding(dp(4), 0, dp(4), dp(2))
            })
            val row = WrapLayout(this)
            row.addView(chip("Done", false) { mark(pw, s, ref, skip = false) })
            row.addView(chip("Skipped", false) { mark(pw, s, ref, skip = true) })
            list.addView(row)
        }
        if (marked.isNotEmpty()) {
            list.addView(label("Marked"))
            marked.forEach { (ref, v) ->
                val row = WrapLayout(this)
                row.addView(TextView(this).apply {
                    text = v.first
                    textSize = 15f
                    setPadding(dp(4), dp(7), dp(8), dp(7))
                })
                row.addView(chip("Undo", false) { unmark(ref) })
                list.addView(row)
            }
        }
    }

    private fun mark(pw: PlanDay.PlanWent, s: PlanDay.StepWent, ref: String, skip: Boolean) {
        val app = applicationContext
        Thread {
            val c = try {
                Store.markStep(app, pw.plan, ref, skip)
            } catch (e: Exception) {
                null
            }
            WriteNotice.redraw(app)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (c != null) marked[ref] = (if (skip) "Skipped: " else "Done: ") + s.title to c
                if (c == null) load() else draw()
            }
        }.start()
    }

    private fun unmark(ref: String) {
        val c = marked.remove(ref)?.second ?: return
        val app = applicationContext
        Thread {
            try {
                Store.unmarkStep(app, c)
            } catch (e: Exception) {
                // It changed since: what's there now is shown.
            }
            WriteNotice.redraw(app)
            runOnUiThread { if (!isFinishing && !isDestroyed) load() }
        }.start()
    }

    private fun write() {
        val (y, m, d) = DiaryDay.date(day)
        startActivity(WriteActivity.intent(this, WriteReminder.Item(WriteReminder.DAY, ObsidianDay.key(y, m, d))))
        finish()
    }

    companion object {
        const val EXTRA_DAY = "day"

        fun intent(ctx: Context, dayStart: Long): Intent =
            Intent(ctx, StepsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(EXTRA_DAY, dayStart)
    }
}
