package com.hopa.capabilities.creative

import kotlinx.serialization.Serializable

/** What the studio puts behind the subject. */
@Serializable
enum class CreativeStyle { WHITE, PAPER, GRADIENT, CLEAR }

/** How the matte was produced, so a render can be explained later. */
@Serializable
enum class MatteMode { AUTO, STRICT, MANUAL, FALLBACK, NONE }

@Serializable
enum class ExportFormat { PNG, JPEG }

/** A point in normalised image space (0..1), so a recipe survives any crop. */
@Serializable
data class RecipePoint(val x: Float, val y: Float)

@Serializable
enum class BrushMode { ADD, REMOVE }

/** One brush pass; stored as strokes, never as a bitmap. */
@Serializable
data class BrushStroke(
    val mode: BrushMode,
    val radius: Float,
    val points: List<RecipePoint>,
)

/** Crop in normalised coordinates. Null means "the whole frame". */
@Serializable
data class RecipeCrop(
    val left: Float = 0f,
    val top: Float = 0f,
    val right: Float = 1f,
    val bottom: Float = 1f,
) {
    val width: Float get() = (right - left).coerceAtLeast(0f)
    val height: Float get() = (bottom - top).coerceAtLeast(0f)
    val isValid: Boolean get() = width > 0.01f && height > 0.01f
}

@Serializable
data class ExportSpec(
    val maxEdge: Int = 2048,
    val format: ExportFormat = ExportFormat.PNG,
    val quality: Int = 90,
) {
    init {
        require(maxEdge in 256..4096) { "maxEdge out of range" }
        require(quality in 1..100) { "quality out of range" }
    }
}

/**
 * Everything needed to reproduce a render from the untouched original. The
 * source hash pins the original; the rest is the edit. A recipe is data, so
 * the same photo can be re-rendered in another style without loss.
 */
@Serializable
data class CreativeRecipe(
    val version: Int = CURRENT,
    val sourceHash: String,
    val style: CreativeStyle = CreativeStyle.WHITE,
    val crop: RecipeCrop? = null,
    val matte: MatteMode = MatteMode.AUTO,
    val strokes: List<BrushStroke> = emptyList(),
    val shadow: Boolean = true,
    val exposure: Float = 0f,
    val whiteBalance: Float = 0f,
    val export: ExportSpec = ExportSpec(),
) {
    init {
        require(version in 1..CURRENT) { "unknown recipe version $version" }
        require(sourceHash.isNotBlank()) { "a recipe needs its source" }
        require(exposure in -1f..1f) { "exposure is clamped" }
        require(whiteBalance in -1f..1f) { "white balance is clamped" }
    }

    fun withStyle(style: CreativeStyle): CreativeRecipe = copy(style = style)

    companion object {
        /** Bump when a field changes meaning, and add a migration. */
        const val CURRENT = 1

        fun initial(sourceHash: String, style: CreativeStyle = CreativeStyle.WHITE): CreativeRecipe =
            CreativeRecipe(sourceHash = sourceHash, style = style)
    }
}
