package com.truthofmatthew.myna

import android.app.Activity
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.service.quicksettings.TileService
import android.widget.Toast
import org.json.JSONObject

/**
 * The clipboard shared with the Mac. The Mac's copies land here on their own, but Android lets only the app in
 * front read the clipboard, so the way back is one tap: the text-selection menu, the share sheet, the tile or the notification.
 */
object Clip {
    // A clip has to fit in one Binder parcel on the phone.
    private const val MAX_CHARS = 200_000
    @Volatile private var last: String? = null

    fun fromMac(context: Context, text: String) {
        last = text
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Mac", text))
    }

    /** Needs window focus when it reads the clipboard; the caller toasts the result. */
    fun toMac(context: Context, text: CharSequence? = null, onlyIfNew: Boolean = false): String? {
        val clip = text?.toString()
            ?: context.getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }
                ?.getItemAt(0)?.coerceToText(context)?.toString()
        if (clip.isNullOrEmpty() || clip.length > MAX_CHARS) return if (onlyIfNew) null else "Nothing to send"
        if (onlyIfNew && clip == last) return null
        if (!LinkService.connected) return if (onlyIfNew) null else "Your Mac isn't connected"
        last = clip
        Thread { LinkService.sendToMac(JSONObject().put("t", "clip").put("text", clip)) }.start()
        return "Sent to your Mac"
    }
}

/** Invisible: sends the selected or shared text, or the clipboard when opened from the tile, then closes. */
class SendToMacActivity : Activity() {
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || isFinishing) return
        val text = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT) ?: intent.getCharSequenceExtra(Intent.EXTRA_TEXT)
        Clip.toMac(this, text)?.let { Toast.makeText(applicationContext, it, Toast.LENGTH_SHORT).show() }
        finish()
    }
}

class ClipTile : TileService() {
    override fun onClick() {
        val intent = Intent(this, SendToMacActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
    }
}
