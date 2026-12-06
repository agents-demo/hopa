package com.hopa.feature.spaces

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hopa.spaces.SpaceSummary
import com.hopa.ui.component.HopaMascot
import com.hopa.ui.component.HopaTopBar
import com.hopa.ui.theme.HopaColor
import java.text.DateFormat
import java.util.Date

/** The library itself, stateless so it can be rendered in a screenshot test. */
@Composable
fun SpacesLibraryScreen(
    state: SpacesUiState,
    onBack: () -> Unit,
    onCreate: () -> Unit,
    onOpen: (String) -> Unit,
    onEdit: (SpaceSummary) -> Unit,
    onDuplicate: (SpaceSummary) -> Unit,
    onHistory: (SpaceSummary) -> Unit,
    onDelete: (SpaceSummary) -> Unit,
) {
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
                    "Spaces",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Medium,
                    color = HopaColor.TextPrimary,
                )
                Spacer(modifier = Modifier.weight(1f))
                IconButton(onClick = onCreate) {
                    Icon(Icons.Default.Add, contentDescription = "New Space", tint = HopaColor.Primary)
                }
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            state.notice?.let { notice ->
                Text(
                    notice,
                    fontSize = 11.sp,
                    color = HopaColor.TextSecondary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            Box(modifier = Modifier.weight(1f)) {
                when {
                    state.loading -> Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(color = HopaColor.Primary)
                    }

                    state.spaces.isEmpty() -> EmptySpaces(
                        modifier = Modifier.fillMaxSize(),
                        onCreate = onCreate,
                    )

                    else -> LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(state.spaces, key = { it.id }) { space ->
                            SpaceCard(
                                space = space,
                                onOpen = { onOpen(space.id) },
                                onEdit = { onEdit(space) },
                                onDuplicate = { onDuplicate(space) },
                                onHistory = { onHistory(space) },
                                onDelete = { onDelete(space) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptySpaces(
    modifier: Modifier = Modifier,
    onCreate: () -> Unit,
) {
    Column(
        modifier = modifier.padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        HopaMascot(sizeDp = 96.dp)
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            "Describe a game or tool",
            fontSize = 20.sp,
            fontWeight = FontWeight.SemiBold,
            color = HopaColor.TextPrimary,
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            "HOPA builds it as a small Space you can play right here.",
            fontSize = 13.sp,
            color = HopaColor.TextSecondary,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(18.dp))
        Button(
            onClick = onCreate,
            colors = ButtonDefaults.buttonColors(
                containerColor = HopaColor.Primary,
                contentColor = HopaColor.OnPrimary,
            ),
        ) {
            Text("Create a Space")
        }
    }
}

@Composable
private fun SpaceCard(
    space: SpaceSummary,
    onOpen: () -> Unit,
    onEdit: () -> Unit,
    onDuplicate: () -> Unit,
    onHistory: () -> Unit,
    onDelete: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = HopaColor.Surface),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HopaMascot(sizeDp = 42.dp)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    space.title,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = HopaColor.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "v${space.version} · ${date(space.updatedAt)}",
                    fontSize = 11.sp,
                    color = HopaColor.TextHint,
                    modifier = Modifier.padding(top = 2.dp),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick = onOpen) { Text("Play", fontSize = 12.sp) }
                    TextButton(onClick = onEdit) { Text("Edit", fontSize = 12.sp) }
                    Box {
                        IconButton(
                            onClick = { menu = true },
                            modifier = Modifier.size(36.dp),
                        ) {
                            Icon(
                                Icons.Default.MoreVert,
                                contentDescription = "More actions",
                                tint = HopaColor.TextHint,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        DropdownMenu(
                            expanded = menu,
                            onDismissRequest = { menu = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text("Duplicate") },
                                onClick = {
                                    menu = false
                                    onDuplicate()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("History") },
                                onClick = {
                                    menu = false
                                    onHistory()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Delete", color = HopaColor.Danger) },
                                onClick = {
                                    menu = false
                                    onDelete()
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun date(millis: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(millis))
