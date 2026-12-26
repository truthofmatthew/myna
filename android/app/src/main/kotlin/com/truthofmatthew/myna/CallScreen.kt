package com.truthofmatthew.myna

import android.telecom.Call
import android.telecom.CallScreeningService
import com.truthofmatthew.myna.sms.Block

/** Rejects calls from blocked numbers while Myna keeps the block list (see [Block]). They stay in the call log. */
class CallScreen : CallScreeningService() {
    override fun onScreenCall(details: Call.Details) {
        val number = details.handle?.schemeSpecificPart.orEmpty()
        val blocked = details.callDirection == Call.Details.DIRECTION_INCOMING && number.isNotEmpty() && Block.isBlocked(this, number)
        respondToCall(details, CallResponse.Builder().setDisallowCall(blocked).setRejectCall(blocked).setSkipNotification(blocked).build())
    }
}
