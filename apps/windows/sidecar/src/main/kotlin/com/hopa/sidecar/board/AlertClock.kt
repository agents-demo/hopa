package com.hopa.sidecar.board

import com.hopa.board.model.BoardState
import com.hopa.board.reminders.AlertKind
import com.hopa.board.reminders.AlertRouting
import com.hopa.board.reminders.DueAlerts
import com.hopa.board.reminders.LocalSnooze
import com.hopa.board.reminders.PlannedAlert
import com.hopa.board.reminders.ReminderAsk
import com.hopa.board.reminders.ReminderSettings
import com.hopa.board.reminders.Tier
import com.hopa.board.time.BoardClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * One alert for the window to show as a toast tagged [key] (WD4). [title] and [body] are board
 * content for this device's own screen: never logged on either side.
 */
data class BoardAlert(
    val key: String,
    val title: String,
    val body: String,
    val itemId: String,
    val scope: String,
    val urgent: Boolean,
    /** What the toast offers: `confirm`, `claim`, `done`, `snooze` (C2: an answer is a board op). */
    val actions: List<String>,
)

/** Where alerts go: the window's toasts. */
interface AlertSink {
    fun show(alert: BoardAlert)

    fun cancel(key: String)
}

/**
 * The PC's reminders (D5, C2): every [periodMs] and after every board update, plan this member's
 * alerts from the board, show the new ones once, and withdraw by key the ones the board no longer
 * calls for (answered here or on another device). Quiet hours hold all but urgent alerts. Shown keys
 * and snoozes live in `board.json` beside the engine, so a restart neither repeats nor loses an
 * alert. Several alerts at once are separate toasts in one Windows group, so each still cancels by
 * its own key.
 */
class AlertClock(
    private val host: BoardHost,
    private val sink: AlertSink,
    private val settings: () -> ReminderSettings = { ReminderSettings() },
    private val periodMs: Long = DEFAULT_PERIOD_MS,
    private val log: (String) -> Unit = {},
) {
    private val wake = Channel<Unit>(Channel.CONFLATED)

    /** Ask for a tick now (after a board update). */
    fun poke() {
        wake.trySend(Unit)
    }

    fun run(scope: CoroutineScope): Job = scope.launch {
        while (isActive) {
            withTimeoutOrNull(periodMs) { wake.receive() }
            try {
                tick()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failed: Exception) {
                log("board alerts: tick failed (${failed.javaClass.simpleName})")
            }
        }
    }

    /** One pass. Returns the keys shown and withdrawn, for tests and the log. */
    suspend fun tick(): Pair<List<String>, List<String>> {
        val now = host.clock()
        val shown = mutableListOf<BoardAlert>()
        val cancelled = mutableListOf<String>()
        host.withBoard(save = true) { engine, local ->
            val view = engine.view
            val zone = view.group.timezone
            val due = engine.alerts(now, local.shownAlerts, settings(), local.snoozes)
            val routed = AlertRouting.route(due, local.quietHours, now, zone)
            var keys = local.shownAlerts
            for (alert in routed.send.flatMap { it.alerts }) {
                // A newer attempt of the same reminder replaces the older toast. The older key leaves
                // the shown set: DueAlerts counts everything before the newest shown attempt as covered.
                val replaced = keys.filter { it.substringBeforeLast(':') == alert.reminderKey }
                cancelled += replaced
                shown += render(alert, view)
                keys = keys - replaced.toSet() + alert.key
            }
            val plan = engine.plan(now - WITHDRAW_WINDOW_MS, now + 1, settings(), local.snoozes)
            val gone = DueAlerts.withdrawn(keys, plan)
            cancelled += gone
            keys = keys - gone
            // Old snoozes stop mattering once their reminder is gone.
            val live = plan.map { it.reminderKey }.toSet()
            local.snoozes = local.snoozes.filter { it.reminderKey in live }
            local.shownAlerts = keys
        } ?: return emptyList<String>() to emptyList()
        cancelled.distinct().forEach(sink::cancel)
        shown.forEach(sink::show)
        if (shown.isNotEmpty() || cancelled.isNotEmpty()) {
            log("board alerts: ${shown.size} shown, ${cancelled.distinct().size} withdrawn")
        }
        return shown.map { it.key } to cancelled.distinct()
    }

    /**
     * The answer pressed on a toast. `snooze` is device-local; `confirm`, `claim` and `done` are
     * board ops (C2), proposed like any change, so every device stops the reminder. Returns the
     * proposal's result, or null for an unknown key or action.
     */
    suspend fun answer(key: String, action: String): ProposeResult? {
        val reminderKey = key.substringBeforeLast(':')
        val itemId = reminderKey.substringBefore(':')
        if (action == SNOOZE) {
            host.withBoard(save = true) { engine, local ->
                val me = engine.snapshot().memberId
                local.snoozes = local.snoozes + LocalSnooze(me, reminderKey, BoardClock.iso(host.clock()))
            } ?: return null
            sink.cancel(key)
            return ProposeResult.Queued("")
        }
        if (action !in BOARD_ACTIONS) return null
        val target = host.withBoard { engine, _ ->
            com.hopa.board.model.Scope.entries.firstNotNullOfOrNull { scope ->
                engine.view.partition(scope)?.items?.firstOrNull { it.id == itemId }?.let { scope to it.version }
            }
        } ?: return null
        val (scope, version) = target
        val result = host.propose(
            scope,
            buildJsonObject {
                put("v", 1)
                put("kind", action)
                put("itemId", itemId)
                put("version", version)
            },
        )
        poke()
        return result
    }

    private fun render(alert: PlannedAlert, view: BoardState): BoardAlert {
        val item = view.partition(alert.scope)?.items?.firstOrNull { it.id == alert.itemId }
        val title = if (alert.sensitive || item == null) "Reminder" else item.title
        val body = when {
            alert.kind == AlertKind.BACKUP -> "No answer yet. The backup contact was told."
            alert.kind == AlertKind.ESCALATION -> "No answer yet. Can you make sure it happens?"
            alert.ask == ReminderAsk.CONFIRM -> "Are you on it?"
            alert.ask == ReminderAsk.OPEN -> "Who is taking this?"
            else -> "Coming up soon."
        }
        val actions = buildList {
            if (alert.kind == AlertKind.REMINDER) {
                when (alert.ask) {
                    ReminderAsk.CONFIRM -> add("confirm")
                    ReminderAsk.OPEN -> add("claim")
                    ReminderAsk.HEADS_UP -> Unit
                }
                if (!alert.recurring && alert.ask != ReminderAsk.OPEN) add("done")
                add(SNOOZE)
            }
        }
        return BoardAlert(alert.key, title, body, alert.itemId, alert.scope.wire, alert.tier == Tier.URGENT, actions)
    }

    companion object {
        const val DEFAULT_PERIOD_MS = 30_000L
        const val SNOOZE = "snooze"
        private val BOARD_ACTIONS = setOf("confirm", "claim", "done")

        /** How far back a shown alert's reminder is looked for before it is withdrawn. */
        private const val WITHDRAW_WINDOW_MS = 24 * 60 * 60 * 1000L

        fun json(alert: BoardAlert): JsonObject = buildJsonObject {
            put("key", alert.key)
            put("title", alert.title)
            put("body", alert.body)
            put("itemId", alert.itemId)
            put("scope", alert.scope)
            put("urgent", alert.urgent)
            put("actions", kotlinx.serialization.json.JsonArray(alert.actions.map(::JsonPrimitive)))
        }
    }
}
