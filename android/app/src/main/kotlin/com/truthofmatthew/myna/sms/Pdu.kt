package com.truthofmatthew.myna.sms

import java.io.ByteArrayOutputStream
import java.nio.charset.Charset

/**
 * MMS messages on the wire (OMA MMS Encapsulation 1.2, WAP-230 WSP encoding). Android's own encoder is hidden
 * from apps, so this writes m-send-req and m-notifyresp-ind and reads m-notification-ind and m-retrieve-conf.
 * Pure Kotlin so it runs in unit tests.
 */
object Pdu {
    const val SEND_REQ = 0x80
    const val SEND_CONF = 0x81
    const val NOTIFICATION_IND = 0x82
    const val NOTIFYRESP_IND = 0x83
    const val RETRIEVE_CONF = 0x84
    const val DELIVERY_IND = 0x86

    private const val BCC = 0x81; private const val CC = 0x82; private const val CONTENT_LOCATION = 0x83; private const val CONTENT_TYPE = 0x84
    private const val DATE = 0x85; private const val DELIVERY_REPORT = 0x86; private const val EXPIRY = 0x88; private const val FROM = 0x89
    private const val MESSAGE_CLASS = 0x8A; private const val MESSAGE_ID = 0x8B; private const val MESSAGE_TYPE = 0x8C; private const val VERSION = 0x8D
    private const val MESSAGE_SIZE = 0x8E; private const val READ_REPORT = 0x90; private const val RESPONSE_STATUS = 0x92
    private const val STATUS = 0x95; private const val SUBJECT = 0x96; private const val TO = 0x97; private const val TRANSACTION_ID = 0x98

    class Attachment(val type: String, val name: String, val data: ByteArray, val charset: Int = 0)

    class Parsed(
        val type: Int,
        val transactionId: String?,
        val from: String?,
        val to: List<String>,
        val cc: List<String>,
        val subject: String?,
        val contentLocation: String?,
        val size: Long,
        val expiry: Long,
        val date: Long,
        val status: Int,
        val messageId: String?,
        val parts: List<Attachment>,
    )

    fun sendReq(to: List<String>, subject: String?, parts: List<Attachment>, deliveryReport: Boolean): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(MESSAGE_TYPE); out.write(SEND_REQ)
        out.write(TRANSACTION_ID); text(out, "T" + java.lang.Long.toHexString(System.currentTimeMillis()))
        out.write(VERSION); out.write(0x92) // 1.2
        out.write(FROM); out.write(1); out.write(0x81) // insert-address-token: the carrier fills in our number
        to.forEach { out.write(TO); encodedString(out, address(it)) }
        if (!subject.isNullOrBlank()) { out.write(SUBJECT); encodedString(out, subject) }
        out.write(MESSAGE_CLASS); out.write(0x80) // personal
        out.write(DELIVERY_REPORT); out.write(if (deliveryReport) 0x80 else 0x81)
        out.write(READ_REPORT); out.write(0x81)
        out.write(CONTENT_TYPE)
        // multipart/related, start=<smil>, type=application/smil
        val ct = ByteArrayOutputStream().apply { write(0xB3); write(0x8A); text(this, "<smil>"); write(0x89); text(this, "application/smil") }.toByteArray()
        valueLength(out, ct.size); out.write(ct)
        val all = listOf(Attachment("application/smil", "smil.xml", smil(parts).toByteArray())) + parts
        uintvar(out, all.size.toLong())
        all.forEachIndexed { i, p ->
            val headers = ByteArrayOutputStream()
            val type = ByteArrayOutputStream().apply {
                text(this, p.type)
                if (p.type.startsWith("text/") || p.type == "application/smil") { write(0x81); write(0xEA) } // charset utf-8
                write(0x85); text(this, p.name)
            }.toByteArray()
            valueLength(headers, type.size); headers.write(type)
            headers.write(0xC0); headers.write('"'.code); headers.write("<${if (i == 0) "smil" else p.name}>".toByteArray()); headers.write(0) // Content-ID
            headers.write(0x8E); text(headers, p.name) // Content-Location
            uintvar(out, headers.size().toLong()); uintvar(out, p.data.size.toLong())
            out.write(headers.toByteArray()); out.write(p.data)
        }
        return out.toByteArray()
    }

    /** Tells the carrier a notified message was fetched (status retrieved) or deferred. */
    fun notifyResp(transactionId: String, retrieved: Boolean): ByteArray = ByteArrayOutputStream().apply {
        write(MESSAGE_TYPE); write(NOTIFYRESP_IND)
        write(TRANSACTION_ID); text(this, transactionId)
        write(VERSION); write(0x92)
        write(STATUS); write(if (retrieved) 0x81 else 0x83)
    }.toByteArray()

    private fun smil(parts: List<Attachment>): String {
        val body = parts.joinToString("") { p ->
            val tag = when {
                p.type.startsWith("image/") -> "img"; p.type.startsWith("video/") -> "video"; p.type.startsWith("audio/") -> "audio"
                p.type.startsWith("text/") -> "text"; else -> "ref"
            }
            "<par dur=\"5000ms\"><$tag src=\"${p.name}\" region=\"${if (tag == "text") "Text" else "Image"}\"/></par>"
        }
        return "<smil><head><layout><root-layout/><region id=\"Image\" fit=\"meet\" top=\"0\" left=\"0\" height=\"80%\" width=\"100%\"/>" +
            "<region id=\"Text\" top=\"80%\" left=\"0\" height=\"20%\" width=\"100%\"/></layout></head><body>$body</body></smil>"
    }

    private fun address(a: String) = if (a.contains('@')) a else a.filter { it.isDigit() || it == '+' } + "/TYPE=PLMN"

    fun parse(bytes: ByteArray): Parsed {
        val r = Reader(bytes)
        var type = 0; var tid: String? = null; var from: String? = null; var subject: String? = null; var location: String? = null
        var size = 0L; var expiry = 0L; var date = 0L; var status = 0; var messageId: String? = null
        val to = ArrayList<String>(); val cc = ArrayList<String>()
        var parts: List<Attachment> = emptyList()
        while (r.more()) {
            val field = r.byte()
            when (field) {
                MESSAGE_TYPE -> type = r.byte()
                TRANSACTION_ID -> tid = r.text()
                MESSAGE_ID -> messageId = r.text()
                FROM -> { val len = r.valueLength(); val end = r.pos + len; if (r.byte() == 0x80) from = r.encodedString(); r.pos = end }
                TO -> to += r.encodedString()
                CC -> cc += r.encodedString()
                BCC -> r.encodedString()
                SUBJECT -> subject = r.encodedString()
                CONTENT_LOCATION -> location = r.text()
                MESSAGE_SIZE -> size = r.longInteger()
                DATE -> date = r.longInteger()
                STATUS, RESPONSE_STATUS -> status = r.byte()
                EXPIRY -> { val len = r.valueLength(); val end = r.pos + len; val token = r.byte(); val v = r.longInteger(); expiry = if (token == 0x80) v else date + v; r.pos = end }
                CONTENT_TYPE -> { r.contentType(); parts = if (r.more()) r.multipart() else emptyList(); break }
                else -> { if (field < 0x80) { r.pos--; r.text() }; r.skipValue() }
            }
        }
        return Parsed(type, tid, from?.substringBefore("/TYPE"), to.map { it.substringBefore("/TYPE") }, cc.map { it.substringBefore("/TYPE") },
            subject, location, size, expiry, date, status, messageId, parts)
    }

    private class Reader(val b: ByteArray) {
        var pos = 0
        fun more() = pos < b.size
        fun byte() = b[pos++].toInt() and 0xFF
        fun peek() = b[pos].toInt() and 0xFF

        fun uintvar(): Long {
            var v = 0L
            while (true) { val x = byte(); v = (v shl 7) or (x and 0x7F).toLong(); if (x and 0x80 == 0) return v }
        }

        fun valueLength(): Int { val x = byte(); return if (x < 31) x else uintvar().toInt() }

        fun text(): String {
            if (peek() == 0x7F || peek() == 0x22) pos++
            val start = pos
            while (pos < b.size && b[pos].toInt() != 0) pos++
            return String(b, start, pos++ - start, Charsets.UTF_8)
        }

        fun longInteger(): Long {
            val x = peek()
            if (x >= 0x80) { pos++; return (x and 0x7F).toLong() }
            val n = byte(); var v = 0L
            repeat(n) { v = (v shl 8) or byte().toLong() }
            return v
        }

        fun encodedString(): String {
            if (peek() >= 32) return text()
            val len = valueLength(); val end = pos + len
            val charset = longInteger().toInt()
            if (peek() == 0x7F) pos++
            var stop = pos; while (stop < end && b[stop].toInt() != 0) stop++
            val s = String(b, pos, stop - pos, charsetOf(charset))
            pos = end
            return s
        }

        fun skipValue() {
            val x = peek()
            when {
                x < 31 -> pos += 1 + x
                x == 31 -> { pos++; pos += uintvar().toInt() }
                x < 128 -> text()
                else -> pos++
            }
        }

        /** Content-Type value: returns (media type, name, charset). */
        fun contentType(): Triple<String, String?, Int> {
            val x = peek()
            if (x >= 0x80) { pos++; return Triple(WELL_KNOWN[x and 0x7F] ?: "application/octet-stream", null, 0) }
            if (x >= 32) return Triple(text(), null, 0)
            val len = valueLength(); val end = pos + len
            val media = if (peek() >= 0x80) WELL_KNOWN[byte() and 0x7F] ?: "application/octet-stream" else if (peek() < 32) { pos += byte(); "application/octet-stream" } else text()
            var name: String? = null; var charset = 0
            while (pos < end) {
                when (val p = byte()) {
                    0x81 -> charset = longInteger().toInt()
                    0x85, 0x86, 0x97, 0x98 -> name = text()
                    0x83 -> longInteger()
                    0x89, 0x8A, 0x99 -> text()
                    else -> if (p < 0x80) { pos--; text(); skipValue() } else skipValue()
                }
            }
            pos = end
            return Triple(media, name, charset)
        }

        fun multipart(): List<Attachment> {
            val count = uintvar().toInt()
            val out = ArrayList<Attachment>()
            repeat(count) {
                val headersLen = uintvar().toInt(); val dataLen = uintvar().toInt()
                val headersEnd = pos + headersLen
                val (type, name, charset) = contentType()
                var location: String? = null
                while (pos < headersEnd) {
                    when (val h = byte()) {
                        0x8E -> location = text()
                        0xC0 -> text()
                        else -> if (h < 0x80) { pos--; text(); text() } else skipValue()
                    }
                }
                pos = headersEnd
                out += Attachment(type, name ?: location ?: "part$it", b.copyOfRange(pos, pos + dataLen), charset)
                pos += dataLen
            }
            return out
        }
    }

    fun charsetOf(mib: Int): Charset = when (mib) {
        3 -> Charsets.US_ASCII; 4 -> Charsets.ISO_8859_1; 1000 -> Charsets.UTF_16BE; 1015 -> Charsets.UTF_16; 0, 106 -> Charsets.UTF_8
        else -> runCatching { Charset.forName(mibNames[mib] ?: "UTF-8") }.getOrDefault(Charsets.UTF_8)
    }
    private val mibNames = mapOf(17 to "Shift_JIS", 2026 to "Big5", 113 to "GBK", 2084 to "KOI8-R", 2252 to "windows-1252", 2256 to "windows-1256")

    private val WELL_KNOWN = mapOf(
        0x00 to "*/*", 0x01 to "text/*", 0x02 to "text/html", 0x03 to "text/plain", 0x06 to "text/x-vCalendar", 0x07 to "text/x-vCard",
        0x1C to "image/*", 0x1D to "image/gif", 0x1E to "image/jpeg", 0x1F to "image/tiff", 0x20 to "image/png", 0x21 to "image/vnd.wap.wbmp",
        0x22 to "application/vnd.wap.multipart.*", 0x23 to "application/vnd.wap.multipart.mixed", 0x26 to "application/vnd.wap.multipart.alternative",
        0x27 to "application/xml", 0x28 to "text/xml", 0x33 to "application/vnd.wap.multipart.related",
    )

    private fun text(out: ByteArrayOutputStream, s: String) {
        val bytes = s.toByteArray(Charsets.UTF_8)
        if (bytes.isNotEmpty() && bytes[0].toInt() and 0x80 != 0) out.write(0x7F)
        out.write(bytes); out.write(0)
    }

    private fun encodedString(out: ByteArrayOutputStream, s: String) {
        if (s.all { it.code in 32..126 }) return text(out, s)
        val body = ByteArrayOutputStream().apply { write(0xEA); text(this, s) }.toByteArray()
        valueLength(out, body.size); out.write(body)
    }

    private fun valueLength(out: ByteArrayOutputStream, n: Int) { if (n < 31) out.write(n) else { out.write(31); uintvar(out, n.toLong()) } }

    private fun uintvar(out: ByteArrayOutputStream, v: Long) {
        val groups = ArrayList<Int>()
        var x = v
        do { groups += (x and 0x7F).toInt(); x = x shr 7 } while (x > 0)
        for (i in groups.indices.reversed()) out.write(groups[i] or if (i > 0) 0x80 else 0)
    }
}
