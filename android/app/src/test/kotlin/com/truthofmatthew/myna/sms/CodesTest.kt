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
    fun findsBankReplyCodes() {
        val text = "مشتری گرامی به کد ملی 4324293031 ،\n مهر شعبه 30205 مورخ 1405/09/12 14:49 درحال ثبت درخواست تسهیلات " +
            "به نام شما می باشد.لطفا درصورت تایید عدد (33727967711) و درصورت عدم تایید عدد (33727967712) را فقط با استفاده از همین سیم کارت به سر شماره 982000411 ارسال نمایید."
        assertEquals(listOf("33727967711", "33727967712"), Codes.all(text))
    }

    @Test
    fun findsCodesFurtherFromTheKeyword() {
        assertEquals("181171", Codes.find("کد تایید ورود به باروک: 181171"))
    }

    @Test
    fun ignoresOtherNumbers() {
        assertNull(Codes.find("مانده: 28,773,834 | کارمزد پیامک اسفند ماه 1404"))
        assertNull(Codes.find("کد ملی 4324293031 ثبت شد"))
        assertNull(Codes.find("کد تخفیف برای شماره 09123456789 فعال شد"))
        assertNull(Codes.find("Your order 482910 has shipped"))
        assertNull(Codes.find("Meeting on 1405/6/25 at 10:21, code word is banana"))
        // Amounts and branch numbers next to a code aren't codes.
        assertEquals(listOf("333120"), Codes.all("خريد | اسنپ | 2,550,000 ريال | رمز 333120 | اعتبار 12:17:20"))
        assertEquals(emptyList<String>(), Codes.all("کد ملی شما ثبت شد. بدهی 17788226 ریال است. شعبه 30205"))
    }
}
