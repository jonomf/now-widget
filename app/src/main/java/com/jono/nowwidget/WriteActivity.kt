package com.jono.nowwidget

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.TextView
import com.jono.nowwidget.core.DiaryDay
import com.jono.nowwidget.core.ObsidianUri
import com.jono.nowwidget.core.WeekNote
import com.jono.nowwidget.core.WriteReminder
import com.jono.nowwidget.core.WriteReminder.Item

/**
 * Write (on the reminder, or in the recap): brings the app's own list for the day or week up to
 * date in the vault, then opens his own note in Obsidian. His notes are only ever opened, by an
 * `obsidian://` link; a new one is made by Obsidian itself. When that can't be done, the recap
 * opens instead and says why in a line.
 */
class WriteActivity : Activity() {
    private var done = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val seg = intent.data?.pathSegments
        val item = if (seg?.size == 2) Item(seg[0], seg[1]) else null
        if (item == null || savedInstanceState != null) {
            finish()
            return
        }
        val text = TextView(this).apply {
            text = "Opening Obsidian…"
            textSize = 16f
            setBackgroundResource(R.drawable.widget_bg)
            setPadding(dp(24), dp(16), dp(24), dp(16))
        }
        setContentView(FrameLayout(this).apply {
            addView(text, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        })
        val app = applicationContext
        Thread {
            // A long vault scan may be holding the writer: the note opens anyway, and the list follows.
            var list: String? = null
            val prepare = Thread {
                try {
                    if (item.what == WriteReminder.DAY) ObsidianExport.prepareDay(app, item.key) else list = ObsidianExport.prepareWeek(app, item.key)
                } catch (e: Throwable) {
                    // The export tries again by itself; opening the note matters more.
                }
            }
            prepare.start()
            prepare.join(WAIT_MS)
            val target = try {
                target(app, item, list)
            } catch (e: Exception) {
                Target(null, "Couldn't look in the vault: " + (e.message ?: e.javaClass.simpleName))
            }
            runOnUiThread { open(item, target) }
        }.start()
    }

    /** The link to open, or why there is none. */
    private class Target(val uri: String?, val problem: String)

    private fun target(ctx: Context, item: Item, list: String?): Target {
        if (!installed(ctx)) return Target(null, "Obsidian isn't installed on this phone, so there's no note to open.")
        val vault = Prefs.vaultName(ctx)
        if (!ObsidianExport.configured(ctx) || vault.isBlank()) return Target(null, "Choose your vault folder first (Settings → Obsidian); then Write opens your note.")
        if (item.what == WriteReminder.WEEK) {
            val known = Store.weekNoteFiles(ctx)
            ObsidianExport.findHis(ctx, known) { all -> all.filter { it.name.equals(item.key + ".md", ignoreCase = true) }.minByOrNull { it.docId.length } }
                ?.let { return Target(ObsidianUri.open(vault, it), "") }
            // A new note beside his other weekly ones, with only the list embedded: Obsidian makes it, and never over one that's there.
            val folder = known.maxByOrNull { it.name }?.let { ObsidianUri.folder(ObsidianUri.path(it, Prefs.vaultRoot(ctx) ?: "")) } ?: ""
            val file = if (folder.isEmpty()) item.key else folder + "/" + item.key
            return Target(ObsidianUri.new(vault, file, WeekNote.embed(list ?: WeekNote.title(item.key)) + "\n"), "")
        }
        if (WriteReminder.isToday(item.key, System.currentTimeMillis())) return Target(ObsidianUri.daily(vault), "")
        // After midnight the diary day is still yesterday, which Obsidian's own "today" isn't.
        val date = ObsidianUri.dayOf(item.key) ?: return Target(null, "That isn't a day.")
        val path = ObsidianExport.findHis(ctx, Store.dayNoteFiles(ctx)) { ObsidianUri.dayNote(it, date) }
            ?: return Target(null, "There's no daily note called ${item.key} in your vault yet. Make it in Obsidian, then tap Write.")
        return Target(ObsidianUri.open(vault, path), "")
    }

    private fun installed(ctx: Context): Boolean = try {
        ctx.packageManager.getPackageInfo(OBSIDIAN, 0)
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    private fun open(item: Item, t: Target) {
        if (done || isFinishing || isDestroyed) return
        done = true
        var problem = t.problem
        if (t.uri != null) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(t.uri)).setPackage(OBSIDIAN).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                val app = applicationContext
                Thread { WriteNotice.wrote(app, item) }.start()
                finish()
                return
            } catch (e: Exception) {
                problem = "Obsidian didn't open."
            }
        }
        val day = if (item.what == WriteReminder.DAY) ObsidianExport.parseKey(item.key)?.let { (y, m, d) -> DiaryDay.startOf(y, m, d) } else null
        startActivity(Intent(this, RecapActivity::class.java).putExtra(RecapActivity.EXTRA_DAY, day ?: -1L).putExtra(RecapActivity.EXTRA_MESSAGE, problem))
        finish()
    }

    companion object {
        private const val OBSIDIAN = "md.obsidian"
        private const val WAIT_MS = 5_000L

        fun intent(ctx: Context, item: Item): Intent =
            Intent(Intent.ACTION_VIEW, Uri.parse("now://write/${item.what}/${item.key}"), ctx, WriteActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
