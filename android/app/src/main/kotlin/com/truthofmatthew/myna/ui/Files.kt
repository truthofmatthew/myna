package com.truthofmatthew.myna.ui

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaRecorder
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.widget.Toast
import androidx.core.content.FileProvider
import com.truthofmatthew.myna.sms.Part
import java.io.File

/** Attachments in and out: copies that other apps can open, the camera's output file, voice recordings. */
object Files {
    private fun authority(context: Context) = "${context.packageName}.files"

    fun dir(context: Context, name: String) = File(context.cacheDir, name).apply { mkdirs() }

    fun uri(context: Context, file: File): Uri = FileProvider.getUriForFile(context, authority(context), file)

    /** A copy of an MMS part another app can read. */
    fun copy(context: Context, part: Part): Uri? = runCatching {
        val ext = android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(part.type) ?: "bin"
        val name = (part.name?.substringBeforeLast('.') ?: "attachment").replace(Regex("[^A-Za-z0-9._-]"), "_") + "." + ext
        val file = File(dir(context, "share"), name)
        context.contentResolver.openInputStream(part.uri)!!.use { i -> file.outputStream().use { i.copyTo(it) } }
        uri(context, file)
    }.getOrNull()

    fun open(context: Context, part: Part) {
        val uri = copy(context, part) ?: return
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, part.type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        }.onFailure { Toast.makeText(context, "No app can open this file", Toast.LENGTH_SHORT).show() }
    }

    fun share(context: Context, text: String, parts: List<Part>) {
        val uris = ArrayList(parts.mapNotNull { copy(context, it) })
        val intent = when {
            uris.isEmpty() -> Intent(Intent.ACTION_SEND).setType("text/plain")
            uris.size == 1 -> Intent(Intent.ACTION_SEND).setType(parts[0].type).putExtra(Intent.EXTRA_STREAM, uris[0])
            else -> Intent(Intent.ACTION_SEND_MULTIPLE).setType("*/*").putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        }.putExtra(Intent.EXTRA_TEXT, text).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(intent, null))
    }

    /** Saves to Pictures, Movies, Music or Download, by type. */
    fun save(context: Context, part: Part) {
        val (collection, folder) = when {
            part.type.startsWith("image/") -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_PICTURES
            part.type.startsWith("video/") -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_MOVIES
            part.type.startsWith("audio/") -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_MUSIC
            else -> MediaStore.Downloads.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_DOWNLOADS
        }
        val ok = runCatching {
            val row = context.contentResolver.insert(collection, ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, part.name ?: "Myna ${System.currentTimeMillis()}")
                put(MediaStore.MediaColumns.MIME_TYPE, part.type)
                put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/Messages")
            })!!
            context.contentResolver.openInputStream(part.uri)!!.use { i -> context.contentResolver.openOutputStream(row)!!.use { i.copyTo(it) } }
        }.isSuccess
        Toast.makeText(context, if (ok) "Saved to $folder/Messages" else "Couldn't save", Toast.LENGTH_SHORT).show()
    }

    fun cameraTarget(context: Context): Uri = uri(context, File(dir(context, "camera"), "photo_${System.currentTimeMillis()}.jpg"))

    /** Scheduled texts send later, after picker grants expire; keep our own copy of their attachments. */
    fun keep(context: Context, uri: Uri): Uri = runCatching {
        val type = context.contentResolver.getType(uri)
        val ext = android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(type) ?: "bin"
        val file = File(File(context.filesDir, "scheduled").apply { mkdirs() }, "${System.nanoTime()}.$ext")
        context.contentResolver.openInputStream(uri)!!.use { i -> file.outputStream().use { i.copyTo(it) } }
        uri(context, file)
    }.getOrDefault(uri)

    class Recorder(private val context: Context) {
        private var recorder: MediaRecorder? = null
        private var file: File? = null
        val recording get() = recorder != null

        fun start(): Boolean = runCatching {
            val f = File(dir(context, "voice"), "voice_${System.currentTimeMillis()}.amr")
            recorder = MediaRecorder(context).apply {
                // AMR is what every carrier's MMS gateway accepts.
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.AMR_NB)
                setAudioEncoder(MediaRecorder.AudioEncoder.AMR_NB)
                setOutputFile(f)
                prepare(); start()
            }
            file = f
        }.isSuccess

        fun stop(): Uri? {
            val r = recorder ?: return null
            recorder = null
            val ok = runCatching { r.stop() }.isSuccess
            r.release()
            return file?.takeIf { ok && it.length() > 0 }?.let { uri(context, it) }
        }
    }
}
