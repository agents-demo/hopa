package com.hopa.feature.spaces

import android.text.format.DateUtils
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hopa.spaces.SpaceSummary
import com.hopa.ui.component.HopaMascot
import com.hopa.ui.component.HopaTopBar
import com.hopa.ui.theme.HopaColor
import kotlin.math.absoluteValue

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
            "Create a game or tool",
            fontSize = 20.sp,
            fontWeight = FontWeight.SemiBold,
            color = HopaColor.TextPrimary,
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            "Describe it. HOPA builds it and runs it on your phone.",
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
            Text("Create")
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
        onClick = onOpen,
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = HopaColor.Surface),
        border = BorderStroke(1.dp, HopaColor.Divider),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, top = 14.dp, bottom = 14.dp, end = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            GameTile(space)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    space.title,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = HopaColor.TextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    "v${space.version} · ${relativeTime(space.updatedAt)}",
                    fontSize = 11.sp,
                    color = HopaColor.TextHint,
                )
            }
            Box {
                IconButton(
                    onClick = { menu = true },
                    modifier = Modifier.size(40.dp),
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
                        text = { Text("Edit") },
                        onClick = {
                            menu = false
                            onEdit()
                        },
                    )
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

@Composable
private fun GameTile(space: SpaceSummary) {
    val colors = tileColors(space.id)
    Box(
        modifier = Modifier
            .size(52.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Brush.linearGradient(colors)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            space.glyph.ifBlank { space.title.take(1).uppercase() },
            fontSize = 24.sp,
        )
    }
}

private fun tileColors(id: String): List<Color> {
    val palettes = listOf(
        listOf(Color(0xFFFFB067), Color(0xFFE86A2A)),
        listOf(Color(0xFF8AB8FF), Color(0xFF4A6BE0)),
        listOf(Color(0xFF74D3A2), Color(0xFF2B7D57)),
        listOf(Color(0xFFD9A7FF), Color(0xFF7A4AC0)),
    )
    return palettes[id.hashCode().absoluteValue % palettes.size]
}

private fun relativeTime(millis: Long): String = DateUtils.getRelativeTimeSpanString(
    millis,
    System.currentTimeMillis(),
    DateUtils.MINUTE_IN_MILLIS,
).toString()
