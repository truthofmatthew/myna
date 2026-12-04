package com.truthofmatthew.myna.sms

/**
 * Which category a conversation falls into. A category may carry a rule (saved contacts, banks, everything else);
 * a sender you file by hand stays where you put it, whatever the rules say.
 */
object Kinds {
    const val CONTACTS = "contacts"; const val BANKS = "banks"; const val OTHER = "other"

    private val bankName = Regex("bank|بانک|^b\\.|mellat|melli|saderat|tejarat|sepah|pasargad|saman|parsian|resalat|ayandeh|keshavarzi|maskan|refah|" +
        "eghtesad|karafarin|tosee|qmehr|mehriran|sarmayeh|khavarmianeh|gardeshgari|postbank|blubank|blu bank", RegexOption.IGNORE_CASE)
    private val bankText = Regex("(مانده|موجودی|برداشت|واریز|balance|withdrawal|deposit)\\s*[:：]?\\s*[-+]?[\\d,٬۰-۹]{3,}", RegexOption.IGNORE_CASE)

    fun isBank(address: String, snippet: String) = bankName.containsMatchIn(address) || bankText.containsMatchIn(snippet)

    /** One key per sender, so every thread with the same person or bank shares a category. */
    fun key(addresses: List<String>): String = addresses.map { a ->
        val digits = a.filter(Char::isDigit)
        if (digits.length >= 7) digits.takeLast(9) else a.trim().lowercase()
    }.sorted().joinToString(",")

    /** Your choice first, then the first rule that matches in your order, then the catch-all. */
    fun resolve(categories: List<Category>, manual: Long?, contact: Boolean, address: String, snippet: String): Long? {
        if (manual != null && categories.any { it.id == manual }) return manual
        return categories.firstOrNull { it.rule == CONTACTS && contact || it.rule == BANKS && isBank(address, snippet) }?.id
            ?: categories.firstOrNull { it.rule == OTHER }?.id
    }
}
