package com.truthofmatthew.myna.sms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KindsTest {
    private val contacts = Category(1, "Contacts", Kinds.CONTACTS)
    private val banks = Category(2, "Banks", Kinds.BANKS)
    private val other = Category(3, "Other", Kinds.OTHER)
    private val work = Category(4, "Work")
    private val all = listOf(contacts, banks, other, work)

    @Test
    fun banksByName() {
        listOf("BankMellat", "BankMelli", "ResalatBank", "TejaratBank", "B.Pasargad", "B.QMEHRIRAN", "IZBANK", "AyandehBank", "MaskanBank")
            .forEach { assertTrue(it, Kinds.isBank(it, "")) }
    }

    @Test
    fun banksByText() {
        assertTrue(Kinds.isBank("+9820004000", "300329802232 1,000,000,000- 1405/9/13-0:49 مانده:590,329,741"))
        assertTrue(Kinds.isBank("9890001", "حساب: 0279 واریز: 280,000,000 ریال"))
    }

    @Test
    fun rulesInOrder() {
        assertEquals(1L, Kinds.resolve(all, null, true, "+989121234567", "مانده: 100,000"))
        assertEquals(2L, Kinds.resolve(all, null, false, "BankMellat", ""))
        listOf("DIGIKALA" to "کد تایید: 12613", "Irancell" to "بسته جونیور", "SnappPay" to "کاربر عزیز", "Google" to "G-561452 is your code")
            .forEach { (a, s) -> assertEquals(a, 3L, Kinds.resolve(all, null, false, a, s)) }
        // Banks above Contacts: a saved bank goes to Banks.
        assertEquals(2L, Kinds.resolve(listOf(banks, contacts, other), null, true, "BankMellat", ""))
    }

    @Test
    fun yourChoiceWins() {
        assertEquals(4L, Kinds.resolve(all, 4, false, "BankMellat", ""))
        assertEquals(3L, Kinds.resolve(all, 3, true, "+989121234567", ""))
        // Filed under a category that was deleted: back to the rules.
        assertEquals(2L, Kinds.resolve(all, 99, false, "BankMellat", ""))
        // No catch-all: unmatched senders show only in All.
        assertEquals(null, Kinds.resolve(listOf(contacts, banks), null, false, "DIGIKALA", ""))
    }

    @Test
    fun oneKeyPerSender() {
        assertEquals(Kinds.key(listOf("+989121234567")), Kinds.key(listOf("09121234567")))
        assertEquals("bankmellat", Kinds.key(listOf("BankMellat ")))
        assertEquals(Kinds.key(listOf("09121234567", "09351112222")), Kinds.key(listOf("+989351112222", "+989121234567")))
    }
}
