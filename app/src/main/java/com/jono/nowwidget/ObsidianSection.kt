package com.jono.nowwidget

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.jono.nowwidget.core.LinkKind

/**
 * The "Obsidian" part of the settings screen: choose the vault folder once (the system folder
 * picker, no permission), see what was written and what went wrong, write on demand, stop.
 * The activity passes its onActivityResult here.
 */
class ObsidianSection(private val a: Activity) {
    val view: LinearLayout = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
    private val status = TextView(a).apply {
        textSize = 14f
        setPadding(0, a.dp(4), 0, a.dp(8))
    }
    private lateinit var pick: Button
    private lateinit var today: Button
    private lateinit var all: Button
    private lateinit var rescan: Button
    private lateinit var stop: Button
    private lateinit var imported: Switch
    private lateinit var movies: Switch
    private val movieStatus = TextView(a).apply {
        textSize = 14f
        setPadding(0, a.dp(2), 0, a.dp(8))
    }
    private lateinit var byPhone: TextView
    private lateinit var byPc: TextView
    private val writer = TextView(a).apply {
        textSize = 14f
        setPadding(0, a.dp(2), 0, a.dp(8))
    }
    private val ranking = TextView(a).apply {
        textSize = 14f
        setPadding(0, a.dp(4), 0, a.dp(8))
    }

    init {
        view.addView(a.heading("Obsidian"))
        view.addView(a.note(
            "Writes one note per day, like 2026-11-17 (now), into your vault, so your log shows up next to your daily notes. " +
                "It only ever writes its own (now) notes (and a (now week) list on Sundays), and never reads them back. Movies, below, are the one exception, and off until you turn them on. Everything stays on this phone and Obsidian Sync carries it on."
        ))
        pick = button("Choose vault folder") { choose() }
        view.addView(pick)
        view.addView(a.note(
            "Can't find your vault in the picker? Obsidian can keep a vault where other apps can't see it. " +
                "Move the vault to a shared folder such as Documents, or pick the folder that holds it. " +
                "Android won't let any app use the top of the phone's storage or the Download folder itself."
        ))
        view.addView(status)
        view.addView(a.label("Who writes (now) notes"))
        val who = WrapLayout(a)
        byPhone = a.chip("This phone", !Prefs.notesByPc(a)) { setWriter(pc = false) }
        byPc = a.chip("The PC (through the hub)", Prefs.notesByPc(a)) { setWriter(pc = true) }
        who.addView(byPhone)
        who.addView(byPc)
        view.addView(who)
        view.addView(writer)
        today = button("Write today now") { ObsidianExport.writeToday(a) }
        all = button("Write all days") { confirmAll() }
        rescan = button("Rescan vault and daily notes") { ObsidianExport.rescan(a) }
        stop = button("Stop exporting") { confirmStop() }
        view.addView(today)
        view.addView(all)
        view.addView(rescan)
        view.addView(stop)
        view.addView(a.label("People and places ranking"))
        view.addView(a.note("Who and where come first by how often and how lately your daily notes mention them (\"At [[Place]] w [[Person]]\" counts double), plus what you log in Now. People and places with no note of their own are found too, once three notes mention them."))
        view.addView(ranking)
        imported = Switch(a).apply {
            text = "Also write days from imported history"
            textSize = 16f
            isChecked = Prefs.exportImported(a)
            setPadding(0, a.dp(10), 0, a.dp(10))
            setOnCheckedChangeListener { _, on -> Prefs.setExportImported(a, on) }
        }
        view.addView(imported)
        view.addView(a.note(
            "Off: days that only have Daylio check-ins (2019 to 2021) stay in the app. If you turn it on, tap Write all days to make those notes."
        ))

        movies = Switch(a).apply {
            text = "Movies: keep my notes and Jono Dash in step"
            textSize = 16f
            isChecked = MovieSync.on(a)
            setPadding(0, a.dp(10), 0, a.dp(10))
            setOnCheckedChangeListener { _, on -> if (on != MovieSync.on(a)) setMovies(on) }
        }
        view.addView(movies)
        view.addView(a.note(
            "Both ways, at each hub sync. A movie you add or tick in [[Movies]] or [[Movies I've Seen]] changes in Jono Dash. " +
                "What you change in Jono Dash is listed at the end of those notes, under \"From Jono Dash #ai-gen\". The rest of each note is never touched."
        ))
        view.addView(movieStatus)

        view.addView(a.label("Add this line to your daily note template"))
        copyLine(DAILY_LINE)
        view.addView(a.note("Put it where you want the day's list in the note that \"Daily notes: Open today's daily note\" makes; Obsidian fills in the date."))

        view.addView(a.label("Add this line to your _templates/index template"))
        copyLine(TEMPLATE_LINE)
        view.addView(a.note("Put it where the (VRChat) note is embedded. The app never edits your templates, or your own notes except for the movies section above."))
        refresh()
    }

    /** A line to paste into a template, and its Copy button. */
    private fun copyLine(line: String) {
        view.addView(TextView(a).apply {
            text = line
            textSize = 14f
            setTextIsSelectable(true)
            setPadding(0, a.dp(2), 0, a.dp(4))
        })
        view.addView(button("Copy") {
            a.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Obsidian template line", line))
            Toast.makeText(a, "Copied", Toast.LENGTH_SHORT).show()
        })
    }

    private fun button(label: String, onTap: () -> Unit) = Button(a).apply {
        text = label
        setOnClickListener { onTap() }
    }

    /** Redraws the status and which buttons can be used. Call on the main thread. */
    fun refresh() {
        val on = ObsidianExport.configured(a)
        val busy = ObsidianExport.busy
        val lines = ArrayList<String>()
        if (!on) {
            lines.add("No vault folder chosen.")
        } else {
            lines.add("Folder: " + Prefs.vaultName(a).ifBlank { "(chosen)" })
            val last = Prefs.vaultLastExport(a)
            lines.add(if (last == 0L) "Nothing written yet." else "Last note written: " + stamp(last))
            val scan = Prefs.vaultLastScan(a)
            if (scan != 0L) {
                lines.add("Vault notes: " + Prefs.vaultScanText(a) + " (scanned " + stamp(scan) + ")")
            }
        }
        if (busy.isNotBlank()) lines.add(busy)
        val scanProblem = Prefs.vaultScanError(a)
        if (scanProblem.isNotBlank()) lines.add("Scan problem: $scanProblem")
        val waiting = Prefs.vaultWaiting(a)
        if (!Prefs.notesByPc(a) && waiting > 0) {
            lines.add("$waiting day" + (if (waiting == 1) "" else "s") + " waiting for Obsidian Sync: the note there was written by the PC and hasn't reached this phone yet. Open Obsidian here to sync; they're written after that.")
        }
        val problem = Prefs.vaultError(a)
        if (problem.isNotBlank()) lines.add("Problem: $problem")
        status.text = lines.joinToString("\n")
        val pc = Prefs.notesByPc(a)
        a.setChipOn(byPhone, !pc)
        a.setChipOn(byPc, pc)
        writer.text = if (!pc) {
            "This phone writes them into the vault folder; Obsidian Sync carries them to the PC."
        } else {
            val waiting = Store.dirtyDays(a, Store.HUB_NOTE).size
            "The PC writes them: this phone makes each note and sends it through the hub, and the PC's Now widget writes the file " +
                "(turn on \"Write (now) notes\" in its settings). This phone doesn't write into the vault; it only reads it for people and places." +
                (if (!HubSync.configured(a)) "\nThe hub isn't on, so nothing is being sent: set it up in Settings → Hub." else "") +
                (if (waiting > 0) "\nDays waiting to send: $waiting" else "")
        }
        ranking.text = if (!on) "" else rankingText()
        pick.text = if (on) "Change vault folder" else "Choose vault folder"
        val idle = busy.isBlank()
        today.isEnabled = idle && (if (pc) HubSync.configured(a) else on)
        all.isEnabled = idle && (if (pc) HubSync.configured(a) else on)
        today.text = if (pc) "Send today to the PC now" else "Write today now"
        all.text = if (pc) "Send all days to the PC" else "Write all days"
        rescan.isEnabled = on && idle
        stop.isEnabled = on
        imported.isChecked = Prefs.exportImported(a)
        movies.isChecked = MovieSync.on(a)
        movies.isEnabled = on || MovieSync.on(a)
        movieStatus.text = if (!MovieSync.on(a)) "" else MovieSync.status(a).ifBlank { "Starts at the next sync." }
    }

    /**
     * Switches who writes the (now) notes. To the PC needs the hub (set up and on), since that's the
     * only way the notes get there. Back to the phone: it picks up every day that changed meanwhile.
     */
    private fun setWriter(pc: Boolean) {
        if (pc == Prefs.notesByPc(a)) {
            refresh()
            return
        }
        if (pc && !HubSync.configured(a)) {
            AlertDialog.Builder(a)
                .setTitle("Set up the hub first")
                .setMessage(
                    "The PC gets the notes through the Now hub, and the hub isn't " +
                        (if (HubPrefs.url(a) == null || HubPrefs.key(a) == null) "set up" else "turned on") +
                        " on this phone yet. Connect it in Settings → Hub (and on the PC's Now widget), then come back here."
                )
                .setPositiveButton("OK", null)
                .show()
            refresh()
            return
        }
        if (pc) {
            AlertDialog.Builder(a)
                .setTitle("Let the PC write (now) notes?")
                .setMessage(
                    "This phone stops writing (now) notes into the vault. It still makes each day's note and sends it through the hub, " +
                        "and the PC's Now widget writes the file into the vault on its disk.\n\n" +
                        "On the PC: Now widget ⚙ → check the vault folder and turn on \"Write (now) notes\". " +
                        "The PC writes them only while its Widgets board is open and syncing (Win+W), so they can lag until you open it. " +
                        "Notes this phone already wrote stay as they are."
                )
                .setNegativeButton("Cancel") { _, _ -> refresh() }
                .setPositiveButton("The PC writes them") { _, _ ->
                    Store.dropHubNoteRetirements(a)
                    Prefs.setNotesByPc(a, true)
                    Store.markTodayDirty(a)
                    HubSync.syncNow(a)
                    refresh()
                }
                .show()
        } else {
            AlertDialog.Builder(a)
                .setTitle("Write (now) notes on this phone again?")
                .setMessage(
                    "This phone writes the notes into the vault again, starting with every day that changed meanwhile. " +
                        "Turn off \"Write (now) notes\" on the PC too, so only one device writes them."
                )
                .setNegativeButton("Cancel") { _, _ -> refresh() }
                .setPositiveButton("This phone writes them") { _, _ ->
                    // The PC's day notes are retired (deletions go out at the next sync), and a day the
                    // PC wrote is only written over once its note has reached this phone.
                    Store.handBackHubNotes(a)
                    Prefs.setNotesByPc(a, false)
                    HubSync.syncNow(a)
                    Store.markTodayDirty(a)
                    ObsidianExport.onAppOpen(a)
                    refresh()
                }
                .show()
        }
    }

    /** It writes in his own notes, so it's asked first, and needs the hub. */
    private fun setMovies(v: Boolean) {
        if (v && !HubSync.configured(a)) {
            AlertDialog.Builder(a).setTitle("Set up the hub first").setMessage("The movies come from Jono Dash through the hub: connect it in Settings → Hub.").setPositiveButton("OK", null).show()
            refresh()
            return
        }
        if (!v) {
            MovieSync.setOn(a, false)
            refresh()
            return
        }
        AlertDialog.Builder(a)
            .setTitle("Write in your movie notes?")
            .setMessage(
                "Now adds a section at the end of \"Movies\" and \"Movies I've Seen\" with what you change in Jono Dash, and keeps it up to date. " +
                    "It never changes your own lines, and it keeps a copy of each note from before its last change.\n\n" +
                    "Your notes are taken as they are today: what you add or tick from now on goes to Jono Dash."
            )
            .setNegativeButton("Cancel") { _, _ -> refresh() }
            .setOnCancelListener { refresh() }
            .setPositiveButton("Turn on") { _, _ ->
                MovieSync.setOn(a, true)
                HubSync.syncNow(a)
                refresh()
            }
            .show()
    }

    private fun stamp(ms: Long): String = Fmt.day(ms) + ", " + Fmt.time(a, ms)

    /** "Ranked from 1807 daily notes · last read …", then the top five people and places, so the ranking can be checked. */
    private fun rankingText(): String {
        val n = Store.dayNoteCount(a)
        val at = Prefs.rankLastRead(a)
        val (notes, folders) = Prefs.indexCounts(a)
        if (n == 0 && at == 0L) return "Not ranked yet: tap Rescan."
        val links = Store.allLinks(a)
        val ranks = Store.linkRanks(a)
        fun top(kind: String) = Store.rankLinks(a, links.filter { it.kind == kind && !it.archived }, ranks).take(5)
            .joinToString(", ") { it.title }.ifEmpty { "none yet" }
        return "Indexed $notes notes in $folders folders · ranked from $n daily notes · last read " + (if (at == 0L) "never" else stamp(at)) +
            "\nPeople: " + top(LinkKind.PERSON) + "\nPlaces: " + top(LinkKind.PLACE)
    }

    private fun choose() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
            .addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
            )
        try {
            a.startActivityForResult(i, REQUEST_VAULT)
        } catch (e: Exception) {
            Prefs.setVaultError(a, "This phone has no folder picker")
            refresh()
        }
    }

    /** True when the result was this section's. */
    fun onResult(requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        if (requestCode != REQUEST_VAULT) return false
        val uri = data?.data
        if (resultCode != Activity.RESULT_OK || uri == null) return true
        try {
            a.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        } catch (e: Exception) {
            Prefs.setVaultError(a, "Android wouldn't keep access to that folder: " + (e.message ?: e.javaClass.simpleName))
            refresh()
            return true
        }
        status.text = "Looking for your vault…"
        Thread {
            try {
                val found = VaultAccess.findVaults(a, uri)
                a.runOnUiThread { accept(uri, found) }
            } catch (e: Exception) {
                a.runOnUiThread {
                    Prefs.setVaultError(a, "That folder couldn't be read: " + (e.message ?: e.javaClass.simpleName))
                    refresh()
                }
            }
        }.start()
        return true
    }

    private fun accept(tree: Uri, found: List<VaultFile>) {
        when {
            found.isEmpty() -> {
                Prefs.setVaultError(
                    a,
                    "No Obsidian vault in that folder (no .obsidian folder). Pick the vault folder, or the folder that holds it."
                )
                release(tree)
                refresh()
            }
            found.size == 1 && found[0].guessedNotes > 0 -> {
                val v = found[0]
                AlertDialog.Builder(a)
                    .setTitle("Use this folder?")
                    .setMessage(
                        "\"" + v.name + "\" has no .obsidian folder that the phone can see, but it holds " +
                            v.guessedNotes + " notes. Use it as the vault?"
                    )
                    .setNegativeButton("Cancel") { _, _ ->
                        release(tree)
                        refresh()
                    }
                    .setPositiveButton("Use it") { _, _ -> use(tree, v) }
                    .show()
            }
            found.size == 1 -> use(tree, found[0])
            else -> {
                val names = found.map { it.name }.toTypedArray<CharSequence>()
                AlertDialog.Builder(a)
                    .setTitle("Which vault?")
                    .setItems(names) { _, which -> use(tree, found[which]) }
                    .setNegativeButton("Cancel") { _, _ ->
                        release(tree)
                        refresh()
                    }
                    .show()
            }
        }
    }

    private fun use(tree: Uri, vault: VaultFile) {
        val before = Prefs.vaultTree(a)
        // A different vault: what was written and indexed before doesn't apply to it.
        if (before != tree.toString() || Prefs.vaultRoot(a) != vault.docId) {
            Store.clearExportState(a)
            Store.clearVaultCache(a)
        }
        Prefs.setVault(a, tree.toString(), vault.docId, vault.name)
        // The old folder is let go only once the new one is the setup (release never lets go of the one in use).
        if (before != null && before != tree.toString()) release(Uri.parse(before))
        Prefs.setVaultError(a, "")
        Prefs.setVaultScanError(a, "")
        refresh()
        ObsidianExport.startUp(a)
    }

    /**
     * Lets go of a folder permission, except the one the current setup uses: cancelling a dialog or
     * picking the same folder again must leave it working.
     */
    private fun release(tree: Uri) {
        if (tree.toString() == Prefs.vaultTree(a)) return
        try {
            a.contentResolver.releasePersistableUriPermission(
                tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        } catch (e: Exception) {
            // Already gone; nothing to release.
        }
    }

    private fun confirmAll() {
        AlertDialog.Builder(a)
            .setMessage(
                if (Prefs.notesByPc(a)) "Send the PC every day that has something logged? Only notes whose text changed go through the hub."
                else "Write a note for every day that has something logged? Notes that haven't changed are rewritten with the same text. This can take a minute."
            )
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Write") { _, _ -> ObsidianExport.writeAll(a) }
            .show()
    }

    private fun confirmStop() {
        AlertDialog.Builder(a)
            .setMessage("Stop writing notes and let go of the vault folder? Notes already written stay where they are.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Stop") { _, _ ->
                val held = Prefs.vaultTree(a)
                Prefs.setVault(a, null, null, "")
                held?.let { release(Uri.parse(it)) }
                Prefs.setVaultError(a, "")
                Prefs.setVaultScanError(a, "")
                Store.clearExportState(a)
                Store.clearVaultCache(a)
                refresh()
                WidgetRenderer.refresh(a)
            }
            .show()
    }

    companion object {
        const val REQUEST_VAULT = 6

        /** What goes in his daily note template (Obsidian's core Daily notes, with its own date variable), exactly. */
        const val DAILY_LINE = "![[{{date:YYYY-M-D}} (now)]]"

        /** What goes in `_templates/index template`, exactly. */
        val TEMPLATE_LINE = "![[<% tp.date.now(\"YYYY-M-D\") %> (now)]]"
    }
}
