package com.truthofmatthew.myna

import android.telecom.Call
import android.telecom.CallAudioState
import android.telecom.DisconnectCause
import android.telecom.InCallService
import android.util.Log
import org.json.JSONObject

/**
 * A non-UI in-call service: on Android 17 only services in the call may change a cell call's audio route
 * or play keypad tones on it.
 * Telecom binds it during calls when Myna holds MANAGE_ONGOING_CALLS (the permission watch apps get).
 */
class InCall : InCallService() {
    override fun onCallAdded(call: Call) { active = this; Log.i(TAG, "in call") }
    override fun onCallRemoved(call: Call) {
        failed(call.details.disconnectCause)?.let { LinkService.sendToMac(JSONObject().put("t", "call.error").put("error", it)) }
        if (calls.isEmpty() && active === this) active = null
    }

    /** What to tell the Mac when a call didn't go through; null for a normal hang-up. */
    private fun failed(cause: DisconnectCause) = when (cause.code) {
        DisconnectCause.BUSY -> "The line is busy."
        DisconnectCause.ERROR, DisconnectCause.RESTRICTED -> "The call didn't go through: the network refused it."
        else -> null
    }

    /** Plays a keypad tone on the active call; false if there isn't one. */
    fun tone(digit: Char): Boolean {
        val call = calls.firstOrNull { it.details.state == Call.STATE_ACTIVE } ?: return false
        call.playDtmfTone(digit)
        android.os.Handler(mainLooper).postDelayed({ call.stopDtmfTone() }, 200)
        return true
    }

    @Suppress("DEPRECATION") // setAudioRoute: replaced by requestCallEndpointChange, which needs the endpoint list first
    fun speaker() = setAudioRoute(CallAudioState.ROUTE_SPEAKER)

    companion object {
        private const val TAG = "MynaInCall"
        @Volatile var active: InCall? = null
    }
}
