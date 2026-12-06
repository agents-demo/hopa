package com.hopa.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hopa.ui.component.HopaTopBar
import com.hopa.ui.theme.HopaColor

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SelfCheckScreen(
    state: SelfCheckUiState,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onDeleteAll: () -> Unit,
) {
    var confirmDelete by remember { mutableStateOf(false) }

    Scaffold(
        containerColor = HopaColor.Bg,
        topBar = {
            HopaTopBar {
                IconButton(onClick = onBack) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = HopaColor.TextPrimary,
                    )
                }
                Text(
                    "Diagnostics",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Medium,
                    color = HopaColor.TextPrimary,
                )
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(HopaColor.Surface, RoundedCornerShape(14.dp))
                    .border(1.dp, HopaColor.Divider, RoundedCornerShape(14.dp))
                    .padding(14.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Model", fontSize = 13.sp, color = HopaColor.TextHint)
                    Text(state.model, fontSize = 15.sp, color = HopaColor.TextPrimary)
                    Text(state.provider, fontSize = 11.sp, color = HopaColor.TextHint)
                }
            }
            CheckRow(
                title = "PC bridge",
                value = when {
                    state.bridgeUrl.isBlank() -> "Not configured"
                    state.bridgeOk == true -> "Connected"
                    state.bridgeOk == false -> "Unreachable"
                    else -> "Not checked"
                },
                ok = state.bridgeOk == true,
                detail = state.bridgeUrl.ifBlank { " " },
            )
            CheckRow(
                title = "On-device accessibility",
                value = when {
                    state.accessibilityEnabled && state.accessibilityLive -> "Enabled and connected"
                    state.accessibilityEnabled -> "Enabled, not connected"
                    else -> "Off"
                },
                ok = state.accessibilityLive,
                detail = " ",
            )

            SectionLabel("LAST TURN")
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(HopaColor.Surface, RoundedCornerShape(12.dp))
                    .border(1.dp, HopaColor.Divider, RoundedCornerShape(12.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                if (state.lastTurnSource.isBlank()) {
                    Text("No turn in this process", fontSize = 13.sp, color = HopaColor.TextHint)
                } else {
                    Text(
                        state.lastTurnSource,
                        fontSize = 15.sp,
                        color = HopaColor.TextPrimary,
                    )
                    Text(
                        "Result: ${state.lastTurnError.ifBlank { "clean" }}",
                        fontSize = 12.sp,
                        color = if (state.lastTurnError.isBlank()) {
                            HopaColor.Success
                        } else {
                            HopaColor.Danger
                        },
                    )
                    Text(
                        "${state.lastTurnMillis} ms · ${state.lastTurnTokens} tokens",
                        fontSize = 11.sp,
                        color = HopaColor.TextHint,
                    )
                    Text(
                        "Surface: ${state.surface.ifBlank { "none" }}",
                        fontSize = 11.sp,
                        color = HopaColor.TextHint,
                    )
                }
            }

            SectionLabel("THIS PROCESS")
            CheckRow(
                title = "StrictMode",
                value = if (state.strictCount == 1) {
                    "1 violation"
                } else {
                    "${state.strictCount} violations"
                },
                ok = state.strictCount == 0,
                detail = state.lastStrict.ifBlank { " " },
            )
            val crash = state.crash.replace('\t', '·')
            CheckRow(
                title = "Last crash or ANR",
                value = when {
                    crash.isNotBlank() -> crash
                    state.exitInfo.isNotBlank() -> state.exitInfo
                    else -> "None recorded"
                },
                ok = crash.isBlank() && state.exitInfo.isBlank(),
                detail = if (crash.isNotBlank() && state.exitInfo.isNotBlank()) {
                    state.exitInfo
                } else {
                    " "
                },
            )

            SectionLabel("DATA")
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(HopaColor.Surface, RoundedCornerShape(12.dp))
                    .border(1.dp, HopaColor.Divider, RoundedCornerShape(12.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    "${state.sessions} chats · ${state.records} runs · ${state.snapshots} snapshots",
                    fontSize = 12.sp,
                    color = HopaColor.TextPrimary,
                )
                Text(
                    "${state.notifications} notifications · ${state.comparisons} comparisons",
                    fontSize = 12.sp,
                    color = HopaColor.TextPrimary,
                )
                Text(
                    "${state.grants} grants · ${state.linked} linked accounts · ${state.recipes} recipes",
                    fontSize = 12.sp,
                    color = HopaColor.TextPrimary,
                )
                Text(
                    "${state.facts} facts · ${state.skills} skills",
                    fontSize = 12.sp,
                    color = HopaColor.TextPrimary,
                )
            }
            CheckRow(
                title = "Token budget",
                value = if (state.tokensPerDay > 0) {
                    "${state.tokensToday} of ${state.tokensPerDay} today"
                } else {
                    "${state.tokensToday} today · no daily cap"
                },
                ok = !state.tokenWarning,
                detail = if (state.tokenWarning) {
                    "Near the daily cap; the next turn can be refused."
                } else if (state.tokensPerTurn > 0) {
                    "Stops a turn at ${state.tokensPerTurn} tokens."
                } else {
                    "No per-turn cap."
                },
            )

            Button(
                onClick = onRetry,
                enabled = !state.checking && !state.deleting,
                modifier = Modifier.padding(top = 8.dp),
            ) {
                Text(if (state.checking) "Checking…" else "Run self-check")
            }
            Button(
                onClick = { confirmDelete = true },
                enabled = !state.deleting,
                colors = ButtonDefaults.buttonColors(containerColor = HopaColor.Danger),
            ) {
                Text(if (state.deleting) "Deleting…" else "Delete personal data")
            }
            if (state.deleted) {
                Text(
                    "Personal data deleted.",
                    fontSize = 12.sp,
                    color = HopaColor.Success,
                )
            }
            Text(
                "Clears chats, runs, snapshots, notifications, comparisons, grants, linked " +
                    "accounts, recipes, memory, skills, usage and the token budget. Keystore " +
                    "tokens are removed; local models stay.",
                fontSize = 10.5.sp,
                color = HopaColor.TextHint,
            )
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete personal data?") },
            text = {
                Text(
                    "Chats, runs, snapshots, notifications, comparisons, grants, linked " +
                        "accounts, recipes, memory, skills and usage will be removed. " +
                        "This cannot be undone.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDelete = false
                        onDeleteAll()
                    },
                ) {
                    Text("Delete", color = HopaColor.Danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun SectionLabel(label: String) {
    Text(
        text = label,
        fontSize = 10.sp,
        color = HopaColor.TextHint,
        letterSpacing = 0.6.sp,
        modifier = Modifier.padding(top = 10.dp),
    )
}

@Composable
private fun CheckRow(title: String, value: String, ok: Boolean, detail: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(HopaColor.Surface, RoundedCornerShape(12.dp))
            .border(1.dp, HopaColor.Divider, RoundedCornerShape(12.dp))
            .padding(14.dp),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 13.sp, color = HopaColor.TextHint)
            Text(
                value,
                fontSize = 15.sp,
                color = if (ok) HopaColor.Success else HopaColor.Warning,
            )
            Text(detail, fontSize = 11.sp, color = HopaColor.TextHint)
        }
    }
}
