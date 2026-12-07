package com.hopa.feature.spaces

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hopa.spaces.SpaceKind
import com.hopa.spaces.SpaceStage
import com.hopa.spaces.SpaceSummary
import com.hopa.spaces.SpaceVersion
import com.hopa.ui.theme.HopaColor
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date

/** The Spaces library and the one-sheet builder. */
@Composable
fun SpacesRoute(
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
    onOpenVersion: (String, Int) -> Unit = { _, _ -> },
) {
    val viewModel: SpacesViewModel = hiltViewModel()
    val state by viewModel.state.collectAsStateWithLifecycle()
    var creating by rememberSaveable { mutableStateOf(false) }
    var prompt by rememberSaveable { mutableStateOf("") }
    var intentName by rememberSaveable { mutableStateOf("") }
    val intent = when (intentName) {
        SpaceKind.GAME.name -> SpaceKind.GAME
        SpaceKind.TOOL.name -> SpaceKind.TOOL
        else -> null
    }
    var editing by remember { mutableStateOf<SpaceSummary?>(null) }
    var deleting by remember { mutableStateOf<SpaceSummary?>(null) }
    var historyFor by remember { mutableStateOf<SpaceSummary?>(null) }
    var versions by remember { mutableStateOf<List<SpaceVersion>>(emptyList()) }

    LaunchedEffect(historyFor) {
        val space = historyFor ?: return@LaunchedEffect
        viewModel.history(space.id) { versions = it }
    }

    SpacesLibraryScreen(
        state = state,
        onBack = onBack,
        onCreate = {
            intentName = ""
            creating = true
        },
        onOpen = { id ->
            viewModel.markOpened(id)
            onOpen(id)
        },
        onEdit = { space ->
            prompt = space.prompt
            intentName = ""
            editing = space
            creating = true
        },
        onDuplicate = { viewModel.duplicate(it.id) },
        onHistory = { historyFor = it },
        onDelete = { deleting = it },
        onRename = viewModel::rename,
        onUndoDelete = viewModel::undoDelete,
        onEvent = viewModel::onEvent,
    )

    if (creating) {
        CreateSpaceSheet(
            prompt = prompt,
            onPromptChange = { prompt = it },
            intent = intent,
            onIntentChange = { intentName = it?.name ?: "" },
            editing = editing != null,
            building = state.building,
            stage = state.stage,
            error = state.error,
            onCancelBuild = viewModel::cancelBuild,
            onDismiss = {
                if (!state.building) {
                    creating = false
                    editing = null
                    viewModel.clearError()
                }
            },
            onBuild = {
                viewModel.create(prompt, editing?.id, intent) { id ->
                    creating = false
                    editing = null
                    prompt = ""
                    intentName = ""
                    onOpen(id)
                }
            },
        )
    }

    historyFor?.let { space ->
        SpaceHistorySheet(
            space = space,
            versions = versions,
            onOpen = { version ->
                historyFor = null
                viewModel.markOpened(space.id)
                onOpenVersion(space.id, version)
            },
            onRestore = { version ->
                viewModel.restore(space.id, version) { ok ->
                    if (ok) {
                        historyFor = null
                        viewModel.markOpened(space.id)
                        onOpen(space.id)
                    }
                }
            },
            onDismiss = { historyFor = null },
        )
    }

    deleting?.let { space ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete this Space?") },
            text = { Text("“${space.title}” will be removed from this phone.") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.delete(space.id)
                    deleting = null
                }) { Text("Delete", color = HopaColor.Danger) }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }) { Text("Cancel") }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CreateSpaceSheet(
    prompt: String,
    onPromptChange: (String) -> Unit,
    intent: SpaceKind?,
    onIntentChange: (SpaceKind?) -> Unit,
    editing: Boolean,
    building: Boolean,
    stage: SpaceStage?,
    error: String?,
    onCancelBuild: () -> Unit,
    onDismiss: () -> Unit,
    onBuild: () -> Unit,
) {
    var seconds by remember { mutableIntStateOf(0) }
    LaunchedEffect(building) {
        seconds = 0
        while (building) {
            delay(1_000)
            seconds++
        }
    }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = HopaColor.Surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
        ) {
            Text(
                if (editing) "Edit Space" else "Create a Space",
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold,
                color = HopaColor.TextPrimary,
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                "Describe a game or tool. HOPA builds it and runs it on your phone.",
                fontSize = 12.sp,
                color = HopaColor.TextSecondary,
            )
            Text(
                "Offline · made for your phone · runs locally.",
                fontSize = 10.5.sp,
                color = HopaColor.TextHint,
                modifier = Modifier.padding(top = 4.dp),
            )
            Spacer(modifier = Modifier.height(10.dp))
            IntentRow(selected = intent, onSelect = onIntentChange, enabled = !building)
            Spacer(modifier = Modifier.height(10.dp))
            OutlinedTextField(
                value = prompt,
                onValueChange = onPromptChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(150.dp),
                label = { Text("What do you want to make?") },
                placeholder = { Text("A two-player dice race with unicorns…") },
                enabled = !building,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Suggestion("Tic-tac-toe") {
                    onIntentChange(SpaceKind.GAME)
                    onPromptChange(
                        "Build tic-tac-toe against a simple AI. You are X, three in a row wins.",
                    )
                }
                Suggestion("Memory game") {
                    onIntentChange(SpaceKind.GAME)
                    onPromptChange(
                        "A memory card game with emoji, three difficulty levels and a restart button.",
                    )
                }
                Suggestion("Split the bill") {
                    onIntentChange(SpaceKind.TOOL)
                    onPromptChange(
                        "Split a restaurant bill between friends: add each person and what they " +
                            "paid, then show who owes whom.",
                    )
                }
            }
            if (building) {
                Spacer(modifier = Modifier.height(14.dp))
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = HopaColor.Primary,
                )
                val step = when (stage) {
                    SpaceStage.GENERATING, SpaceStage.REPAIRING, null -> 1
                    SpaceStage.VALIDATING -> 2
                    SpaceStage.SAVING -> 3
                }
                Text(
                    "Step $step of 3 · " + when (stage) {
                        SpaceStage.GENERATING -> "Building it…"
                        SpaceStage.REPAIRING -> "Fixing a broken part…"
                        SpaceStage.VALIDATING -> "Checking it stays offline and safe…"
                        SpaceStage.SAVING -> "Saving on this phone…"
                        null -> "HOPA is building…"
                    } + "  ${seconds}s",
                    fontSize = 11.sp,
                    color = HopaColor.TextSecondary,
                    modifier = Modifier.padding(top = 6.dp),
                )
                if (seconds >= 30) {
                    Text(
                        if (seconds >= 120) {
                            "Still going. A big page can take a few minutes - cancel if you changed your mind."
                        } else {
                            "Still working - a detailed page can take a minute or two."
                        },
                        fontSize = 10.sp,
                        color = HopaColor.TextHint,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
            error?.let {
                Spacer(modifier = Modifier.height(10.dp))
                Text(it, fontSize = 12.sp, color = HopaColor.Danger)
            }
            Spacer(modifier = Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    onClick = if (building) onCancelBuild else onDismiss,
                ) {
                    Text(if (building) "Cancel build" else "Cancel")
                }
                Button(
                    onClick = onBuild,
                    enabled = prompt.isNotBlank() && !building,
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = HopaColor.Primary,
                        contentColor = HopaColor.OnPrimary,
                    ),
                ) {
                    Text(
                        when {
                            building -> "Building…"
                            editing -> "Rebuild"
                            else -> "Create"
                        },
                    )
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@Composable
private fun Suggestion(label: String, onClick: () -> Unit) {
    TextButton(onClick = onClick) {
        Text(label, fontSize = 11.sp, color = HopaColor.Primary)
    }
}

/** Auto keeps the model's judgement; Game and Tool switch the whole prompt. */
@Composable
private fun IntentRow(selected: SpaceKind?, onSelect: (SpaceKind?) -> Unit, enabled: Boolean) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        IntentPill("Auto", selected == null, enabled) { onSelect(null) }
        IntentPill("Game", selected == SpaceKind.GAME, enabled) { onSelect(SpaceKind.GAME) }
        IntentPill("Tool", selected == SpaceKind.TOOL, enabled) { onSelect(SpaceKind.TOOL) }
    }
}

@Composable
private fun IntentPill(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(if (selected) HopaColor.Primary else HopaColor.SurfaceAlt)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 6.dp),
    ) {
        Text(
            label,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = if (selected) HopaColor.OnPrimary else HopaColor.TextSecondary,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SpaceHistorySheet(
    space: SpaceSummary,
    versions: List<SpaceVersion>,
    onOpen: (Int) -> Unit,
    onRestore: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = HopaColor.Surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp),
        ) {
            Text(
                "History",
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold,
                color = HopaColor.TextPrimary,
            )
            Text(
                space.title,
                fontSize = 12.sp,
                color = HopaColor.TextSecondary,
                modifier = Modifier.padding(top = 2.dp),
            )
            Spacer(modifier = Modifier.height(10.dp))
            if (versions.isEmpty()) {
                Text(
                    "No saved versions yet. Edit the Space to create one.",
                    fontSize = 12.sp,
                    color = HopaColor.TextHint,
                )
            }
            versions.forEach { version ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp),
                    verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            if (version.version == space.version) {
                                "v${version.version} · current"
                            } else {
                                "v${version.version}"
                            },
                            fontSize = 14.sp,
                            color = HopaColor.TextPrimary,
                        )
                        Text(
                            "${historyDate(version.updatedAt)} · ${historySize(version.sizeBytes)}",
                            fontSize = 11.sp,
                            color = HopaColor.TextHint,
                        )
                    }
                    TextButton(onClick = { onOpen(version.version) }) { Text("Open") }
                    if (version.version != space.version) {
                        TextButton(onClick = { onRestore(version.version) }) { Text("Restore") }
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

private fun historyDate(millis: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(millis))

private fun historySize(bytes: Long): String =
    if (bytes < 1024) "$bytes B" else "${bytes / 1024} KB"
