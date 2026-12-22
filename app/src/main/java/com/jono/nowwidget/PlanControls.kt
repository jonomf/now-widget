package com.jono.nowwidget

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.text.format.DateFormat
import com.jono.nowwidget.core.Entry
import com.jono.nowwidget.core.MommaTick
import com.jono.nowwidget.core.Plan
import com.jono.nowwidget.core.PlanSteps

/**
 * The step of a Backplan plan on the widget, the panel and the lock screen: the glue between
 * core/PlanSteps.kt and the Store. Every change goes through the Store.
 */
object PlanControls {
    private const val DOUBLE_TAP_MS = 700L
    private var lastTapAt = 0L

    /**
     * What to show first now. [hush]: leave out the step "Something else" hid (the panel still shows it).
     * [tick]: with Mom's shower or walk to log in Momma Log, while it's offered ([MommaTick]).
     */
    fun offer(ctx: Context, plans: List<Plan>, latest: Entry?, now: Long, hush: Boolean, tick: Boolean = true): PlanSteps.Offer? {
        val o = if (plans.isEmpty()) null else {
            val h24 = DateFormat.is24HourFormat(ctx)
            PlanSteps.offer(plans, Store.stepStates(ctx), latest, Prefs.planUndo(ctx), if (hush) Prefs.planHush(ctx) else null, now) { ms, tz ->
                PlanSteps.clock(ms, tz, h24)
            }
        }
        return if (tick) MommaTick.withTick(o, MommaLink.shown(ctx, now), now) else o
    }

    /** A tap on one of the buttons, drawn for step [ref]. The caller redraws. */
    fun tap(ctx: Context, tap: PlanSteps.Tap, ref: String) {
        val now = System.currentTimeMillis()
        // "Done" comes up where "Doing it" was: a second tap of the same press isn't meant for it.
        if (now - lastTapAt in 0 until DOUBLE_TAP_MS) return
        lastTapAt = now
        when (tap) {
            PlanSteps.Tap.TICK -> {
                val i = MommaLink.intent(ctx, ref)
                if (ctx !is android.app.Activity) i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                ctx.startActivity(i)
                return
            }
            PlanSteps.Tap.DO -> Store.startStep(ctx, ref, now)
            PlanSteps.Tap.DONE -> Store.finishStep(ctx, ref, skip = false, now = now)
            PlanSteps.Tap.SKIP -> Store.finishStep(ctx, ref, skip = true, now = now)
            PlanSteps.Tap.UNDO -> Store.undoStep(ctx, now)
            PlanSteps.Tap.ELSE -> offer(ctx, Store.livePlans(ctx, now), Store.latestEntry(ctx), now, hush = false)
                ?.takeIf { it.ref == ref }?.let { Prefs.setPlanHush(ctx, it.hushKey) }
        }
        if (tap != PlanSteps.Tap.ELSE) Prefs.setPlanHush(ctx, null)
    }

    /** Sets the redraw for the next moment the step can change: one starting or getting late, or the undo running out. */
    fun schedule(ctx: Context, plans: List<Plan>, now: Long) {
        try {
            val undo = Prefs.planUndo(ctx)?.let { it.at + PlanSteps.UNDO_MS }?.takeIf { it > now }
            // Mom's tick goes away by itself.
            val tick = Prefs.mommaTick(ctx)?.let { it.shown + MommaTick.SHOW_MS }?.takeIf { it > now }
            PlanJob.schedule(ctx.applicationContext, listOfNotNull(PlanSteps.nextBoundary(plans, now), undo, tick).minOrNull(), now)
        } catch (e: RuntimeException) {
            // The widget's own refresh still catches up.
        }
    }
}

/** Redraws the widget when a plan's step starts, gets late or its undo runs out. No exact alarm, like the calendar's nudge. */
class PlanJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        val app = applicationContext
        Thread {
            // Set for later by this redraw; not from inside the job, whose own id that would stop.
            scheduledFor = 0L
            running = true
            try {
                WidgetRenderer.refresh(app)
            } catch (e: Throwable) {
                // The next redraw catches up.
            }
            jobFinished(params, false)
            running = false
            try {
                val now = System.currentTimeMillis()
                PlanControls.schedule(app, Store.livePlans(app, now), now)
                // A step coming within the hour: the hub is pulled more often from now on.
                HubSync.scheduleFast(app)
            } catch (e: Throwable) {
                // Set again by the next redraw.
            }
        }.start()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = false

    companion object {
        private const val JOB_ID = 4214
        private const val SLACK_MS = 60_000L
        @Volatile private var running = false
        /** The time the waiting job is for, so a redraw that changes nothing doesn't set it again. */
        @Volatile private var scheduledFor = 0L

        fun schedule(ctx: Context, at: Long?, now: Long) {
            if (running) return
            val scheduler = ctx.getSystemService(JobScheduler::class.java) ?: return
            if (at == null) {
                if (scheduledFor != 0L) scheduler.cancel(JOB_ID)
                scheduledFor = 0L
                return
            }
            if (at == scheduledFor && scheduler.getPendingJob(JOB_ID) != null) return
            val delay = maxOf(0L, at - now) + 1_000L
            scheduler.schedule(
                JobInfo.Builder(JOB_ID, ComponentName(ctx, PlanJob::class.java))
                    .setMinimumLatency(delay)
                    .setOverrideDeadline(delay + SLACK_MS)
                    .build()
            )
            scheduledFor = at
        }
    }
}
