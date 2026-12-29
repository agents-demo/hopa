package com.hopa.feature.chat.component

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.hopa.ui.component.HopaMascot
import com.hopa.ui.theme.HopaColor
import com.hopa.contracts.chat.ChatMessage
import com.hopa.contracts.chat.MessageProof
import java.io.File

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MessageBubble(
    message: ChatMessage,
    onSpeak: (String) -> Unit = {},
    onRetry: () -> Unit = {},
    onUndo: () -> Unit = {},
    onSendToApp: (String) -> Unit = {},
    goal: String = "",
    saved: Boolean = false,
    onSaveSkill: (String, List<String>) -> Unit = { _, _ -> },
) {
    val fromUser = message.role == "user"
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var menu by remember { mutableStateOf(false) }

    Box {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(
                    onClick = {},
                    onLongClick = { menu = true },
                )
                .padding(horizontal = 16.dp),
            horizontalArrangement = if (fromUser) Arrangement.End else Arrangement.Start,
            verticalAlignment = Alignment.Top,
        ) {
            if (fromUser) {
                Surface(
                    color = HopaColor.Primary,
                    shape = RoundedCornerShape(18.dp),
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    ) {
                        message.attachment?.let { attachment ->
                            AttachmentPreview(
                                attachment = attachment,
                                modifier = Modifier.widthIn(max = 220.dp),
                            )
                            if (message.text.isNotBlank()) {
                                Spacer(modifier = Modifier.height(6.dp))
                            }
                        }
                        if (message.text.isNotBlank()) {
                            Text(
                                text = message.text,
                                color = HopaColor.OnPrimary,
                                fontSize = 15.sp,
                            )
                        }
                    }
                }
            } else {
                HopaMascot(sizeDp = 26.dp, animate = false, interactive = false)
                Column(
                    modifier = Modifier.padding(start = 8.dp, top = 2.dp, end = 8.dp),
                ) {
                    Text(
                        text = message.text,
                        color = HopaColor.TextPrimary,
                        fontSize = 15.sp,
                        lineHeight = 22.sp,
                    )
                    message.proof?.takeIf {
                        it.executed > 0 || it.functionStatus.isNotBlank() || it.source == "model"
                    }?.let { proof ->
                        ProofReceipt(
                            proof = proof,
                            goal = goal,
                            saved = saved,
                            onSaveSkill = onSaveSkill,
                        )
                    }
                }
            }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(
                text = { Text("Copy") },
                onClick = {
                    clipboard.setText(AnnotatedString(message.text))
                    menu = false
                },
            )
            DropdownMenuItem(
                text = { Text("Send to app") },
                onClick = {
                    onSendToApp(message.text)
                    menu = false
                },
            )
            DropdownMenuItem(
                text = { Text("Share") },
                onClick = {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, message.text)
                    }
                    context.startActivity(Intent.createChooser(send, "Share message"))
                    menu = false
                },
            )
            message.attachment?.let { attachment ->
                DropdownMenuItem(
                    text = { Text("Share file") },
                    onClick = {
                        val shared = runCatching {
                            val uri = FileProvider.getUriForFile(
                                context,
                                "${context.packageName}.fileprovider",
                                File(attachment.path),
                            )
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = attachment.mime.ifBlank { "*/*" }
                                putExtra(Intent.EXTRA_STREAM, uri)
                                if (message.text.isNotBlank()) {
                                    putExtra(Intent.EXTRA_TEXT, message.text)
                                }
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(Intent.createChooser(send, "Share file"))
                        }
                        if (shared.isFailure) {
                            Toast.makeText(
                                context,
                                "The file is no longer available.",
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                        menu = false
                    },
                )
            }
            if (!fromUser) {
                DropdownMenuItem(
                    text = { Text("Undo last exchange") },
                    onClick = {
                        onUndo()
                        menu = false
                    },
                )
                DropdownMenuItem(
                    text = { Text("Retry") },
                    onClick = {
                        onRetry()
                        menu = false
                    },
                )
                DropdownMenuItem(
                    text = { Text("Read aloud") },
                    onClick = {
                        onSpeak(message.text)
                        menu = false
                    },
                )
            }
        }
    }
}

/**
 * The receipt for one answer: a quiet pill under the bubble, never a permanent
 * row. It stays with the message, so switching chats does not erase it, and a
 * plain answer (no steps) has no receipt at all.
 */
@Composable
private fun FunctionResultCard(proof: MessageProof) {
    val ok = proof.functionStatus.equals("ok", ignoreCase = true)
    Surface(
        color = HopaColor.Surface,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, HopaColor.Divider),
        modifier = Modifier.padding(top = 4.dp),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "App function",
                    fontSize = 9.5.sp,
                    color = HopaColor.TextHint,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    if (ok) "ok" else proof.functionStatus.ifBlank { "failed" },
                    fontSize = 10.sp,
                    color = if (ok) HopaColor.Success else HopaColor.Danger,
                )
            }
            Text(
                proof.functionApp + " \u00B7 " + proof.functionName.substringAfterLast('#'),
                fontSize = 12.sp,
                color = HopaColor.TextPrimary,
            )
            if (proof.functionPayload.isNotBlank()) {
                Text(
                    proof.functionPayload,
                    fontSize = 10.5.sp,
                    color = HopaColor.TextHint,
                    maxLines = 6,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ProofReceipt(
    proof: MessageProof,
    goal: String,
    saved: Boolean,
    onSaveSkill: (String, List<String>) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Column(modifier = Modifier.padding(top = 6.dp)) {
        Text(
            surfaceLabel(proof.path),
            fontSize = 11.sp,
            color = HopaColor.TextHint,
            modifier = Modifier.padding(start = 2.dp, bottom = 2.dp),
        )
        Surface(
            color = HopaColor.SurfaceAlt,
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.clickable { open = !open },
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val showModel = proof.model.isNotBlank() &&
                    proof.source !in setOf("command", "graph", "recipe", "plan")
                val sourcePrefix = if (proof.source == "model" && showModel) {
                    "${proof.model} \u00B7 "
                } else {
                    sourceLabel(proof.source) +
                        (if (showModel) "${proof.model} \u00B7 " else "")
                }
                Text(
                    sourcePrefix +
                        (if (proof.executed == 1) "1 step" else "${proof.executed} steps") +
                        " \u00B7 ${proof.verified} confirmed \u00B7 " +
                        tokensText(proof.tokens),
                    fontSize = 11.sp,
                    color = HopaColor.TextSecondary,
                )
                Text(
                    if (open) "\u25B4" else "\u25BE",
                    fontSize = 10.sp,
                    color = HopaColor.TextHint,
                    modifier = Modifier.padding(start = 6.dp),
                )
            }
        }
        if (proof.functionApp.isNotBlank()) {
            FunctionResultCard(proof)
        }
        if (proof.fellBack) {
            Text(
                "Hidden screen wasn't ready; HOPA used your screen.",
                fontSize = 11.sp,
                color = HopaColor.TextHint,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        if (open) {
            Column(
                modifier = Modifier.padding(start = 6.dp, top = 4.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    "Ran ${whereText(proof.path)} \u00B7 ${proof.millis / 1000} s",
                    fontSize = 11.sp,
                    color = HopaColor.TextHint,
                )
                if (proof.knowledgeVersion.isNotBlank()) {
                    Text(
                        "Knowledge ${proof.knowledgeVersion.removePrefix("sha256:")}",
                        fontSize = 11.sp,
                        color = HopaColor.TextHint,
                    )
                }
                if (proof.appSummaries.isNotEmpty()) {
                    Text(
                        "Apps",
                        fontSize = 10.sp,
                        color = HopaColor.TextHint,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                    proof.appSummaries.forEach { line ->
                        Text(line, fontSize = 11.sp, color = HopaColor.TextSecondary)
                    }
                }
                proof.steps.forEach { step ->
                    Text(step, fontSize = 12.sp, color = HopaColor.TextSecondary)
                }
                if (saved) {
                    Text(
                        "Saved to Skills",
                        fontSize = 12.sp,
                        color = HopaColor.Success,
                    )
                } else if (goal.isNotBlank()) {
                    Text(
                        "Adds this phrase and these steps to Skills, so the model can reuse them.",
                        fontSize = 11.sp,
                        color = HopaColor.TextHint,
                    )
                    TextButton(
                        onClick = { onSaveSkill(goal, proof.steps) },
                        contentPadding = PaddingValues(0.dp),
                    ) {
                        Text("Teach this as a skill", fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

private fun tokensText(tokens: Int): String =
    if (tokens >= 1_000) String.format("%.1fk tokens", tokens / 1000.0) else "$tokens tokens"

/** What ran the steps, in one word, for the receipt's summary line. */
private fun sourceLabel(source: String): String = when (source) {
    "graph" -> "Anchors \u00B7 "
    "scenario" -> "Scenario \u00B7 "
    "command" -> "Command \u00B7 "
    "recipe" -> "Skill \u00B7 "
    "tree" -> "Tree \u00B7 "
    "model" -> "Model \u00B7 "
    else -> ""
}

private fun surfaceLabel(path: String): String = when (path) {
    "background" -> "Hidden screen"
    "bridge" -> "From my computer"
    "accessibility" -> "Your screen"
    else -> "No screen"
}

private fun whereText(path: String): String = when (path) {
    "background" -> "on the hidden screen"
    "bridge" -> "from your computer"
    "accessibility" -> "on your screen"
    else -> "with no screen"
}
