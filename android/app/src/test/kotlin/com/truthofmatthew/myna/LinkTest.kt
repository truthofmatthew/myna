package com.truthofmatthew.myna

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Link over plain streams (as over a Bluetooth channel), against a Mac side written from docs/PROTOCOL.md. */
class LinkTest {
    private val key = ByteArray(32) { it.toByte() }

    private fun nonce(counter: Long) = GCMParameterSpec(128, ByteBuffer.allocate(12).putInt(0).putLong(counter).array())

    @Test fun handshakeAndFramesBothWays() {
        val phoneOut = PipedOutputStream(); val macIn = DataInputStream(PipedInputStream(phoneOut, 1 shl 16))
        val macOut = PipedOutputStream(); val phoneIn = PipedInputStream(macOut, 1 shl 16)
        val mac = Executors.newSingleThreadExecutor().submit<String> {
            val hello = ByteArray(32).also { macIn.readFully(it) }
            assertEquals("MYNA", String(hello, 0, 4))
            val macNonce = ByteArray(16) { 7 }
            macOut.write(macNonce); macOut.flush()
            val salt = hello.copyOfRange(5, 21) + macNonce
            val fromPhone = SecretKeySpec(hkdf(key, salt, "myna1 phone to mac"), "AES")
            val toPhone = SecretKeySpec(hkdf(key, salt, "myna1 mac to phone"), "AES")
            val sealed = ByteArray(macIn.readInt()).also { macIn.readFully(it) }
            val plain = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, fromPhone, nonce(0)) }.doFinal(sealed)
            val reply = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, toPhone, nonce(0)) }
                .doFinal(byteArrayOf(TYPE_MESSAGE.toByte()) + "pong".toByteArray())
            // In two pieces, as Bluetooth delivers it.
            DataOutputStream(macOut).apply { writeInt(reply.size); write(reply, 0, 5); flush(); Thread.sleep(50); write(reply, 5, reply.size - 5); flush() }
            String(plain, 1, plain.size - 1)
        }
        val closed = java.util.concurrent.atomic.AtomicBoolean()
        val link = Link(phoneIn, phoneOut, { closed.set(true) }, key, bluetooth = true)
        val percents = mutableListOf<Int>()
        link.send(TYPE_MESSAGE, "ping".toByteArray()) { percents += it }
        assertEquals(listOf(100), percents)
        assertEquals("ping", mac.get())
        val (type, body) = link.receive()
        assertEquals(TYPE_MESSAGE, type)
        assertArrayEquals("pong".toByteArray(), body)
        link.close()
        assertEquals(true, closed.get())
    }

    @Test fun deflateIsRawAndShrinksTexts() {
        val json = (1..1000).joinToString(",", "[", "]") { """{"id":$it,"address":"+98912123456$it","body":"Your code is 4829$it","type":1}""" }.toByteArray()
        val packed = deflate(json)
        val inflater = java.util.zip.Inflater(true).apply { setInput(packed) }
        val out = ByteArray(json.size)
        assertEquals(json.size, inflater.inflate(out))
        assertArrayEquals(json, out)
        assert(packed.size * 4 < json.size) { "only ${json.size} -> ${packed.size}" }
    }
}
