package com.truthofmatthew.myna

import android.content.Context
import android.util.Log
import com.truthofmatthew.myna.CallAudioHelper.AUDIO
import com.truthofmatthew.myna.CallAudioHelper.ENDED
import com.truthofmatthew.myna.CallAudioHelper.START
import com.truthofmatthew.myna.CallAudioHelper.STOP
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * The app's end of call audio: waits for CallAudioHelper on 127.0.0.1, and while a call from the Mac is on,
 * passes its audio to and from the Mac as 16 kHz µ-law frames (type 5, docs/PROTOCOL.md "Call audio").
 */
class CallAudio(context: Context, private val toMac: (ByteArray) -> Unit, private val onReady: (Boolean) -> Unit,
                private val onEnded: (String) -> Unit) {
    private val token = ByteArray(32).also { SecureRandom().nextBytes(it) }
    private val server = ServerSocket(CallAudioHelper.PORT, 1, InetAddress.getLoopbackAddress()).apply { reuseAddress = true }
    @Volatile private var helper: DataOutputStream? = null
    @Volatile private var closed = false

    val ready get() = helper != null

    init {
        // The helper reads the token from Myna's folder in shared storage: the shell user can, other apps can't.
        context.getExternalFilesDir(null)?.let { File(it, CallAudioHelper.TOKEN_FILE).writeBytes(token) }
        Thread(::acceptLoop, "myna-call-audio").start()
    }

    private fun acceptLoop() {
        while (!closed) {
            val socket = runCatching { server.accept() }.getOrNull() ?: continue
            Thread({ serve(socket) }, "myna-call-audio-helper").start()
        }
    }

    private fun serve(socket: Socket): Unit = socket.use {
        socket.tcpNoDelay = true
        socket.soTimeout = 5000
        val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
        val proof = ByteArray(token.size)
        if (runCatching { input.readFully(proof) }.isFailure || !MessageDigest.isEqual(proof, token)) return
        socket.soTimeout = 0
        val output = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
        helper?.let { runCatching { it.close() } }
        helper = output
        onReady(true)
        try {
            while (!closed) {
                val type = input.read()
                if (type < 0) break
                val body = ByteArray(input.readUnsignedShort()).also { input.readFully(it) }
                when (type) {
                    AUDIO -> toMac(MuLaw.encode(body))
                    ENDED -> onEnded(String(body))
                }
            }
        } catch (e: Exception) {
            Log.i(TAG, "helper gone: $e")
        } finally {
            if (helper === output) { helper = null; onReady(false) }
        }
    }

    /** Starts carrying the call's audio; false if the helper isn't running. */
    fun start() = send(START, ByteArray(0))
    fun stop() = send(STOP, ByteArray(0))

    /** µ-law audio from the Mac's mic, into the call. */
    fun fromMac(ulaw: ByteArray) { send(AUDIO, MuLaw.decode(ulaw)) }

    private fun send(type: Int, body: ByteArray): Boolean {
        val out = helper ?: return false
        return runCatching { synchronized(out) { out.write(type); out.writeShort(body.size); out.write(body); out.flush() } }.isSuccess
    }

    fun close() {
        closed = true
        runCatching { server.close() }
        helper?.let { runCatching { it.close() } }
    }

    companion object { private const val TAG = "MynaCallAudio" }
}

/** G.711 µ-law: 16-bit little-endian PCM ↔ one byte per sample, half the bytes for phone-call audio. */
object MuLaw {
    fun encode(pcm: ByteArray) = ByteArray(pcm.size / 2) { i ->
        encodeSample((pcm[2 * i].toInt() and 0xff) or (pcm[2 * i + 1].toInt() shl 8))
    }

    fun decode(ulaw: ByteArray) = ByteArray(ulaw.size * 2).also { out ->
        for (i in ulaw.indices) {
            val s = decodeSample(ulaw[i])
            out[2 * i] = s.toByte()
            out[2 * i + 1] = (s shr 8).toByte()
        }
    }

    fun encodeSample(sample: Int): Byte {
        var x = sample
        val sign = if (x < 0) { x = -x; 0x80 } else 0
        x = minOf(x, 32635) + 0x84
        var exponent = 7
        var mask = 0x4000
        while (x and mask == 0 && exponent > 0) { exponent--; mask = mask shr 1 }
        val mantissa = (x shr (exponent + 3)) and 0x0f
        return (sign or (exponent shl 4) or mantissa).inv().toByte()
    }

    fun decodeSample(byte: Byte): Int {
        val u = byte.toInt().inv() and 0xff
        val x = (((u and 0x0f) shl 3) + 0x84 shl ((u shr 4) and 7)) - 0x84
        return if (u and 0x80 != 0) -x else x
    }
}
