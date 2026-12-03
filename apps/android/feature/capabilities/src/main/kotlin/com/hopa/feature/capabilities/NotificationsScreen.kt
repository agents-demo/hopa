package com.hopa.feature.capabilities

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hopa.stores.DigestEntry
import com.hopa.ui.component.HopaPageHeader
import com.hopa.ui.theme.HopaColor
import java.text.DateFormat
import java.util.Date

/** Today's alerts from the apps the person allowed, and the opt-in list itself. */
@Composable
fun NotificationsScreen(
    state: NotificationsUiState,
    onBack: () -> Unit,
    onToggle: (String, Boolean) -> Unit,
    onClearOne: (Long) -> Unit,
    onClearAll: () -> Unit,
    onRunAction: (DigestEntry, Int, String?) -> Unit,
) {
    var replyTo by remember { mutableStateOf<Pair<DigestEntry, Int>?>(null) }
    var replyText by remember { mutableStateOf("") }

    Scaffold(
        containerColor = HopaColor.Bg,
        topBar = {
            HopaPageHeader(title = stringResource(R.string.notifications_title), onBack = onBack)
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(top = 12.dp, bottom = 24.dp),
        ) {
            item {
                ConsentCard()
            }
            if (state.notice.isNotBlank()) {
                item {
                    Text(
                        text = state.notice,
                        fontSize = 12.sp,
                        color = HopaColor.TextSecondary,
                    )
                }
            }
            item {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SectionLabel(
                        stringResource(R.string.notifications_today),
                        modifier = Modifier.weight(1f),
                    )
                    if (state.entries.isNotEmpty()) {
                        TextButton(onClick = onClearAll) {
                            Text(
                                stringResource(R.string.notifications_clear_all),
                                fontSize = 12.sp,
                                color = HopaColor.TextSecondary,
                            )
                        }
                    }
                }
            }
            if (state.loading) {
                item {
                    Text(
                        stringResource(R.string.notifications_loading),
                        fontSize = 13.sp,
                        color = HopaColor.TextHint,
                    )
                }
            } else if (state.entries.isEmpty()) {
                item {
                    Text(
                        stringResource(R.string.notifications_empty),
                        fontSize = 13.sp,
                        color = HopaColor.TextHint,
                    )
                }
            } else {
                items(state.entries) { entry ->
                    DigestRow(
                        entry = entry,
                        live = state.live[entry.key].orEmpty(),
                        onClear = { onClearOne(entry.postedAt) },
                        onAction = { index, text -> onRunAction(entry, index, text) },
                        onReply = { index ->
                            replyTo = entry to index
                            replyText = ""
                        },
                    )
                }
            }
            item {
                SectionLabel(
                    stringResource(R.string.notifications_allowed_apps),
                    modifier = Modifier.padding(top = 10.dp),
                )
            }
            items(state.apps) { app ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(HopaColor.Surface, RoundedCornerShape(14.dp))
                        .border(1.dp, HopaColor.Divider, RoundedCornerShape(14.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = app.label,
                            fontSize = 14.5.sp,
                            color = HopaColor.TextPrimary,
                        )
                        Text(
                            text = app.packageName,
                            fontSize = 10.5.sp,
                            color = HopaColor.TextHint,
                        )
                    }
                    Switch(
                        checked = app.allowed,
                        onCheckedChange = { onToggle(app.packageName, it) },
                    )
                }
            }
        }
    }

    replyTo?.let { (entry, index) ->
        AlertDialog(
            onDismissRequest = {
                replyTo = null
                replyText = ""
            },
            title = { Text(stringResource(R.string.notifications_reply)) },
            text = {
                OutlinedTextField(
                    value = replyText,
                    onValueChange = { replyText = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text(stringResource(R.string.notifications_message)) },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        replyTo = null
                        onRunAction(entry, index, replyText)
                        replyText = ""
                    },
                    enabled = replyText.isNotBlank(),
                ) {
                    Text(stringResource(R.string.notifications_send))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        replyTo = null
                        replyText = ""
                    },
                ) {
                    Text(stringResource(R.string.notifications_cancel))
                }
            },
        )
    }
}

@Composable
private fun ConsentCard() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(HopaColor.Surface, RoundedCornerShape(16.dp))
            .border(1.dp, HopaColor.Divider, RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = stringResource(R.string.notifications_consent_title),
            fontSize = 16.sp,
            fontWeight = FontWeight.Medium,
            color = HopaColor.TextPrimary,
        )
        Text(
            text = stringResource(R.string.notifications_consent_body),
            fontSize = 11.5.sp,
            color = HopaColor.TextHint,
        )
        Text(
            text = stringResource(R.string.notifications_access_note),
            fontSize = 11.sp,
            color = HopaColor.TextHint,
        )
    }
}

@Composable
private fun DigestRow(
    entry: DigestEntry,
    live: List<NotificationAction>,
    onClear: () -> Unit,
    onAction: (Int, String?) -> Unit,
    onReply: (Int) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(HopaColor.Surface, RoundedCornerShape(14.dp))
            .border(1.dp, HopaColor.Divider, RoundedCornerShape(14.dp))
            .padding(start = 14.dp, top = 10.dp, bottom = 6.dp, end = 2.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = "${entry.app} · ${time(entry.postedAt)}",
                    fontSize = 10.5.sp,
                    color = HopaColor.TextHint,
                )
                Text(
                    text = entry.title,
                    fontSize = 14.5.sp,
                    color = HopaColor.TextPrimary,
                )
            }
            IconButton(onClick = onClear) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = stringResource(R.string.notifications_clear),
                    tint = HopaColor.TextHint,
                )
            }
        }
        if (live.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                live.forEachIndexed { index, action ->
                    TextButton(
                        onClick = {
                            if (action.needsText) {
                                onReply(index)
                            } else {
                                onAction(index, null)
                            }
                        },
                    ) {
                        Text(action.label, fontSize = 12.sp)
                    }
                }
            }
        } else if (entry.actions.isNotEmpty()) {
            Text(
                text = entry.actions.joinToString(" · "),
                fontSize = 11.sp,
                color = HopaColor.TextSecondary,
                modifier = Modifier.padding(bottom = 6.dp),
            )
        }
    }
}

@Composable
private fun SectionLabel(
    label: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = label,
        fontSize = 10.sp,
        color = HopaColor.TextHint,
        letterSpacing = 0.6.sp,
        modifier = modifier,
    )
}

private fun time(millis: Long): String =
    DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(millis))
