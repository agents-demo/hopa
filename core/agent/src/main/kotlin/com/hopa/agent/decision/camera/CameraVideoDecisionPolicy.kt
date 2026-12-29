package com.hopa.agent.decision.camera

import com.hopa.agent.decision.Decision
import com.hopa.agent.decision.DecisionInput
import com.hopa.agent.decision.DecisionOutcome
import com.hopa.agent.decision.DecisionPolicy
import com.hopa.contracts.wire.Action
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode

/**
 * Records one short video in the Android camera app: open the mode list,
 * choose Video, tap the shutter once to start, wait until the timer shows the
 * clip is recording, tap the shutter again to stop, then let the file settle.
 * Only runs for a one-video goal on the camera screen; every other screen and
 * goal is left to the model.
 */
class CameraVideoDecisionPolicy : DecisionPolicy {
    override val name: String = "camera"

    private var videoSelected = false
    private var recording = false
    private var held = false
    private var stopped = false
    private var waitedAfterStop = false
    private var startWaits = 0

    override suspend fun decide(input: DecisionInput): DecisionOutcome {
        if (!wantsOneVideo(input.context.goal)) return noPath()
        val observation = input.observation ?: return noPath()
        if (stopped) {
            if (!waitedAfterStop) {
                waitedAfterStop = true
                return act(Action(kind = "ui.wait", timeoutMs = 1200))
            }
            return DecisionOutcome(Decision.Say("Video recorded."), policy = name)
        }
        val controls = Controls.find(observation) ?: return noPath()
        val shutter = controls.shutter ?: return noPath()
        if (recording) {
            if (controls.recording) {
                if (!held) {
                    held = true
                    return act(Action(kind = "ui.wait", timeoutMs = 2500))
                }
                stopped = true
                recording = false
                return act(tap(shutter))
            }
            startWaits += 1
            if (startWaits > 4) {
                recording = false
                stopped = true
                return act(tap(shutter))
            }
            return act(Action(kind = "ui.wait", timeoutMs = 500))
        }
        if (!videoSelected) {
            if (controls.switchToVideo != null) {
                videoSelected = true
                return act(tap(controls.switchToVideo))
            }
            val modeList = controls.modeList ?: return noPath()
            return act(tap(modeList))
        }
        recording = true
        startWaits = 0
        return act(tap(shutter))
    }

    private fun act(action: Action): DecisionOutcome = DecisionOutcome(Decision.Act(action), policy = name)

    private fun noPath(): DecisionOutcome = DecisionOutcome(Decision.NoPath, policy = name)

    private fun tap(node: ObservationNode): Action {
        val bounds = node.bounds
        if (bounds != null && bounds.size == 4) {
            return Action(
                kind = "ui.tap",
                x = (bounds[0] + bounds[2]) / 2,
                y = (bounds[1] + bounds[3]) / 2,
                timeoutMs = 3000,
            )
        }
        return Action(kind = "ui.tap", ref = node.ref, timeoutMs = 3000)
    }

    private fun wantsOneVideo(goal: String): Boolean {
        val oneVideo = Regex(
            """(?i)\b(?:take|record|capture)\s+(?:one|a|an|single)\s+(?:video|clip)\b""",
        ).containsMatchIn(goal)
        val extra = Regex("""(?i)\b(?:share|send|edit|delete|upload|photo|picture)\b""")
            .containsMatchIn(goal)
        return oneVideo && !extra
    }

    private data class CameraControls(
        val modeList: ObservationNode?,
        val switchToVideo: ObservationNode?,
        val shutter: ObservationNode?,
        val recording: Boolean,
    )

    private object Controls {
        private val TIMER = Regex("""^\d{1,2}:\d{2}$""")

        fun find(observation: Observation): CameraControls? {
            var modeList: ObservationNode? = null
            var switchToVideo: ObservationNode? = null
            var shutter: ObservationNode? = null
            var recording = false
            fun walk(node: ObservationNode) {
                val text = node.text.trim()
                val description = node.description.trim()
                val id = node.id
                if (node.clickable &&
                    (text.equals("MODE LIST", true) || description.contains("mode list", true)) &&
                    id.contains("mode_toggle", true)
                ) {
                    modeList = node
                }
                if (text.contains("MODE LIST", true) && node.clickable) {
                    modeList = modeList ?: node
                }
                if (text.contains("Switch to Video Camera", true) ||
                    description.contains("Switch to Video Camera", true)
                ) {
                    switchToVideo = node
                }
                if (node.clickable &&
                    (
                        description.equals("Shutter", true) ||
                            text.equals("Shutter", true) ||
                            id.contains("shutter_button", true)
                        )
                ) {
                    shutter = node
                }
                if (TIMER.matches(text)) recording = true
                for (child in node.children) walk(child)
            }
            walk(observation.tree)
            if (modeList == null && switchToVideo == null && shutter == null) return null
            return CameraControls(modeList, switchToVideo, shutter, recording)
        }
    }
}
