package com.hopa.capabilities.creative

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * JSON on disk. Unknown keys are ignored so an older build can read a newer
 * file without losing the parts it understands; the version check in the
 * recipe still guards against a meaning change.
 */
object RecipeCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }

    fun encode(recipe: CreativeRecipe): String = json.encodeToString(recipe)

    fun decode(text: String): Result<CreativeRecipe> = runCatching {
        val recipe = json.decodeFromString<CreativeRecipe>(text)
        require(recipe.version in 1..CreativeRecipe.CURRENT)
        recipe
    }

    /** A stable, short hash of the original bytes; enough to pin a recipe. */
    fun sourceHash(bytes: ByteArray): String {
        var hash = 1125899906842597L
        for (byte in bytes) {
            hash = 31 * hash + byte
        }
        return java.lang.Long.toHexString(hash)
    }
}
