package com.hopa.app.service

import android.content.Intent
import android.net.Uri
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import com.hopa.app.HopaApplication
import com.hopa.app.MainActivity
import com.hopa.app.di.AppContainer

/**
 * Commands from the watch. The watch never approves anything: it can stop a
 * run, dictate a turn or bring the phone to the front, and the payment gate
 * keeps its rule.
 */
class WearCommandService : WearableListenerService() {
    override fun onMessageReceived(event: MessageEvent) {
        if (event.path != COMMAND_PATH) return
        val container = (application as HopaApplication).container
        val command = String(event.data)
        when {
            command == "stop" -> container.runGate.cancel()
            command == "ask" -> open(Uri.parse("hopa://voice"))
            command == "open" -> open(null)
            // The watch just opened: tell it where the run is now.
            command == "status" -> WatchStatus.sendTo(this, event.sourceNodeId)
            command.startsWith("say|") -> say(container, command.removePrefix("say|"))
            // The watch takes one heart-rate reading after a question.
            command.startsWith("beat|") -> WatchVitals.beat(
                command.removePrefix("beat|").toIntOrNull() ?: 0,
            )
        }
    }

    /**
     * Words spoken on the wrist become a turn, not a draft: the person is not
     * holding the phone to press send.
     */
    private fun say(container: AppContainer, text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        container.pendingSays.trySend(clean)
        open(null)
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
        const val COMMAND_PATH = "/hopa/command"
    }
}
