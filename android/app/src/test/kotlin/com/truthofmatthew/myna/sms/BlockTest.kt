package com.truthofmatthew.myna.sms

import org.junit.Assert.assertEquals
import org.junit.Test

class BlockTest {
    private fun finds(query: String, number: String = "+989121234567", name: String = number, snippet: String? = null) = Block.matches(query, number, name, snippet)

    @Test
    fun findsANumberHoweverItIsTyped() {
        listOf("", "0912", "09121234567", "0912 123", "+98912", "00989121234567", "912123", "4567", "۰۹۱۲", "٠٩١٢").forEach { assertEquals(it, true, finds(it)) }
        assertEquals(true, finds("+98912 123 4567", number = "09121234567"))
        listOf("0935", "04567", "+97").forEach { assertEquals(it, false, finds(it)) }
    }

    @Test
    fun blocksTheSameNumberAndNothingElse() {
        val list = Block.Listed(listOf("+989121234567", "+9810001234567", "90000465", "Bank 1", "*1#", "3000"))
        listOf("09121234567", "9121234567", "00989121234567", "+98 912 123 4567", "+9810001234567", "+9890000465", "BANK 1", "3000").forEach { assertEquals(it, true, it in list) }
        listOf("+9820001234567", "+989131234567", "1234567", "Promo 1", "13000", "", "بانک").forEach { assertEquals(it, false, it in list) }
    }

    @Test
    fun findsNamesAndWords() {
        assertEquals(true, finds("promo", name = "PromoClub"))
        assertEquals(true, finds("تخفیف", snippet = "تخفيف ويژه"))
        assertEquals("digits in a word aren't a number", false, finds("لغو11", number = "+981100"))
    }
}
