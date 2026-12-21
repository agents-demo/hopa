package com.hopa.app.overlay

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import com.hopa.app.MainActivity
import com.hopa.app.di.AppContainer
import com.hopa.app.permission.MicrophonePermissionActivity
import com.hopa.contracts.chat.ChatMessage
import com.hopa.contracts.chat.Conversation
import com.hopa.embed.overlay.AgentRoute
import com.hopa.embed.overlay.FloatingEntryPorts
import com.hopa.embed.overlay.FloatingStatus
import com.hopa.embed.overlay.HostAnswerPort
import com.hopa.embed.overlay.RunEngine
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

/**
 * HOPA's host side of the floating entry facade: its chat navigation, speech,
 * microphone permission and the append of finished runs into HOPA's chats.
 */
class HopaFloatingPorts(
    private val container: AppContainer,
    private val onHiddenChanged: (Boolean) -> Unit = {},
) : FloatingEntryPorts {
    private val drainMutex = Mutex()
    private val drainScheduled = AtomicBoolean(false)

    override fun openChat(runId: String): Boolean {
        val context = container.context
        container.selectedConversation.value = runId
        container.openChatRequest.value = runId
        container.appScope.launch {
            runCatching { container.settings.update { it.copy(selectedConversation = runId) } }
        }
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_REORDER_TO_FRONT,
            )
        return runCatching { context.startActivity(intent) }.isSuccess
    }

    override fun agentRoute(): AgentRoute = AgentRoute.PHONE

    override val hostAnswer: HostAnswerPort? = null

    override fun speak(text: String): Boolean {
        if (text.isBlank()) return false
        container.appScope.launch { runCatching { container.speak(text) } }
        return true
    }

    override fun requestMicrophone(done: (granted: Boolean) -> Unit) {
        val context = container.context
        if (
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            done(true)
            return
        }
        MicrophonePermissionActivity.pending = done
        val intent = Intent(context, MicrophonePermissionActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        val started = runCatching { context.startActivity(intent) }.isSuccess
        if (!started) {
            MicrophonePermissionActivity.pending = null
            done(false)
        }
    }

    override fun onStateChanged(status: FloatingStatus) {
        onHiddenChanged(!status.enabled)
        if (!status.running) scheduleDrain()
    }

    private fun scheduleDrain() {
        if (!drainScheduled.compareAndSet(false, true)) return
        container.appScope.launch {
            try {
                appendPendingRuns()
            } finally {
                drainScheduled.set(false)
            }
        }
    }

    private suspend fun appendPendingRuns() {
        if (!drainMutex.tryLock()) return
        try {
            val entry = container.floatingEntry
            val pending = entry.pendingRuns().filter { it.engine == RunEngine.PHONE }
            if (pending.isEmpty()) return
            val appended = mutableListOf<String>()
            for (summary in pending) {
                val run = entry.readRun(summary.runId) ?: continue
                val messages = run.messages.mapIndexed { index, message ->
                    ChatMessage(
                        id = "fm-${summary.runId}-$index",
                        role = if (message.fromUser) "user" else "assistant",
                        text = message.text,
                        timestamp = message.at,
                    )
                }
                if (messages.isNotEmpty()) {
                    container.conversations.adopt(
                        Conversation(
                            id = summary.runId,
                            title = summary.goal.take(40).ifBlank { "New chat" },
                            messages = messages,
                            updatedAt = messages.last().timestamp,
                        ),
                    )
                }
                appended += summary.runId
            }
            if (appended.isNotEmpty()) entry.markAppended(appended)
        } finally {
            drainMutex.unlock()
        }
    }
}
