package com.hopa.agent.decision.canvas

import com.hopa.agent.decision.Decision
import com.hopa.agent.decision.DecisionInput
import com.hopa.agent.decision.DecisionOutcome
import com.hopa.agent.decision.DecisionPolicy
import com.hopa.contracts.wire.Action
import com.hopa.contracts.wire.Observation
import com.hopa.contracts.wire.ObservationNode

/**
 * Draws the target colours on a colour-palette canvas without asking the model
 * to chase one tap at a time. The client labels the target swatches, the
 * palette buttons and the canvas from the screen pixels; this layer turns that
 * into the taps and swipes the person would make. It stays out of every other
 * screen and falls back to the model when the controls are incomplete.
 */
class ColorCanvasDecisionPolicy : DecisionPolicy {
    override val name: String = "canvas"

    private var nextColor = 0
    private var armedColor: Rgb? = null
    private var submitted = false
    private var waitedAfterSubmit = false

    override suspend fun decide(input: DecisionInput): DecisionOutcome {
        val observation = input.observation ?: return noPath()
        if (submitted) {
            if (hasText(observation, "Success!")) {
                return DecisionOutcome(
                    Decision.Say("The drawing was submitted successfully."),
                    policy = name,
                )
            }
            if (!waitedAfterSubmit) {
                waitedAfterSubmit = true
                return DecisionOutcome(
                    Decision.Act(Action(kind = "ui.wait", timeoutMs = 800)),
                    policy = name,
                )
            }
            return noPath()
        }
        val screen = Controls.find(observation) ?: return noPath()
        if (screen.targets.size < 2 || screen.palette.size < 2) return noPath()
        if (nextColor >= screen.targets.size) {
            val submit = screen.submit ?: return noPath()
            submitted = true
            return DecisionOutcome(Decision.Act(tap(submit)), policy = name)
        }
        val target = screen.targets[nextColor]
        val armed = armedColor
        if (armed == null) {
            val button = screen.palette.minByOrNull { colorDistance(it.color, target) }?.node
                ?: return noPath()
            armedColor = target
            return DecisionOutcome(Decision.Act(tap(button)), policy = name)
        }
        val canvas = screen.canvas ?: return noPath()
        val bounds = canvas.bounds ?: return noPath()
        val left = bounds[0]
        val top = bounds[1]
        val right = bounds[2]
        val bottom = bounds[3]
        val width = right - left
        val height = bottom - top
        if (width < 20 || height < 20) return noPath()
        val x1 = left + width / 5
        val x2 = right - width / 5
        val y = top + height * (nextColor + 1) / (screen.targets.size + 1)
        armedColor = null
        nextColor += 1
        return DecisionOutcome(
            Decision.Act(
                Action(
                    kind = "ui.swipe",
                    x = x1,
                    y = y,
                    toX = x2,
                    toY = y,
                    timeoutMs = 3000,
                ),
            ),
            policy = name,
        )
    }

    private fun noPath(): DecisionOutcome = DecisionOutcome(Decision.NoPath, policy = name)

    /**
     * WebView controls report ACTION_CLICK but do not always run their JS
     * click handler from accessibility. Tap their centre as a real touch.
     */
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

    private fun hasText(observation: Observation, value: String): Boolean {
        fun walk(node: ObservationNode): Boolean =
            node.text.contains(value, ignoreCase = true) ||
                node.description.contains(value, ignoreCase = true) ||
                node.children.any(::walk)
        return observation.text.contains(value, ignoreCase = true) || walk(observation.tree)
    }

    private data class Rgb(val red: Int, val green: Int, val blue: Int)

    private data class PaletteButton(val node: ObservationNode, val color: Rgb)

    private data class Screen(
        val targets: List<Rgb>,
        val palette: List<PaletteButton>,
        val canvas: ObservationNode?,
        val submit: ObservationNode?,
    )

    private object Controls {
        private val HEX = Regex("""#[0-9a-fA-F]{6}""")

        fun find(observation: Observation): Screen? {
            val targets = mutableListOf<Rgb>()
            val palette = mutableListOf<PaletteButton>()
            var canvas: ObservationNode? = null
            var submit: ObservationNode? = null
            fun walk(node: ObservationNode) {
                val description = node.description.trim()
                val text = node.text.trim()
                if (description.startsWith("colors ", ignoreCase = true)) {
                    val colors = HEX.findAll(description).mapNotNull { parseHex(it.value) }.toList()
                    if (colors.size > targets.size) {
                        targets.clear()
                        targets += colors
                    }
                }
                if (description.startsWith("color ", ignoreCase = true) && node.clickable) {
                    HEX.find(description)?.value?.let(::parseHex)?.let {
                        palette += PaletteButton(node, it)
                    }
                }
                if (description.startsWith("canvas ", ignoreCase = true) && node.bounds != null) {
                    canvas = node
                }
                if (node.clickable && (text.equals("Submit", true) || description.equals("Submit", true))) {
                    submit = node
                }
                for (child in node.children) walk(child)
            }
            walk(observation.tree)
            if (canvas == null || submit == null) return null
            return Screen(targets, palette, canvas, submit)
        }

        private fun parseHex(raw: String): Rgb? {
            val value = raw.removePrefix("#").toIntOrNull(16) ?: return null
            return Rgb((value shr 16) and 0xff, (value shr 8) and 0xff, value and 0xff)
        }
    }

    private fun colorDistance(a: Rgb, b: Rgb): Int {
        val red = a.red - b.red
        val green = a.green - b.green
        val blue = a.blue - b.blue
        return red * red + green * green + blue * blue
    }
}
