package com.truthofmatthew.myna

import android.app.Activity
import android.app.PendingIntent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.service.quicksettings.TileService
import android.util.Base64
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.core.content.IntentCompat
import com.truthofmatthew.myna.ui.Files
import org.json.JSONObject
import java.io.File

/**
 * The clipboard shared with the Mac. The Mac's copies land here on their own, but Android lets only the app in
 * front read the clipboard, so the way back is one tap: the text-selection menu, the share sheet, the tile or the notification.
 */
object Clip {
    // A text clip has to fit in one Binder parcel on the phone.
    private const val MAX_CHARS = 200_000
    // An image goes as base64 in JSON, which has to fit a link frame (24 MB).
    private const val MAX_IMAGE = 16 shl 20
    /** The last clip that crossed, as its text or its image's Uri, so opening Myna doesn't send it again. */
    @Volatile private var last: String? = null

    fun fromMac(context: Context, message: JSONObject) {
        LinkService.showAgain(context)
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        val image = message.optString("image")
        if (image.isEmpty()) {
            val text = message.optString("text")
            last = text
            clipboard.setPrimaryClip(ClipData.newPlainText("Mac", text))
            return LinkService.clipArrived(context, text.take(200))
        }
        val dir = File(context.cacheDir, "clip").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(message.optString("mime")) ?: "png"
        // A new name each time, so an app that pasted the previous picture doesn't see it change.
        val file = File(dir, "mac-${System.currentTimeMillis()}.$ext").apply { writeBytes(Base64.decode(image, Base64.DEFAULT)) }
        val uri = Files.uri(context, file)
        last = uri.toString()
        clipboard.setPrimaryClip(ClipData.newUri(context.contentResolver, "Mac", uri))
        LinkService.clipArrived(context, "A picture")
    }

    /** Needs window focus when it reads the clipboard; the caller toasts what this returns, and a toast follows once the Mac answers. */
    fun toMac(context: Context, text: CharSequence? = null, image: Uri? = null, onlyIfNew: Boolean = false, onSent: () -> Unit = {}): String? {
        val app = context.applicationContext
        val resolver = context.contentResolver
        val item = if (text == null && image == null)
            context.getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0) else null
        val picture = image ?: item?.uri?.takeIf { resolver.getType(it)?.startsWith("image/") == true }
        val clip = if (picture == null) (text ?: item?.coerceToText(context))?.toString() else null
        val key = picture?.toString() ?: clip
        if (key.isNullOrEmpty() || (clip != null && clip.length > MAX_CHARS)) return if (onlyIfNew) null else "Nothing to send"
        if (onlyIfNew && key == last) return null
        if (!LinkService.connected) return if (onlyIfNew) null else "Your Mac isn't connected"
        val message = JSONObject().put("t", "clip")
        if (picture != null) {
            val bytes = runCatching { resolver.openInputStream(picture)!!.use { it.readBytes() } }.getOrNull()
                ?: return if (onlyIfNew) null else "Couldn't read that picture"
            if (bytes.size > MAX_IMAGE) return if (onlyIfNew) null else "That picture is over 16 MB"
            message.put("image", Base64.encodeToString(bytes, Base64.NO_WRAP)).put("mime", resolver.getType(picture))
        } else message.put("text", clip)
        last = key
        Thread {
            val got = LinkService.sendClip(message)
            if (got == Got.YES) onSent() else if (last == key) last = null
            val result = when (got) {
                Got.YES -> if (picture != null) "Picture is on your Mac, ready to paste" else "Sent to your Mac"
                Got.REFUSED -> "Your Mac didn't take it. Check that clipboard sharing is on in Myna's settings there."
                Got.NO -> "Couldn't send it to your Mac. Try again."
            }
            if (!onlyIfNew) app.mainExecutor.execute { Toast.makeText(app, result, Toast.LENGTH_SHORT).show() }
        }.start()
        return if (picture != null) "Sending the picture to your Mac" else null
    }

    /** What the Mac said about a clip: on its clipboard, turned down, or nothing. */
    enum class Got { YES, REFUSED, NO }
}

/** Invisible: sends the selected or shared text or picture, or the clipboard when opened from the tile, then closes. */
class SendToMacActivity : Activity() {
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus || isFinishing) return
        val text = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT) ?: intent.getCharSequenceExtra(Intent.EXTRA_TEXT)
        val image = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
        val app = applicationContext
        val fromNotification = intent.getBooleanExtra(FROM_NOTIFICATION, false)
        Clip.toMac(this, text, image) { if (fromNotification) LinkService.sentFromNotification(app) }?.let { Toast.makeText(app, it, Toast.LENGTH_SHORT).show() }
        finish()
    }

    companion object { const val FROM_NOTIFICATION = "fromNotification" }
}

class ClipTile : TileService() {
    override fun onClick() {
        val intent = Intent(this, SendToMacActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE))
    }
}
