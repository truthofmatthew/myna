package com.truthofmatthew.myna

import android.annotation.SuppressLint
import android.content.AttributionSource
import android.content.Context
import android.content.ContextWrapper
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.os.Looper
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.net.InetAddress
import java.net.Socket

/**
 * Runs as adb's shell user, started by the Mac's Set Up Call Audio (docs/PROTOCOL.md, "Call audio"):
 * apps can't touch a cell call's audio, but the shell user holds CALL_AUDIO_INTERCEPTION. It connects to the
 * Myna app on 127.0.0.1, proves itself with the token Myna keeps in its own folder (which other apps can't
 * read), and while Myna asks, passes the far side's voice to Myna and plays what Myna sends into the call.
 *
 *   adb shell 'CLASSPATH=$(pm path com.truthofmatthew.myna | cut -d: -f2) app_process / com.truthofmatthew.myna.CallAudioHelper'
 */
object CallAudioHelper {
    const val PORT = 47124
    const val RATE = 16_000
    const val FRAME = RATE / 50 * 2 // 20 ms of 16-bit mono
    const val TOKEN_FILE = "call-audio-token"
    // Messages both ways: [type u8][length u16][body]
    const val START = 1
    const val STOP = 2
    const val AUDIO = 3
    const val ENDED = 4

    private const val SHELL = "com.android.shell"
    private const val TOKEN_PATH = "/sdcard/Android/data/com.truthofmatthew.myna/files/$TOKEN_FILE"

    @JvmStatic
    fun main(args: Array<String>) {
        @Suppress("DEPRECATION") Looper.prepareMainLooper() // AudioManager wants a looper; there is no app here
        val audio = shellAudioManager()
        println("Myna call audio: running")
        while (true) {
            runCatching { serve(audio) }.onFailure { System.err.println("Myna call audio: $it") }
            Thread.sleep(2000)
        }
    }

    private fun serve(audio: AudioManager) {
        val token = File(TOKEN_PATH).readBytes() // missing until Myna has connected once
        Socket(InetAddress.getLoopbackAddress(), PORT).use { socket ->
            socket.tcpNoDelay = true
            val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
            val output = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
            output.write(token)
            output.flush()
            var call: Call? = null
            try {
                while (true) {
                    val type = input.read()
                    if (type < 0) return
                    val body = ByteArray(input.readUnsignedShort()).also { input.readFully(it) }
                    when (type) {
                        START -> { call?.stop(); call = runCatching { Call(audio, output) }.getOrElse { ended(output, it); null } }
                        STOP -> { call?.stop(); call = null }
                        AUDIO -> call?.play(body)
                    }
                }
            } finally {
                call?.stop()
            }
        }
    }

    private fun ended(output: DataOutputStream, error: Throwable?) {
        val text = (error?.cause ?: error)?.message.orEmpty().toByteArray()
        runCatching { synchronized(output) { output.write(ENDED); output.writeShort(text.size); output.write(text); output.flush() } }
    }

    /** One call's audio: reads the far side into Myna, writes Myna's audio into the call. */
    private class Call(audio: AudioManager, private val output: DataOutputStream) {
        private val format = { mask: Int ->
            AudioFormat.Builder().setSampleRate(RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(mask).build()
        }
        private val record = audio.javaClass.getMethod("getCallDownlinkExtractionAudioRecord", AudioFormat::class.java)
            .invoke(audio, format(AudioFormat.CHANNEL_IN_MONO)) as AudioRecord
        private val track = audio.javaClass.getMethod("getCallUplinkInjectionAudioTrack", AudioFormat::class.java)
            .invoke(audio, format(AudioFormat.CHANNEL_OUT_MONO)) as AudioTrack
        @Volatile private var running = true
        private var played = 0L
        private var peak = 0 // loudest sample sent into the call, for the log

        init {
            record.startRecording()
            track.play()
            Thread({
                val frame = ByteArray(FRAME)
                try {
                    while (running) {
                        var read = 0
                        while (read < FRAME && running) {
                            val n = record.read(frame, read, FRAME - read)
                            if (n < 0) { ended(output, null); return@Thread } // the call is over
                            read += n
                        }
                        synchronized(output) { output.write(AUDIO); output.writeShort(FRAME); output.write(frame); output.flush() }
                    }
                } catch (e: Exception) {
                    if (running) ended(output, e)
                } finally {
                    stop()
                }
            }, "myna-call-down").start()
        }

        fun play(pcm: ByteArray) {
            if (!running) return
            for (i in 0 until pcm.size / 2) peak = maxOf(peak, Math.abs((pcm[2 * i].toInt() and 0xff) or (pcm[2 * i + 1].toInt() shl 8)))
            played += pcm.size / 2
            track.write(pcm, 0, pcm.size, AudioTrack.WRITE_NON_BLOCKING)
        }

        @Synchronized
        fun stop() {
            if (!running) return
            running = false
            println("Myna call audio: call over, sent $played samples into it, loudest $peak")
            runCatching { record.stop() }; record.release()
            runCatching { track.stop() }; track.release()
        }
    }

    /** An AudioManager attributed to the shell package, set up the way scrcpy's server does it. */
    // Runs only under app_process as the shell user, which has no hidden-API limits; never inside the app.
    @SuppressLint("BlockedPrivateApi", "DiscouragedPrivateApi", "PrivateApi", "SoonBlockedPrivateApi")
    private fun shellAudioManager(): AudioManager {
        val at = Class.forName("android.app.ActivityThread")
        val thread = at.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
        at.getDeclaredField("sCurrentActivityThread").apply { isAccessible = true }.set(null, thread)
        // getSystemContext needs a ConfigurationController, which a bare ActivityThread lacks.
        val controller = Class.forName("android.app.ConfigurationController")
            .getDeclaredConstructor(Class.forName("android.app.ActivityThreadInternal")).apply { isAccessible = true }
        at.getDeclaredField("mConfigurationController").apply { isAccessible = true }.set(thread, controller.newInstance(thread))
        val system = at.getMethod("getSystemContext").invoke(thread) as Context
        val shell = object : ContextWrapper(system) {
            override fun getPackageName() = SHELL
            override fun getOpPackageName() = SHELL
            override fun getAttributionSource(): AttributionSource = AttributionSource.Builder(2000).setPackageName(SHELL).build()
            override fun getApplicationContext() = this
        }
        return AudioManager::class.java.getDeclaredConstructor(Context::class.java).apply { isAccessible = true }.newInstance(shell)
    }
}
