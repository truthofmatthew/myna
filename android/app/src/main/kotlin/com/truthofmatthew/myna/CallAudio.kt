package com.truthofmatthew.myna

import android.content.Context
import android.media.MediaCodec
import android.media.MediaFormat
import android.util.Log
import com.truthofmatthew.myna.CallAudioHelper.AUDIO
import com.truthofmatthew.myna.CallAudioHelper.ENDED
import com.truthofmatthew.myna.CallAudioHelper.START
import com.truthofmatthew.myna.CallAudioHelper.STOP
import com.truthofmatthew.myna.CallAudioHelper.TUNE
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * The app's end of call audio: waits for CallAudioHelper on 127.0.0.1, and while a call from the Mac is on,
 * passes its audio to and from the Mac as Opus packets (type 5, docs/PROTOCOL.md "Call audio"). Audio waiting to go
 * to the Mac is capped at 200 ms: on a slow link old audio is dropped rather than letting the call lag behind.
 */
class CallAudio(context: Context, private val toMac: (ByteArray) -> Unit, private val onReady: (Boolean) -> Unit,
                private val onEnded: (String) -> Unit) {
    private val token = ByteArray(32).also { SecureRandom().nextBytes(it) }
    private val server = ServerSocket(CallAudioHelper.PORT, 1, InetAddress.getLoopbackAddress()).apply { reuseAddress = true }
    @Volatile private var helper: DataOutputStream? = null
    @Volatile private var closed = false
    private val outgoing = ArrayBlockingQueue<ByteArray>(10)
    @Volatile private var encoder: OpusEncoder? = null
    @Volatile private var decoder: OpusDecoder? = null

    val ready get() = helper != null

    init {
        // The helper reads the token from Myna's folder in shared storage: the shell user can, other apps can't.
        context.getExternalFilesDir(null)?.let { File(it, CallAudioHelper.TOKEN_FILE).writeBytes(token) }
        Thread(::acceptLoop, "myna-call-audio").start()
        Thread({
            while (!closed) runCatching { outgoing.poll(500, TimeUnit.MILLISECONDS)?.let(toMac) }
        }, "myna-call-audio-out").start()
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
                    // The call can end (and the encoder close) while a frame is on its way: skip that frame.
                    AUDIO -> runCatching { encoder?.encode(body) { packet -> if (!outgoing.offer(packet)) { outgoing.poll(); outgoing.offer(packet) } } }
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
    @Synchronized
    fun start(bitrate: Int, bufferMs: Int): Boolean {
        if (helper == null) return false
        closeCodecs()
        encoder = OpusEncoder(bitrate)
        decoder = OpusDecoder()
        outgoing.clear()
        return send(START, frames(bufferMs))
    }

    /** Quality and delay changed on the Mac during the call: a new encoder (a 20 ms blip) and the helper's buffer. */
    @Synchronized
    fun tune(bitrate: Int, bufferMs: Int) {
        if (encoder == null) return
        encoder?.close()
        encoder = OpusEncoder(bitrate)
        send(TUNE, frames(bufferMs))
    }

    private fun frames(bufferMs: Int) = (bufferMs / 20).coerceIn(1, 12).let { byteArrayOf((it shr 8).toByte(), it.toByte()) }

    @Synchronized
    fun stop() {
        send(STOP, ByteArray(0))
        closeCodecs()
    }

    private fun closeCodecs() {
        encoder?.close(); encoder = null
        decoder?.close(); decoder = null
    }

    /** An Opus packet of the Mac's mic, into the call. */
    fun fromMac(packet: ByteArray) {
        runCatching { decoder?.decode(packet) { pcm -> send(AUDIO, pcm) } }
    }

    private fun send(type: Int, body: ByteArray): Boolean {
        val out = helper ?: return false
        return runCatching { synchronized(out) { out.write(type); out.writeShort(body.size); out.write(body); out.flush() } }.isSuccess
    }

    fun close() {
        closed = true
        synchronized(this) { closeCodecs() }
        runCatching { server.close() }
        helper?.let { runCatching { it.close() } }
    }

    companion object { private const val TAG = "MynaCallAudio" }
}

/** Opus for call audio: 16 kHz mono PCM in 20 ms frames → packets of 20 to 40 bytes at 8 to 16 kbit/s. */
class OpusEncoder(bitrate: Int) {
    private val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS).apply {
        configure(MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, CallAudioHelper.RATE, 1).apply {
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
        }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        start()
    }
    private val info = MediaCodec.BufferInfo()
    private var pts = 0L

    fun encode(pcm: ByteArray, packet: (ByteArray) -> Unit) {
        val input = codec.dequeueInputBuffer(10_000)
        if (input >= 0) {
            codec.getInputBuffer(input)!!.apply { clear(); put(pcm) }
            codec.queueInputBuffer(input, 0, pcm.size, pts, 0)
            pts += 20_000
        }
        while (true) {
            val output = codec.dequeueOutputBuffer(info, 0)
            if (output < 0) break
            if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && info.size > 0) {
                packet(ByteArray(info.size).also { codec.getOutputBuffer(output)!!.apply { position(info.offset); get(it) } })
            }
            codec.releaseOutputBuffer(output, false)
        }
    }

    fun close() { runCatching { codec.stop() }; codec.release() }
}

/** Opus packets from the Mac → 16 kHz mono PCM. Android's decoder may put out 48 kHz; that's brought down to 16. */
class OpusDecoder {
    private val codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS).apply {
        val rate = CallAudioHelper.RATE
        val head = ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN)
            .put("OpusHead".toByteArray()).put(1).put(1).putShort(0).putInt(rate).putShort(0).put(0)
        configure(MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, rate, 1).apply {
            setByteBuffer("csd-0", head.flip() as ByteBuffer)
            setByteBuffer("csd-1", ByteBuffer.allocate(8).order(ByteOrder.nativeOrder()).putLong(0).flip() as ByteBuffer) // pre-skip, ns
            setByteBuffer("csd-2", ByteBuffer.allocate(8).order(ByteOrder.nativeOrder()).putLong(80_000_000).flip() as ByteBuffer) // seek pre-roll, ns
        }, null, null, 0)
        start()
    }
    private val info = MediaCodec.BufferInfo()
    private var outRate = CallAudioHelper.RATE
    private var pts = 0L

    fun decode(packet: ByteArray, pcm: (ByteArray) -> Unit) {
        val input = codec.dequeueInputBuffer(10_000)
        if (input >= 0) {
            codec.getInputBuffer(input)!!.apply { clear(); put(packet) }
            codec.queueInputBuffer(input, 0, packet.size, pts, 0)
            pts += 20_000
        }
        while (true) {
            val output = codec.dequeueOutputBuffer(info, 0)
            if (output == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { outRate = codec.outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE); continue }
            if (output < 0) break
            if (info.size > 0) {
                val raw = ByteArray(info.size).also { codec.getOutputBuffer(output)!!.apply { position(info.offset); get(it) } }
                pcm(if (outRate == CallAudioHelper.RATE) raw else downsample(raw, outRate / CallAudioHelper.RATE))
            }
            codec.releaseOutputBuffer(output, false)
        }
    }

    /** Averages each run of `by` samples: enough low-pass for a voice going from 48 to 16 kHz. */
    private fun downsample(pcm: ByteArray, by: Int): ByteArray {
        val samples = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val out = ByteBuffer.allocate(samples.remaining() / by * 2).order(ByteOrder.LITTLE_ENDIAN)
        while (samples.remaining() >= by) { var sum = 0; repeat(by) { sum += samples.get() }; out.putShort((sum / by).toShort()) }
        return out.array()
    }

    fun close() { runCatching { codec.stop() }; codec.release() }
}
