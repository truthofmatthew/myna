package com.truthofmatthew.myna

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class MuLawTest {
    @Test fun knownValues() {
        assertEquals(0xff.toByte(), MuLaw.encodeSample(0))
        assertEquals(0, MuLaw.decodeSample(0xff.toByte()))
        assertEquals(0x80.toByte(), MuLaw.encodeSample(32767))
        assertEquals(0x00.toByte(), MuLaw.encodeSample(-32768))
    }

    @Test fun roundTripStaysClose() {
        for (s in -32768..32767 step 7) {
            val back = MuLaw.decodeSample(MuLaw.encodeSample(s))
            // µ-law keeps about 4% of the value, plus a little near zero.
            assertTrue("$s -> $back", abs(back - s) <= maxOf(abs(s) / 16, 8) + 2)
        }
    }

    @Test fun bytesAreLittleEndian() {
        val pcm = byteArrayOf(0x00, 0x10, 0x00, -0x10) // 4096, -4096
        val back = MuLaw.decode(MuLaw.encode(pcm))
        assertEquals(4, back.size)
        assertTrue(abs(((back[0].toInt() and 0xff) or (back[1].toInt() shl 8)) - 4096) < 64)
        assertTrue(abs(((back[2].toInt() and 0xff) or (back[3].toInt() shl 8)) + 4096) < 64)
    }
}
