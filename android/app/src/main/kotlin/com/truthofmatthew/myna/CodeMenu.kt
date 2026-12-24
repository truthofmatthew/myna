package com.truthofmatthew.myna

import android.accessibilityservice.AccessibilityService
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Codes like *10*327# that answer with a menu. Android gives apps no way to read or answer those: its USSD API reports a
 * menu as failed, without the text. Only the phone app's own pop-up has it, so this accessibility service reads that
 * pop-up and presses its buttons. It only hears from com.android.phone (res/xml/code_menu.xml), and only looks while a
 * code dialed from the Mac is running.
 */
class CodeMenu : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
    private val look = Runnable(::read)
    private var last: Pair<String, Boolean>? = null

    override fun onServiceConnected() { instance = this }
    override fun onDestroy() { instance = null; super.onDestroy() }
    override fun onInterrupt() = Unit

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (onPopup == null) return
        handler.removeCallbacks(look)
        handler.postDelayed(look, 200) // the pop-up fills in over a few events
    }

    private fun popup(): AccessibilityNodeInfo? = windows.firstNotNullOfOrNull { w -> w.root?.takeIf { it.packageName == PHONE } }
    private fun AccessibilityNodeInfo.find(vararg ids: String) = ids.firstNotNullOfOrNull { findAccessibilityNodeInfosByViewId(it).firstOrNull() }

    private fun read() {
        val listener = onPopup ?: return
        val root = popup()
        val text = root?.find("$PHONE:id/message", "android:id/message")?.text?.toString()?.trim()
        // No pop-up, or the "code running" spinner, which has no button to press.
        if (text.isNullOrEmpty() || root.find("android:id/button1") == null) { last = null; return }
        val now = text to (root.find("$PHONE:id/input_field") != null)
        if (now == last) return
        last = now
        listener(now.first, now.second)
    }

    companion object {
        private const val PHONE = "com.android.phone"
        @Volatile private var instance: CodeMenu? = null
        /** On in Android's Accessibility settings. */
        val on get() = instance != null

        /** Gets each pop-up's text and whether it waits for an answer. Set only while a code from the Mac runs. */
        @Volatile var onPopup: ((String, Boolean) -> Unit)? = null
            set(value) { field = value; instance?.let { s -> s.handler.post { s.last = null } } }

        fun answer(text: String): Boolean {
            val service = instance ?: return false
            val root = service.popup() ?: return false
            val input = root.find("$PHONE:id/input_field") ?: return false
            // A wrong answer can bring the same menu back: once this one has closed, count that as new.
            service.handler.postDelayed({ service.last = null }, 500)
            return input.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            }) && root.find("android:id/button1")?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        }

        /** Presses Cancel on a menu, or OK on the last message. */
        fun close() {
            val root = instance?.popup() ?: return
            (root.find("android:id/button2") ?: root.find("android:id/button1"))?.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }

        private fun AccessibilityNodeInfo.find(vararg ids: String) = ids.firstNotNullOfOrNull { findAccessibilityNodeInfosByViewId(it).firstOrNull() }
    }
}
