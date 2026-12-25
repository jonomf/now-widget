package com.jono.nowwidget

import android.Manifest
import android.app.Activity
import android.app.DatePickerDialog
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import com.jono.nowwidget.core.Categories
import com.jono.nowwidget.core.Csv
import com.jono.nowwidget.core.Daylio
import com.jono.nowwidget.core.DiaryDay
import com.jono.nowwidget.core.LinkKind
import com.jono.nowwidget.core.StartShift
import com.jono.nowwidget.core.Together
import com.jono.nowwidget.core.Exercise
import com.jono.nowwidget.core.Sleep
import com.jono.nowwidget.core.Trackers
import com.jono.nowwidget.core.levelFace
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Where your time went, plus setup. Also the "settings" entry in the widget's long-press menu. */
class MainActivity : Activity() {
    private lateinit var nowLine: TextView
    private lateinit var stats: LinearLayout
    private lateinit var periodButtons: List<Button>
    private lateinit var stepButton: Button
    private lateinit var askButton: Button
    private lateinit var lockCountButton: Button
    private lateinit var sizes: TextView
    private lateinit var updateStatus: TextView
    private lateinit var updaterButton: Button
    private lateinit var obsidian: ObsidianSection
    private lateinit var calendar: CalendarSection
    private lateinit var toggl: TogglSection
    private lateinit var hub: HubSection
    private lateinit var write: WriteSection
    private var periodDays = 1
    private lateinit var catButtons: List<Button>
    private lateinit var catStats: LinearLayout
    /** Categories: 0 this week, 1 this month, 2 the chosen range ([rangeFrom]..[rangeTo], diary day starts, both included). */
    private var catPeriod = 0
    private var rangeFrom = 0L
    private var rangeTo = 0L
    private val redraw: () -> Unit = { runOnUiThread { refresh() } }
    private val redrawObsidian: () -> Unit = { runOnUiThread { obsidian.refresh() } }
    private val redrawCalendar: () -> Unit = { runOnUiThread { calendar.refresh() } }
    private val redrawToggl: () -> Unit = { runOnUiThread { toggl.refresh() } }
    private val redrawHub: () -> Unit = { runOnUiThread { hub.refresh() } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Opened from the long-press menu's widget settings: nothing to configure, just say OK.
        if (intent.action == AppWidgetManager.ACTION_APPWIDGET_CONFIGURE) {
            val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
        }

        val pad = dp(24)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad * 2, pad, pad)
        }

        nowLine = TextView(this).apply {
            textSize = 24f
            setTypeface(typeface, Typeface.BOLD)
        }
        col.addView(nowLine)
        col.addView(button("Change what I'm doing") { startActivity(Intent(this, PanelActivity::class.java)) })

        // --- Where the time went ---
        col.addView(heading("Where the time went"))
        val periods = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        periodButtons = listOf(1 to "Today", 7 to "7 days", 30 to "30 days").map { (days, label) ->
            Button(this).apply {
                text = label
                setOnClickListener {
                    periodDays = days
                    refresh()
                }
            }.also { periods.addView(it, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)) }
        }
        col.addView(periods)
        stats = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(stats)

        // --- Categories: activities others count toward (Bike → Exercise) ---
        col.addView(subheading("Categories"))
        val catRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        catButtons = listOf("This week", "This month", "Range…").mapIndexed { i, label ->
            Button(this).apply {
                text = label
                setOnClickListener { if (i == 2) pickRange() else { catPeriod = i; refresh() } }
            }.also { catRow.addView(it, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)) }
        }
        col.addView(catRow)
        catStats = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(catStats)
        col.addView(button("Timeline and edits") { startActivity(Intent(this, TimelineActivity::class.java)) })
        col.addView(button("Recap: fill in today's gaps") { startActivity(Intent(this, RecapActivity::class.java)) })
        col.addView(button("People garden") { startActivity(Intent(this, GardenActivity::class.java)) })

        // --- Customize ---
        col.addView(heading("Customize"))
        col.addView(button("Activities") { manage(ManageActivity.MODE_ACTIVITIES) })
        col.addView(button("People, places and contexts") { manage(ManageActivity.MODE_LINKS) })
        col.addView(button("Moods") { manage(ManageActivity.MODE_MOODS) })
        col.addView(button("Feelings") { manage(ManageActivity.MODE_TAGS) })
        col.addView(button("Trackers") { manage(ManageActivity.MODE_TRACKERS) })
        col.addView(
            note("Tap a different activity to switch. Switched by mistake? Tap the right one within a minute and the mistake disappears.")
        )
        col.addView(toggle(
            "Smart button order",
            Prefs.smartOrder(this),
        ) { on -> Prefs.setSmartOrder(this, on) })
        col.addView(note("When your activities don't all fit, the buttons show what you usually do at this time of day."))

        // --- Start time ---
        col.addView(heading("Start time"))
        col.addView(note("Started a while ago? Move the current activity's start back with the −5 / −15 / … chips in the expand panel, the check-in after a switch and the lock screen. It cuts into the one before (✂; ⇤ when it reaches that one's start, which is always kept), and Undo puts it back for a minute."))
        stepButton = button("") {
            val options = listOf(0, 5, 10, 15, 30)
            val next = options[(options.indexOf(Prefs.stepMinutes(this)) + 1) % options.size]
            Prefs.setStepMinutes(this, next)
            refresh()
        }
        col.addView(stepButton)
        col.addView(label("Offsets to show (minutes, up to ${StartShift.MAX_OFFSETS})"))
        val offsetsField = EditText(this).apply {
            setSingleLine(true)
            setText(StartShift.offsetsText(Prefs.startOffsets(this@MainActivity)))
        }
        col.addView(offsetsField)
        col.addView(button("Save offsets") {
            val v = StartShift.parseOffsets(offsetsField.text.toString()).ifEmpty { StartShift.DEFAULT_OFFSETS }
            Prefs.setStartOffsets(this, v)
            offsetsField.setText(StartShift.offsetsText(v))
            WidgetRenderer.refresh(this)
            Toast.makeText(this, "Offsets: " + v.joinToString(" ") { StartShift.offsetText(it) }, Toast.LENGTH_SHORT).show()
        })
        col.addView(toggle("Show in check-in flow", Prefs.startInFlow(this)) { on -> Prefs.setStartInFlow(this, on) })
        askButton = button("") {
            val c = StartShift.ASK_CHOICES
            Prefs.setAskOverMin(this, c[(c.indexOf(Prefs.askOverMin(this)) + 1) % c.size])
            refresh()
            WidgetRenderer.refresh(this)
        }
        col.addView(askButton)
        col.addView(note("When a chip would cut more than that from the activity before, it shows ⚠ and needs a second tap within 5 seconds."))

        // --- Check-in after each switch ---
        col.addView(heading("Check-in after each switch"))
        col.addView(note("After you switch, the widget asks where you are, who you're with and how you feel, one step at a time. Ignore it and it goes back to the buttons after 90 seconds."))
        val flow = Prefs.flowSettings(this)
        col.addView(flowToggle("Ask where after each switch", "flow_where", flow.where))
        col.addView(flowToggle("Ask who after each switch", "flow_who", flow.who))
        col.addView(flowToggle("Ask how I feel after each switch", "flow_feeling", flow.feeling))
        col.addView(flowToggle("Keep last place and people if I skip", "flow_keep", flow.keepDefaults))
        col.addView(note("On: a new activity starts with your last place and the people you were with, until you change them. Off: they're only suggested, and saved when you tap Next."))

        // --- Flick ---
        col.addView(heading("Flick"))
        col.addView(toggle("Show the widget as a Flick ring", Prefs.flickRing(this)) { on -> Prefs.setFlickRing(this, on) })
        col.addView(note("The widget is then just what you're doing and for how long; tap it and flick to change it. Needs Flick (without it the buttons stay). Flick's zones widget has this ring either way."))

        // --- Lock screen ---
        col.addView(heading("Lock screen"))
        col.addView(toggle(
            "Lock screen buttons",
            Prefs.lockNotification(this),
        ) { on ->
            Prefs.setLockNotification(this, on)
            if (on) askForNotifications()
        })
        lockCountButton = button("") {
            val next = if (Prefs.lockButtons(this) >= 6) 3 else Prefs.lockButtons(this) + 1
            Prefs.setLockButtons(this, next)
            WidgetRenderer.refresh(this)
        }
        col.addView(lockCountButton)
        col.addView(note("This is a silent notification: no sound, buzz or pop-up. If it doesn't show on your lock screen, check that your phone isn't set to hide silent notifications there. Your current activity shows on the lock screen, so anyone holding your phone could see it. Expand it for more buttons and people. Moods, feelings and notes never show there."))
        col.addView(toggle("Show planned step titles on the lock screen", Prefs.planTitlesOnLock(this)) { on ->
            Prefs.setPlanTitlesOnLock(this, on)
        })
        col.addView(note("Off: a step of a Backplan plan is only called \"Planned step\" there, with its buttons."))
        col.addView(button("Open app info") {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        })

        // --- Writing reminders ---
        write = WriteSection(this)
        col.addView(write.view)

        // --- Data ---
        col.addView(heading("Your data"))
        col.addView(note("Your log stays on this phone, unless you turn on the hub sync or an export below: the hub, a Google Sheet of your own that your PC's Now widget shares; the calendar export, which Google's own sync uploads; or the Toggl export, which sends it to Toggl's servers. The hub and Toggl are the only things in the app that use the internet."))
        col.addView(button("Export CSV") { startExport(REQUEST_EXPORT, "now-", "") })
        col.addView(button("Export check-ins (CSV)") { startExport(REQUEST_EXPORT_MOMENTS, "now-checkins-", "") })
        col.addView(button("Export feelings (Daylio CSV)") { startExport(REQUEST_EXPORT_FEELINGS, "now-feelings-", "") })
        col.addView(button("Import from Daylio") { startActivity(Intent(this, ImportActivity::class.java)) })
        col.addView(note("Imports a Daylio backup (.daylio) or Daylio CSV. You choose where each Daylio activity goes first. Importing the same backup twice adds nothing."))

        // --- Obsidian ---
        obsidian = ObsidianSection(this)
        col.addView(obsidian.view)

        // --- Calendar ---
        calendar = CalendarSection(this)
        col.addView(calendar.view)

        // --- Hub (sync with the PC) ---
        hub = HubSection(this)
        col.addView(hub.view)

        // --- Toggl ---
        toggl = TogglSection(this)
        col.addView(toggl.view)

        // --- Home screen ---
        col.addView(heading("Your widgets"))
        col.addView(button("Add widget to home screen") { pinWidget() })
        sizes = TextView(this).apply {
            textSize = 14f
            setTextIsSelectable(true)
        }
        col.addView(sizes)

        // --- Updates ---
        col.addView(heading("Updates"))
        updateStatus = TextView(this).apply {
            textSize = 15f
            setPadding(0, 0, 0, dp(8))
        }
        col.addView(updateStatus)
        updaterButton = button("") {
            startActivity(
                UpdateStatus.updaterIntent(this)
                    ?: Intent(Intent.ACTION_VIEW, Uri.parse(UpdateStatus.UPDATER_RELEASES))
            )
        }
        col.addView(updaterButton)
        col.addView(button("Get the latest build in the browser") {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(RELEASES_URL)))
        })

        ClaudeLink.addTopButton(this, col)
        ClaudeLink.addSection(this, col)

        setContentView(ScrollView(this).apply { addView(col) })
        askForNotifications()
    }

    override fun onResume() {
        super.onResume()
        WidgetRenderer.listeners.add(redraw)
        ObsidianExport.listeners.add(redrawObsidian)
        CalendarExport.listeners.add(redrawCalendar)
        TogglExport.listeners.add(redrawToggl)
        HubSync.listeners.add(redrawHub)
        WidgetRenderer.refresh(this)
        ObsidianExport.onAppOpen(this)
        CalendarExport.onAppOpen(this)
        TogglExport.onAppOpen(this)
        HubSync.onAppOpen(this)
        HubSync.schedulePoll(this)
        WriteNotice.schedule(this)
        write.refresh()
        toggl.refresh()
        hub.refresh()
        // Access may have been changed in App info while away.
        calendar.reload()
    }

    override fun onPause() {
        WidgetRenderer.listeners.remove(redraw)
        ObsidianExport.listeners.remove(redrawObsidian)
        CalendarExport.listeners.remove(redrawCalendar)
        TogglExport.listeners.remove(redrawToggl)
        HubSync.listeners.remove(redrawHub)
        super.onPause()
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        calendar.onPermission(code, results)
        WidgetRenderer.refresh(this)
    }

    private fun askForNotifications() {
        if (Build.VERSION.SDK_INT >= 33 &&
            Prefs.lockNotification(this) &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    private fun refresh() {
        val s = WidgetRenderer.snapshot(this)
        obsidian.refresh()
        calendar.refresh()
        nowLine.text = s.act?.let { a ->
            a.emoji + " " + s.name + (if (s.cur?.title != null) " (" + a.name + ")" else "") + "  " + Fmt.dur(s.now - (s.cur?.start ?: s.now))
        } ?: "Nothing right now"
        val step = Prefs.stepMinutes(this)
        stepButton.text = "Tapping the current one again: " + if (step == 0) "turn it off" else "back $step min"
        val ask = Prefs.askOverMin(this)
        askButton.text = "Ask before cutting more than: " + if (ask == 0) "off" else "$ask min"
        lockCountButton.text = "Lock screen buttons: ${Prefs.lockButtons(this)}"
        sizes.text = WidgetRenderer.describeSizes(this)
        val build = UpdateStatus.currentBuild(this)
        val latest = UpdateStatus.latest(this)
        val hasUpdater = UpdateStatus.updaterIntent(this) != null
        updateStatus.text = when {
            !hasUpdater -> "You're on build $build. Install Widget Updater to get an update symbol on the widget."
            latest > build -> "Build $latest is available (you're on $build)."
            else -> "You're on build $build. The widget shows a small ↑ when there's a new build."
        }
        updaterButton.text = when {
            !hasUpdater -> "Get Widget Updater"
            latest > build -> "Update now"
            else -> "Open Widget Updater"
        }
        periodButtons.forEachIndexed { i, b -> b.alpha = if (listOf(1, 7, 30)[i] == periodDays) 1f else 0.55f }
        drawStats(s.now)
        catButtons.forEachIndexed { i, b -> b.alpha = if (i == catPeriod) 1f else 0.55f }
        drawCategories(s.now)
    }

    /** Range…: the first day, then the last (both included). */
    private fun pickRange() {
        fun ask(title: String, at: Long, done: (Long) -> Unit) {
            val c = Calendar.getInstance().apply { timeInMillis = at }
            DatePickerDialog(this, { _, y, m, d -> done(DiaryDay.startOf(y, m + 1, d)) },
                c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).apply {
                setTitle(title)
                datePicker.maxDate = System.currentTimeMillis()
                show()
            }
        }
        val today = Fmt.today()
        ask("From", if (rangeFrom > 0L) rangeFrom else Categories.monthStart(today)) { from ->
            ask("To", maxOf(from, if (rangeTo > 0L) rangeTo else today)) { to ->
                rangeFrom = minOf(from, to)
                rangeTo = maxOf(from, to)
                catPeriod = 2
                refresh()
            }
        }
    }

    /** Bumped on each draw, so a slow count that finishes after a newer one is dropped. */
    private var catGen = 0

    /**
     * Time per category (an activity others count toward) in the chosen period: the union of every
     * entry that counts toward it, so "Bike + Commute" and overlaps never count twice. Counted off the
     * main thread (a month is thousands of stretches). Archived categories aren't listed (their time
     * still counts toward their own parents); categories with no time are listed after.
     */
    private fun drawCategories(now: Long) {
        val gen = ++catGen
        val today = Fmt.today()
        if (catPeriod == 2 && rangeFrom == 0L) catPeriod = 0
        val period = catPeriod
        val from = when (period) {
            0 -> Categories.weekStart(today)
            1 -> Categories.monthStart(today)
            else -> rangeFrom
        }
        val to = if (period == 2) minOf(DiaryDay.add(rangeTo, 1), now) else now
        val last = if (period == 2) rangeTo else today
        val title = Fmt.day(from) + (if (last > from) " – " + (if (last == today) "today" else Fmt.day(last)) else "")
        if (catStats.childCount == 0) catStats.addView(note(title))
        val app = applicationContext
        Thread {
            val views: List<() -> android.view.View> = try {
                val parents = Store.actParents(app)
                val acts = Store.allActs(app).associateBy { it.id }
                val cats = Categories.withChildren(parents).mapNotNull { acts[it] }.filter { !it.archived }
                if (cats.isEmpty()) {
                    listOf({ note(title) }, { note("None yet. In Customize → Activities, open one and tick what it counts toward (say Bike → Exercise, Train → Commute). A category can be an activity with no button.") })
                } else {
                    val spans = if (to > from) Store.spans(app, from, to) else emptyList()
                    val totals = Categories.categoryTotals(spans.map { Categories.piece(it) }, parents, from, to)
                    val clock = Together.clockTotal(spans)
                    val withTime = cats.filter { (totals[it.id] ?: 0L) > 0L }
                        .sortedWith(compareByDescending<com.jono.nowwidget.core.Act> { totals[it.id] ?: 0L }.thenBy { it.name.lowercase() })
                    val none = cats.filter { (totals[it.id] ?: 0L) == 0L }.map { it.name }.sorted()
                    listOf<() -> android.view.View>({ note(title) }) +
                        withTime.map { a -> { statRow(a.emoji + " " + a.name, totals[a.id] ?: 0L, clock, a.color) } } +
                        (if (none.isEmpty()) emptyList() else listOf({ note("No time yet: " + none.joinToString(", ")) }))
                }
            } catch (e: Exception) {
                listOf({ note("Couldn't count categories: " + (e.message ?: e.javaClass.simpleName)) })
            }
            runOnUiThread {
                if (gen != catGen || isFinishing || isDestroyed) return@runOnUiThread
                catStats.removeAllViews()
                views.forEach { catStats.addView(it()) }
            }
        }.start()
    }

    private fun drawStats(now: Long) {
        stats.removeAllViews()
        val from = DiaryDay.add(Fmt.today(), -(periodDays - 1))
        val spans = Store.spans(this, from, now)
        val acts = Store.allActs(this).associateBy { it.id }
        val links = Store.allLinks(this).associateBy { it.id }

        if (spans.isEmpty()) {
            stats.addView(note("Nothing logged in this period yet."))
            drawMoods(from, now)
            drawHealth(from, now)
            return
        }
        if (periodDays == 1) {
            stats.addView(
                RibbonView(this).apply {
                    set(spans, acts.mapValues { it.value.color }, from, DiaryDay.add(from, 1))
                },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(18)).apply {
                    topMargin = dp(8)
                    bottomMargin = dp(8)
                },
            )
        }

        // "Eat + Family": each activity gets the whole time; the clock time counts once.
        val total = Together.clockTotal(spans)
        val byAct = HashMap(Together.activityTotals(spans))
        val byGroup = HashMap(Together.groupTotals(spans, { acts[it]?.group }))
        val groupColor = HashMap<String, Int>()
        val byPerson = HashMap<Long, Long>()
        val byPlace = HashMap<Long, Long>()
        // Free-written titles, under their category (activity), as first written.
        val byTitle = HashMap<Long, LinkedHashMap<String, Pair<String, Long>>>()
        spans.forEach { s ->
            val a = acts[s.entry.activityId]
            s.entry.title?.let { t ->
                val m = byTitle.getOrPut(s.entry.activityId) { LinkedHashMap() }
                val k = t.lowercase()
                val have = m[k]
                m[k] = (have?.first ?: t) to ((have?.second ?: 0L) + s.ms)
            }
            Together.acts(s.entry).mapNotNull { acts[it] }.forEach { x ->
                val g = x.group.ifBlank { "Ungrouped" }
                if (g !in groupColor) groupColor[g] = x.color
            }
            s.entry.links.forEach { id ->
                when (links[id]?.kind) {
                    LinkKind.PERSON -> {
                        byPerson[id] = (byPerson[id] ?: 0L) + s.ms
                    }
                    LinkKind.PLACE -> {
                        byPlace[id] = (byPlace[id] ?: 0L) + s.ms
                    }
                }
            }
        }

        if (Together.overlaps(spans)) stats.addView(note("Overlapping activities each count fully."))
        byAct.entries.sortedByDescending { it.value }.forEach { (id, ms) ->
            val a = acts[id]
            stats.addView(statRow(if (a != null) a.emoji + " " + a.name else "Removed", ms, total, a?.color ?: GREY))
            byTitle[id]?.values?.sortedByDescending { it.second }?.forEach { (t, tms) ->
                stats.addView(statRow("      ✏️ $t", tms, total, a?.color ?: GREY))
            }
        }
        if (byGroup.size > 1) {
            stats.addView(subheading("Groups"))
            byGroup.entries.sortedByDescending { it.value }.forEach { (g, ms) ->
                stats.addView(statRow(g, ms, total, groupColor[g] ?: GREY))
            }
        }
        if (byPerson.isNotEmpty()) {
            stats.addView(subheading("With people"))
            byPerson.entries.sortedByDescending { it.value }.forEach { (id, ms) ->
                val p = links[id]
                stats.addView(statRow(p?.let { (it.badge + " " + it.title) } ?: "Removed", ms, total, ACCENT))
            }
        }
        if (byPlace.isNotEmpty()) {
            stats.addView(subheading("Places"))
            byPlace.entries.sortedByDescending { it.value }.forEach { (id, ms) ->
                val p = links[id]
                stats.addView(statRow(p?.let { (it.badge + " " + it.title) } ?: "Removed", ms, total, ACCENT))
            }
        }
        drawMoods(from, now)
        drawHealth(from, now)
    }

    /** Sleep (average night, from 😴 Sleep or Bed / Woke) and exercise days (🏃 Move or Exercise readings). */
    private fun drawHealth(from: Long, now: Long) {
        val days = Store.dayHealth(this, from, periodDays, now)
        val nights = days.mapNotNull { it.sleep }
        val exercised = days.count { it.exercised }
        val avg = Sleep.average(nights)
        if (avg == null && exercised == 0) return
        stats.addView(subheading("Sleep and exercise"))
        if (avg != null) {
            val n = nights.count { it.ms != null }
            stats.addView(note(if (periodDays == 1) "Slept " + Sleep.text(nights.first { it.ms != null }, java.util.TimeZone.getDefault()).removePrefix("😴 ")
                else "😴 Sleep: average " + Sleep.duration(avg) + " over $n night" + (if (n == 1) "" else "s")))
        }
        val total = days.sumOf { it.exerciseMs }
        stats.addView(note("🏃 Exercise: " + Exercise.daysText(exercised, periodDays) + (if (total > 0) " · " + Fmt.dur(total) else "")))
    }

    /** How you felt in the period: check-ins, the average mood (1 is best) and the top feelings. */
    private fun drawMoods(from: Long, to: Long) {
        val moods = Store.allMoods(this).associateBy { it.id }
        val moments = Store.moments(this, from, to)
        val rated = moments.mapNotNull { m -> m.moodId?.let { moods[it] } }
        val tagCounts = HashMap<Long, Int>()
        moments.forEach { m -> m.tags.forEach { tagCounts[it] = (tagCounts[it] ?: 0) + 1 } }
        if (rated.isEmpty() && tagCounts.isEmpty()) return
        stats.addView(subheading("Mood"))
        if (rated.isNotEmpty()) {
            val avg = rated.sumOf { it.level }.toDouble() / rated.size
            val face = levelFace(Math.round(avg).toInt())
            stats.addView(note(
                "${rated.size} check-in" + (if (rated.size == 1) "" else "s") +
                    " · average $face " + String.format(Locale.US, "%.1f", avg) + " (1 is best)"
            ))
            val byMood = rated.groupingBy { it.id }.eachCount()
            stats.addView(note(byMood.entries.sortedWith(compareBy({ moods[it.key]?.level ?: 9 }, { moods[it.key]?.pos ?: 0 }))
                .joinToString("   ") { (id, n) -> moodFace(moods[id]) + " " + n }))
        }
        if (tagCounts.isNotEmpty()) {
            val tags = Store.allTags(this).associateBy { it.id }
            stats.addView(note("Most felt: " + tagCounts.entries.sortedByDescending { it.value }.take(6)
                .joinToString(", ") { (id, n) -> (tags[id]?.name ?: "?") + " " + n }))
        }
    }

    private fun subheading(text: String) = TextView(this).apply {
        this.text = text
        textSize = 15f
        setTypeface(typeface, Typeface.BOLD)
        setPadding(0, dp(14), 0, dp(2))
    }

    private fun button(label: String, onTap: () -> Unit) = Button(this).apply {
        text = label
        setOnClickListener { onTap() }
    }

    /** A check-in flow setting: a change applies from the next switch, so any flow running now ends. */
    private fun flowToggle(label: String, key: String, on: Boolean) = toggle(label, on) { v ->
        Prefs.setFlowSetting(this, key, v)
        CheckIn.end(this)
    }

    private fun toggle(label: String, on: Boolean, onChange: (Boolean) -> Unit) = Switch(this).apply {
        text = label
        textSize = 16f
        isChecked = on
        setPadding(0, dp(10), 0, dp(10))
        setOnCheckedChangeListener { _, checked ->
            onChange(checked)
            WidgetRenderer.refresh(this@MainActivity)
        }
    }

    private fun manage(mode: String) {
        startActivity(Intent(this, ManageActivity::class.java).putExtra(ManageActivity.EXTRA_MODE, mode))
    }

    private fun pinWidget() {
        val mgr = getSystemService(AppWidgetManager::class.java)
        if (mgr.isRequestPinAppWidgetSupported) {
            mgr.requestPinAppWidget(ComponentName(this, NowWidget::class.java), null, null)
        } else {
            Toast.makeText(this, "Long-press your home screen → Widgets → Now", Toast.LENGTH_LONG).show()
        }
    }

    private fun startExport(request: Int, prefix: String, suffix: String) {
        val name = prefix + SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()) + suffix + ".csv"
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("text/csv")
            .putExtra(Intent.EXTRA_TITLE, name)
        startActivityForResult(i, request)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (obsidian.onResult(requestCode, resultCode, data)) return
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) return
        val text = when (requestCode) {
            REQUEST_EXPORT -> csv()
            REQUEST_EXPORT_FEELINGS -> feelingsCsv()
            REQUEST_EXPORT_MOMENTS -> momentsCsv()
            else -> return
        }
        try {
            contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) }
            Toast.makeText(this, "Exported", Toast.LENGTH_SHORT).show()
        } catch (e: java.io.IOException) {
            Toast.makeText(this, "Couldn't save the file", Toast.LENGTH_LONG).show()
        }
    }

    /** Every span. The note column holds the texts of that entry's notes and feelings. */
    private fun csv(): String {
        val acts = Store.allActs(this).associateBy { it.id }
        val links = Store.allLinks(this).associateBy { it.id }
        val f = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        val texts = HashMap<Long, MutableList<String>>()
        Store.moments(this, 0L, Long.MAX_VALUE).forEach { m ->
            val e = m.entryId
            if (e != null && m.text.isNotBlank()) texts.getOrPut(e) { ArrayList() }.add(m.text)
        }
        // title (free-written words) is last, so readers of the older columns are unaffected; activity is its category.
        // also: the extra activities ("Eat + Family"), each also counting the whole span.
        val sb = StringBuilder("start,end,minutes,activity,group,people,note,place,title,also\n")
        Store.spans(this, 0L, System.currentTimeMillis()).forEach { s ->
            val a = acts[s.entry.activityId]
            val linked = s.entry.links.mapNotNull { links[it] }
            val fields = listOf(
                f.format(Date(s.from)), f.format(Date(s.to)), (s.ms / 60_000L).toString(),
                a?.name ?: "", a?.group ?: "",
                linked.filter { it.kind == LinkKind.PERSON }.joinToString("; ") { it.title },
                texts[s.entry.id].orEmpty().joinToString("\n"),
                linked.filter { it.kind == LinkKind.PLACE }.joinToString("; ") { it.title },
                s.entry.title ?: "",
                Together.acts(s.entry).drop(1).mapNotNull { acts[it]?.name }.joinToString("; "),
            )
            sb.append(Csv.line(fields)).append('\n')
        }
        return sb.toString()
    }

    /**
     * Every note and feeling, with or without a mood or an activity, plus what its activity was
     * linked to. Nothing is left out, unlike the Daylio layout.
     */
    private fun momentsCsv(): String {
        val moods = Store.allMoods(this).associateBy { it.id }
        val tags = Store.allTags(this).associateBy { it.id }
        val acts = Store.allActs(this).associateBy { it.id }
        val links = Store.allLinks(this).associateBy { it.id }
        val refs = Store.refsFor(this)
        val entries = Store.spans(this, 0L, Long.MAX_VALUE).associateBy { it.entry.id }
        val f = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
        val trackers = Store.allTrackers(this).associateBy { it.id }
        // tracker, value, amount: a tracker reading's (last, so readers of the older columns are unaffected).
        val sb = StringBuilder("time,kind,mood,level,feelings,title,text,activity,people,place,context,also,doing,tracker,value,amount\n")
        Store.moments(this, 0L, Long.MAX_VALUE).forEach { m ->
            val mood = m.moodId?.let { moods[it] }
            val e = m.entryId?.let { entries[it]?.entry }
            val linked = e?.links.orEmpty().mapNotNull { links[it] }
            val also = refs[m.id].orEmpty().mapNotNull { (kind, id) ->
                if (kind == "activity") acts[id]?.name else links[id]?.title
            }
            val fields = listOf(
                f.format(Date(m.ts)),
                m.kind,
                mood?.name ?: "",
                mood?.level?.toString() ?: "",
                m.tags.mapNotNull { tags[it]?.name }.joinToString("; "),
                m.title,
                m.text,
                e?.let { acts[it.activityId]?.name } ?: "",
                linked.filter { it.kind == LinkKind.PERSON }.joinToString("; ") { it.title },
                linked.filter { it.kind == LinkKind.PLACE }.joinToString("; ") { it.title },
                e?.contextId?.let { links[it]?.title } ?: "",
                also.joinToString("; "),
                e?.title ?: "",
                m.trackerId?.let { trackers[it]?.name ?: "?" } ?: "",
                m.value,
                m.amount?.let { Trackers.number(it) } ?: "",
            )
            sb.append(Csv.line(fields)).append('\n')
        }
        return sb.toString()
    }

    /** Feelings in Daylio's CSV layout. Tags, and the activities and links an import mapped, are its activities. */
    private fun feelingsCsv(): String {
        val moods = Store.allMoods(this).associateBy { it.id }
        val tags = Store.allTags(this).associateBy { it.id }
        val acts = Store.allActs(this).associateBy { it.id }
        val links = Store.allLinks(this).associateBy { it.id }
        val refs = Store.refsFor(this)
        val c = Calendar.getInstance()
        val rows = Store.allFeelings(this).mapNotNull { m ->
            val mood = m.moodId?.let { moods[it] } ?: return@mapNotNull null
            c.timeInMillis = m.ts
            val names = m.tags.mapNotNull { tags[it]?.name } + refs[m.id].orEmpty().mapNotNull { (kind, id) ->
                if (kind == "activity") acts[id]?.name else links[id]?.title
            }
            Daylio.CsvRow(
                c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH),
                c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE),
                mood.name, names.distinct(), m.title, m.text,
            )
        }
        return Daylio.toCsv(rows)
    }

    companion object {
        private const val RELEASES_URL = "https://github.com/jonomf/now-widget/releases/latest"
        private const val REQUEST_EXPORT = 2
        private const val REQUEST_EXPORT_FEELINGS = 3
        private const val REQUEST_EXPORT_MOMENTS = 4
        private const val GREY = 0xFF9A9A9A.toInt()
        private const val ACCENT = 0xFF5B8DEF.toInt()
    }
}
