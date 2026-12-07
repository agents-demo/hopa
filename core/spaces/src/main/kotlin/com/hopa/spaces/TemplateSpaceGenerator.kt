package com.hopa.spaces

/**
 * Uses a reviewed local template for the common games and falls back to the
 * model for everything else. A template needs no key and cannot produce a
 * blank board.
 */
class TemplateSpaceGenerator(private val fallback: SpaceGenerator) : SpaceGenerator {
    override suspend fun generate(prompt: String, intent: SpaceKind?, onStage: (SpaceStage) -> Unit): SpaceDraft {
        val kind = SpaceTemplateKind.match(prompt)
        if (intent == SpaceKind.TOOL || kind == null) {
            return fallback.generate(prompt, intent, onStage)
        }

        onStage(SpaceStage.VALIDATING)
        val html = when (kind) {
            SpaceTemplateKind.TIC_TAC_TOE -> TicTacToeTemplate.render()
            SpaceTemplateKind.MEMORY -> MemoryTemplate.render()
            SpaceTemplateKind.TAP_A_MOLE -> TapAMoleTemplate.render()
        }
        SpaceValidator.problem(html)?.let { throw IllegalArgumentException(it) }
        return SpaceDraft(kind.title, SpaceValidator.sanitize(html))
    }
}
