package com.truthofmatthew.myna.sms

import org.junit.Assert.assertEquals
import org.junit.Test

class WordsTest {
    @Test
    fun findsEverySpelling() {
        listOf("تامین" to "سازمان تأمین اجتماعی", "تامین" to "تامين اجتماعي", "تأمین اجتماعی" to "تامین\nاجتماعی", "الوپیک" to "کد الو پیک شما", "الوپیک" to "الو\u200cپیک",
            "۱۲۳۴" to "code 1234", "1234" to "کد ۱۲۳۴", "myna" to "Myna-test").forEach { (q, t) -> assertEquals("$q in $t", true, Words.has(t, q)) }
        listOf("نان" to "من انجام", "الوپیک" to "اسنپ", "تامین" to "تمام").forEach { (q, t) -> assertEquals("$q in $t", false, Words.has(t, q)) }
    }

    @Test
    fun saysWhereTheWordIs() {
        assertEquals(7, Words.at("سازمان تأمین اجتماعی", "تامین"))
        assertEquals(3, Words.at("کد الو پیک", "الوپیک"))
        assertEquals(-1, Words.at("اسنپ", "الوپیک"))
    }

    @Test
    fun sqlLooksForTheSame() {
        assertEquals("*ت[اأإآٱ]م[یيىئ]ن*", Words.sql("body", "تأمین").second)
        assertEquals("*[1۱١][*]*", Words.sql("body", "1*").second)
    }
}
