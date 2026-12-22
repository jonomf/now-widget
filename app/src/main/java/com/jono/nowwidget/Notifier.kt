package com.jono.nowwidget

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.widget.RemoteViews
import com.jono.nowwidget.core.CheckInFlow
import com.jono.nowwidget.core.FlowCell
import com.jono.nowwidget.core.FlowControl
import com.jono.nowwidget.core.FlowState
import com.jono.nowwidget.core.PlanSteps
import com.jono.nowwidget.core.Together

/**
 * The lock screen buttons. A notification works on every Android version, and its buttons run
 * without unlocking because they only send a broadcast to this app.
 */
object Notifier {
    private const val CHANNEL = "now_quiet"
    /** The first channel was default importance; Android won't lower an existing channel. */
    private const val OLD_CHANNEL = "now_status"
    private const val ID = 1
    private const val BIG_COLS = 5
    private const val BIG_ROWS = 3
    private const val BIG_PEOPLE = 5
    private const val BIG_FLOW_ROWS = 2

    fun update(ctx: Context, s: Snapshot) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (!Prefs.lockNotification(ctx)) {
            nm.cancel(ID)
            return
        }
        if (!nm.areNotificationsEnabled()) return
        ensureChannel(nm)

        // Where and who may show here (their names already do); how you feel never does: on the
        // feeling step the notification is back to the usual buttons.
        val flow = s.flow?.takeIf { CheckInFlow.onLockScreen(it) }
        // A plan step's title may be private: "Planned step" here unless he allows it.
        val name = s.lockName(Prefs.planTitlesOnLock(ctx))
        val title = s.act?.let { a -> if (flow != null) a.emoji + " " + CheckInFlow.head(flow, name) else Together.label(name, a.emoji, s.extras, emoji = true) }
            ?: "Nothing right now"
        val b = Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(title)
            .setSubText(title)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setCategory(Notification.CATEGORY_STATUS)
            .setContentIntent(WidgetRenderer.openApp(ctx))
            .setDeleteIntent(NowWidget.dismissedIntent(ctx))
            .setStyle(Notification.DecoratedCustomViewStyle())
            .setCustomContentView(if (flow != null) flowCollapsed(ctx, s, flow) else collapsed(ctx, s))
            .setCustomBigContentView(if (flow != null) flowExpanded(ctx, s, flow) else expanded(ctx, s))

        val since = s.cur?.start ?: s.idleSince
        if (since != null) {
            b.setWhen(since).setShowWhen(true).setUsesChronometer(true)
        } else {
            b.setShowWhen(false)
        }
        nm.notify(ID, b.build())
    }

    private fun ensureChannel(nm: NotificationManager) {
        if (nm.getNotificationChannel(OLD_CHANNEL) != null) nm.deleteNotificationChannel(OLD_CHANNEL)
        if (nm.getNotificationChannel(CHANNEL) != null) return
        // Silent: no sound, buzz or pop-up, ever. It changes every time you tap.
        val c = NotificationChannel(CHANNEL, "Lock screen buttons", NotificationManager.IMPORTANCE_LOW)
        c.setSound(null, null)
        c.enableVibration(false)
        c.setShowBadge(false)
        c.lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        nm.createNotificationChannel(c)
    }

    /** The plan's step as the lock screen shows it: no title, no time and no next step's title, unless he allows them. */
    private fun lockPlan(ctx: Context, s: Snapshot): PlanSteps.Offer? {
        // What's only coming up stays off the lock screen.
        val o = s.plan?.takeIf { it.phase != PlanSteps.Phase.NEXT } ?: return null
        // Mom's shower or walk tick is for the widget and the recap only, never the lock screen.
        if (Prefs.planTitlesOnLock(ctx)) {
            val buttons = o.buttons.filter { it.tap != PlanSteps.Tap.TICK }
            return if (buttons.isEmpty()) null else o.copy(buttons = buttons)
        }
        return PlanSteps.generic(o, PLANNED_STEP)
    }

    private fun collapsed(ctx: Context, s: Snapshot): RemoteViews {
        val rv = RemoteViews(ctx.packageName, R.layout.notif_collapsed)
        rv.removeAllViews(R.id.row)
        val step = lockPlan(ctx, s)?.let { WidgetRenderer.planSlot(ctx, R.layout.slot, it) }
        if (step != null) rv.addView(R.id.row, step)
        s.picks(Prefs.lockButtons(ctx) - (if (step != null) 1 else 0)).forEach { a ->
            rv.addView(R.id.row, WidgetRenderer.slot(ctx, R.layout.slot, a, a.id == s.act?.id, extra = s.extras.any { it.id == a.id }))
        }
        return rv
    }

    /** One row: the best chips, then Next (Where: tapping a place is already Next). */
    private fun flowCollapsed(ctx: Context, s: Snapshot, flow: FlowState): RemoteViews {
        val rv = RemoteViews(ctx.packageName, R.layout.notif_collapsed)
        val n = maxOf(2, Prefs.lockButtons(ctx))
        val cells = CheckInFlow.window(s.flowOptions, n - 1).map { FlowCell(it) }
        // notif_collapsed is itself the row: the chips, then Next as a real button.
        rv.removeAllViews(R.id.row)
        WidgetRenderer.flowRow(ctx, rv, R.id.row, R.layout.slot, flow.step, cells)
        rv.addView(R.id.row, WidgetRenderer.flowButton(ctx, flow.step, FlowControl.NEXT))
        return rv
    }

    private fun flowExpanded(ctx: Context, s: Snapshot, flow: FlowState): RemoteViews {
        val rv = RemoteViews(ctx.packageName, R.layout.notif_big)
        val view = CheckInFlow.block(flow, "", s.flowOptions, BIG_COLS, BIG_FLOW_ROWS)
        rv.setViewVisibility(R.id.plan_box, android.view.View.GONE)
        WidgetRenderer.startedRow(ctx, rv, R.id.started_box, s, WidgetRenderer.StartedMode.NOTIF)
        WidgetRenderer.flowGrid(ctx, rv, R.id.grid, R.layout.row_fixed, R.layout.slot, view.copy(steps = null))
        rv.removeAllViews(R.id.people_row)
        rv.setViewVisibility(R.id.people_row, android.view.View.GONE)
        return rv
    }

    private fun expanded(ctx: Context, s: Snapshot): RemoteViews {
        val rv = RemoteViews(ctx.packageName, R.layout.notif_big)
        WidgetRenderer.planBox(ctx, rv, R.id.plan_box, lockPlan(ctx, s), 3, twoLines = true, widthDp = 320f)
        // Start-time chips: times and activity names are on the lock screen already; never moods.
        WidgetRenderer.startedRow(ctx, rv, R.id.started_box, s, WidgetRenderer.StartedMode.NOTIF)
        // An expanded notification can't grow: the step's two lines take a row of buttons.
        WidgetRenderer.grid(ctx, rv, R.id.grid, R.layout.row_fixed, R.layout.slot, s, BIG_COLS, if (lockPlan(ctx, s) != null) BIG_ROWS - 1 else BIG_ROWS)
        WidgetRenderer.people(ctx, rv, R.id.people_row, s, BIG_PEOPLE, names = true)
        return rv
    }
}
