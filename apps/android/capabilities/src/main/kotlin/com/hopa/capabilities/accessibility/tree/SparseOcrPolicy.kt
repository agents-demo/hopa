package com.hopa.capabilities.accessibility.tree

/**
 * When OCR is worth a screenshot and how its text joins the tree text.
 *
 * A normal Android screen has more than a line of labels in the accessibility
 * tree. A canvas, a game or a custom-drawn surface does not; only then does the
 * phone pay for recognition. Kept pure so the threshold and the merge are
 * tested on the JVM.
 */
internal object SparseOcrPolicy {

    /** A tree shorter than this is treated as "blind". */
    const val TREE_LIMIT = 80

    /** ML Kit is capped before redaction, so a noisy frame stays small. */
    const val MAX_OCR_CHARS = 2_000

    /** The observation text cap the rest of the pipeline already uses. */
    const val MAX_OBSERVATION_CHARS = 6_000

    /** What the model sees when the system refuses the screenshot. */
    const val BLOCKED_NOTE = "[screen capture blocked or unavailable: no pixels were read]"

    /**
     * An image viewer has a normal tree for its toolbar but the content is
     * pixels inside one large image node; the short-tree rule alone would
     * never read the image in it.
     */
    fun shouldRead(treeText: String, largeImage: Boolean = false): Boolean =
        treeText.length < TREE_LIMIT || largeImage

    /** State a refused capture once; a normal tree is left untouched. */
    fun blocked(treeText: String): String {
        if (treeText.contains(BLOCKED_NOTE)) {
            return treeText
        }
        return buildString {
            append(treeText.trimEnd())
            if (isNotEmpty()) {
                append("\n\n")
            }
            append(BLOCKED_NOTE)
        }.take(MAX_OBSERVATION_CHARS)
    }

    fun merge(treeText: String, ocr: String): String {
        if (ocr.isBlank()) {
            return treeText
        }
        return buildString {
            append(treeText.trimEnd())
            if (isNotEmpty()) {
                append("\n\n")
            }
            append("OCR TEXT:\n")
            append(ocr)
        }.take(MAX_OBSERVATION_CHARS)
    }
}
