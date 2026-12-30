package com.jono.nowwidget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.widget.RemoteViews
import kotlin.math.max
import kotlin.math.min

/**
 * The people garden widget: one cell per person, coloured by what they need (core/Garden.kt), from
 * 1×1 (dots) up. It's drawn as one picture at the widget's own size, since the number of people
 * changes. Tap it for the garden panel ([GardenActivity]).
 */
class GardenWidget : AppWidgetProvider() {

    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) = drawSoon(ctx)

    override fun onAppWidgetOptionsChanged(ctx: Context, mgr: AppWidgetManager, id: Int, options: Bundle) = drawSoon(ctx)

    /** The launcher asked (placed, resized, the periodic update): drawn now, keeping the receiver alive until it's done. */
    private fun drawSoon(ctx: Context) {
        val app = ctx.applicationContext
        val done = goAsync()
        handler.post {
            try { draw(app) } finally { done.finish() }
        }
    }

    companion object {
        private val thread by lazy { HandlerThread("garden").apply { start() } }
        private val handler by lazy { Handler(thread.looper) }
        private var pending: Runnable? = null

        /**
         * Redraws every garden widget (and Flick's garden bar) about a second after the last change, off the main thread (an
         * import changes thousands of things in a row: it's drawn once). Never throws.
         */
        fun refresh(ctx: Context) {
            try {
                val app = ctx.applicationContext
                synchronized(this) {
                    pending?.let { handler.removeCallbacks(it) }
                    val r = Runnable { draw(app) }
                    pending = r
                    handler.postDelayed(r, 1000)
                }
            } catch (e: Exception) {
                // Drawn at the next change.
            }
        }

        private fun draw(ctx: Context) {
            try {
                val mgr = AppWidgetManager.getInstance(ctx)
                val ids = mgr.getAppWidgetIds(ComponentName(ctx, GardenWidget::class.java))
                val flick = FlickLink.takesGarden(ctx)
                if (ids.isEmpty() && !flick) return
                val people = GardenData.people(ctx)
                if (flick) FlickLink.pushGarden(ctx, people)
                if (ids.isEmpty()) return
                val dm = ctx.resources.displayMetrics
                // Drawn at up to 2.5× (the update has a size limit), shown scaled to fit.
                val d = min(dm.density, 2.5f)
                val open = PendingIntent.getActivity(
                    ctx, 0,
                    Intent(ctx, GardenActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
                for (id in ids) {
                    val o = mgr.getAppWidgetOptions(id)
                    // Portrait size: the width it's at least, the height it's at most.
                    val wDp = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH).takeIf { it > 0 } ?: 180
                    val hDp = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT).takeIf { it > 0 } ?: 180
                    val w = max(40, wDp)
                    val h = max(40, hDp)
                    val bmp = Bitmap.createBitmap((w * d).toInt(), (h * d).toInt(), Bitmap.Config.ARGB_8888)
                    GardenArt.widget(Canvas(bmp), w * d, h * d, d, people)
                    val rv = RemoteViews(ctx.packageName, R.layout.widget_garden)
                    rv.setImageViewBitmap(R.id.garden_img, bmp)
                    rv.setContentDescription(R.id.garden_img, if (people.isEmpty()) "People garden: tap to add people"
                        else "People garden: " + com.jono.nowwidget.core.Garden.summary(people.map { it.state }))
                    rv.setOnClickPendingIntent(R.id.garden_root, open)
                    mgr.updateAppWidget(id, rv)
                }
            } catch (e: Exception) {
                // The widget keeps its last picture; the next change draws it again.
            }
        }
    }
}
