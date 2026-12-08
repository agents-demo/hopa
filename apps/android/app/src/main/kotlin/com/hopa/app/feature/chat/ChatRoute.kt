package com.hopa.app.feature.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hopa.feature.chat.ChatScreen
import com.hopa.feature.chat.ChatViewModel
import com.hopa.feature.conversations.ChatsSheet
import com.hopa.feature.conversations.ConversationsViewModel

@Composable
fun ChatRoute(
    activeTab: String,
    onSelectTab: (String) -> Unit,
    onOpenActMode: () -> Unit = {},
    initialGoal: String = "",
    easy: Boolean = false,
    onOpenSettings: () -> Unit = {},
    onOpenSpaces: () -> Unit = {},
) {
    val viewModel: ChatViewModel = hiltViewModel()
    val conversationsViewModel: ConversationsViewModel = hiltViewModel()
    val localModels: com.hopa.app.feature.settings.LocalModelViewModel = hiltViewModel()
    val localState by localModels.state.collectAsStateWithLifecycle()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val autoVoice by viewModel.autoVoice.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val tasks by viewModel.tasks.collectAsStateWithLifecycle()
    var chatsOpen by remember { mutableStateOf(false) }
    val context = LocalContext.current
    // The studio hands its clean shot back: it lands in the composer as an
    // attachment, so the conversation is where the result lives.
    val studio = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val uri = result.data?.data
        if (result.resultCode == android.app.Activity.RESULT_OK && uri != null) {
            viewModel.attach(uri, "image/png")
        }
    }

    LaunchedEffect(initialGoal) {
        if (initialGoal.isNotBlank()) {
            viewModel.prefill(initialGoal)
        }
    }

    ChatScreen(
        state = state,
        activeTab = activeTab,
        onSelectTab = onSelectTab,
        onOpenActMode = onOpenActMode,
        onInput = viewModel::onInput,
        onSend = viewModel::send,
        onStop = viewModel::stop,
        onOption = viewModel::sendOption,
        onQuick = viewModel::sendQuick,
        onNewChat = viewModel::newChat,
        onOpenConversations = { chatsOpen = true },
        onStartVoice = viewModel::startVoice,
        onStopVoice = viewModel::stopVoice,
        autoVoice = autoVoice,
        onAutoVoiceConsumed = viewModel::consumeAutoVoice,
        onDismissVoiceError = viewModel::dismissVoiceError,
        onSpeak = viewModel::speak,
        onRetry = viewModel::retryLast,
        onUndo = viewModel::undoLast,
        onDiscardAttachment = viewModel::discardAttachment,
        onDismissAttachmentNotice = viewModel::dismissAttachmentNotice,
        onAttach = viewModel::attach,
        onOpenStudio = { studio.launch(android.content.Intent(context, com.hopa.app.studio.CameraStudioActivity::class.java)) },
        modelLabel = if (settings.provider.trim().equals("on-device", ignoreCase = true)) {
            localState.installed.firstOrNull()?.let { model ->
                localState.installedSpecs[model.id]?.name ?: model.id
            } ?: "On-device (no model)"
        } else {
            listOf(settings.provider, settings.model).filter { it.isNotBlank() }.joinToString(" · ")
        },
        easy = easy,
        onOpenSettings = onOpenSettings,
        onOpenSpaces = onOpenSpaces,
        accessAllowed = settings.accessibilityAllowed,
        onApprovePlan = viewModel::approvePlan,
        onCancelPlan = viewModel::cancelPlan,
        onSaveSkill = viewModel::saveSkill,
        tasks = tasks,
        onOpenTask = { conversationsViewModel.select(it.conversationId) },
        onDismissTask = viewModel::dismissTask,
    )

    if (chatsOpen) {
        ChatsSheet(
            currentId = state.current?.id,
            onDismiss = { chatsOpen = false },
            onSelect = { id ->
                conversationsViewModel.select(id)
                chatsOpen = false
            },
            onNewChat = { chatsOpen = false },
        )
    }
}
