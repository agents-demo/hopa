package com.hopa.feature.history

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hopa.agent.recipe.Recipe
import com.hopa.ui.settings.SettingsPage
import com.hopa.ui.settings.SettingsPanel
import com.hopa.ui.theme.HopaColor
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** The goals HOPA can repeat without the model, and a way to forget them. */
@Composable
fun RecipesScreen(
    recipes: List<Recipe>,
    names: Map<String, String> = emptyMap(),
    versions: Map<String, String> = emptyMap(),
    onBack: () -> Unit,
    onDelete: (String) -> Unit,
) {
    SettingsPage(title = "Saved repetitions", onBack = onBack) {
        Text(
            "A goal that finished cleanly is saved with its steps and the app " +
                "versions that worked. Asking for it again runs those steps without " +
                "the model; a changed app version sends it back to the model.",
            style = MaterialTheme.typography.bodySmall,
            color = HopaColor.TextHint,
        )
        if (recipes.isEmpty()) {
            Text("Nothing saved yet.", fontSize = 13.sp)
        }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            recipes.sortedByDescending { it.at }.forEach { recipe ->
                SettingsPanel {
                    Text(recipe.goal, fontSize = 14.sp, color = HopaColor.TextPrimary)
                    if (recipe.summary.isNotBlank()) {
                        Text(
                            recipe.summary,
                            fontSize = 12.sp,
                            color = HopaColor.TextSecondary,
                            maxLines = 3,
                        )
                    }
                    Text(
                        listOfNotNull(
                            names[recipe.app.lowercase()]?.takeIf { it.isNotBlank() }
                                ?.let { "in $it" },
                            "${recipe.steps.size} steps",
                            resultLine(recipe),
                            clock(recipe.at),
                        ).filter { it.isNotBlank() }.joinToString(" - "),
                        fontSize = 12.sp,
                        color = HopaColor.TextSecondary,
                    )
                    appVersionLine(recipe, names, versions)?.let { line ->
                        Text(
                            line.text,
                            fontSize = 12.sp,
                            color = if (line.changed) HopaColor.Danger else HopaColor.TextHint,
                        )
                    }
                    recipe.steps.forEachIndexed { index, step ->
                        val result = recipe.results.getOrElse(index) { "" }
                        Text(
                            listOfNotNull(
                                "${index + 1}.",
                                step.kind,
                                names[step.app.orEmpty().lowercase()]?.takeIf { it.isNotBlank() },
                                result.takeIf { it.isNotBlank() }?.let { "- $it" },
                            ).joinToString(" "),
                            fontSize = 11.sp,
                            color = HopaColor.TextHint,
                        )
                    }
                    TextButton(onClick = { onDelete(recipe.goal) }) {
                        Text("Forget this one", fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

private data class VersionLine(val text: String, val changed: Boolean)

private fun resultLine(recipe: Recipe): String {
    if (recipe.results.isEmpty()) {
        return ""
    }
    val failed = recipe.results.count { it.startsWith("failed") }
    return if (failed == 0) {
        "${recipe.results.size} results, all done"
    } else {
        "$failed of ${recipe.results.size} steps failed"
    }
}

private fun appVersionLine(
    recipe: Recipe,
    names: Map<String, String>,
    versions: Map<String, String>,
): VersionLine? {
    if (recipe.versions.isEmpty()) {
        return null
    }
    val changed = recipe.versions.any { (packageName, version) ->
        val installed = versions[packageName.lowercase()]
        version.isNotBlank() && installed != null && installed != version
    }
    val label = recipe.versions.entries.joinToString(", ") { (packageName, version) ->
        val name = names[packageName.lowercase()]?.takeIf { it.isNotBlank() } ?: packageName
        if (version.isBlank()) name else "$name v$version"
    }
    return if (changed) {
        VersionLine("$label - app version changed; the next run uses the model", true)
    } else {
        VersionLine(label, false)
    }
}

private fun clock(at: Long): String =
    SimpleDateFormat("d MMM HH:mm", Locale.getDefault()).format(Date(at))
