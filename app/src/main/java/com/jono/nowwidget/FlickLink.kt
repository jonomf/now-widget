package com.jono.nowwidget

import android.app.BroadcastOptions
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import com.jono.nowwidget.core.Events
import com.jono.nowwidget.core.FlickGarden
import com.jono.nowwidget.core.FlickRing
import com.jono.nowwidget.core.IDLE
import com.jono.nowwidget.core.LinkKind

/**
 * Flick (com.jono.flick), the front door: Now hands it the ring ([FlickRing], docs/FLICK.md) whenever
 * it changes and applies what was picked, exactly as its own buttons would. Only Flick signed with
 * its own key (certificate SHA-256 pinned here, from flick-widget/keystore/flick.jks) gets the ring,
 * and only its answers are taken. Without Flick nothing is sent.
 */
object FlickLink {
    const val PKG = "com.jono.flick"
    const val ACTION_RING = "com.jono.flick.action.RING"
    /** The people garden, for the bar on Flick's first-touch widget. */
    const val ACTION_GARDEN = "com.jono.flick.action.GARDEN"
    const val ACTION_RING_REQUEST = "com.jono.nowwidget.action.RING_REQUEST"
    const val ACTION_DOING = "com.jono.nowwidget.action.DOING"
    /** Opens Flick's "what are you doing?" ring. */
    const val ACTION_WHEEL = "com.jono.flick.action.WHEEL"
    private const val WHEEL_ACTIVITY = "com.jono.flick.NowWheel"
    private const val PERMISSION_RING = "com.jono.flick.permission.RING"
    private const val CERT = "3F89159BCC57A8125131B6D49511BE9D54010D77B560B7450EEEC2681D140579"
    private val certBytes: ByteArray by lazy { CERT.chunked(2).map { it.toInt(16).toByte() }.toByteArray() }

    /** The last ring sent (when it was built aside), so an unchanged one isn't sent again. */
    @Volatile private var lastSent: Map<String, Any?>? = null

    /** Flick is installed, signed with its own key. */
    fun installed(ctx: Context): Boolean = try {
        ctx.packageManager.hasSigningCertificate(PKG, certBytes, PackageManager.CERT_INPUT_SHA256)
    } catch (e: Exception) {
        false
    }

    /** Whether [pkg] (a sender Android named) is Flick. */
    fun isFlick(ctx: Context, pkg: String?): Boolean = pkg == PKG && installed(ctx)

    /**
     * The widget's wheel button: opens Flick's ring, which Flick centres on the screen's width, level
     * with the button. Null (no button) without Flick, or with a Flick too old to take it.
     */
    fun wheel(ctx: Context): PendingIntent? = try {
        val i = Intent(ACTION_WHEEL).setClassName(PKG, WHEEL_ACTIVITY)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        if (!installed(ctx) || ctx.packageManager.resolveActivity(i, 0) == null ||
            ctx.checkSelfPermission(PERMISSION_RING) != PackageManager.PERMISSION_GRANTED
        ) null
        // Mutable, so the launcher can add where the button is on screen; it can only ever open Flick.
        else PendingIntent.getActivity(ctx, 16, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
    } catch (e: Exception) {
        null
    }

    /** The ring as the widget [s] shows things now. */
    fun ring(ctx: Context, s: Snapshot): Map<String, Any?> {
        val on = s.cur?.let { c ->
            s.act?.let {
                val with = if (c.links.isEmpty()) emptyList()
                else Store.allLinks(ctx).filter { l -> l.kind == LinkKind.PERSON && l.id in c.links }
                FlickRing.On(it, c.title, c.start, forStep = c.plan != null, s.extras, with, s.place, s.context, alone = Prefs.aloneEntry(ctx) == c.id)
            }
        }
        val moods = Store.allMoods(ctx)
        val recent = Store.moments(ctx, s.now - 24 * 3600_000L, s.now + 1)
        // The last feeling, if it's from the last day.
        val felt = FlickRing.lastFelt(recent, moods, Store.allTags(ctx))
        val day = FlickRing.day(Store.spans(ctx, Fmt.today(), s.now), s.cur?.id, Store.allActs(ctx), Store.allLinks(ctx), recent, moods)
        val events = FlickRing.events(Events.shown(recent.filter { it.ts >= Fmt.today() }, Store.allActs(ctx), Store.allLinks(ctx), Store.allTrackers(ctx)))
        // Where you last said you were, when what's on (or nothing) doesn't say: from the last day only.
        val last = if (s.cur != null && s.place != null) null
        else FlickRing.lastPlace(Store.spans(ctx, s.now - 24 * 3600_000L, s.now), Store.allLinks(ctx))
        return FlickRing.build(s.now, on, s.plan, Prefs.planTitlesOnLock(ctx), s.buttons, PLANNED_STEP, felt, s.idleSince, day, events, last)
    }

    /** Sends the ring to Flick when it changed ([force]: whatever it is, as an answer). Never throws. */
    fun push(ctx: Context, s: Snapshot, force: Boolean = false) {
        try {
            if (!installed(ctx)) return
            val r = ring(ctx, s)
            synchronized(this) {
                if (!force && FlickRing.same(lastSent, r)) return
                lastSent = r
            }
            send(ctx, Intent(ACTION_RING).setPackage(PKG).putExtra("ring", FlickRing.json(r)))
        } catch (e: Exception) {
            // The next change sends it again.
        }
    }

    /** The last garden sent, as [lastSent]. */
    @Volatile private var lastGarden: Map<String, Any?>? = null

    /** Whether the installed Flick has the garden bar. */
    fun takesGarden(ctx: Context): Boolean = try {
        installed(ctx) && ctx.packageManager.queryBroadcastReceivers(Intent(ACTION_GARDEN).setPackage(PKG), 0).isNotEmpty()
    } catch (e: Exception) {
        false
    }

    /** Sends the people garden to Flick when it changed ([force]: whatever it is). Never throws. */
    fun pushGarden(ctx: Context, people: List<GardenData.Person>, force: Boolean = false) {
        try {
            val g = FlickGarden.build(System.currentTimeMillis(), people.map { it.link to it.state })
            synchronized(this) {
                if (!force && FlickRing.same(lastGarden, g)) return
                lastGarden = g
            }
            send(ctx, Intent(ACTION_GARDEN).setPackage(PKG).putExtra("garden", FlickRing.json(g)))
        } catch (e: Exception) {
            // The next change sends it again.
        }
    }

    /**
     * Flick's receivers need com.jono.flick.permission.RING (Now's certificate is its known signer);
     * on Android 14+ Now also says who it is, so Flick can check.
     */
    private fun send(ctx: Context, i: Intent) {
        if (Build.VERSION.SDK_INT >= 34) {
            ctx.sendBroadcast(i, null, BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle())
        } else {
            ctx.sendBroadcast(i)
        }
    }

    /** Applies Flick's answer ([FlickRing.Pick]) the way Now's own buttons do, then sends the new ring. */
    fun apply(ctx: Context, p: FlickRing.Pick, at: Long?) {
        val now = System.currentTimeMillis()
        when (p) {
            is FlickRing.Pick.Up -> {
                // Only if the offer is still what Flick showed.
                val o = PlanControls.offer(ctx, Store.livePlans(ctx, now), Store.latestEntry(ctx), now, hush = true, tick = false)
                FlickRing.upButton(o, p.ref, p.tap)?.let { PlanControls.tap(ctx, it.tap, it.ref) }
            }
            is FlickRing.Pick.Activity -> FlickRing.pickable(p.id, Store.allActs(ctx))?.let { a ->
                // A switch to a different activity starts the where → who → feeling flow, as on the widget.
                Store.tap(ctx, a.id)?.let { CheckIn.start(ctx, it) }
            }
            // Nothing on: the same as turning off what's on (nothing to do when nothing is).
            FlickRing.Pick.Nothing -> if (Store.current(ctx) != null) Store.tap(ctx, IDLE)
            is FlickRing.Pick.Feel -> FlickRing.mood(p.level, Store.allMoods(ctx))?.let { m ->
                Store.addMoment(ctx, FlickRing.feltAt(at, now), "", "", m.id, emptyList(), Store.current(ctx)?.id)
            }
        }
        // The redraw sends the new ring, changed or not: it's the answer.
        synchronized(this) { lastSent = null }
        WidgetRenderer.refresh(ctx)
    }
}

/** Flick's RING_REQUEST: a fresh ring and garden, sent only to Flick (signed with its own key), whoever asks. */
class FlickReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != FlickLink.ACTION_RING_REQUEST) return
        val sender = if (Build.VERSION.SDK_INT >= 34) sentFromPackage else null
        if (sender != null && !FlickLink.isFlick(ctx, sender)) return
        val app = ctx.applicationContext
        val pending = goAsync()
        Thread {
            try {
                FlickLink.push(app, WidgetRenderer.snapshot(app), force = true)
                if (FlickLink.takesGarden(app)) FlickLink.pushGarden(app, GardenData.people(app), force = true)
            } finally {
                pending.finish()
            }
        }.start()
    }
}

/**
 * Flick's DOING: what was picked. Android delivers it only from an app holding
 * com.jono.nowwidget.permission.DOING (granted only to Flick's certificate); where Android also
 * names the sender (Android 14+, when it shares its identity), that must be Flick. And Flick must be
 * installed with its own key.
 */
class FlickDoingReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != FlickLink.ACTION_DOING) return
        val sender = if (Build.VERSION.SDK_INT >= 34) sentFromPackage else null
        if (sender != null && sender != FlickLink.PKG) return
        if (!FlickLink.installed(ctx)) return
        val x = intent.extras ?: return
        @Suppress("DEPRECATION") fun num(k: String) = x.get(k) as? Number
        val pick = FlickRing.pick(
            x.getString("pick"), num("act")?.toLong(), x.getString("ref"), x.getString("tap"), num("feel")?.toInt(),
        ) ?: return
        FlickLink.apply(ctx, pick, num("at")?.toLong())
    }
}
