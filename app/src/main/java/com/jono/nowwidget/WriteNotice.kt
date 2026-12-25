package com.jono.nowwidget

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobScheduler
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.jono.nowwidget.core.DayRecap
import com.jono.nowwidget.core.DiaryDay
import com.jono.nowwidget.core.LinkKind
import com.jono.nowwidget.core.ObsidianDay
import com.jono.nowwidget.core.PlanDay
import com.jono.nowwidget.core.Recap
import com.jono.nowwidget.core.WeekNote
import com.jono.nowwidget.core.WriteReminder
import com.jono.nowwidget.core.WriteReminder.Item

/**
 * The writing reminders: "Write about today" every evening, "Write about your week" on Sunday after
 * dinner, on one gentle channel. When they come is decided in core/WriteReminder.kt; this shows
 * them and sets the next look. The words are counts at most ("2 steps unmarked · 2 gaps to fill first"), never what,
 * where, who or a feeling, so they're fine on the lock screen.
 */
object WriteNotice {
    private const val CHANNEL = "now_write"
    /** The silent recap notification this replaces, with its job. */
    private const val OLD_CHANNEL = "now_recap"
    private const val OLD_JOB_ID = 4213
    private const val ID = 2

    private const val WINDOW_MS = 10L * 60_000L
    private const val MIN_SHOWN_MS = 2L * 60 * 60_000L

    private val lock = Any()

    /** The recap of the diary day containing [dayMs] (off the main thread: it reads the day). */
    fun recap(ctx: Context, dayMs: Long, now: Long = System.currentTimeMillis()): DayRecap {
        val day = DiaryDay.start(dayMs)
        val end = DiaryDay.add(day, 1)
        val places = Store.allLinks(ctx).filter { it.kind == LinkKind.PLACE }.map { it.id }.toSet()
        return Recap.build(
            dayStart = day,
            dayEnd = end,
            entries = Store.dayEntries(ctx, day, end),
            moments = Store.moments(ctx, day, end),
            now = now,
            otherId = Store.otherActivityIfAny(ctx),
            placeIds = places,
            settings = Prefs.recapSettings(ctx),
        )
    }

    /** Shows what's due and sets the next look. [settle]: a setting changed, so a time already past today is for tomorrow. */
    fun run(ctx: Context, settle: Boolean = false) {
        synchronized(lock) {
            val now = System.currentTimeMillis()
            val s = Prefs.writeSettings(ctx)
            val had = Prefs.writeState(ctx)
            var st = had ?: WriteReminder.State()
            val dinner = if (WriteReminder.watching(now, s, st)) Store.dinnerEnd(ctx, now) else null
            // The first time ever too: installing this at 10pm isn't a reason to buzz.
            if (settle || had == null) st = WriteReminder.settle(now, s, st, dinner)
            val step = WriteReminder.decide(now, s, st, dinner)
            Prefs.setWriteState(ctx, step.state)
            setAlarm(ctx, step.next, now)
            if (step.show.isNotEmpty()) {
                // Its list is ready in the vault by the time he opens the week's note.
                step.show.filter { it.what == WriteReminder.WEEK }.forEach { ObsidianExport.writeWeekSoon(ctx, it.key) }
                show(ctx, step.show, step.alert)
            }
        }
    }

    /** [run] on its own thread: app open, boot, an update, a new time zone or clock, a settings change. */
    fun schedule(ctx: Context, settle: Boolean = false) {
        val app = ctx.applicationContext
        app.getSystemService(NotificationManager::class.java)?.let { ensureChannel(it) }
        app.getSystemService(JobScheduler::class.java)?.cancel(OLD_JOB_ID)
        Thread { quietly { run(app, settle) } }.start()
    }

    /** The log changed (every redraw calls this): on a Sunday evening, dinner may have ended. */
    fun logChanged(ctx: Context) {
        val st = Prefs.writeState(ctx) ?: return
        if (WriteReminder.watching(System.currentTimeMillis(), Prefs.writeSettings(ctx), st)) schedule(ctx)
    }

    fun later(ctx: Context) = change(ctx) { WriteReminder.later(System.currentTimeMillis(), it) }
    fun skip(ctx: Context) = change(ctx) { WriteReminder.skip(it) }

    /** He's writing about [item]: off the notification; the other one stays. */
    fun wrote(ctx: Context, item: Item) = change(ctx) { WriteReminder.wrote(item, it) }

    private fun change(ctx: Context, f: (WriteReminder.State) -> WriteReminder.State) {
        synchronized(lock) {
            val st = f(Prefs.writeState(ctx) ?: WriteReminder.State())
            Prefs.setWriteState(ctx, st)
            if (st.showing.isEmpty()) ctx.getSystemService(NotificationManager::class.java)?.cancel(ID)
            else show(ctx, st.showing, alert = false)
            run(ctx)
        }
    }

    /** The recap was used: the count of gaps on the notification, if one is up, is redone quietly. */
    fun redraw(ctx: Context) {
        val app = ctx.applicationContext
        Thread {
            quietly { synchronized(lock) {
                val nm = app.getSystemService(NotificationManager::class.java)
                val items = Prefs.writeState(app)?.showing.orEmpty()
                if (items.isNotEmpty() && nm != null && nm.activeNotifications.any { it.id == ID }) show(app, items, alert = false)
            } }
        }.start()
    }

    fun blocked(ctx: Context): Boolean = ctx.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() != true

    /** Settings → "Show it now": today's, and the week's on a Sunday. Tonight's still comes. */
    fun test(ctx: Context) {
        synchronized(lock) {
            val now = System.currentTimeMillis()
            val (y, m, d) = DiaryDay.date(now)
            val items = listOfNotNull(
                Item(WriteReminder.DAY, ObsidianDay.key(y, m, d)),
                Item(WriteReminder.WEEK, WeekNote.key(y, m, d)).takeIf { WeekNote.isSunday(y, m, d) },
            )
            Prefs.setWriteState(ctx, (Prefs.writeState(ctx) ?: WriteReminder.State()).copy(showing = items, shownAt = 0L))
            show(ctx, items, alert = true)
        }
    }

    private inline fun quietly(block: () -> Unit) {
        try {
            block()
        } catch (e: Throwable) {
            // Looked at again at the next app open, change or alarm.
        }
    }

    // --- Showing it ---

    private fun show(ctx: Context, items: List<Item>, alert: Boolean) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        if (!nm.areNotificationsEnabled()) return
        ensureChannel(nm)
        val now = System.currentTimeMillis()
        val day = items.firstOrNull { it.what == WriteReminder.DAY }
        val start = day?.let { dayStart(it.key) }
        // Closing the day: plan steps that still need a Done or a Skip (a count only).
        val steps = if (start == null) 0 else unmarkedSteps(ctx, start, now)
        val recap = if (start != null && Prefs.gapHints(ctx)) recap(ctx, start, now) else null
        val gaps = recap != null && WriteReminder.hint(recap).isNotEmpty()
        val hint = WriteReminder.hint(recap, steps)
        // Steps to mark first open their small screen (which has Write too); gaps to fill, the recap.
        val open = when {
            steps > 0 && start != null -> stepsIntent(ctx, start)
            gaps && day != null -> recapIntent(ctx, day)
            else -> writeIntent(ctx, items.first())
        }
        if (alert) nm.cancel(ID)
        val b = Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(WriteReminder.title(items))
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setCategory(Notification.CATEGORY_REMINDER)
            // It sounds once: changing one that's up is silent.
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .setDeleteIntent(broadcast(ctx, WriteReceiver.SKIP))
            // About a day that's over: gone at 4am (one put off until late stays a while).
            .setTimeoutAfter(maxOf(MIN_SHOWN_MS, DiaryDay.add(DiaryDay.start(now), 1) - now))
        if (hint.isNotEmpty()) b.setContentText(hint)
        fun action(label: String, pi: PendingIntent) = b.addAction(Notification.Action.Builder(null, label, pi).build())
        if (items.size == 1 && steps > 0 && start != null) {
            // Android shows three: marking first, Write, Later. Swiping it away is Skip.
            action(if (steps == 1) "Mark step" else "Mark steps", stepsIntent(ctx, start))
            action("Write", writeIntent(ctx, items[0]))
            action("Later", broadcast(ctx, WriteReceiver.LATER))
        } else if (items.size == 1) {
            action("Write", writeIntent(ctx, items[0]))
            action("Later", broadcast(ctx, WriteReceiver.LATER))
            action("Skip", broadcast(ctx, WriteReceiver.SKIP))
        } else {
            // Android shows three: both to write, and Later. Swiping it away is Skip.
            items.take(2).forEach { action(if (it.what == WriteReminder.DAY) "Write today" else "Write week", writeIntent(ctx, it)) }
            action("Later", broadcast(ctx, WriteReceiver.LATER))
        }
        nm.notify(ID, b.build())
    }

    /** How many of the day's plan steps still need a mark ([PlanDay.unmarked]); 0 if that can't be read. */
    private fun unmarkedSteps(ctx: Context, dayStart: Long, now: Long): Int = try {
        PlanDay.unmarked(Store.planDay(ctx, dayStart, DiaryDay.add(dayStart, 1), now)).size
    } catch (e: Exception) {
        0
    }

    private fun stepsIntent(ctx: Context, dayStart: Long): PendingIntent = PendingIntent.getActivity(
        ctx, 18, StepsActivity.intent(ctx, dayStart), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun dayStart(key: String): Long? = ObsidianExport.parseKey(key)?.let { (y, m, d) -> DiaryDay.startOf(y, m, d) }

    private fun writeIntent(ctx: Context, item: Item): PendingIntent = PendingIntent.getActivity(
        ctx, 16, WriteActivity.intent(ctx, item), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun recapIntent(ctx: Context, item: Item): PendingIntent = PendingIntent.getActivity(
        ctx, 17,
        Intent(ctx, RecapActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(RecapActivity.EXTRA_DAY, dayStart(item.key) ?: -1L),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun broadcast(ctx: Context, action: String): PendingIntent = PendingIntent.getBroadcast(
        ctx, 0, Intent(action, Uri.parse("now://write/$action"), ctx, WriteReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** Makes the channel, so "Writing reminders" is in Android's settings from the start. */
    private fun ensureChannel(nm: NotificationManager) {
        if (nm.getNotificationChannel(OLD_CHANNEL) != null) nm.deleteNotificationChannel(OLD_CHANNEL)
        if (nm.getNotificationChannel(CHANNEL) != null) return
        val c = NotificationChannel(CHANNEL, "Writing reminders", NotificationManager.IMPORTANCE_DEFAULT)
        c.description = "Write about today, every evening, and about your week, on Sunday. Counts only."
        c.setShowBadge(false)
        c.lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        nm.createNotificationChannel(c)
    }

    /**
     * The next look, without exact alarms (no permission needed): within ten minutes of [at], and a second
     * one a little later that also comes while the phone lies asleep, when Android holds the first
     * back. Looking twice shows nothing twice.
     */
    private fun setAlarm(ctx: Context, at: Long?, now: Long) {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        val first = broadcast(ctx, WriteReceiver.TICK)
        val second = broadcast(ctx, WriteReceiver.TICK_IDLE)
        if (at == null) {
            am.cancel(first)
            am.cancel(second)
            return
        }
        val t = maxOf(at, now + 5_000L)
        am.setWindow(AlarmManager.RTC_WAKEUP, t, WINDOW_MS, first)
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t + 60_000L, second)
    }
}

/** The reminder's alarms and its Later and Skip buttons. */
class WriteReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val app = ctx.applicationContext
        val pending = goAsync()
        Thread {
            try {
                when (intent.action) {
                    TICK, TICK_IDLE -> WriteNotice.run(app)
                    LATER -> WriteNotice.later(app)
                    SKIP -> WriteNotice.skip(app)
                }
            } catch (e: Throwable) {
                // Looked at again at the next app open or change to the log.
            } finally {
                pending.finish()
            }
        }.start()
    }

    companion object {
        const val TICK = "com.jono.nowwidget.WRITE_TICK"
        const val TICK_IDLE = "com.jono.nowwidget.WRITE_TICK_IDLE"
        const val LATER = "com.jono.nowwidget.WRITE_LATER"
        const val SKIP = "com.jono.nowwidget.WRITE_SKIP"
    }
}
