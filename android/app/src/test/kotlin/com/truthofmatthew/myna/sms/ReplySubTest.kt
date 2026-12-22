package com.truthofmatthew.myna.sms

import org.junit.Assert.assertEquals
import org.junit.Test

class ReplySubTest {
    private val sims = listOf(Sim(1, "Work", 0), Sim(2, "Home", 1))
    private fun got(sub: Int, date: Long) = Message(date, false, 1, "+989121234567", "", date, 1, true, sub)
    private fun sent(sub: Int, date: Long) = got(sub, date).copy(box = 2)

    @Test
    fun answersFromTheSimThatGotTheText() {
        assertEquals(2, replySub(listOf(got(1, 1), got(2, 2)), sims))
        // Even if you last wrote from the other SIM.
        assertEquals(2, replySub(listOf(got(2, 1), sent(1, 2)), sims))
        assertEquals(1, replySub(listOf(sent(1, 1)), sims))
    }

    @Test
    fun skipsSimsNoLongerInThePhone() {
        assertEquals(1, replySub(listOf(got(1, 1), got(7, 2)), sims))
        assertEquals(-1, replySub(listOf(got(7, 1)), sims))
        assertEquals(-1, replySub(emptyList(), sims))
        // The phone won't say which SIMs it has: trust the text.
        assertEquals(7, replySub(listOf(got(7, 1), got(-1, 2)), emptyList()))
    }
}
