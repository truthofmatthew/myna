package com.truthofmatthew.myna.sms

import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast

/** One-time codes in texts ("Your code is 482910", "کد تایید: ۴۸۲۹۱۰"), for a one-tap "Copy code". */
object Codes {
    // Whole words only: "رمز" inside "کارمزد" (a fee) isn't a code.
    private val keyword = Regex("(?<!\\p{L})(code|otp|pin|password|passcode|verification|verify|کد|رمز|پین|تایید|تأیید)(?!\\p{L})", RegexOption.IGNORE_CASE)
    // A run of 4-12 digits that isn't part of a date, time, decimal or longer number. A sentence-ending period is fine.
    // Banks send 11-digit "reply with this number to confirm" codes, hence 12.
    private val digits = Regex("(?<![\\d/:,*-])(?<!\\d\\.)\\d{4,12}(?![\\d/:,*-])(?!\\.\\d)")
    // "کد ملی" (national ID), postal codes and mobile numbers sit next to the same words but aren't codes.
    private val notCode = Regex("(کد\\s*ملی|کد\\s*پستی|national\\s*code|postal\\s*code)", RegexOption.IGNORE_CASE)
    private val mobile = Regex("^(09|989|98 9)\\d{9}$")
    private val money = Regex("^\\s*(ریال|ريال|تومان|rial|toman|irr)", RegexOption.IGNORE_CASE)

    /** The code in [body], or null when the text doesn't look like a code message. */
    fun find(body: String): String? = all(body).firstOrNull()

    /** Every distinct code in [body], in order; some texts carry two (a login code and a backup code, say). */
    fun all(body: String): List<String> {
        val latin = body.map { c -> if (c in '۰'..'۹') '0' + (c - '۰') else if (c in '٠'..'٩') '0' + (c - '٠') else c }.joinToString("")
            .replace(notCode) { " ".repeat(it.value.length) }
        // A code sits right next to its keyword ("کد تأیید: 353660", "482910 is your code"); other numbers in the
        // same text are amounts, branch or account numbers.
        return digits.findAll(latin).filter { m ->
            // The keyword sits on the same line, up to 40 characters before ("کد تایید ورود به باروک: 181171") or 20 after.
            val before = latin.substring(maxOf(0, m.range.first - 40), m.range.first).substringAfterLast('\n')
            val after = latin.substring(m.range.last + 1, minOf(latin.length, m.range.last + 21)).substringBefore('\n')
            !money.containsMatchIn(after) && !mobile.matches(m.value) && (keyword.containsMatchIn(before) || keyword.containsMatchIn(after))
        }.map { it.value }.distinct().toList()
    }

    fun copy(context: Context, code: String) {
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Code", code))
        // Android 13+ shows its own "Copied" confirmation.
        if (android.os.Build.VERSION.SDK_INT < 33) Toast.makeText(context, "Copied $code", Toast.LENGTH_SHORT).show()
    }

    /** The notification's "Copy code" button. */
    class Copy : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            intent.getStringExtra("code")?.let { copy(context, it) }
        }
    }
}
