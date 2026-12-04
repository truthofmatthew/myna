package com.truthofmatthew.myna.sms

import org.junit.Assert.assertEquals
import org.junit.Test

class KindsTest {
    @Test
    fun banksByName() {
        listOf("BankMellat", "BankMelli", "ResalatBank", "TejaratBank", "B.Pasargad", "B.QMEHRIRAN", "IZBANK", "AyandehBank", "MaskanBank")
            .forEach { assertEquals(it, Kinds.BANK, Kinds.of(it, false, "")) }
    }

    @Test
    fun banksByText() {
        assertEquals(Kinds.BANK, Kinds.of("+9820004000", false, "300329802232 1,000,000,000- 1405/9/13-0:49 مانده:590,329,741"))
        assertEquals(Kinds.BANK, Kinds.of("9890001", false, "حساب: 0279 واریز: 280,000,000 ریال"))
    }

    @Test
    fun contactsAndOthers() {
        assertEquals(Kinds.CONTACT, Kinds.of("+989121234567", true, "مانده: 100,000"))
        listOf("DIGIKALA" to "کد تایید: 12613", "Irancell" to "بسته جونیور", "SnappPay" to "کاربر عزیز", "Google" to "G-561452 is your code")
            .forEach { (a, s) -> assertEquals(a, Kinds.OTHER, Kinds.of(a, false, s)) }
    }
}
