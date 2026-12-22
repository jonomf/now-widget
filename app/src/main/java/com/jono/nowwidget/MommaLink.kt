package com.jono.nowwidget

import android.app.Activity
import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import com.jono.nowwidget.core.MommaTick

/**
 * Momma Log (com.jono.mommawidget), when it's installed with its own signing certificate (pinned
 * here: SHA-256 of momma-widget/keystore/momma.jks): Mom's shower or walk ([MommaTick]) is ticked
 * there with one tap. Now hands it only the kind and the time, through an explicit intent; it keeps
 * nothing else about her. Without Momma Log nothing is offered.
 */
object MommaLink {
    private const val PKG = "com.jono.mommawidget"
    const val ACTION_LOG = "com.jono.mommawidget.action.LOG"
    private const val CERT = "3460D82974E34E39C503639DD955DA031D8D4009196E54D7FE22A9901CF742AA"
    private val certBytes: ByteArray by lazy { CERT.chunked(2).map { it.toInt(16).toByte() }.toByteArray() }

    fun available(ctx: Context): Boolean = try {
        ctx.packageManager.hasSigningCertificate(PKG, certBytes, PackageManager.CERT_INPUT_SHA256) &&
            ctx.packageManager.resolveActivity(Intent(ACTION_LOG).setPackage(PKG), 0) != null
    } catch (e: Exception) {
        false
    }

    /** The tick to show now: live and Momma Log there; null otherwise. */
    fun shown(ctx: Context, now: Long): MommaTick.Tick? =
        Prefs.mommaTick(ctx)?.takeIf { MommaTick.live(it, now) && available(ctx) }

    /** The button's tap: [TickActivity] (an activity, so it can open Momma Log from the widget). */
    fun pending(ctx: Context, ref: String): PendingIntent = PendingIntent.getActivity(
        ctx, 0,
        Intent(ctx, TickActivity::class.java).setData(Uri.parse("now://tick/" + Uri.encode(ref))),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    fun intent(ctx: Context, ref: String): Intent =
        Intent(ctx, TickActivity::class.java).setData(Uri.parse("now://tick/" + Uri.encode(ref)))
}

/**
 * Opens Momma Log's logging screen for the tick drawn for step [ref] (the data's last part), for a
 * result, so Momma Log knows it was Now that asked; waits for it to close, then closes too. The
 * offer is used up by the tap.
 */
class TickActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return // Momma Log is already open; wait for it.
        val ref = intent?.data?.lastPathSegment
        val now = System.currentTimeMillis()
        val t = Prefs.mommaTick(this)?.takeIf { it.ref == ref && MommaTick.live(it, now) }
        if (t == null || !MommaLink.available(this)) {
            done()
            return
        }
        Prefs.setMommaTick(this, null)
        val i = Intent(MommaLink.ACTION_LOG).setPackage("com.jono.mommawidget")
            .putExtra("kind", t.kind.key).putExtra("at", t.at)
        try {
            val opts = if (Build.VERSION.SDK_INT >= 34) ActivityOptions.makeBasic().setShareIdentityEnabled(true).toBundle() else null
            startActivityForResult(i, REQ, opts)
        } catch (e: ActivityNotFoundException) {
            done()
            return
        } catch (e: SecurityException) {
            done()
            return
        }
        WidgetRenderer.refresh(this)
    }

    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ) done()
    }

    private fun done() {
        WidgetRenderer.refresh(this)
        finish()
    }

    private companion object {
        const val REQ = 7
    }
}
