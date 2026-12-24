package com.truthofmatthew.myna

import org.junit.Assert.assertEquals
import org.junit.Test

class CodeTest {
    @Test
    fun codesAreNotNumbersToCall() {
        listOf("*10*327#", "*10#", "#31#", "*#06#").forEach { assertEquals(it, true, isCode(it)) }
        listOf("+989121234567", "09121234567", "*10", "123#", "#", "").forEach { assertEquals(it, false, isCode(it)) }
    }
}
