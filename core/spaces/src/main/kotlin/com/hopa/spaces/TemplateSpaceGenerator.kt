package com.hopa.spaces

/**
 * Uses a reviewed local page for the common games and tools and falls back to
 * the model for everything else. A template needs no key and cannot produce a
 * blank board.
 */
class TemplateSpaceGenerator(private val fallback: SpaceGenerator) : SpaceGenerator {
    override suspend fun generate(prompt: String, intent: SpaceKind?, onStage: (SpaceStage) -> Unit): SpaceDraft {
        val template = SpaceTemplateKind.match(prompt, intent)
            ?: return fallback.generate(prompt, intent, onStage)

        onStage(SpaceStage.VALIDATING)
        val html = template.render()
        SpaceValidator.problem(html, template.kind)?.let { throw IllegalArgumentException(it) }
        return SpaceDraft(template.title, SpaceValidator.sanitize(html))
    }
}
