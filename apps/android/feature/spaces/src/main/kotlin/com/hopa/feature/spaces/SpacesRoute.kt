package com.hopa.feature.spaces

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachMoney
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GridOn
import androidx.compose.material.icons.filled.Handyman
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.SportsEsports
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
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
    initialPrompt: String = "",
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

    // Shared text opens the create sheet with the words already in it.
    LaunchedEffect(initialPrompt) {
        if (initialPrompt.isNotBlank() && prompt.isBlank()) {
            prompt = initialPrompt
            intentName = ""
            creating = true
        }
    }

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
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    var keyboardHandled by remember { mutableStateOf(false) }
    var fieldFocused by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        // The sheet exists to be typed into; open the keyboard with it.
        focusRequester.requestFocus()
    }
    ModalBottomSheet(
        onDismissRequest = {
            // Reached by the scrim and by a swipe-down, not by back: close.
            keyboard?.hide()
            focusManager.clearFocus()
            onDismiss()
        },
        sheetState = sheetState,
        containerColor = HopaColor.SurfaceAlt,
    ) {
        BackHandler {
            // The IME already consumes the first back while it is visible, so
            // this only runs once the keyboard is gone: close the sheet.
            if (building) {
                onCancelBuild()
            } else {
                keyboard?.hide()
                onDismiss()
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (editing) "Edit Space" else "What should HOPA build?",
                    fontSize = 22.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = HopaColor.TextPrimary,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onDismiss, enabled = !building) {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = "Close",
                        tint = HopaColor.TextHint,
                    )
                }
            }
            Text(
                "Describe it in a sentence.",
                fontSize = 12.sp,
                color = HopaColor.TextSecondary,
            )
            Spacer(modifier = Modifier.height(12.dp))
            IntentRow(selected = intent, onSelect = onIntentChange, enabled = !building)
            Spacer(modifier = Modifier.height(10.dp))
            TextField(
                value = prompt,
                onValueChange = onPromptChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 120.dp)
                    .focusRequester(focusRequester)
                    .onFocusChanged { fieldFocused = it.isFocused },
                placeholder = {
                    if (!fieldFocused) {
                        Text("Describe a game or tool…", color = HopaColor.TextHint)
                    }
                },
                enabled = !building,
                shape = RoundedCornerShape(18.dp),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = HopaColor.Surface,
                    unfocusedContainerColor = HopaColor.Surface,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    cursorColor = HopaColor.Primary,
                ),
            )
            Spacer(modifier = Modifier.height(10.dp))
            ExampleRow(intent = intent, enabled = !building) { kind, text ->
                onIntentChange(kind)
                onPromptChange(text)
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
            Button(
                onClick = onBuild,
                enabled = prompt.isNotBlank() && !building,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp),
                shape = RoundedCornerShape(18.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = HopaColor.Primary,
                    contentColor = HopaColor.OnPrimary,
                    disabledContainerColor = HopaColor.Primary.copy(alpha = 0.35f),
                    disabledContentColor = HopaColor.OnPrimary.copy(alpha = 0.75f),
                ),
            ) {
                if (!building) {
                    Icon(
                        Icons.Default.AutoAwesome,
                        contentDescription = null,
                        modifier = Modifier.size(17.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                }
                Text(
                    when {
                        building -> "Building…"
                        editing -> "Rebuild Space"
                        else -> "Create Space"
                    },
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            if (building) {
                TextButton(
                    onClick = onCancelBuild,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                ) {
                    Text("Cancel build", fontSize = 12.sp, color = HopaColor.TextSecondary)
                }
            } else {
                Text(
                    "Runs on this phone · nothing is uploaded.",
                    fontSize = 10.5.sp,
                    color = HopaColor.TextHint,
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .padding(top = 10.dp),
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
        }
    }
}

/** Auto keeps the model's judgement; Game and Tool switch the whole prompt. */
@Composable
private fun IntentRow(selected: SpaceKind?, onSelect: (SpaceKind?) -> Unit, enabled: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        IntentPill(
            label = "Auto",
            icon = Icons.Default.AutoAwesome,
            selected = selected == null,
            enabled = enabled,
            modifier = Modifier.weight(1f),
        ) { onSelect(null) }
        IntentPill(
            label = "Game",
            icon = Icons.Default.SportsEsports,
            selected = selected == SpaceKind.GAME,
            enabled = enabled,
            modifier = Modifier.weight(1f),
        ) { onSelect(SpaceKind.GAME) }
        IntentPill(
            label = "Tool",
            icon = Icons.Default.Handyman,
            selected = selected == SpaceKind.TOOL,
            enabled = enabled,
            modifier = Modifier.weight(1f),
        ) { onSelect(SpaceKind.TOOL) }
    }
}

@Composable
private fun IntentPill(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val background by animateColorAsState(
        targetValue = if (selected) HopaColor.Primary else HopaColor.Surface,
        animationSpec = tween(durationMillis = 220),
        label = "pillBackground",
    )
    val foreground by animateColorAsState(
        targetValue = if (selected) HopaColor.OnPrimary else HopaColor.TextSecondary,
        animationSpec = tween(durationMillis = 220),
        label = "pillForeground",
    )
    val scale by animateFloatAsState(
        targetValue = if (selected) 1f else 0.98f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 700f),
        label = "pillScale",
    )
    Row(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(RoundedCornerShape(14.dp))
            .background(background)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = foreground,
            modifier = Modifier.size(15.dp),
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            label,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = foreground,
        )
    }
}

/** A prompt the person can start from; the icon says which side it belongs to. */
private data class Example(
    val label: String,
    val prompt: String,
    val kind: SpaceKind,
    val icon: ImageVector,
)

private fun examplesFor(intent: SpaceKind?): List<Example> = when (intent) {
    SpaceKind.TOOL -> listOf(
        Example(
            "Split the bill",
            "Split a restaurant bill between friends: add each person and what they paid, " +
                "then show who owes whom.",
            SpaceKind.TOOL,
            Icons.Default.AttachMoney,
        ),
        Example(
            "Shopping list",
            "A shopping list I can tick off, saved on this phone.",
            SpaceKind.TOOL,
            Icons.Default.Checklist,
        ),
        Example(
            "Pomodoro",
            "A pomodoro focus timer: 25 minutes of focus, then a 5 minute break.",
            SpaceKind.TOOL,
            Icons.Default.Timer,
        ),
        Example(
            "Price per unit",
            "Compare two packs by price per unit and show which one is cheaper.",
            SpaceKind.TOOL,
            Icons.Default.Calculate,
        ),
    )

    SpaceKind.GAME -> listOf(
        Example(
            "Tic-tac-toe",
            "Build tic-tac-toe against a simple AI. You are X, three in a row wins.",
            SpaceKind.GAME,
            Icons.Default.GridOn,
        ),
        Example(
            "Memory game",
            "A memory card game with emoji, three difficulty levels and a restart button.",
            SpaceKind.GAME,
            Icons.Default.Psychology,
        ),
        Example(
            "Tap-a-mole",
            "A 60-second tap-the-mole game with a 3×3 grid, score and combo.",
            SpaceKind.GAME,
            Icons.Default.TouchApp,
        ),
    )

    null -> listOf(
        Example(
            "Split the bill",
            "Split a restaurant bill between friends: add each person and what they paid, " +
                "then show who owes whom.",
            SpaceKind.TOOL,
            Icons.Default.AttachMoney,
        ),
        Example(
            "Tic-tac-toe",
            "Build tic-tac-toe against a simple AI. You are X, three in a row wins.",
            SpaceKind.GAME,
            Icons.Default.GridOn,
        ),
        Example(
            "Memory game",
            "A memory card game with emoji, three difficulty levels and a restart button.",
            SpaceKind.GAME,
            Icons.Default.Psychology,
        ),
    )
}

/** Chips follow the intent: a tool request never suggests a board game. */
@Composable
private fun ExampleRow(
    intent: SpaceKind?,
    enabled: Boolean,
    onPick: (SpaceKind, String) -> Unit,
) {
    Box(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(end = 28.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            examplesFor(intent).forEach { example ->
                ExampleChip(example = example, enabled = enabled, onPick = onPick)
            }
        }
        // The fade says "there is one more chip to the right".
        Box(modifier = Modifier.matchParentSize()) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .width(30.dp)
                    .background(
                        Brush.horizontalGradient(
                            listOf(Color.Transparent, HopaColor.SurfaceAlt),
                        ),
                    ),
            )
        }
    }
}

@Composable
private fun ExampleChip(
    example: Example,
    enabled: Boolean,
    onPick: (SpaceKind, String) -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        animationSpec = spring(dampingRatio = 0.5f, stiffness = 900f),
        label = "chipScale",
    )
    Row(
        modifier = Modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(CircleShape)
            .background(HopaColor.Surface)
            .clickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                enabled = enabled,
            ) { onPick(example.kind, example.prompt) }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            example.icon,
            contentDescription = null,
            tint = HopaColor.TextSecondary,
            modifier = Modifier.size(14.dp),
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            example.label,
            fontSize = 11.5.sp,
            color = HopaColor.TextSecondary,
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