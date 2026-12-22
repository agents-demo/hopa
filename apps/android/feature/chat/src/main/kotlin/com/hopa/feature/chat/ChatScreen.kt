package com.hopa.feature.chat

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.ShoppingBag
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hopa.feature.chat.component.AccessibilityBanner
import com.hopa.feature.chat.component.ChatEmptyState
import com.hopa.feature.chat.component.Composer
import com.hopa.feature.chat.component.MessageBubble
import com.hopa.feature.chat.component.PendingAttachmentRow
import com.hopa.feature.chat.component.ThinkingIndicator
import com.hopa.ui.a2ui.ChoiceChips
import com.hopa.ui.component.AppIcon
import com.hopa.ui.component.HopaBottomBar
import com.hopa.ui.component.HopaBottomBarEasy
import com.hopa.ui.component.HopaMascot
import com.hopa.ui.component.HopaTopBar
import com.hopa.ui.theme.HopaColor
import com.hopa.capabilities.accessibility.state.AccessibilityState
import com.hopa.contracts.chat.ChatMessage
import com.hopa.contracts.task.TaskItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Screen access arrives from the service; the banner above the composer. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    state: ChatUiState,
    activeTab: String,
    onSelectTab: (String) -> Unit,
    onInput: (String) -> Unit,
    onSend: () -> Unit,
    onOption: (String) -> Unit,
    onQuick: (String) -> Unit,
    onNewChat: () -> Unit,
    onOpenConversations: () -> Unit,
    onStartVoice: () -> Unit,
    onStopVoice: () -> Unit,
    autoVoice: Boolean = false,
    onAutoVoiceConsumed: () -> Unit = {},
    onDismissVoiceError: () -> Unit,
    onSpeak: (String) -> Unit,
    onRetry: () -> Unit,
    onUndo: () -> Unit,
    onDiscardAttachment: () -> Unit,
    onDismissAttachmentNotice: () -> Unit,
    onAttach: (android.net.Uri, String?) -> Unit = { _, _ -> },
    onOpenStudio: () -> Unit = {},
    modelLabel: String = "",
    easy: Boolean = false,
    onOpenSettings: () -> Unit = {},
    onOpenSpaces: () -> Unit = {},
    onOpenActMode: () -> Unit = {},
    accessAllowed: Boolean = true,
    onApprovePlan: () -> Unit = {},
    onCancelPlan: () -> Unit = {},
    onSaveSkill: (String, List<String>) -> Unit = { _, _ -> },
    onStop: () -> Unit = {},
    /** Fixed hour for screenshots and tests; null reads the device clock. */
    hourOfDay: Int? = null,
    tasks: List<com.hopa.contracts.task.TaskItem> = emptyList(),
    onOpenTask: (com.hopa.contracts.task.TaskItem) -> Unit = {},
    onDismissTask: (String) -> Unit = {},
) {
    val messages = state.current?.messages.orEmpty()
    val listState = rememberLazyListState()
    val context = LocalContext.current
    var shareText by remember { mutableStateOf<String?>(null) }
    var attachSheet by remember { mutableStateOf(false) }
    var pendingShot by remember { mutableStateOf<android.net.Uri?>(null) }
    val lifecycleOwner = LocalLifecycleOwner.current
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    // Screen access arrives from the service as an event; resume is the one
    // moment the app asks Android again, because a toggle there sends none.
    val access by AccessibilityState.state.collectAsStateWithLifecycle()
    val accessEnabled = access.enabled
    val accessConnected = access.connected
    androidx.compose.runtime.LaunchedEffect(accessAllowed, accessEnabled, accessConnected) {
        android.util.Log.i(
            "HopaA11yState",
            "banner allowed=$accessAllowed enabled=$accessEnabled connected=$accessConnected",
        )
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                AccessibilityState.refresh(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    // A cold start can compose after ON_RESUME already fired, so the first frame
    // would otherwise show a banner until the next app switch.
    androidx.compose.runtime.LaunchedEffect(Unit) {
        AccessibilityState.refresh(context)
    }
    val micPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            onStartVoice()
        }
    }
    val requestMic = {
        if (
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            onStartVoice()
        } else {
            micPermission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
    LaunchedEffect(autoVoice) {
        if (autoVoice) {
            // The "Ask by voice" shortcut lands here: the mic presses itself.
            requestMic()
            onAutoVoiceConsumed()
        }
    }
    val photoPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri -> if (uri != null) onAttach(uri, "image/*") }
    val filePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> if (uri != null) onAttach(uri, null) }
    val cameraShot = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture(),
    ) { saved ->
        val uri = pendingShot
        pendingShot = null
        if (saved && uri != null) onAttach(uri, "image/*")
    }
    val cameraPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val uri = pendingShot
        if (granted && uri != null) cameraShot.launch(uri) else pendingShot = null
    }
    fun capturePhoto() {
        val dir = java.io.File(context.cacheDir, "camera").apply { mkdirs() }
        val file = java.io.File(dir, "hopa-${System.currentTimeMillis()}.jpg")
        val uri = androidx.core.content.FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file,
        )
        pendingShot = uri
        if (
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            cameraShot.launch(uri)
        } else {
            cameraPermission.launch(Manifest.permission.CAMERA)
        }
    }
    LaunchedEffect(messages.size, state.busy) {
        if (messages.isNotEmpty()) {
            // Two passes: the first scroll runs on estimated item heights, and a
            // tall attachment bubble settles only after the next measure.
            val last = if (state.busy) messages.size else messages.lastIndex
            listState.animateScrollToItem(last)
            withFrameNanos { }
            listState.animateScrollToItem(last)
        }
    }
    Scaffold(
        containerColor = HopaColor.Bg,
        topBar = {
            HopaTopBar {
                Row(
                    modifier = Modifier
                        .height(44.dp)
                        .clickable(onClick = onOpenConversations)
                        .padding(start = 4.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        Icons.Outlined.Schedule,
                        contentDescription = "Chats",
                        tint = HopaColor.TextPrimary,
                        modifier = Modifier.size(19.dp),
                    )
                    Text("Chats", fontSize = 12.sp, color = HopaColor.TextSecondary)
                }
                if (messages.isNotEmpty()) {
                    Text(
                        text = state.current?.title ?: "Chat",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium,
                        color = HopaColor.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Spacer(modifier = Modifier.weight(1f))
                }
                if (state.error != null) {
                    Row(
                        modifier = Modifier
                            .padding(end = 6.dp)
                            .background(HopaColor.Danger.copy(alpha = 0.08f), RoundedCornerShape(10.dp))
                            .clickable { onSelectTab("activity") }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        HopaMascot(sizeDp = 20.dp, state = "error", interactive = false)
                        Text(
                            "Problem",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                            color = HopaColor.Danger,
                        )
                    }
                }
                if (messages.isEmpty()) {
                    // Only a fresh chat offers the studio: inside a
                    // conversation it would be noise.
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clickable(onClick = onOpenStudio),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Default.PhotoCamera,
                            contentDescription = "Camera studio",
                            tint = HopaColor.TextSecondary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clickable(onClick = onOpenSpaces),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Default.Star,
                            contentDescription = "Spaces",
                            tint = HopaColor.TextSecondary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                if (messages.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .size(width = 40.dp, height = 44.dp)
                            .clickable(onClick = onNewChat),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .background(HopaColor.PrimarySoft, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Default.Add,
                                contentDescription = "New chat",
                                tint = HopaColor.Primary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }
        },
        bottomBar = {
            val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
            Column(
                modifier = Modifier
                    .navigationBarsPadding()
                    .imePadding()
                    .background(HopaColor.Bg),
            ) {
                if (state.options.isNotEmpty() && !state.needsApproval) {
                    ChoiceChips(
                        options = state.options,
                        onOption = onOption,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp),
                    )
                }
                if (state.sharedActions.isNotEmpty() && state.options.isEmpty()) {
                    ChoiceChips(
                        options = state.sharedActions.map { it.label },
                        onOption = { label ->
                            state.sharedActions.firstOrNull { it.label == label }?.let { action ->
                                onInput(action.prompt)
                                onSend()
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp),
                    )
                }
                state.attachment?.let { attachment ->
                    PendingAttachmentRow(
                        attachment = attachment,
                        onDiscard = onDiscardAttachment,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp),
                    )
                }
                if (tasks.isNotEmpty()) {
                    androidx.compose.foundation.layout.Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        tasks.forEach { task ->
                            TaskChip(
                                task = task,
                                onOpen = { onOpenTask(task) },
                                onDismiss = { onDismissTask(task.id) },
                            )
                        }
                    }
                }
                if (!accessAllowed || !accessEnabled || !accessConnected) {
                    AccessibilityBanner(
                        onOpenAct = onOpenActMode,
                        allowed = accessAllowed,
                        enabled = accessEnabled,
                        connected = accessConnected,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 6.dp),
                    )
                }
                Box(
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 10.dp),
                ) {
                    Composer(
                        value = state.input,
                        busy = state.busy,
                        onValueChange = onInput,
                        onSend = {
                            // A sent message ends the typing: the field loses focus
                            // and the keyboard goes away so the answer is visible.
                            focusManager.clearFocus()
                            keyboard?.hide()
                            onSend()
                        },
                        recording = state.recording,
                        transcribing = state.transcribing,
                        onMic = {
                            if (state.recording) {
                                onStopVoice()
                            } else {
                                requestMic()
                            }
                        },
                        hasAttachment = state.attachment != null,
                        onStop = onStop,
                        onAttach = { attachSheet = true },
                    )
                }
                state.attachmentNotice?.let { notice ->
                    Text(
                        notice,
                        fontSize = 11.sp,
                        color = if (notice.startsWith("App result:")) {
                            HopaColor.TextHint
                        } else {
                            HopaColor.Danger
                        },
                        modifier = Modifier
                            .clickable(onClick = onDismissAttachmentNotice)
                            .padding(start = 20.dp, end = 20.dp, bottom = 4.dp),
                    )
                }
                if (state.transcribing) {
                    Text(
                        "Transcribing\u2026",
                        fontSize = 11.sp,
                        color = HopaColor.TextHint,
                        modifier = Modifier.padding(start = 20.dp, bottom = 4.dp),
                    )
                }
                state.voiceError?.let { error ->
                    Text(
                        error,
                        fontSize = 11.sp,
                        color = HopaColor.Danger,
                        modifier = Modifier
                            .clickable(onClick = onDismissVoiceError)
                            .padding(start = 20.dp, end = 20.dp, bottom = 4.dp),
                    )
                }
                if (!imeVisible && easy) {
                    HopaBottomBarEasy(
                        active = activeTab,
                        onSelect = { key ->
                            if (key == "settings") onOpenSettings() else onSelectTab(key)
                        },
                    )
                } else if (!imeVisible) {
                    HopaBottomBar(
                        active = activeTab,
                        onSelect = onSelectTab,
                    )
                }
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 8.dp),
        ) {
            if (state.busy) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = HopaColor.Primary,
                    trackColor = HopaColor.PrimarySoft,
                )
            }
            state.pendingPlan?.let { plan ->
                PlanSheet(
                    steps = plan,
                    onApprove = onApprovePlan,
                    onCancel = onCancelPlan,
                )
            }
            if (messages.isEmpty()) {
                ChatEmptyState(onQuick = onQuick, hourOfDay = hourOfDay)
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = 12.dp, bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    itemsIndexed(messages, key = { _, message -> message.id }) { index, message ->
                        val goal = if (message.role == "assistant") {
                            messages.take(index).lastOrNull { it.role == "user" }?.text.orEmpty()
                        } else {
                            ""
                        }
                        MessageBubble(
                            message = message,
                            onSpeak = onSpeak,
                            onRetry = onRetry,
                            onUndo = onUndo,
                            onSendToApp = { text -> shareText = text },
                            goal = goal,
                            saved = goal.isNotBlank() && state.savedGoals.contains(goal),
                            onSaveSkill = onSaveSkill,
                        )
                    }
                    if (state.busy) {
                        item(key = "thinking") {
                            ThinkingIndicator(
                                label = state.liveStep.ifBlank {
                                    state.liveLabel.ifBlank { modelLabel }
                                },
                                stalled = state.onDevice && state.liveText.isBlank(),
                            )
                            if (state.liveText.isNotBlank()) {
                                Text(
                                    state.liveText,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = HopaColor.TextPrimary,
                                    modifier = Modifier.padding(start = 10.dp, top = 2.dp),
                                )
                            }
                        }
                    }
                }
            }
            state.error?.let { error ->
                Text(
                    text = error,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                )
            }
        }
    }
    if (state.needsApproval && state.options.isNotEmpty()) {
        val question = messages.lastOrNull { it.role == "assistant" }?.text
            ?: "Approve this action?"
        val approve = state.options.first()
        val deny = state.options.getOrNull(1) ?: state.options.last()
        val title = if (approve.contains("send", ignoreCase = true)) "Send this?" else "Approval needed"
        AlertDialog(
            onDismissRequest = { onOption(deny) },
            title = {
                Text(
                    title,
                    style = MaterialTheme.typography.titleLarge,
                    color = HopaColor.TextPrimary,
                )
            },
            text = {
                Text(
                    question,
                    style = MaterialTheme.typography.bodyMedium,
                    color = HopaColor.TextPrimary,
                )
            },
            confirmButton = {
                TextButton(onClick = { onOption(approve) }) {
                    Text(approve, color = HopaColor.Primary)
                }
            },
            dismissButton = {
                TextButton(onClick = { onOption(deny) }) {
                    Text(deny, color = HopaColor.TextSecondary)
                }
            },
        )
    }
    shareText?.let { text ->
        ShareTargetSheet(text = text, onDismiss = { shareText = null })
    }
    if (attachSheet) {
        ModalBottomSheet(
            onDismissRequest = { attachSheet = false },
            containerColor = HopaColor.Surface,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(bottom = 12.dp),
            ) {
                AttachOption("Photo", Icons.Default.PhotoLibrary) {
                    attachSheet = false
                    photoPicker.launch(
                        androidx.activity.result.PickVisualMediaRequest(
                            ActivityResultContracts.PickVisualMedia.ImageOnly,
                        ),
                    )
                }
                AttachOption("Camera", Icons.Default.PhotoCamera) {
                    attachSheet = false
                    capturePhoto()
                }
                AttachOption("File", Icons.Default.InsertDriveFile) {
                    attachSheet = false
                    filePicker.launch(arrayOf("application/pdf", "text/*", "image/*"))
                }
            }
        }
    }
}

@Composable
private fun AttachOption(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
) {
    androidx.compose.foundation.layout.Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = HopaColor.TextSecondary)
        Text(
            label,
            fontSize = 15.sp,
            color = HopaColor.TextPrimary,
            modifier = Modifier.padding(start = 14.dp),
        )
    }
}

/** One app that accepts a text share. */
private data class ShareTarget(val packageName: String, val label: String)

/**
 * The explicit target picker for "Send to app": only installed apps that accept
 * a text share, no hidden default. A tap opens that app's own composer; nothing
 * is sent from here.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ShareTargetSheet(text: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val targets by produceState(emptyList<ShareTarget>(), text) {
        value = withContext(Dispatchers.IO) { shareTargets(context) }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = HopaColor.Surface) {
        Text(
            "Send to app",
            fontSize = 16.sp,
            fontWeight = FontWeight.Medium,
            color = HopaColor.TextPrimary,
            modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 8.dp),
        )
        if (targets.isEmpty()) {
            Text(
                "No app accepts text shares.",
                fontSize = 13.sp,
                color = HopaColor.TextSecondary,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp),
            ) {
                items(targets, key = { it.packageName }) { target ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                sendShare(context, target.packageName, text)
                                onDismiss()
                            }
                            .padding(horizontal = 20.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AppIcon(target.packageName, target.label, size = 34.dp)
                        Spacer(Modifier.size(12.dp))
                        Text(target.label, fontSize = 15.sp, color = HopaColor.TextPrimary)
                    }
                }
            }
        }
        Spacer(Modifier.height(10.dp))
    }
}

private fun shareTargets(context: Context): List<ShareTarget> =
    runCatching {
        context.packageManager
            .queryIntentActivities(Intent(Intent.ACTION_SEND).setType("text/plain"), 0)
            .map { info ->
                ShareTarget(
                    packageName = info.activityInfo.packageName,
                    label = info.loadLabel(context.packageManager).toString()
                        .ifBlank { info.activityInfo.packageName },
                )
            }
            .filter { it.packageName != context.packageName }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
    }.getOrDefault(emptyList())

private fun sendShare(context: Context, packageName: String, text: String) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, text)
        setPackage(packageName)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    android.util.Log.i("HopaShare", "to=$packageName chars=${text.length}")
    runCatching { context.startActivity(intent) }
        .onFailure {
            Toast.makeText(context, "Could not open that app.", Toast.LENGTH_SHORT).show()
        }
}
