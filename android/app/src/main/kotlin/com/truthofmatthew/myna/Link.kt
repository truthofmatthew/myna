package com.truthofmatthew.myna

import android.content.Context
import android.net.Uri
import android.util.Base64
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

const val TYPE_MESSAGE = 1
const val TYPE_VIDEO = 2
const val TYPE_AUDIO = 3
const val TYPE_DEFLATED = 4
const val TYPE_CALL_AUDIO = 5
const val FLAG_KEY = 1
const val FLAG_CONFIG = 2
// Room for a clipboard image (Clip.MAX_IMAGE) as base64 in JSON.
private const val MAX_FRAME = 24 shl 20
private const val PONG_EVERY = 10_000_000_000L
private const val PIECE = 16384
private const val BIG = 200_000
private fun percent(part: Int, whole: Int) = (part * 100L / whole).toInt().coerceAtMost(100)

/** The Mac this phone is paired with, from the QR link (see docs/PROTOCOL.md). */
data class Pairing(val id: String, val name: String, val host: String, val port: Int, val key: ByteArray) {
    fun save(context: Context) = prefs(context).edit()
        .putString("id", id).putString("name", name).putString("host", host).putInt("port", port)
        .putString("key", Base64.encodeToString(key, Base64.NO_WRAP)).apply()

    companion object {
        private fun prefs(context: Context) = context.getSharedPreferences("pairing", Context.MODE_PRIVATE)

        fun load(context: Context): Pairing? {
            val p = prefs(context)
            val key = p.getString("key", null) ?: return null
            return Pairing(p.getString("id", "")!!, p.getString("name", "")!!, p.getString("host", "")!!,
                p.getInt("port", 0), Base64.decode(key, Base64.NO_WRAP))
        }

        fun forget(context: Context) = prefs(context).edit().clear().apply()

        /** Parses myna://pair?id=…&n=…&h=…&p=…&k=…, or returns null if anything is missing or malformed. */
        fun parse(uri: Uri): Pairing? {
            if (uri.scheme != "myna" || uri.host != "pair") return null
            val key = runCatching { Base64.decode(uri.getQueryParameter("k"), Base64.URL_SAFE or Base64.NO_PADDING) }.getOrNull()
            val port = uri.getQueryParameter("p")?.toIntOrNull()
            val id = uri.getQueryParameter("id")
            val host = uri.getQueryParameter("h")
            if (key == null || key.size != 32 || port == null || port !in 1..65535 || id.isNullOrEmpty() || host.isNullOrEmpty()) return null
            return Pairing(id, uri.getQueryParameter("n") ?: "Mac", host, port, key)
        }
    }
}

/**
 * One encrypted connection to the Mac, over a Wi-Fi socket or a Bluetooth channel: handshake, then AES-256-GCM
 * frames with per-direction counters.
 */
class Link(rawInput: InputStream, rawOutput: OutputStream, private val socket: Closeable, pairingKey: ByteArray, val bluetooth: Boolean = false) : Closeable {
    private val input = DataInputStream(BufferedInputStream(rawInput))
    private val output = DataOutputStream(BufferedOutputStream(rawOutput))
    private val sendKey: SecretKeySpec
    private val receiveKey: SecretKeySpec
    private var sendCounter = 0L
    private var receiveCounter = 0L

    init {
        val phoneNonce = ByteArray(16).also { SecureRandom().nextBytes(it) }
        output.write("MYNA".toByteArray())
        output.write(1)
        output.write(phoneNonce)
        output.write(ByteArray(11))
        output.flush()
        val macNonce = ByteArray(16).also { input.readFully(it) }
        val salt = phoneNonce + macNonce
        sendKey = SecretKeySpec(hkdf(pairingKey, salt, "myna1 phone to mac"), "AES")
        receiveKey = SecretKeySpec(hkdf(pairingKey, salt, "myna1 mac to phone"), "AES")
    }

    /** progress gets the percent handed to the connection so far. */
    fun send(type: Int, body: ByteArray, progress: ((Int) -> Unit)? = null) = synchronized(this) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, sendKey, GCMParameterSpec(128, nonce(sendCounter++)))
        val sealed = cipher.doFinal(byteArrayOf(type.toByte()) + body)
        output.writeInt(sealed.size)
        for (at in sealed.indices step PIECE) {
            output.write(sealed, at, minOf(PIECE, sealed.size - at))
            progress?.invoke(percent(at + PIECE, sealed.size))
        }
        output.flush()
    }

    /** Set once the Mac says it reads deflated messages; Bluetooth is slow, and text history is mostly JSON. */
    @Volatile var deflate = false
    /** Set once the Mac says it answers clips, and takes one as the first message of a connection of its own. */
    @Volatile var clips = false
    /** Percent of a big frame that has arrived. Only pictures are that big from the Mac. */
    var onReceiving: ((Int) -> Unit)? = null

    fun sendMessage(message: JSONObject, progress: ((Int) -> Unit)? = null) {
        val json = message.toString().toByteArray()
        if (deflate && json.size > 1024) send(TYPE_DEFLATED, deflate(json), progress) else send(TYPE_MESSAGE, json, progress)
    }

    fun sendMedia(type: Int, flags: Int, ptsMicros: Long, data: ByteArray, offset: Int = 0, length: Int = data.size) =
        send(type, ByteBuffer.allocate(9 + length).put(flags.toByte()).putLong(ptsMicros).put(data, offset, length).array())

    /**
     * Blocks for the next frame; returns its type and body. Throws on a bad or tampered frame.
     * A picture over Bluetooth outlasts the Mac's 30 seconds of patience, so a pong goes out while one is still arriving.
     */
    fun receive(): Pair<Int, ByteArray> {
        val length = input.readInt()
        if (length !in 17..MAX_FRAME) throw IOException("bad frame length $length")
        val sealed = ByteArray(length)
        var got = 0
        var said = System.nanoTime()
        while (got < length) {
            val n = input.read(sealed, got, minOf(length - got, PIECE))
            if (n < 0) throw java.io.EOFException()
            got += n
            if (length > BIG) onReceiving?.invoke(percent(got, length))
            if (System.nanoTime() - said > PONG_EVERY) { sendMessage(JSONObject().put("t", "pong")); said = System.nanoTime() }
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, receiveKey, GCMParameterSpec(128, nonce(receiveCounter++)))
        val plain = cipher.doFinal(sealed)
        return plain[0].toInt() to plain.copyOfRange(1, plain.size)
    }

    override fun close() = socket.close()

    private fun nonce(counter: Long) = ByteBuffer.allocate(12).putInt(0).putLong(counter).array()
}

/** Raw DEFLATE (RFC 1951, no zlib header), what Apple's `.zlib` algorithm reads. */
fun deflate(data: ByteArray): ByteArray {
    val deflater = java.util.zip.Deflater(java.util.zip.Deflater.DEFAULT_COMPRESSION, true)
    deflater.setInput(data)
    deflater.finish()
    val out = java.io.ByteArrayOutputStream(data.size / 4 + 64)
    val buffer = ByteArray(65536)
    while (!deflater.finished()) out.write(buffer, 0, deflater.deflate(buffer))
    deflater.end()
    return out.toByteArray()
}

/** HKDF-SHA256 with a single 32-byte output block. */
fun hkdf(ikm: ByteArray, salt: ByteArray, info: String): ByteArray {
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(SecretKeySpec(salt, "HmacSHA256"))
    val prk = mac.doFinal(ikm)
    mac.init(SecretKeySpec(prk, "HmacSHA256"))
    mac.update(info.toByteArray())
    mac.update(1)
    return mac.doFinal()
}
