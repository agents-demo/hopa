package com.hopa.feature.capabilities

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Scaffold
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
import com.hopa.ui.component.HopaPageHeader
import com.hopa.ui.theme.HopaColor
import java.text.DateFormat
import java.util.Date

/** The consent screen: what is granted, and how to add or revoke one. */
@Composable
fun ConnectedAppsScreen(
    state: ConnectedAppsUiState,
    onBack: () -> Unit,
    onSelect: (String) -> Unit,
    onGrant: () -> Unit,
    onRevoke: (String) -> Unit,
    onLink: (String) -> Unit,
    onUnlink: (String) -> Unit,
) {
    var pickerOpen by remember { mutableStateOf(false) }
    var pendingRevoke by remember { mutableStateOf<String?>(null) }
    val selected = state.apps.firstOrNull { it.packageName == state.selected }

    Scaffold(
        containerColor = HopaColor.Bg,
        topBar = {
            HopaPageHeader(title = stringResource(R.string.connected_title), onBack = onBack)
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
            item {
                SectionLabel(
                    stringResource(R.string.connected_granted),
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            if (state.loading) {
                item {
                    Text(
                        stringResource(R.string.connected_loading),
                        fontSize = 13.sp,
                        color = HopaColor.TextHint,
                    )
                }
            } else if (state.grants.isEmpty()) {
                item {
                    Text(
                        stringResource(R.string.connected_empty),
                        fontSize = 13.sp,
                        color = HopaColor.TextHint,
                    )
                }
            } else {
                items(state.grants) { grant ->
                    GrantCard(
                        grant = grant,
                        onRevoke = { pendingRevoke = grant.app },
                    )
                }
            }
            item {
                SectionLabel(
                    stringResource(R.string.connected_linked_accounts),
                    modifier = Modifier.padding(top = 10.dp),
                )
            }
            if (state.providers.isEmpty()) {
                item {
                    Text(
                        stringResource(R.string.connected_no_provider),
                        fontSize = 13.sp,
                        color = HopaColor.TextHint,
                    )
                }
            } else {
                items(state.providers) { provider ->
                    val account = state.linked.firstOrNull {
                        it.provider.equals(provider.id, ignoreCase = true)
                    }
                    val active = account?.active(System.currentTimeMillis()) == true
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
                                text = provider.id,
                                fontSize = 14.5.sp,
                                color = HopaColor.TextPrimary,
                            )
                            Text(
                                text = provider.app,
                                fontSize = 10.5.sp,
                                color = HopaColor.TextHint,
                            )
                            Text(
                                text = stringResource(
                                    if (active) {
                                        R.string.connected_linked
                                    } else {
                                        R.string.connected_not_linked
                                    },
                                ),
                                fontSize = 11.sp,
                                color = HopaColor.TextSecondary,
                            )
                            Text(
                                text = if (provider.operations.isEmpty()) {
                                    stringResource(R.string.connected_no_operations)
                                } else {
                                    val write = stringResource(R.string.connected_write_suffix)
                                    provider.operations.joinToString(" · ") { operation ->
                                        val suffix = if (operation.write) write else ""
                                        "${operation.id} (${operation.scope}$suffix)"
                                    }
                                },
                                fontSize = 10.5.sp,
                                color = HopaColor.TextHint,
                            )
                            state.usage[provider.id]?.let { used ->
                                Text(
                                    text = stringResource(
                                        R.string.connected_calls_today,
                                        used.today,
                                        used.perDay,
                                    ),
                                    fontSize = 10.5.sp,
                                    color = HopaColor.TextHint,
                                )
                            }
                        }
                        TextButton(
                            onClick = {
                                if (active) onUnlink(provider.id) else onLink(provider.id)
                            },
                        ) {
                            Text(
                                text = stringResource(
                                    if (active) R.string.connected_unlink else R.string.connected_link,
                                ),
                                fontSize = 12.sp,
                                color = if (active) HopaColor.Danger else HopaColor.Primary,
                            )
                        }
                    }
                }
            }
            item {
                SectionLabel(
                    stringResource(R.string.connected_grant_section),
                    modifier = Modifier.padding(top = 10.dp),
                )
            }
            item {
                GrantForm(
                    selected = selected,
                    enabled = selected != null,
                    pickerOpen = pickerOpen,
                    apps = state.apps,
                    onOpenPicker = { pickerOpen = true },
                    onDismissPicker = { pickerOpen = false },
                    onSelect = {
                        onSelect(it)
                        pickerOpen = false
                    },
                    onGrant = onGrant,
                )
            }
        }
    }

    pendingRevoke?.let { app ->
        AlertDialog(
            onDismissRequest = { pendingRevoke = null },
            title = { Text(stringResource(R.string.connected_revoke_title)) },
            text = {
                Text(stringResource(R.string.connected_revoke_body))
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingRevoke = null
                        onRevoke(app)
                    },
                ) {
                    Text(stringResource(R.string.connected_revoke), color = HopaColor.Danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingRevoke = null }) {
                    Text(stringResource(R.string.connected_cancel))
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
            text = stringResource(R.string.connected_consent_title),
            fontSize = 16.sp,
            fontWeight = FontWeight.Medium,
            color = HopaColor.TextPrimary,
        )
        Text(
            text = stringResource(R.string.connected_consent_body),
            fontSize = 11.5.sp,
            color = HopaColor.TextHint,
        )
    }
}

@Composable
private fun GrantCard(
    grant: GrantRow,
    onRevoke: () -> Unit,
) {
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
                text = grant.label,
                fontSize = 14.5.sp,
                color = HopaColor.TextPrimary,
            )
            Text(
                text = grant.app,
                fontSize = 10.5.sp,
                color = HopaColor.TextHint,
            )
            Text(
                text = if (grant.revoked) {
                    stringResource(R.string.connected_revoked)
                } else {
                    grant.scopes.joinToString(", ") + " · " + date(grant.grantedAt)
                },
                fontSize = 11.sp,
                color = HopaColor.TextSecondary,
            )
        }
        if (!grant.revoked) {
            TextButton(onClick = onRevoke) {
                Text(
                    stringResource(R.string.connected_revoke),
                    fontSize = 12.sp,
                    color = HopaColor.Danger,
                )
            }
        }
    }
}

@Composable
private fun GrantForm(
    selected: AppChoice?,
    enabled: Boolean,
    pickerOpen: Boolean,
    apps: List<AppChoice>,
    onOpenPicker: () -> Unit,
    onDismissPicker: () -> Unit,
    onSelect: (String) -> Unit,
    onGrant: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(HopaColor.Surface, RoundedCornerShape(16.dp))
            .border(1.dp, HopaColor.Divider, RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box {
            TextButton(onClick = onOpenPicker) {
                Text(
                    text = selected?.label ?: stringResource(R.string.connected_choose_app),
                    fontSize = 14.sp,
                    color = HopaColor.TextPrimary,
                )
            }
            DropdownMenu(
                expanded = pickerOpen,
                onDismissRequest = onDismissPicker,
            ) {
                apps.forEach { app ->
                    DropdownMenuItem(
                        text = { Text(app.label, fontSize = 14.sp) },
                        onClick = { onSelect(app.packageName) },
                    )
                }
            }
        }
        Text(
            text = stringResource(R.string.connected_grant_body),
            fontSize = 11.sp,
            color = HopaColor.TextHint,
        )
        Button(onClick = onGrant, enabled = enabled) {
            Text(stringResource(R.string.connected_grant_access))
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

private fun date(millis: Long): String =
    DateFormat.getDateInstance(DateFormat.SHORT).format(Date(millis))
