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
    fun findsEveryCode() {
        assertEquals(listOf("482910", "7731"), Codes.all("Login code 482910. Backup PIN: 7731. Code 482910 expires soon."))
        assertEquals(listOf("65585"), Codes.all("code: 65585\n@basalam.com #65585"))
    }

    @Test
    fun ignoresOtherNumbers() {
        assertNull(Codes.find("Your order 482910 has shipped"))
        assertNull(Codes.find("Meeting on 1405/6/25 at 10:21, code word is banana"))
        // Amounts and branch numbers next to a code aren't codes.
        assertEquals(listOf("333120"), Codes.all("خريد | اسنپ | 2,550,000 ريال | رمز 333120 | اعتبار 12:17:20"))
        assertEquals(emptyList<String>(), Codes.all("کد ملی شما ثبت شد. بدهی 17788226 ریال است. شعبه 30205"))
    }
}
