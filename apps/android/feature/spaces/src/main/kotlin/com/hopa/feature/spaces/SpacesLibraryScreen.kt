package com.hopa.feature.spaces

import android.text.format.DateUtils
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hopa.spaces.SpaceKind
import com.hopa.spaces.SpaceLibrary
import com.hopa.spaces.SpaceSummary
import com.hopa.spaces.SpacesFilter
import com.hopa.spaces.SpacesSort
import com.hopa.ui.component.HopaMascot
import com.hopa.ui.component.HopaTopBar
import com.hopa.ui.theme.HopaColor

/**
 * The library: search, chips, a Continue row and a grid of tiles. Stateless so
 * a screenshot test can render it without storage.
 */
@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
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
    onRename: (String, String) -> Unit,
    onUndoDelete: () -> Unit,
    onEvent: (SpacesEvent) -> Unit,
) {
    var sheetFor by remember { mutableStateOf<SpaceSummary?>(null) }
    var deleting by remember { mutableStateOf<Set<String>?>(null) }
    var renaming by remember { mutableStateOf<SpaceSummary?>(null) }
    var renameText by remember { mutableStateOf("") }
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(state.undoCount) {
        if (state.undoCount > 0) {
            val message = if (state.undoCount == 1) {
                "Space deleted"
            } else {
                "${state.undoCount} Spaces deleted"
            }
            val result = snackbar.showSnackbar(
                message = message,
                actionLabel = "Undo",
                duration = SnackbarDuration.Short,
            )
            if (result == SnackbarResult.ActionPerformed) onUndoDelete()
        }
    }

    Scaffold(
        containerColor = HopaColor.Bg,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            if (state.selecting) {
                val allPinned = state.spaces
                    .filter { it.id in state.selection }
                    .all { it.pinned }
                SelectionBar(
                    count = state.selection.size,
                    allPinned = allPinned,
                    onClose = { onEvent(SpacesEvent.ClearSelection) },
                    onPin = {
                        onEvent(SpacesEvent.SetPinned(state.selection, !allPinned))
                    },
                    onDelete = { deleting = state.selection },
                )
            } else {
                LibraryBar(
                    layout = state.layout,
                    sort = state.sort,
                    onBack = onBack,
                    onToggleLayout = { onEvent(SpacesEvent.ToggleLayout) },
                    onSort = { onEvent(SpacesEvent.SortBy(it)) },
                )
            }
        },
        floatingActionButton = {
            if (!state.selecting) {
                FloatingActionButton(
                    onClick = onCreate,
                    containerColor = HopaColor.Primary,
                    contentColor = HopaColor.OnPrimary,
                    shape = RoundedCornerShape(18.dp),
                ) {
                    Icon(Icons.Default.Add, contentDescription = "New Space")
                }
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding(),
        ) {
            state.notice?.let { notice ->
                Text(
                    notice,
                    fontSize = 11.sp,
                    color = HopaColor.TextSecondary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                )
            }
            SearchPill(
                query = state.query,
                onQuery = { onEvent(SpacesEvent.Query(it)) },
            )
            FilterChips(
                selected = state.filter,
                onSelect = { onEvent(SpacesEvent.FilterBy(it)) },
            )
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

                    state.matching.isEmpty() -> NoResults(
                        modifier = Modifier.fillMaxSize(),
                        query = state.query,
                        filter = state.filter,
                        onClear = {
                            onEvent(SpacesEvent.Query(""))
                            onEvent(SpacesEvent.FilterBy(SpacesFilter.ALL))
                        },
                    )

                    else -> SpaceList(
                        state = state,
                        onOpen = onOpen,
                        onLongPress = { sheetFor = it },
                        onEvent = onEvent,
                        onReviewStale = { onEvent(SpacesEvent.ReviewStale(it)) },
                    )
                }
            }
        }
    }

    sheetFor?.let { space ->
        ItemSheet(
            space = space,
            onOpen = {
                sheetFor = null
                onOpen(space.id)
            },
            onEdit = {
                sheetFor = null
                onEdit(space)
            },
            onDuplicate = {
                sheetFor = null
                onDuplicate(space)
            },
            onHistory = {
                sheetFor = null
                onHistory(space)
            },
            onPin = {
                sheetFor = null
                onEvent(SpacesEvent.SetPinned(setOf(space.id), !space.pinned))
            },
            onMoveKind = {
                sheetFor = null
                onEvent(
                    SpacesEvent.SetKind(
                        space.id,
                        if (space.kind == SpaceKind.GAME) SpaceKind.TOOL else SpaceKind.GAME,
                    ),
                )
            },
            onSelect = {
                sheetFor = null
                onEvent(SpacesEvent.Select(space.id))
            },
            onRename = {
                sheetFor = null
                renameText = space.title
                renaming = space
            },
            onDelete = {
                sheetFor = null
                onDelete(space)
            },
            onDismiss = { sheetFor = null },
        )
    }

    deleting?.let { ids ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(if (ids.size == 1) "Delete this Space?" else "Delete ${ids.size} Spaces?") },
            text = {
                Text(
                    if (ids.size == 1) {
                        "It will be removed from this phone. You can undo right after."
                    } else {
                        "They will be removed from this phone. You can undo right after."
                    },
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onEvent(SpacesEvent.Delete(ids))
                    deleting = null
                }) { Text("Delete", color = HopaColor.Danger) }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }) { Text("Cancel") }
            },
        )
    }

    renaming?.let { space ->
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Rename Space") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    singleLine = true,
                    label = { Text("Name") },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onRename(space.id, renameText)
                        renaming = null
                    },
                    enabled = renameText.isNotBlank(),
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { renaming = null }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun LibraryBar(
    layout: SpacesLayout,
    sort: SpacesSort,
    onBack: () -> Unit,
    onToggleLayout: () -> Unit,
    onSort: (SpacesSort) -> Unit,
) {
    var sortMenu by remember { mutableStateOf(false) }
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
        IconButton(onClick = onToggleLayout) {
            Icon(
                if (layout == SpacesLayout.GRID) {
                    Icons.AutoMirrored.Filled.List
                } else {
                    Icons.Default.GridView
                },
                contentDescription = if (layout == SpacesLayout.GRID) "Show as list" else "Show as grid",
                tint = HopaColor.TextSecondary,
                modifier = Modifier.size(20.dp),
            )
        }
        Box {
            IconButton(onClick = { sortMenu = true }) {
                Icon(
                    Icons.AutoMirrored.Filled.Sort,
                    contentDescription = "Sort",
                    tint = HopaColor.TextSecondary,
                    modifier = Modifier.size(20.dp),
                )
            }
            DropdownMenu(expanded = sortMenu, onDismissRequest = { sortMenu = false }) {
                SpacesSort.entries.forEach { option ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                option.label() + if (option == sort) "  ✓" else "",
                                color = if (option == sort) HopaColor.Primary else HopaColor.TextPrimary,
                            )
                        },
                        onClick = {
                            sortMenu = false
                            onSort(option)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun SelectionBar(
    count: Int,
    allPinned: Boolean,
    onClose: () -> Unit,
    onPin: () -> Unit,
    onDelete: () -> Unit,
) {
    HopaTopBar {
        IconButton(onClick = onClose) {
            Icon(Icons.Default.Close, contentDescription = "Cancel selection", tint = HopaColor.TextPrimary)
        }
        Text(
            "$count selected",
            fontSize = 16.sp,
            fontWeight = FontWeight.Medium,
            color = HopaColor.TextPrimary,
        )
        Spacer(modifier = Modifier.weight(1f))
        IconButton(onClick = onPin) {
            Icon(
                Icons.Default.PushPin,
                contentDescription = if (allPinned) "Unpin" else "Pin",
                tint = if (allPinned) HopaColor.Primary else HopaColor.TextSecondary,
                modifier = Modifier.size(20.dp),
            )
        }
        IconButton(onClick = onDelete) {
            Icon(
                Icons.Default.DeleteOutline,
                contentDescription = "Delete",
                tint = HopaColor.Danger,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

@Composable
private fun SearchPill(query: String, onQuery: (String) -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(shape)
            .background(HopaColor.Surface)
            .border(BorderStroke(1.dp, HopaColor.Divider), shape)
            .padding(start = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Default.Search,
            contentDescription = null,
            tint = HopaColor.TextHint,
            modifier = Modifier.size(18.dp),
        )
        BasicTextField(
            value = query,
            onValueChange = onQuery,
            singleLine = true,
            textStyle = TextStyle(fontSize = 14.sp, color = HopaColor.TextPrimary),
            cursorBrush = SolidColor(HopaColor.Primary),
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 10.dp, vertical = 13.dp),
            decorationBox = { inner ->
                if (query.isEmpty()) {
                    Text("Search Spaces", fontSize = 14.sp, color = HopaColor.TextHint)
                }
                inner()
            },
        )
        if (query.isNotEmpty()) {
            IconButton(onClick = { onQuery("") }, modifier = Modifier.size(36.dp)) {
                Icon(
                    Icons.Default.Close,
                    contentDescription = "Clear search",
                    tint = HopaColor.TextHint,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun FilterChips(selected: SpacesFilter, onSelect: (SpacesFilter) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        SpacesFilter.entries.forEach { filter ->
            Chip(
                label = filter.label(),
                selected = filter == selected,
                onClick = { onSelect(filter) },
            )
        }
    }
}

@Composable
private fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(if (selected) HopaColor.Primary else HopaColor.Surface)
            .border(
                BorderStroke(1.dp, if (selected) HopaColor.Primary else HopaColor.Divider),
                CircleShape,
            )
            .combinedClickable(onClick = onClick, onLongClick = onClick)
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SpaceList(
    state: SpacesUiState,
    onOpen: (String) -> Unit,
    onLongPress: (SpaceSummary) -> Unit,
    onEvent: (SpacesEvent) -> Unit,
    onReviewStale: (Set<String>) -> Unit,
) {
    LazyVerticalGrid(
        columns = if (state.layout == SpacesLayout.GRID) {
            GridCells.Adaptive(minSize = 104.dp)
        } else {
            GridCells.Fixed(1)
        },
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 96.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (state.continueRow.size >= 2) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                ContinueRow(state.continueRow, onOpen)
            }
        }
        val continueIds = state.continueRow.mapTo(HashSet()) { it.id }
        state.sections.forEach { section ->
            val rest = section.spaces.filterNot { it.id in continueIds }
            if (rest.isEmpty()) return@forEach
            section.label?.let { label ->
                item(span = { GridItemSpan(maxLineSpan) }, key = "header-$label") {
                    SectionHeader(label)
                }
            }
            items(rest, key = { it.id }) { space ->
                val selected = space.id in state.selection
                val onClick = {
                    if (state.selecting) {
                        onEvent(SpacesEvent.Select(space.id))
                    } else {
                        onOpen(space.id)
                    }
                }
                val onLongClick = {
                    if (state.selecting) {
                        onEvent(SpacesEvent.Select(space.id))
                    } else {
                        onLongPress(space)
                    }
                }
                if (state.layout == SpacesLayout.GRID) {
                    GridCard(space, state.selecting, selected, onClick, onLongClick)
                } else {
                    ListCard(space, state.selecting, selected, onClick, onLongClick)
                }
            }
        }
        if (!state.browsing) {
            val stale = state.stale
            if (stale.isNotEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }, key = "stale") {
                    CleanupRow(
                        count = stale.size,
                        onReview = { onReviewStale(stale.mapTo(HashSet()) { it.id }) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(label: String) {
    Text(
        label,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 0.6.sp,
        color = HopaColor.TextHint,
        modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
    )
}

@Composable
private fun ContinueRow(spaces: List<SpaceSummary>, onOpen: (String) -> Unit) {
    Column {
        SectionHeader("Continue")
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(spaces, key = { it.id }) { space ->
                Column(
                    modifier = Modifier
                        .width(116.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .combinedClickable(
                            onClick = { onOpen(space.id) },
                            onLongClick = { onOpen(space.id) },
                        ),
                ) {
                    Box {
                        GameTile(space, size = 116.dp, radius = 22.dp)
                        if (space.pinned) {
                            PinBadge(modifier = Modifier.align(Alignment.TopStart).padding(6.dp))
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        space.title,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = HopaColor.TextPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.heightIn(min = 30.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun GridCard(
    space: SpaceSummary,
    selecting: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(18.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(2.dp),
    ) {
        Box {
            GameTile(space, size = null, radius = 18.dp)
            if (space.pinned && !selecting) {
                PinBadge(modifier = Modifier.align(Alignment.TopStart).padding(6.dp))
            }
            if (selecting) {
                SelectionMark(
                    selected = selected,
                    modifier = Modifier.align(Alignment.TopEnd).padding(6.dp),
                )
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            space.title,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = HopaColor.TextPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 30.dp)
                .padding(horizontal = 2.dp),
        )
        Text(
            relativeTime(space.lastOpenedAt ?: space.updatedAt),
            fontSize = 9.5.sp,
            color = HopaColor.TextHint,
            modifier = Modifier.padding(horizontal = 2.dp),
            maxLines = 1,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ListCard(
    space: SpaceSummary,
    selecting: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = HopaColor.Surface),
        border = BorderStroke(1.dp, if (selected) HopaColor.Primary else HopaColor.Divider),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .padding(start = 14.dp, top = 14.dp, bottom = 14.dp, end = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.Top,
        ) {
            if (selecting) {
                SelectionMark(selected = selected, modifier = Modifier.padding(top = 14.dp))
            }
            GameTile(space, size = 52.dp, radius = 16.dp)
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
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (space.pinned) {
                        Icon(
                            Icons.Default.PushPin,
                            contentDescription = null,
                            tint = HopaColor.Primary,
                            modifier = Modifier
                                .size(12.dp)
                                .padding(end = 2.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                    }
                    Text(
                        "v${space.version} · ${relativeTime(space.lastOpenedAt ?: space.updatedAt)}",
                        fontSize = 11.sp,
                        color = HopaColor.TextHint,
                    )
                }
            }
            if (!selecting) {
                IconButton(onClick = onLongClick, modifier = Modifier.size(40.dp)) {
                    Icon(
                        Icons.Default.MoreVert,
                        contentDescription = "More actions",
                        tint = HopaColor.TextHint,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun GameTile(
    space: SpaceSummary,
    size: Dp?,
    radius: Dp,
) {
    val colors = tileColors(space.id)
    val modifier = if (size == null) {
        Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
    } else {
        Modifier.size(size)
    }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(radius))
            .background(Brush.linearGradient(colors)),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            space.glyph.ifBlank { space.title.take(1).uppercase() },
            fontSize = if (size == null) 36.sp else 24.sp,
        )
    }
}

@Composable
private fun PinBadge(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(22.dp)
            .clip(CircleShape)
            .background(Color.Black.copy(alpha = 0.32f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.Default.PushPin,
            contentDescription = "Pinned",
            tint = Color.White,
            modifier = Modifier.size(12.dp),
        )
    }
}

@Composable
private fun SelectionMark(selected: Boolean, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(22.dp)
            .clip(CircleShape)
            .background(if (selected) HopaColor.Primary else Color.Black.copy(alpha = 0.28f))
            .border(1.dp, Color.White.copy(alpha = 0.75f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Icon(
                Icons.Default.Check,
                contentDescription = "Selected",
                tint = HopaColor.OnPrimary,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

@Composable
private fun CleanupRow(count: Int, onReview: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(HopaColor.SurfaceAlt)
            .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "$count Spaces not opened in ${SpaceLibrary.STALE_DAYS.toInt()} days",
            fontSize = 12.sp,
            color = HopaColor.TextSecondary,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onReview) { Text("Review") }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ItemSheet(
    space: SpaceSummary,
    onOpen: () -> Unit,
    onEdit: () -> Unit,
    onDuplicate: () -> Unit,
    onHistory: () -> Unit,
    onPin: () -> Unit,
    onMoveKind: () -> Unit,
    onRename: () -> Unit,
    onSelect: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = HopaColor.Surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(bottom = 12.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                GameTile(space, size = 44.dp, radius = 14.dp)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        space.title,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = HopaColor.TextPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        "v${space.version} · ${relativeTime(space.lastOpenedAt ?: space.updatedAt)}",
                        fontSize = 11.sp,
                        color = HopaColor.TextHint,
                    )
                }
            }
            SheetAction("Open", onOpen)
            SheetAction("Edit prompt", onEdit)
            SheetAction("Rename", onRename)
            SheetAction("Duplicate", onDuplicate)
            SheetAction("Version history", onHistory)
            SheetAction(if (space.pinned) "Unpin" else "Pin to top", onPin)
            SheetAction(
                if (space.kind == SpaceKind.GAME) "Move to Tools" else "Move to Games",
                onMoveKind,
            )
            SheetAction("Select", onSelect)
            SheetAction("Delete", onDelete, danger = true)
        }
    }
}

@Composable
private fun SheetAction(label: String, onClick: () -> Unit, danger: Boolean = false) {
    Text(
        label,
        fontSize = 15.sp,
        color = if (danger) HopaColor.Danger else HopaColor.TextPrimary,
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp),
    )
}

@Composable
private fun EmptySpaces(modifier: Modifier = Modifier, onCreate: () -> Unit) {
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
private fun NoResults(
    modifier: Modifier = Modifier,
    query: String,
    filter: SpacesFilter,
    onClear: () -> Unit,
) {
    Column(
        modifier = modifier.padding(horizontal = 24.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Top,
    ) {
        Text(
            if (query.isBlank()) "No ${filter.label().lowercase()} yet" else "Nothing matches “$query”",
            fontSize = 16.sp,
            fontWeight = FontWeight.Medium,
            color = HopaColor.TextPrimary,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            "Search checks the title and the description you wrote.",
            fontSize = 12.sp,
            color = HopaColor.TextSecondary,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(14.dp))
        TextButton(onClick = onClear) { Text("Show all Spaces") }
    }
}

private fun SpacesFilter.label(): String = when (this) {
    SpacesFilter.ALL -> "All"
    SpacesFilter.GAMES -> "Games"
    SpacesFilter.TOOLS -> "Tools"
    SpacesFilter.PINNED -> "Pinned"
}

private fun SpacesSort.label(): String = when (this) {
    SpacesSort.RECENTLY_USED -> "Recently used"
    SpacesSort.NEWEST -> "Newest"
    SpacesSort.ALPHABETICAL -> "A–Z"
}

private fun tileColors(id: String): List<Color> {
    val palettes = listOf(
        listOf(Color(0xFFFFB067), Color(0xFFE86A2A)),
        listOf(Color(0xFF8AB8FF), Color(0xFF4A6BE0)),
        listOf(Color(0xFF74D3A2), Color(0xFF2B7D57)),
        listOf(Color(0xFFD9A7FF), Color(0xFF7A4AC0)),
    )
    val seed = id.replace("-", "").take(8).toLongOrNull(16) ?: 0L
    return palettes[(seed % palettes.size).toInt()]
}

private fun relativeTime(millis: Long): String = DateUtils.getRelativeTimeSpanString(
    millis,
    System.currentTimeMillis(),
    DateUtils.MINUTE_IN_MILLIS,
).toString()
