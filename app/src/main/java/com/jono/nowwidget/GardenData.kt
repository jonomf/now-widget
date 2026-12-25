package com.jono.nowwidget

import android.content.Context
import com.jono.nowwidget.core.Garden
import com.jono.nowwidget.core.GardenTend
import com.jono.nowwidget.core.Link
import com.jono.nowwidget.core.LinkKind
import com.jono.nowwidget.core.PlantState
import com.jono.nowwidget.core.Touch
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Each person's garden settings (core/Garden.kt), by link id. They travel on the link's hub record
 * (`garden`), so they're kept beside the database rather than in it: Store.allLinks reads them, and
 * Store.hubPutLink writes what comes in from the hub.
 */
object GardenPrefs {
    private const val FILE = "garden"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun all(ctx: Context): Map<Long, GardenTend> {
        val out = HashMap<Long, GardenTend>()
        prefs(ctx).all.forEach { (k, v) ->
            val id = k.removePrefix("l").toLongOrNull() ?: return@forEach
            Garden.read(v as? String)?.let { out[id] = it }
        }
        return out
    }

    fun set(ctx: Context, linkId: Long, t: GardenTend) {
        prefs(ctx).edit().putString("l$linkId", Garden.write(t)).apply()
    }

    /** Most ready first (true), or everyone in a fixed spot. */
    fun byNeed(ctx: Context): Boolean = prefs(ctx).getBoolean("by_need", true)

    fun setByNeed(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean("by_need", on).apply()
    }
}

/** The garden as the widget and the panel show it: who's in it, how each is doing, and the taps on it. */
object GardenData {
    /** A person in the garden, as of [GardenData.people]'s now. */
    class Person(val link: Link, val tend: GardenTend, val state: PlantState, val hue: Int, val urgency: Double)

    /** How far back Now's own log is read for time spent with people. */
    private const val LOOKBACK = 400 * Garden.DAY

    val listeners = CopyOnWriteArraySet<() -> Unit>()

    fun people(ctx: Context, now: Long = System.currentTimeMillis(), byNeed: Boolean = GardenPrefs.byNeed(ctx)): List<Person> {
        val links = Store.allLinks(ctx).filter { it.garden?.on == true && !it.archived }
        if (links.isEmpty()) return emptyList()
        val spans = Store.spans(ctx, now - LOOKBACK, now)
        val contacts = Store.contacts(ctx).groupBy { it.third }
        val out = links.map { l ->
            val t = l.garden!!
            val touches = Garden.fromSpans(spans, l.id) +
                (contacts[l.id] ?: emptyList()).mapNotNull { (ts, value, _) -> Garden.kindOf(value)?.let { Touch(ts, it) } }
            val s = Garden.state(t, touches, now)
            Person(l, t, s, Garden.hue(l.title), Garden.urgency(s))
        }
        return if (byNeed) out.sortedWith(compareByDescending<Person> { it.urgency }.thenBy { it.link.title.lowercase() })
        else out.sortedWith(compareBy({ it.tend.since }, { it.link.id }))
    }

    /** People who could be added: everyone you've linked as a person, not in the garden now, most used first. */
    fun candidates(ctx: Context): List<Link> = Store.allLinks(ctx)
        .filter { it.kind == LinkKind.PERSON && !it.archived && it.garden?.on != true }
        .sortedWith(compareByDescending<Link> { it.uses }.thenBy { it.title.lowercase() })

    fun add(ctx: Context, link: Link, now: Long = System.currentTimeMillis()) {
        val t = link.garden?.copy(on = true) ?: GardenTend(since = now)
        GardenPrefs.set(ctx, link.id, t)
        changed(ctx)
    }

    fun update(ctx: Context, link: Link, f: (GardenTend) -> GardenTend) {
        val t = Store.allLinks(ctx).firstOrNull { it.id == link.id }?.garden ?: return
        GardenPrefs.set(ctx, link.id, f(t))
        changed(ctx)
    }

    /**
     * A text, call or hang, now. A hang settles a plan from three days before it on. Returns the
     * reading's id, for Undo.
     */
    fun touch(ctx: Context, link: Link, kind: String, note: String = "", ts: Long = System.currentTimeMillis()): Long {
        val id = Store.addContact(ctx, link.id, kind, ts, note)
        val g = Store.allLinks(ctx).firstOrNull { it.id == link.id }?.garden
        val plan = g?.plan
        if (g != null && kind == Garden.HANG && plan != null && ts >= plan - 3 * Garden.DAY) {
            GardenPrefs.set(ctx, link.id, g.copy(plan = null))
        }
        changed(ctx)
        return id
    }

    fun undo(ctx: Context, momentId: Long) {
        Store.deleteMoment(ctx, momentId, confirmedNote = true)
        changed(ctx)
    }

    fun changed(ctx: Context) {
        HubSync.changed(ctx)
        GardenWidget.refresh(ctx)
        listeners.forEach { it() }
    }
}
