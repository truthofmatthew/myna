package com.truthofmatthew.myna.sms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CodesTest {
    @Test
    fun findsCodes() {
        assertEquals("482910", Codes.find("Your verification code is 482910. Don't share it."))
        assertEquals("4829", Codes.find("کد تایید شما: ۴۸۲۹"))
        assertEquals("65585", Codes.find("code: 65585\n@basalam.com #65585"))
    }

    @Test
    fun ignoresOtherNumbers() {
        assertNull(Codes.find("Your order 482910 has shipped"))
        assertNull(Codes.find("Meeting on 1405/6/25 at 10:21, code word is banana"))
    }
}
