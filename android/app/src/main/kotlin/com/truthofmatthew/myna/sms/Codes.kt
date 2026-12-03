package com.truthofmatthew.myna.sms

import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast

/** One-time codes in texts ("Your code is 482910", "کد تایید: ۴۸۲۹۱۰"), for a one-tap "Copy code". */
object Codes {
    private val keyword = Regex("(code|otp|pin|password|passcode|verification|verify|کد|رمز|پین|تایید|تأیید)", RegexOption.IGNORE_CASE)
    // A run of 4-8 digits that isn't part of a date, time, decimal or longer number. A sentence-ending period is fine.
    private val digits = Regex("(?<![\\d/:,-])(?<!\\d\\.)\\d{4,8}(?![\\d/:,-])(?!\\.\\d)")

    /** The code in [body], or null when the text doesn't look like a code message. */
    fun find(body: String): String? {
        val latin = body.map { c -> if (c in '۰'..'۹') '0' + (c - '۰') else if (c in '٠'..'٩') '0' + (c - '٠') else c }.joinToString("")
        if (!keyword.containsMatchIn(latin)) return null
        return digits.find(latin)?.value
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
