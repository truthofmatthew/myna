package com.truthofmatthew.myna.sms

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class PduTest {
    @Test
    fun sendReqRoundTrips() {
        val photo = ByteArray(5000) { (it % 251).toByte() }
        val pdu = Pdu.sendReq(listOf("+15551234567", "0912 345 6789"), "سلام subject",
            listOf(Pdu.Attachment("image/jpeg", "photo.jpg", photo), Pdu.Attachment("text/plain", "text_0.txt", "hello 👋".toByteArray())), false)
        val p = Pdu.parse(pdu)
        assertEquals(Pdu.SEND_REQ, p.type)
        assertEquals(listOf("+15551234567", "09123456789"), p.to)
        assertEquals("سلام subject", p.subject)
        assertEquals(listOf("application/smil", "image/jpeg", "text/plain"), p.parts.map { it.type })
        assertEquals("photo.jpg", p.parts[1].name)
        assertArrayEquals(photo, p.parts[1].data)
        assertEquals("hello 👋", String(p.parts[2].data, Pdu.charsetOf(p.parts[2].charset)))
    }

    @Test
    fun readsNotificationInd() {
        // m-notification-ind as a carrier sends it: type, tid, version, from (address-present), class, size, expiry (relative), location.
        val bytes = byteArrayOf(0x8C.toByte(), 0x82.toByte(), 0x98.toByte()) + "tx1".toByteArray() + byteArrayOf(0, 0x8D.toByte(), 0x92.toByte(),
            0x89.toByte(), 21, 0x80.toByte()) + "+15550001/TYPE=PLMN".toByteArray() + byteArrayOf(0) +
            byteArrayOf(0x8A.toByte(), 0x80.toByte(), 0x8E.toByte(), 2, 0x30, 0x39, 0x88.toByte(), 5, 0x81.toByte(), 3, 0x01, 0x51, 0x80.toByte(), 0x83.toByte()) +
            "http://mmsc/x".toByteArray() + byteArrayOf(0)
        val p = Pdu.parse(bytes)
        assertEquals(Pdu.NOTIFICATION_IND, p.type)
        assertEquals("tx1", p.transactionId)
        assertEquals("+15550001", p.from)
        assertEquals(12345L, p.size)
        assertEquals("http://mmsc/x", p.contentLocation)
    }

    @Test
    fun notifyRespIsWellFormed() {
        val p = Pdu.parse(Pdu.notifyResp("abc", true))
        assertEquals(Pdu.NOTIFYRESP_IND, p.type)
        assertEquals("abc", p.transactionId)
        assertEquals(0x81, p.status)
    }
}
