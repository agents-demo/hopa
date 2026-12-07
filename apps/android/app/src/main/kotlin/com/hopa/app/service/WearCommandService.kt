package com.hopa.app.service

import android.content.Intent
import android.net.Uri
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import com.hopa.app.HopaApplication
import com.hopa.app.MainActivity

/**
 * Commands from the watch. The watch never approves anything: it can stop a
 * run or bring the phone to the front, and the payment gate keeps its rule.
 */
class WearCommandService : WearableListenerService() {
    override fun onMessageReceived(event: MessageEvent) {
        if (event.path != PATH_COMMAND) return
        val container = (application as HopaApplication).container
        when (String(event.data)) {
            "stop" -> container.runGate.cancel()
            "ask" -> open(Uri.parse("hopa://voice"))
            "open" -> open(null)
        }
    }

    private fun open(uri: Uri?) {
        val intent = Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (uri != null) {
                action = Intent.ACTION_VIEW
                data = uri
            }
        }
        startActivity(intent)
    }

    private companion object {
        const val PATH_COMMAND = "/hopa/command"
    }
}
