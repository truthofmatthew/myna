package com.truthofmatthew.myna.sms

/** The fixed categories on the conversation list: Contacts, Banks, Other. */
object Kinds {
    const val CONTACT = 0
    const val BANK = 1
    const val OTHER = 2

    // Bank sender names, Latin or Persian: "BankMellat", "B.Pasargad", "B.QMEHRIRAN", "IZBANK", "بانک ملت".
    private val bankName = Regex(
        "bank|بانک|^b\\.|mellat|melli|saderat|tejarat|sepah|pasargad|saman|parsian|resalat|ayandeh|keshavarzi|maskan|refah|" +
            "eghtesad|karafarin|tosee|qmehr|mehriran|sarmayeh|khavarmianeh|gardeshgari|postbank|blubank|blu bank",
        RegexOption.IGNORE_CASE)

    // What a bank alert reads like, whoever sends it: a balance, or money in or out with an amount.
    private val bankText = Regex("(مانده|موجودی|برداشت|واریز|balance|withdrawal|deposit)\\s*[:：]?\\s*[-+]?[\\d,٬۰-۹]{3,}", RegexOption.IGNORE_CASE)

    /** [contact] is true when a sender is saved in the phone's contacts; [snippet] is the newest text. */
    fun of(address: String, contact: Boolean, snippet: String): Int = when {
        contact -> CONTACT
        bankName.containsMatchIn(address) || bankText.containsMatchIn(snippet) -> BANK
        else -> OTHER
    }
}
