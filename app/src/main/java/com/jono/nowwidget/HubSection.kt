package com.jono.nowwidget

import android.app.Activity
import android.app.AlertDialog
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import com.jono.nowwidget.core.HubRestore

/**
 * The "Hub" part of the settings screen: connecting to the Now hub (a Google Sheet with a small
 * script, shared with the Windows Now widget), turning syncing on, and its status. The network
 * calls run in [HubSync] / [HubClient] on background threads; this only draws.
 */
class HubSection(private val a: Activity) {
    val view: LinearLayout = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
    private val status = TextView(a).apply {
        textSize = 14f
        setTextIsSelectable(true)
        setPadding(0, a.dp(4), 0, a.dp(8))
    }
    private val message = TextView(a).apply {
        textSize = 14f
        setPadding(0, a.dp(4), 0, a.dp(8))
    }
    private val url = EditText(a).apply {
        setSingleLine(true)
        hint = "Web app URL (ends in /exec)"
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
    }
    private val key = EditText(a).apply {
        setSingleLine(true)
        hint = "Hub key"
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
    }
    private val connect = Button(a)
    private val on = Switch(a)
    private val faces = Switch(a)
    private val syncNow = Button(a)
    private val disconnect = Button(a)
    private var drawing = false

    // Restore from the hub: only while this install has logged nothing yet (HubSync.restoreOffered).
    private val restoreBox = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
    private val restoreNote = TextView(a).apply {
        textSize = 14f
        setPadding(0, a.dp(4), 0, a.dp(4))
    }
    private val restoreMessage = TextView(a).apply {
        textSize = 14f
        setPadding(0, a.dp(4), 0, a.dp(8))
    }
    private val findInstalls = Button(a)
    private val cancelRestore = Button(a)
    private val installs = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
    private var looking = false

    init {
        view.addView(a.heading("Hub (sync with your PC)"))
        view.addView(a.note(
            "Keeps this phone and the Now widget on your Windows PC on one log. Both are equal: a tap on either shows on the other " +
                "at its next sync. The hub is a Google Sheet in your own Google account with a small script (set it up once: " +
                "the now-widget repo's hub/Code.gs has the steps). When syncing is on, your whole log goes to that sheet: " +
                "activities, people and places, notes and feelings. Anyone you share the sheet with can read it. " +
                "This phone syncs a few seconds after each change, when you open the app, and every 15 minutes. " +
                "Reinstalled? Restore from the hub before turning on syncing."
        ))
        view.addView(status)
        view.addView(message)
        view.addView(url)
        view.addView(key)
        connect.text = "Connect"
        connect.setOnClickListener { connect() }
        view.addView(connect)

        on.text = "Sync with the hub"
        on.textSize = 16f
        on.setPadding(0, a.dp(10), 0, a.dp(10))
        on.setOnCheckedChangeListener { _, v ->
            if (drawing) return@setOnCheckedChangeListener
            HubPrefs.setOn(a, v)
            if (v) {
                HubSync.start(a)
                HubSync.schedulePoll(a)
            } else {
                HubSync.schedulePoll(a)
            }
            refresh()
        }
        view.addView(on)
        faces.text = "People's pictures, for Jono Dash"
        faces.textSize = 16f
        faces.setPadding(0, a.dp(10), 0, a.dp(4))
        faces.setOnCheckedChangeListener { _, v -> if (!drawing) FaceSync.setOn(a, v) }
        view.addView(faces)
        view.addView(a.note(
            "Small copies of Flick's pictures of the people in your log go to the hub sheet when you open the day from Flick. " +
                "Anyone with the sheet or its key can see them. Turning this off deletes them from the hub."
        ))
        syncNow.text = "Sync now"
        syncNow.setOnClickListener { HubSync.syncNow(a) }
        view.addView(syncNow)
        disconnect.text = "Disconnect from the hub"
        disconnect.setOnClickListener {
            HubPrefs.clearHub(a)
            Thread { HubSync.forget(a); a.runOnUiThread { refresh() } }.start()
            HubSync.schedulePoll(a)
        }
        view.addView(disconnect)

        restoreBox.addView(a.heading("Restore from the hub"))
        restoreBox.addView(restoreNote)
        findInstalls.text = "Find this phone's old installs"
        findInstalls.setOnClickListener { find() }
        restoreBox.addView(findInstalls)
        cancelRestore.text = "Cancel restore"
        cancelRestore.setOnClickListener { cancel() }
        restoreBox.addView(cancelRestore)
        restoreBox.addView(restoreMessage)
        restoreBox.addView(installs)
        view.addView(restoreBox)
        refresh()
    }

    /** Reads the hub once and lists the phone installs in it (not this one), newest first. */
    private fun find() {
        if (looking) return
        looking = true
        findInstalls.isEnabled = false
        installs.removeAllViews()
        restoreMessage.text = "Reading the hub…"
        Thread {
            val res = try {
                Result.success(HubSync.findInstalls(a))
            } catch (e: Exception) {
                Result.failure(e)
            }
            a.runOnUiThread {
                looking = false
                findInstalls.isEnabled = true
                res.onFailure { restoreMessage.text = it.message ?: it.javaClass.simpleName }
                res.onSuccess { list ->
                    restoreMessage.text = if (list.isEmpty()) "No other phone install has anything in the hub." else "Pick the install to restore:"
                    list.forEach { d ->
                        installs.addView(Button(a).apply {
                            isAllCaps = false
                            text = describe(d)
                            setOnClickListener { confirm(d) }
                        })
                    }
                }
            }
        }.start()
    }

    private fun n(v: Int) = String.format("%,d", v)

    private fun describe(d: HubRestore.Device): String {
        val parts = ArrayList<String>()
        parts.add(d.dev)
        val span = if (d.firstEntry != null && d.lastEntry != null) " (${Fmt.date(d.firstEntry)} to ${Fmt.date(d.lastEntry)})" else ""
        parts.add("${n(d.entries)} entries$span")
        parts.add("${n(d.moments)} notes, feelings and readings")
        parts.add("${n(d.definitions)} activities, people, moods and trackers")
        if (d.lastWrite > 0L) parts.add("last wrote to the hub ${Fmt.day(d.lastWrite)} ${Fmt.time(a, d.lastWrite)}")
        return parts.joinToString("\n")
    }

    /** Gives up on an unfinished restore, after a confirm. */
    private fun cancel() {
        AlertDialog.Builder(a)
            .setTitle("Cancel the restore?")
            .setMessage(
                "The restore stops where it is and syncing is turned off, so it no longer blocks syncing. What it already took in stays, " +
                    "and this phone keeps the old install's identity. To start over from scratch, clear this app's data " +
                    "(App info → Storage → Clear storage) and restore again."
            )
            .setPositiveButton("Cancel restore") { _, _ ->
                HubSync.cancelRestore(a)
                refresh()
            }
            .setNegativeButton("Keep going", null)
            .show()
    }

    /** What will happen, and a warning when that install still looks in use. Two phones never share an id without being told. */
    private fun confirm(d: HubRestore.Device) {
        val active = HubRestore.active(d, System.currentTimeMillis())
        val text = StringBuilder()
        if (active) {
            text.append("⚠ ${d.dev} wrote to the hub ${Fmt.day(d.lastWrite)} at ${Fmt.time(a, d.lastWrite)}: that phone still looks active. ")
            text.append("Using its identity on two phones makes them overwrite each other.\n\n")
        }
        text.append("Before you go on: uninstall this app on the old phone, or make sure it can't sync any more (turn off Sync with the hub there). ")
        text.append("Two phones with one identity overwrite each other.\n\n")
        text.append("This phone takes on ${d.dev}'s identity in the hub and reads the whole hub again. Its ${n(d.entries)} entries, ")
        text.append("${n(d.moments)} notes, feelings and readings and ${n(d.definitions)} activities, people, places, moods, feeling words and trackers ")
        text.append("come in as this phone's own, exactly as the hub has them, so nothing is sent back. ")
        text.append("The activities, moods and trackers this phone started with become that install's ones of the same name. ")
        text.append("Anything this phone already sent to the hub under its current id (${HubPrefs.device(a)}) is removed from it.\n\n")
        text.append("Then your (now) notes, calendar events and notes for the PC are written again, each by its usual rules. ")
        text.append("If you turn the calendar export on here, it writes the log's events (the PC's entries too) into your log calendar again: ")
        text.append("ones the old phone wrote aren't recognised, so they can show twice. Syncing is turned on. ")
        text.append("It can take a few minutes; if it's interrupted it carries on at the next sync. It can't be undone (to start over, clear the app's data).")
        AlertDialog.Builder(a)
            .setTitle("Restore this phone as ${d.dev}?")
            .setMessage(text.toString())
            .setPositiveButton(if (active) "Restore anyway" else "Restore") { _, _ ->
                installs.removeAllViews()
                restoreMessage.text = "Restoring…"
                HubSync.restore(a, d.dev)
                refresh()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun connect() {
        val u = url.text.toString().trim()
        val k = key.text.toString().trim()
        if (u.isEmpty() || k.isEmpty()) {
            message.text = "Paste both the web app URL and the key."
            return
        }
        connect.isEnabled = false
        message.text = "Checking…"
        val dev = HubPrefs.device(a)
        Thread {
            val problem = try {
                HubClient.post(u, com.jono.nowwidget.core.HubJson.write(mapOf("key" to k, "dev" to dev, "push" to emptyList<Any>(), "since" to 0L, "limit" to 1L)))
                null
            } catch (e: Exception) {
                e.message ?: e.javaClass.simpleName
            }
            a.runOnUiThread {
                connect.isEnabled = true
                if (problem != null) {
                    message.text = problem
                } else {
                    val otherHub = HubPrefs.url(a).let { it != null && it != u }
                    HubPrefs.setHub(a, u, k)
                    if (otherHub) Thread { HubSync.forget(a) }.start()
                    url.setText("")
                    key.setText("")
                    message.text = "Connected. Reinstalled? Restore from the hub (below) before turning on syncing. Otherwise, turn on syncing to send your log."
                    refresh()
                }
            }
        }.start()
    }

    fun refresh() {
        drawing = true
        val connected = HubPrefs.url(a) != null && HubPrefs.key(a) != null
        status.text = HubSync.status(a).joinToString("\n")
        url.hint = if (connected) "New web app URL (to change hubs)" else "Web app URL (ends in /exec)"
        on.isEnabled = connected
        on.isChecked = HubPrefs.on(a)
        faces.isEnabled = connected && HubPrefs.on(a)
        faces.isChecked = FaceSync.on(a)
        syncNow.isEnabled = connected && HubPrefs.on(a) && !HubSync.busy
        disconnect.isEnabled = connected
        val restoring = HubPrefs.restoreState(a)
        val offered = try {
            HubSync.restoreOffered(a)
        } catch (e: Exception) {
            false
        }
        restoreBox.visibility = if (offered) android.view.View.VISIBLE else android.view.View.GONE
        if (restoring != null) {
            restoreNote.text = "Restoring this phone as ${restoring.target}. If it was interrupted, it carries on at the next sync (or tap Sync now). " +
                "If it keeps stopping, Cancel restore turns syncing off so it doesn't block it."
            findInstalls.visibility = android.view.View.GONE
            cancelRestore.visibility = android.view.View.VISIBLE
            installs.removeAllViews()
        } else {
            restoreNote.text = "Reinstalled the app? This phone hasn't logged anything yet, so it can take back an old install's whole log " +
                "from the hub, as that install. Do this before turning on syncing. Pick the old install from the list."
            findInstalls.visibility = android.view.View.VISIBLE
            cancelRestore.visibility = android.view.View.GONE
        }
        if (!offered) restoreMessage.text = ""
        drawing = false
    }
}
