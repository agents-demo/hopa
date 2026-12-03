package com.hopa.feature.history

import com.hopa.agent.recipe.Recipe

/** Saved repetitions, the display names of their apps and the installed versions. */
data class RecipesUiState(
    val recipes: List<Recipe> = emptyList(),
    val names: Map<String, String> = emptyMap(),
    val versions: Map<String, String> = emptyMap(),
)
