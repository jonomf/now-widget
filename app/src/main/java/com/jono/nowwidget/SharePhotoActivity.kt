package com.jono.nowwidget

import android.app.Activity
import android.app.AlertDialog
import android.content.ContentResolver
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.ExifInterface
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.jono.nowwidget.core.FreeWrite
import com.jono.nowwidget.core.HubPhotos
import com.jono.nowwidget.core.IDLE

/**
 * "Share → Now" from the gallery or the camera: puts photos on the day's shelf (Jono Dash), at what was on
 * when each was taken, or at what's on now. Nothing is kept until Put it there is tapped. See [PhotoSync].
 */
class SharePhotoActivity : Activity() {
    /** [preview]: small. The full one is read again when it's saved, one at a time: ten at once wouldn't fit in memory. */
    private class Photo(val uri: Uri, val preview: Bitmap, val taken: Long?)

    private var dialog: AlertDialog? = null
    private var photos: List<Photo> = emptyList()
    private var whenTaken = true
    private var text = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            text = savedInstanceState.getString("text") ?: ""
            whenTaken = savedInstanceState.getBoolean("taken", true)
        }
        if (!HubSync.configured(this)) return leave("Turn on syncing with the hub first (Now → Settings → Hub)")
        val uris = shared(intent)
        if (uris.isEmpty()) return leave("There's no photo in that")
        val app = applicationContext
        Thread {
            val now = System.currentTimeMillis()
            val got = uris.take(HubPhotos.MOST).mapNotNull { u -> runCatching { read(app, u, now) }.getOrNull() }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (got.isEmpty()) leave("Couldn't open that photo")
                else {
                    photos = got
                    ask(uris.size)
                }
            }
        }.start()
    }

    private fun leave(say: String) {
        Toast.makeText(this, say, Toast.LENGTH_LONG).show()
        finish()
    }

    /** Only what another app hands over to be read: never a path, nor anything of Now's own. */
    @Suppress("DEPRECATION")
    private fun shared(i: Intent): List<Uri> = when (i.action) {
        Intent.ACTION_SEND -> listOfNotNull(runCatching { i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM) }.getOrNull())
        Intent.ACTION_SEND_MULTIPLE -> runCatching { i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM) }.getOrNull().orEmpty().filterNotNull()
        else -> emptyList()
    }.filter { it.scheme == ContentResolver.SCHEME_CONTENT && it.authority?.startsWith(packageName) == false }

    private fun read(ctx: Context, u: Uri, now: Long): Photo {
        val taken = runCatching {
            ctx.contentResolver.openInputStream(u)?.use { s ->
                val e = ExifInterface(s)
                HubPhotos.takenAt(e.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL), e.getAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL), now)
            }
        }.getOrNull()
        return Photo(u, decode(ctx, u, HubPhotos.SMALL_SIDE), taken)
    }

    /** Turned the right way up by the decoder, its longest side [side] at most. */
    private fun decode(ctx: Context, u: Uri, side: Int): Bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ctx.contentResolver, u)) { d, info, _ ->
        val (w, h) = HubPhotos.fit(info.size.width, info.size.height, side)
        d.setTargetSize(w, h)
        d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    }

    /** What was on at [ts], as its emoji and name; null when nothing was. */
    private fun on(ts: Long): Pair<Long, String>? {
        val e = Store.coveringEntry(this, ts)?.let { Store.entryById(this, it) }?.takeIf { it.activityId != IDLE } ?: return null
        val a = Store.allActs(this).firstOrNull { it.id == e.activityId }
        return e.id to listOf(a?.emoji.orEmpty(), FreeWrite.name(e.title, a)).filter { it.isNotBlank() }.joinToString(" ")
    }

    private fun ask(asked: Int) {
        val now = System.currentTimeMillis()
        val taken = photos.mapNotNull { it.taken }
        val current = on(now)
        val one = taken.singleOrNull()
        // The same shelf either way: nothing to choose.
        val differ = taken.isNotEmpty() && taken.any { val t = on(it); t == null || t.first != current?.first }
        if (taken.isEmpty()) whenTaken = false

        val pics = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        photos.forEach { p ->
            val (w, h) = HubPhotos.fit(p.preview.width, p.preview.height, dp(150))
            pics.addView(ImageView(this).apply {
                setImageBitmap(Bitmap.createScaledBitmap(p.preview, w, h, true))
                contentDescription = "Photo"
            }, LinearLayout.LayoutParams(w, h).apply { marginEnd = dp(8) })
        }
        val input = EditText(this).apply {
            hint = "A few words (optional)"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            maxLines = 3
            setText(text)
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), 0)
            addView(HorizontalScrollView(context).apply { addView(pics) })
        }
        if (asked > photos.size) box.addView(small("${photos.size} of $asked: up to ${HubPhotos.MOST} at a time"))
        if (differ) {
            val then = when {
                one != null -> "When taken: " + (on(one)?.second ?: "nothing on") + " · " + (if (one < Fmt.today()) Fmt.day(one) + " " else "") + Fmt.time(this, one)
                else -> "When each was taken"
            }
            val rows = WrapLayout(this)
            var a: TextView? = null
            var b: TextView? = null
            fun paint() {
                a?.let { setChipOn(it, whenTaken) }
                b?.let { setChipOn(it, !whenTaken) }
            }
            a = chip(then, whenTaken) { whenTaken = true; paint() }
            b = chip("Now: " + (current?.second ?: "nothing on"), !whenTaken) { whenTaken = false; paint() }
            rows.addView(a)
            rows.addView(b)
            box.addView(rows)
        } else {
            box.addView(small("On " + (current?.second ?: "today's shelves, with nothing on now")))
        }
        box.addView(input)
        input.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) { text = s.toString() }
        })
        dialog = AlertDialog.Builder(this)
            .setTitle(if (photos.size == 1) "Put it on a shelf" else "Put ${photos.size} photos on the shelves")
            .setView(box)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Put it there", null)
            .setOnDismissListener { finish() }
            .show()
        dialog?.getButton(DialogInterface.BUTTON_POSITIVE)?.setOnClickListener { save(it, now) }
    }

    private fun small(s: String) = TextView(this).apply {
        text = s
        textSize = 14f
        setPadding(0, dp(8), 0, dp(4))
    }

    private fun save(button: android.view.View, now: Long) {
        button.isEnabled = false
        // The photos can only be read while this is open.
        dialog?.setCancelable(false)
        dialog?.getButton(DialogInterface.BUTTON_NEGATIVE)?.isEnabled = false
        val app = applicationContext
        val caption = text
        val todo = photos.map { p -> p.uri to (p.taken?.takeIf { whenTaken } ?: now) }
        val what = todo.map { (_, ts) -> on(ts)?.second.orEmpty() }
        Thread {
            // The words go with the first one.
            val n = todo.withIndex().count { (i, x) -> runCatching {
                val full = decode(app, x.first, HubPhotos.FULL_SIDE)
                PhotoSync.add(app, full, x.second, if (i == 0) caption else "", what[i]).also { full.recycle() }
            }.getOrDefault(false) }
            if (n > 0) HubSync.syncNow(app)
            runOnUiThread {
                Toast.makeText(app, if (n == todo.size) "On the shelf" else "$n of ${todo.size} saved", Toast.LENGTH_SHORT).show()
                dialog?.dismiss()
            }
        }.start()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("text", text)
        outState.putBoolean("taken", whenTaken)
    }

    override fun onDestroy() {
        // A recreated box (rotation) must not finish the new one when the old one goes away.
        dialog?.setOnDismissListener(null)
        dialog?.dismiss()
        super.onDestroy()
    }
}
