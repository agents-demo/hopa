package com.hopa.app.feature.shell

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hopa.app.link.remote.TaskSendState
import com.hopa.backend.link.TaskDraft

/**
 * The phone's one composer for the other direction: pick a household device,
 * type a goal, and the goal travels sealed. One dialog, no navigation entry.
 *
 * [SendTaskTrigger] is the small chip the shell shows while this phone is
 * signed in; it only opens this sheet.
 */
@Composable
fun SendTaskSheet(onDismiss: () -> Unit) {
    val viewModel: SendTaskViewModel = hiltViewModel()
    val devices by viewModel.devices.collectAsStateWithLifecycle()
    val loading by viewModel.loading.collectAsStateWithLifecycle()
    val error by viewModel.error.collectAsStateWithLifecycle()
    val sendState by viewModel.sendState.collectAsStateWithLifecycle()

    var selectedId by rememberSaveable { mutableStateOf("") }
    var goal by rememberSaveable { mutableStateOf("") }

    LaunchedEffect(Unit) { viewModel.open() }
    LaunchedEffect(devices) {
        if (devices.none { it.id == selectedId }) {
            selectedId = devices.firstOrNull()?.id.orEmpty()
        }
    }

    val target = devices.firstOrNull { it.id == selectedId }
    val status = when (val state = sendState) {
        TaskSendState.Idle -> ""
        is TaskSendState.Sending -> "Sending to ${state.toName}…"
        is TaskSendState.Sent -> "Sent to ${state.toName}"
        is TaskSendState.Replied -> "${state.toName}: ${state.text}"
        is TaskSendState.Failed -> state.code
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Send a task to your computer") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when {
                    loading -> CircularProgressIndicator(modifier = Modifier.padding(8.dp))
                    error != null -> {
                        Text(error.orEmpty(), fontSize = 12.sp)
                        TextButton(onClick = viewModel::retry) { Text("Try again") }
                    }
                    devices.isEmpty() -> Text("No computer is in your household yet.", fontSize = 12.sp)
                    else -> devices.forEach { device ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { selectedId = device.id }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = device.id == selectedId, onClick = { selectedId = device.id })
                            Column(modifier = Modifier.padding(start = 4.dp)) {
                                Text(device.name.ifBlank { device.id })
                                Text(device.platform, fontSize = 10.sp)
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = goal,
                    onValueChange = { next ->
                        if (next.length <= TaskDraft.MAX_GOAL_CHARS) goal = next
                    },
                    label = { Text("What should it do?") },
                    singleLine = false,
                    maxLines = 4,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (status.isNotBlank()) {
                    Text(status, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { target?.let { viewModel.send(it.id, it.name, goal.trim()) } },
                enabled = target != null &&
                    goal.isNotBlank() &&
                    !loading &&
                    sendState !is TaskSendState.Sending,
            ) {
                Text("Send")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}
