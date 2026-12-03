@file:OptIn(
    androidx.compose.foundation.ExperimentalFoundationApi::class,
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class,
)

package com.hopa.feature.capabilities

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.CallSplit
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hopa.capabilities.apps.AppIntentCatalog
import com.hopa.capabilities.apps.AppPermission
import com.hopa.capabilities.apps.HandoffCapability
import com.hopa.capabilities.display.client.DeclaredFunction
import com.hopa.ui.component.AppIcon
import com.hopa.ui.component.HopaPageHeader
import com.hopa.ui.theme.HopaColor
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Every installed app and what it declares: app functions, Android actions, links,
 * MIME types, permissions, components and build facts. The list paints before
 * the typed catalogue is read, so a helper round trip never hides the apps.
 */
@Composable
fun AppCapabilitiesScreen(
    state: AppCapabilitiesUiState,
    onBack: () -> Unit,
    onOpenApp: (String) -> Unit = {},
    onClearChoice: (String) -> Unit = {},
    onClearChoices: () -> Unit = {},
) {
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val app = state.apps.firstOrNull { it.packageName == selected }
    if (app == null) {
        CapabilityList(
            state = state,
            onBack = onBack,
            onOpen = { selected = it.packageName },
            onClearChoice = onClearChoice,
            onClearChoices = onClearChoices,
        )
    } else {
        CapabilityDetail(
            app = app,
            pending = state.functionsPending,
            reason = state.functionsReason,
            onBack = { selected = null },
            onOpenApp = { onOpenApp(app.packageName) },
        )
    }
}

private enum class Channel(val label: String) {
    ALL("All"),
    TYPED("Functions"),
    HANDOFF("Android"),
    LINKS("Links"),
    SYSTEM("System"),
}

@Composable
private fun CapabilityList(
    state: AppCapabilitiesUiState,
    onBack: () -> Unit,
    onOpen: (AppCapability) -> Unit,
    onClearChoice: (String) -> Unit,
    onClearChoices: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var channel by rememberSaveable { mutableStateOf(Channel.ALL) }
    var choicesOpen by rememberSaveable { mutableStateOf(false) }
    val needle = query.trim().lowercase()
    val matching = state.apps.filter { app ->
        when (channel) {
            Channel.ALL -> true
            Channel.TYPED -> app.functions.isNotEmpty()
            Channel.HANDOFF -> app.handoffs.isNotEmpty()
            Channel.LINKS -> app.links.isNotEmpty()
            Channel.SYSTEM -> app.system
        } && (needle.isEmpty() ||
            app.label.lowercase().contains(needle) ||
            app.packageName.lowercase().contains(needle) ||
            app.functions.any { it.name.lowercase().contains(needle) })
    }
    val grouped = matching
        .sortedBy { it.label.lowercase() }
        .groupBy { app ->
            val first = app.label.firstOrNull()?.uppercaseChar()
            if (first != null && first.isLetter()) first.toString() else "#"
        }
        .toSortedMap()
    val typed = state.apps.count { it.functions.isNotEmpty() }
    val linkable = state.apps.count { it.links.isNotEmpty() }

    Scaffold(
        containerColor = HopaColor.Bg,
        topBar = { HopaPageHeader(title = "Apps", onBack = onBack) },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(bottom = 24.dp),
        ) {
            item {
                Text(
                    "What each app can do, and how HOPA can use it.",
                    fontSize = 13.sp,
                    color = HopaColor.TextSecondary,
                )
            }
            item { Summary(apps = state.apps.size, typed = typed, linked = linkable) }
            if (state.choices.isNotEmpty()) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "Remembered choices",
                            fontSize = 12.sp,
                            color = HopaColor.TextPrimary,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { choicesOpen = !choicesOpen }) {
                            Text(
                                if (choicesOpen) {
                                    "Hide"
                                } else {
                                    "Show ${state.choices.size}"
                                },
                                fontSize = 12.sp,
                            )
                        }
                    }
                }
                if (choicesOpen) {
                    item { RememberedChoices(state.choices, onClearChoice, onClearChoices) }
                }
            }
            item { SearchField(query) { query = it } }
            item { ChannelRow(channel) { channel = it } }
            if (state.functionsPending) {
                item {
                    Text(
                        "Reading app functions\u2026",
                        fontSize = 11.sp,
                        color = HopaColor.TextHint,
                    )
                }
            } else if (state.functionsReason.isNotBlank() && typed == 0) {
                item {
                    Text(
                        state.functionsReason,
                        fontSize = 11.sp,
                        color = HopaColor.TextHint,
                    )
                }
            }
            if (matching.isEmpty()) {
                item { EmptyState(query, channel) }
            } else {
                grouped.forEach { (letter, apps) ->
                    item(key = "header-$letter") {
                        LetterHeader(letter)
                    }
                    items(apps, key = { it.packageName }) { app ->
                        CapabilityRow(app) { onOpen(app) }
                    }
                }
                item { Spacer(modifier = Modifier.height(12.dp)) }
            }
        }
    }
}

@Composable
private fun Summary(apps: Int, typed: Int, linked: Int) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        SummaryPart(apps.toString(), "apps")
        SummaryPart(typed.toString(), "functions")
        SummaryPart(linked.toString(), "links")
    }
}

@Composable
private fun SummaryPart(value: String, label: String) {
    Row(
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            value,
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold,
            color = HopaColor.TextPrimary,
        )
        Text(
            label,
            fontSize = 12.sp,
            color = HopaColor.TextHint,
            modifier = Modifier.padding(bottom = 2.dp),
        )
    }
}

@Composable
private fun SearchField(query: String, onQuery: (String) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .background(HopaColor.Surface, RoundedCornerShape(24.dp))
            .border(1.dp, HopaColor.Divider, RoundedCornerShape(24.dp))
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Outlined.Search,
            contentDescription = null,
            tint = HopaColor.TextHint,
            modifier = Modifier.size(19.dp),
        )
        Spacer(modifier = Modifier.width(10.dp))
        BasicTextField(
            value = query,
            onValueChange = onQuery,
            singleLine = true,
            textStyle = TextStyle(fontSize = 14.sp, color = HopaColor.TextPrimary),
            cursorBrush = SolidColor(HopaColor.Primary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            modifier = Modifier.weight(1f),
            decorationBox = { inner ->
                if (query.isEmpty()) {
                    Text("Search apps", fontSize = 14.sp, color = HopaColor.TextHint)
                }
                inner()
            },
        )
    }
}

@Composable
private fun RememberedChoices(
    choices: List<RememberedChoice>,
    onClear: (String) -> Unit,
    onClearAll: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(HopaColor.Surface, RoundedCornerShape(20.dp))
            .border(1.dp, HopaColor.Divider, RoundedCornerShape(20.dp))
            .padding(vertical = 6.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                Icons.Outlined.History,
                contentDescription = null,
                tint = HopaColor.Primary,
                modifier = Modifier.size(16.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                "Remembered choices",
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = HopaColor.TextPrimary,
                modifier = Modifier.weight(1f),
            )
            Text("${choices.size}", fontSize = 11.sp, color = HopaColor.TextHint)
        }
        Text(
            "HOPA prefers these apps next time.",
            fontSize = 10.5.sp,
            color = HopaColor.TextHint,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp),
        )
        choices.forEach { choice ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    choice.task.replaceFirstChar { it.uppercase() },
                    fontSize = 12.sp,
                    color = HopaColor.TextHint,
                    modifier = Modifier.width(84.dp),
                )
                Text(
                    choice.label,
                    fontSize = 13.sp,
                    color = HopaColor.TextPrimary,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${choice.count}\u00D7",
                    fontSize = 10.5.sp,
                    color = HopaColor.TextHint,
                )
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clickable { onClear(choice.task) },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Outlined.Close,
                        contentDescription = "Forget ${choice.task}",
                        tint = HopaColor.TextHint,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
        Text(
            "Clear all",
            fontSize = 11.sp,
            color = HopaColor.Primary,
            modifier = Modifier
                .clickable(onClick = onClearAll)
                .padding(horizontal = 14.dp, vertical = 8.dp),
        )
    }
}

@Composable
private fun ChannelRow(selected: Channel, onSelect: (Channel) -> Unit) {
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Channel.entries.forEach { channel ->
            FilterChip(
                selected = channel == selected,
                onClick = { onSelect(channel) },
                label = { Text(channel.label, fontSize = 12.sp) },
                shape = RoundedCornerShape(12.dp),
                colors = FilterChipDefaults.filterChipColors(
                    containerColor = HopaColor.Surface,
                    labelColor = HopaColor.TextSecondary,
                    selectedContainerColor = HopaColor.PrimarySoft,
                    selectedLabelColor = HopaColor.Primary,
                ),
                border = FilterChipDefaults.filterChipBorder(
                    enabled = true,
                    selected = channel == selected,
                    borderColor = HopaColor.Divider,
                    selectedBorderColor = HopaColor.Primary,
                ),
            )
        }
    }
}

@Composable
private fun LetterHeader(letter: String) {
    Text(
        letter,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        color = HopaColor.TextHint,
        modifier = Modifier
            .fillMaxWidth()
            .background(HopaColor.Bg)
            .padding(start = 6.dp, top = 10.dp, bottom = 4.dp),
    )
}

@Composable
private fun CapabilityRow(app: AppCapability, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(HopaColor.Surface, RoundedCornerShape(20.dp))
            .border(1.dp, HopaColor.Divider, RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(packageName = app.packageName, label = app.label, size = 44.dp, corner = 12.dp)
        Spacer(modifier = Modifier.width(13.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                app.label,
                fontSize = 15.5.sp,
                fontWeight = FontWeight.Medium,
                color = HopaColor.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                versionLine(app),
                fontSize = 11.5.sp,
                color = HopaColor.TextHint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (app.links.isNotEmpty() || app.surface.defaults.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (app.functions.isNotEmpty()) {
                        Tag("${app.functions.size} app functions")
                    }
                    if (app.handoffs.isNotEmpty()) {
                        Tag("${app.handoffs.size} Android actions")
                    }
                    if (app.links.isNotEmpty()) {
                        Tag("Links")
                    }
                    app.surface.defaults.take(1).forEach { role -> Tag("Default $role") }
                }
            }
        }
        Icon(
            Icons.Outlined.KeyboardArrowRight,
            contentDescription = null,
            tint = HopaColor.TextHint,
            modifier = Modifier.size(22.dp),
        )
    }
}

@Composable
private fun EmptyState(query: String, channel: Channel) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            Icons.Outlined.Apps,
            contentDescription = null,
            tint = HopaColor.TextHint,
            modifier = Modifier.size(34.dp),
        )
        Text(
            if (query.isNotBlank()) "Nothing matches \u201C$query\u201D." else "Nothing in ${channel.label}.",
            fontSize = 13.sp,
            color = HopaColor.TextSecondary,
        )
    }
}

@Composable
private fun CapabilityDetail(
    app: AppCapability,
    pending: Boolean,
    reason: String,
    onBack: () -> Unit,
    onOpenApp: () -> Unit,
) {
    val context = LocalContext.current
    var technical by rememberSaveable { mutableStateOf(false) }
    var permissionsOpen by rememberSaveable { mutableStateOf(false) }
    var probed by remember(app.packageName) { mutableStateOf<List<ProbedIntent>?>(null) }
    LaunchedEffect(app.packageName) {
        probed = withContext(Dispatchers.IO) { CallableIntents.probe(context, app.packageName) }
    }

    Scaffold(
        containerColor = HopaColor.Bg,
        topBar = { HopaPageHeader(title = app.label, onBack = onBack) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Hero(app, onOpenApp) {
                val intent = android.content.Intent(
                    android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.parse("package:${app.packageName}"),
                ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { context.startActivity(intent) }
            }

            SectionHeader(Icons.Outlined.Bolt, "Actions HOPA can call", app.functions.size)
            if (app.functions.isNotEmpty()) {
                FunctionList(app.functions)
            } else {
                MutedRowCard(if (pending) "Reading app functions\u2026" else "None declared")
            }

            WaysToOpen(app, probed)

            val denied = app.surface.permissions.count { !it.granted }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { permissionsOpen = !permissionsOpen }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Outlined.Lock,
                    contentDescription = null,
                    tint = HopaColor.TextHint,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    "Permissions",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = HopaColor.TextPrimary,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    buildString {
                        append(app.surface.permissions.size)
                        if (denied > 0) append(" \u00B7 $denied not allowed")
                    },
                    fontSize = 11.sp,
                    color = HopaColor.TextHint,
                )
                Spacer(modifier = Modifier.width(6.dp))
                Icon(
                    if (permissionsOpen) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = null,
                    tint = HopaColor.TextHint,
                )
            }
            if (permissionsOpen) {
                if (app.surface.permissions.isNotEmpty()) {
                    PermissionCard(app.surface.permissions)
                } else {
                    MutedRowCard("None that change an action")
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { technical = !technical }
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Outlined.Info,
                    contentDescription = null,
                    tint = HopaColor.TextHint,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    "Technical details",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = HopaColor.TextSecondary,
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    if (technical) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = null,
                    tint = HopaColor.TextHint,
                )
            }
            if (technical) {
                TechnicalCard(app)
            }
            Text(
                "Read from this phone. An action that is not declared here is not simulated.",
                fontSize = 10.5.sp,
                color = HopaColor.TextHint,
                modifier = Modifier.padding(bottom = 20.dp),
            )
        }
    }
}

@Composable
private fun Hero(app: AppCapability, onOpenApp: () -> Unit, onAppInfo: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(76.dp)
                    .background(HopaColor.PrimarySoft, RoundedCornerShape(24.dp))
                    .padding(8.dp),
                contentAlignment = Alignment.Center,
            ) {
                AppIcon(
                    packageName = app.packageName,
                    label = app.label,
                    size = 60.dp,
                    corner = 18.dp,
                )
            }
            Spacer(modifier = Modifier.width(16.dp))
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    app.label,
                    fontSize = 23.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = HopaColor.TextPrimary,
                )
                Text(
                    app.packageName,
                    fontSize = 11.sp,
                    color = HopaColor.TextHint,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Tag("v${app.version.ifBlank { "?" }}")
                    if (app.system) {
                        Tag("System")
                    }
                    app.surface.defaults.forEach { role -> Tag("Default $role") }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FilledTonalButton(
                onClick = onOpenApp,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = HopaColor.PrimarySoft,
                    contentColor = HopaColor.Primary,
                ),
            ) {
                Icon(Icons.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(17.dp))
                Spacer(modifier = Modifier.width(7.dp))
                Text("Open", fontSize = 13.sp)
            }
            OutlinedButton(
                onClick = onAppInfo,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = HopaColor.TextPrimary,
                ),
                border = BorderStroke(1.dp, HopaColor.Divider),
            ) {
                Icon(Icons.Outlined.Settings, contentDescription = null, modifier = Modifier.size(17.dp))
                Spacer(modifier = Modifier.width(7.dp))
                Text("App info", fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun SectionHeader(icon: ImageVector, title: String, count: Int) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .background(HopaColor.PrimarySoft, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = HopaColor.Primary, modifier = Modifier.size(15.dp))
        }
        Spacer(modifier = Modifier.width(9.dp))
        Text(
            title,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = HopaColor.TextPrimary,
            modifier = Modifier.weight(1f),
        )
        if (count > 0) {
            Text("$count", fontSize = 12.sp, color = HopaColor.TextHint)
        }
    }
}

@Composable
private fun FunctionList(functions: List<DeclaredFunction>) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(HopaColor.Surface, RoundedCornerShape(16.dp))
            .border(1.dp, HopaColor.Divider, RoundedCornerShape(16.dp))
            .padding(vertical = 4.dp),
    ) {
        functions.forEachIndexed { index, function ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        humanAction(function.name),
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = HopaColor.TextPrimary,
                    )
                    Text(
                        function.name + if (function.version > 0) {
                            " \u00B7 v${function.version}"
                        } else {
                            ""
                        },
                        fontSize = 10.sp,
                        color = HopaColor.TextHint,
                    )
                }
            }
            if (index != functions.lastIndex) {
                HorizontalDivider(color = HopaColor.Divider)
            }
        }
    }
}

@Composable
private fun HandoffCard(
    handoffs: List<HandoffCapability>,
    mimeTypes: List<String>,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(HopaColor.Surface, RoundedCornerShape(16.dp))
            .border(1.dp, HopaColor.Divider, RoundedCornerShape(16.dp))
            .padding(vertical = 4.dp),
    ) {
        handoffs.forEachIndexed { index, handoff ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    handoff.label,
                    fontSize = 13.sp,
                    color = HopaColor.TextPrimary,
                    modifier = Modifier.weight(1f),
                )
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        handoff.action.removePrefix("android.intent.action."),
                        fontSize = 9.5.sp,
                        color = HopaColor.TextHint,
                    )
                    returnsLabel(handoff.action)?.let { returns ->
                        Text(returns, fontSize = 9.sp, color = HopaColor.Success)
                    }
                }
            }
            if (index != handoffs.lastIndex) {
                HorizontalDivider(color = HopaColor.Divider)
            }
        }
        if (mimeTypes.isNotEmpty()) {
            HorizontalDivider(color = HopaColor.Divider)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Text(
                    "Share types",
                    fontSize = 10.sp,
                    color = HopaColor.TextHint,
                    modifier = Modifier.width(78.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        mimeTypes.joinToString(" \u00B7 "),
                        fontSize = 12.sp,
                        color = HopaColor.TextPrimary,
                    )
                    Text(
                        "Sent with the Android share action.",
                        fontSize = 10.sp,
                        color = HopaColor.TextHint,
                    )
                }
            }
        }
    }
}

@Composable
private fun PermissionCard(permissions: List<AppPermission>) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(HopaColor.Surface, RoundedCornerShape(16.dp))
            .border(1.dp, HopaColor.Divider, RoundedCornerShape(16.dp))
            .padding(vertical = 4.dp),
    ) {
        permissions.forEachIndexed { index, permission ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    permission.label,
                    fontSize = 13.sp,
                    color = HopaColor.TextPrimary,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    if (permission.granted) "allowed" else "not allowed",
                    fontSize = 10.5.sp,
                    color = if (permission.granted) HopaColor.Success else HopaColor.TextHint,
                )
            }
            if (index != permissions.lastIndex) {
                HorizontalDivider(color = HopaColor.Divider)
            }
        }
    }
}

@Composable
private fun TechnicalCard(app: AppCapability) {
    val tech = app.surface.tech
    val components = app.surface.components
    val extras = listOfNotNull(
        "Widget".takeIf { components.widget },
        "Quick Settings tile".takeIf { components.tile },
        "Media app".takeIf { components.media },
    ).joinToString(" \u00B7 ").ifBlank { "none" }
    val rows = listOf(
        "Screens (activities)" to "${components.activities}",
        "Open to other apps" to "${components.exported}",
        "Registry actions" to "${RegistryFromApp.entries(app).size}",
        "Android actions" to "${app.handoffs.size} of ${AppIntentCatalog.ALL.size}",
        "Services" to "${components.services}",
        "Receivers" to "${components.receivers}",
        "Providers" to "${components.providers}",
        "Extras" to extras,
        "Version code" to "${tech.versionCode}",
        "Target SDK" to "${tech.targetSdk}",
        "Min SDK" to "${tech.minSdk}",
        "Installer" to tech.installer.ifBlank { "unknown" },
        "Updated" to if (tech.updatedAt > 0) {
            DateFormat.getDateInstance(DateFormat.MEDIUM, Locale.getDefault())
                .format(Date(tech.updatedAt))
        } else {
            "unknown"
        },
        "UID" to "${tech.uid}",
        "Enabled" to if (tech.enabled) "yes" else "no",
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(HopaColor.Surface, RoundedCornerShape(16.dp))
            .border(1.dp, HopaColor.Divider, RoundedCornerShape(16.dp))
            .padding(vertical = 4.dp),
    ) {
        rows.forEachIndexed { index, row ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            ) {
                Text(row.first, fontSize = 12.sp, color = HopaColor.TextHint, modifier = Modifier.weight(1f))
                Text(row.second, fontSize = 12.sp, color = HopaColor.TextPrimary)
            }
            if (index != rows.lastIndex) {
                HorizontalDivider(color = HopaColor.Divider)
            }
        }
        if (components.openScreens.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text("Open screens", fontSize = 10.sp, color = HopaColor.TextHint)
                Text(
                    components.openScreens.joinToString(" \u00B7 "),
                    fontSize = 11.sp,
                    color = HopaColor.TextPrimary,
                )
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text("All Android actions", fontSize = 10.sp, color = HopaColor.TextHint)
            AppIntentCatalog.ALL.forEach { spec ->
                val supported = app.handoffs.any { it.action == spec.action }
                Row(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        spec.label,
                        fontSize = 11.sp,
                        color = if (supported) HopaColor.TextPrimary else HopaColor.TextHint,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        if (supported) "yes" else "\u2014",
                        fontSize = 10.5.sp,
                        color = if (supported) HopaColor.Success else HopaColor.TextHint,
                    )
                }
            }
        }
    }
}

@Composable
private fun Tag(label: String) {
    Box(
        modifier = Modifier
            .background(HopaColor.PrimarySoft, RoundedCornerShape(9.dp))
            .padding(horizontal = 9.dp, vertical = 4.dp),
    ) {
        Text(label, fontSize = 10.5.sp, color = HopaColor.Primary)
    }
}

@Composable
private fun LinkList(links: List<String>) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(HopaColor.Surface, RoundedCornerShape(16.dp))
            .border(1.dp, HopaColor.Divider, RoundedCornerShape(16.dp))
            .padding(vertical = 4.dp),
    ) {
        links.forEachIndexed { index, link ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (link.startsWith("http")) "Web link" else "App link",
                    fontSize = 10.sp,
                    color = HopaColor.TextHint,
                    modifier = Modifier.width(62.dp),
                )
                Text(
                    link,
                    fontSize = 12.sp,
                    color = HopaColor.TextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            if (index != links.lastIndex) {
                HorizontalDivider(color = HopaColor.Divider)
            }
        }
    }
}

@Composable
private fun WaysToOpen(
    app: AppCapability,
    probed: List<ProbedIntent>?,
) {
    val probedRows = probed.orEmpty()
    val covered = probedRows.map { it.action }.toSet()
    val rows = buildList {
        probedRows.forEach { add(Triple(it.label, it.activity, it.action)) }
        app.handoffs.filterNot { it.action in covered }.forEach { declared ->
            add(Triple(declared.label, "not checked", declared.action))
        }
        app.links.forEach { link -> add(Triple("Link", link, "android.intent.action.VIEW")) }
        if (app.surface.defaults.isNotEmpty()) {
            add(Triple("Default app", app.surface.defaults.joinToString(", "), "default"))
        }
    }
    SectionHeader(Icons.Outlined.Link, "Ways to open this app", rows.size)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(HopaColor.Surface, RoundedCornerShape(18.dp))
            .border(1.dp, HopaColor.Divider, RoundedCornerShape(18.dp))
            .padding(vertical = 4.dp),
    ) {
        when {
            probed == null -> OpenRow("Checking what opens this app\u2026", "")
            rows.isEmpty() -> OpenRow("None", "")
            else -> {
                val grouped = rows.groupBy { familyOf(it.third) }.toSortedMap()
                grouped.entries.toList().forEachIndexed { groupIndex, (family, items) ->
                    Text(
                        familyName(family),
                        fontSize = 10.sp,
                        color = HopaColor.TextHint,
                        modifier = Modifier.padding(start = 14.dp, top = 8.dp, bottom = 2.dp),
                    )
                    items.forEach { (label, value, action) ->
                        OpenRow(label, value, action)
                    }
                    if (family == 2 && app.surface.mimeTypes.isNotEmpty()) {
                        Text(
                            "Accepts",
                            fontSize = 10.sp,
                            color = HopaColor.TextHint,
                            modifier = Modifier.padding(start = 14.dp, top = 6.dp, bottom = 2.dp),
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.padding(start = 14.dp, bottom = 4.dp),
                        ) {
                            app.surface.mimeTypes.forEach { type -> TypeChip(type) }
                        }
                    }
                    if (groupIndex != grouped.size - 1) {
                        HorizontalDivider(color = HopaColor.Divider)
                    }
                }
            }
        }
    }
    if (rows.any { it.second == "not checked" }) {
        Text(
            "\u201Cnot checked\u201D means the app declares it; HOPA has not " +
                "verified it on this phone.",
            fontSize = 11.sp,
            color = HopaColor.TextHint,
            modifier = Modifier.padding(start = 4.dp, top = 6.dp),
        )
    }
}

@Composable
private fun OpenRow(
    label: String,
    value: String,
    action: String = "",
    accepts: List<String> = emptyList(),
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                Text(
                    label,
                    fontSize = 13.sp,
                    lineHeight = 15.sp,
                    color = HopaColor.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    value.ifBlank { "\u2014" },
                    fontSize = 10.5.sp,
                    lineHeight = 12.sp,
                    color = HopaColor.TextHint,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (action.isNotBlank()) {
                CodeChip(action.substringAfterLast('.'))
            }
        }
        if (accepts.isNotEmpty()) {
            Text("Accepts", fontSize = 10.sp, color = HopaColor.TextHint)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                accepts.forEach { type -> TypeChip(type) }
            }
        }
    }
}

@Composable
private fun CodeChip(text: String) {
    Box(
        modifier = Modifier
            .background(HopaColor.Bg, RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            text,
            fontSize = 9.sp,
            fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
            color = HopaColor.TextHint,
        )
    }
}

@Composable
private fun TypeChip(text: String) {
    Box(
        modifier = Modifier
            .background(HopaColor.Bg, RoundedCornerShape(7.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(text, fontSize = 10.sp, color = HopaColor.TextSecondary)
    }
}

private fun familyOf(action: String): Int = when (action) {
    "android.intent.action.MAIN" -> 0
    "android.intent.action.VIEW" -> 1
    "android.intent.action.SEND",
    "android.intent.action.SEND_MULTIPLE",
    -> 2

    "android.intent.action.SENDTO",
    "android.intent.action.DIAL",
    -> 3

    "android.intent.action.INSERT",
    "android.intent.action.INSERT_OR_EDIT",
    "android.intent.action.CREATE_DOCUMENT",
    -> 4

    "android.media.action.IMAGE_CAPTURE",
    "android.intent.action.GET_CONTENT",
    "android.intent.action.PICK",
    "android.intent.action.OPEN_DOCUMENT",
    "android.intent.action.MEDIA_PLAY_FROM_SEARCH",
    -> 5

    "android.intent.action.SET_ALARM",
    "android.intent.action.SET_TIMER",
    -> 6

    "https" -> 8

    "default" -> 9

    else -> 7
}

private fun familyName(family: Int): String = when (family) {
    0 -> "Launch"
    1 -> "Open"
    2 -> "Share"
    3 -> "Message and call"
    4 -> "Create"
    5 -> "Media and files"
    6 -> "Clock and timers"
    8 -> "Web links"
    9 -> "Default role"
    else -> "Other"
}

@Composable
private fun MutedRowCard(text: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(HopaColor.Surface, RoundedCornerShape(18.dp))
            .border(1.dp, HopaColor.Divider, RoundedCornerShape(18.dp))
            .padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Text(text, fontSize = 12.sp, color = HopaColor.TextHint)
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, fontSize = 12.sp, color = HopaColor.TextSecondary)
}

/** Only these actions return data; the rest report that the screen started. */
private fun returnsLabel(action: String): String? = when (action) {
    "android.intent.action.OPEN_DOCUMENT",
    "android.intent.action.CREATE_DOCUMENT",
    "android.intent.action.GET_CONTENT",
    -> "returns a file"

    "android.media.action.IMAGE_CAPTURE" -> "returns a photo"
    "android.intent.action.PICK" -> "returns an item"
    else -> null
}

private fun versionLine(app: AppCapability): String {
    val version = if (app.version.isBlank()) "version unknown" else "v${app.version}"
    return if (app.system) "$version \u00B7 system" else version
}

/** `cancelBooking` is a function name, not a label a person reads. */
private fun humanAction(name: String): String {
    val spaced = name
        .replace('_', ' ')
        .replace(Regex("([a-z0-9])([A-Z])"), "$1 $2")
        .replace(Regex("([A-Z]+)([A-Z][a-z])"), "$1 $2")
        .trim()
    if (spaced.isEmpty()) {
        return name
    }
    return spaced.split(' ')
        .filter { it.isNotEmpty() }
        .mapIndexed { index, word ->
            if (index == 0) word.replaceFirstChar { it.uppercase() } else word.lowercase()
        }
        .joinToString(" ")
}
