package com.hopa.feature.spaces

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hopa.spaces.SpaceSummary
import com.hopa.ui.theme.HopaColor

/** The Spaces library and the one-sheet builder. */
@Composable
fun SpacesRoute(
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
) {
    val viewModel: SpacesViewModel = hiltViewModel()
    val state by viewModel.state.collectAsStateWithLifecycle()
    var creating by rememberSaveable { mutableStateOf(false) }
    var prompt by rememberSaveable { mutableStateOf("") }
    var editing by remember { mutableStateOf<SpaceSummary?>(null) }
    var deleting by remember { mutableStateOf<SpaceSummary?>(null) }

    SpacesLibraryScreen(
        state = state,
        onBack = onBack,
        onCreate = { creating = true },
        onOpen = onOpen,
        onRemix = { space ->
            prompt = space.prompt
            editing = space
            creating = true
        },
        onDelete = { deleting = it },
    )

    if (creating) {
        CreateSpaceSheet(
            prompt = prompt,
            onPromptChange = { prompt = it },
            editing = editing != null,
            building = state.building,
            error = state.error,
            onDismiss = {
                if (!state.building) {
                    creating = false
                    editing = null
                    viewModel.clearError()
                }
            },
            onBuild = {
                viewModel.create(prompt, editing?.id) { id ->
                    creating = false
                    editing = null
                    prompt = ""
                    onOpen(id)
                }
            },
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
    editing: Boolean,
    building: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onBuild: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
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
                if (editing) "Edit Space" else "Build a Space",
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold,
                color = HopaColor.TextPrimary,
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                "Describe a small game or tool. HOPA writes one HTML page and runs it locally.",
                fontSize = 12.sp,
                color = HopaColor.TextSecondary,
            )
            Spacer(modifier = Modifier.height(12.dp))
            OutlinedTextField(
                value = prompt,
                onValueChange = onPromptChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(150.dp),
                label = { Text("What should HOPA build?") },
                placeholder = { Text("A two-player dice race with unicorns…") },
                enabled = !building,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Suggestion("Dice race") {
                    onPromptChange(
                        "A two-player turn-based dice race. Big buttons, bright colours, works on a phone.",
                    )
                }
                Suggestion("Memory") {
                    onPromptChange(
                        "A memory card game with emoji, three difficulty levels and a restart button.",
                    )
                }
                Suggestion("Habit") {
                    onPromptChange(
                        "A simple weekly habit tracker with checkmarks and a reset for the week.",
                    )
                }
            }
            if (building) {
                Spacer(modifier = Modifier.height(14.dp))
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = HopaColor.Primary,
                )
                Text(
                    "HOPA is building…",
                    fontSize = 11.sp,
                    color = HopaColor.TextSecondary,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            error?.let {
                Spacer(modifier = Modifier.height(10.dp))
                Text(it, fontSize = 12.sp, color = HopaColor.Danger)
            }
            Spacer(modifier = Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onDismiss, enabled = !building) { Text("Cancel") }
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
                            else -> "Build"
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
