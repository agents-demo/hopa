package com.hopa.app.studio

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hopa.app.HopaApplication
import com.hopa.contracts.model.ModelMessage
import com.hopa.contracts.model.ModelRequest
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * A listing draft from the facts the seller types. Deliberately text-only for
 * now: nothing but these words leaves the phone, and the consent line says so
 * before the first request.
 */
class ListingDraftActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = (application as HopaApplication).container
        setContent {
            val settings by container.settings.settings.collectAsState(initial = null)
            val provider = settings?.provider?.takeIf { it.isNotBlank() } ?: "your model provider"
            DraftScreen(
                provider = provider,
                ask = { facts -> container.model.complete(request(facts)).text },
            )
        }
    }

    private fun request(facts: String) = ModelRequest(
        messages = listOf(
            ModelMessage(
                role = "system",
                content = "You write second-hand marketplace listings. Answer with strict JSON only: " +
                    "{\"title\":\"\",\"description\":\"\",\"tags\":[]}. " +
                    "Title under 70 characters, description under 700, 3 to 6 tags. " +
                    "Describe only what the facts say: never invent measurements, material or defects. " +
                    "Write in the seller's own voice, two short paragraphs at most, and never add " +
                    "boilerplate such as 'please review the listing' or 'contact me'.",
            ),
            ModelMessage(role = "user", content = facts),
        ),
        maxTokens = 700,
    )
}

@Serializable
private data class Listing(
    val title: String = "",
    val description: String = "",
    val tags: List<String> = emptyList(),
)

@Composable
private fun DraftScreen(
    provider: String,
    ask: suspend (String) -> String,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var item by remember { mutableStateOf("") }
    var brand by remember { mutableStateOf("") }
    var size by remember { mutableStateOf("") }
    var price by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var condition by remember { mutableStateOf("Good") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var title by remember { mutableStateOf<String?>(null) }
    var description by remember { mutableStateOf<String?>(null) }
    var tags by remember { mutableStateOf<List<String>>(emptyList()) }

    fun facts(): String = buildString {
        appendLine("Item: $item")
        if (brand.isNotBlank()) appendLine("Brand: $brand")
        if (size.isNotBlank()) appendLine("Size: $size")
        appendLine("Condition: $condition")
        if (price.isNotBlank()) appendLine("Price: $price")
        if (notes.isNotBlank()) appendLine("Notes: $notes")
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Ink2)
            .systemBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
    ) {
        Text("Draft a listing", color = Cream2, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        Text(
            text = "Your words go to $provider. The photo stays on this phone.",
            color = Muted2,
            fontSize = 12.sp,
            modifier = Modifier.padding(top = 4.dp, bottom = 14.dp),
        )

        Field("Item (what is it?)", item) { item = it }
        Field("Brand", brand) { brand = it }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) { Field("Size", size) { size = it } }
            Box(Modifier.weight(1f)) { Field("Price", price) { price = it } }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf("New", "Like new", "Good", "Fair").forEach { option ->
                Chip2(option, condition == option) { condition = option }
            }
        }
        Field("Notes (defects, extras)", notes) { notes = it }

        error?.let {
            Text(it, color = Color(0xFFFF8A80), fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
        }

        Spacer(Modifier.height(12.dp))
        PrimaryButton(
            text = if (busy) "Writing…" else "Write the draft",
            enabled = item.isNotBlank() && !busy,
        ) {
            busy = true
            error = null
            scope.launch {
                runCatching { ask(facts()) }
                    .onSuccess { reply ->
                        val parsed = parseListing(reply)
                        title = parsed.title
                        description = parsed.description
                        tags = parsed.tags
                    }
                    .onFailure { error = it.message ?: "Could not reach the model" }
                busy = false
            }
        }

        title?.let { draftTitle ->
            Spacer(Modifier.height(18.dp))
            Text("Title", color = Muted2, fontSize = 11.sp)
            Text(draftTitle, color = Cream2, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text(
                text = "Description",
                color = Muted2,
                fontSize = 11.sp,
                modifier = Modifier.padding(top = 12.dp),
            )
            Text(description.orEmpty(), color = Cream2, fontSize = 14.sp, lineHeight = 20.sp)
            if (tags.isNotEmpty()) {
                Text(
                    text = tags.joinToString("  ") { "#$it" },
                    color = Accent2,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 10.dp),
                )
            }
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GhostButton("Copy", Modifier.weight(1f)) {
                    val text = "$draftTitle\n\n${description.orEmpty()}"
                    val clipboard = context.getSystemService(ClipboardManager::class.java)
                    clipboard?.setPrimaryClip(ClipData.newPlainText("Listing", text))
                    Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
                }
                GhostButton("Share", Modifier.weight(1f)) {
                    context.startActivity(
                        Intent.createChooser(
                            Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(
                                    Intent.EXTRA_TEXT,
                                    "$draftTitle\n\n${description.orEmpty()}",
                                )
                            },
                            "Share the listing",
                        ),
                    )
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label, fontSize = 12.sp) },
        singleLine = true,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = Card2,
            unfocusedContainerColor = Card2,
            focusedTextColor = Cream2,
            unfocusedTextColor = Cream2,
            focusedLabelColor = Muted2,
            unfocusedLabelColor = Muted2,
            cursorColor = Accent2,
            focusedIndicatorColor = Line2,
            unfocusedIndicatorColor = Line2,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
    )
}

@Composable
private fun Chip2(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(if (selected) Accent2.copy(alpha = 0.18f) else Card2)
            .border(1.dp, if (selected) Accent2 else Line2, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
    ) {
        Text(label, color = if (selected) Accent2 else Cream2, fontSize = 12.sp)
    }
}

@Composable
private fun PrimaryButton(text: String, enabled: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
            .clip(RoundedCornerShape(26.dp))
            .background(if (enabled) Accent2 else Card2)
            .clickable(enabled = enabled, onClick = onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            color = if (enabled) Ink2 else Muted2,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun GhostButton(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        modifier = modifier
            .height(46.dp)
            .clip(RoundedCornerShape(23.dp))
            .background(Card2)
            .border(1.dp, Line2, RoundedCornerShape(23.dp))
            .clickable(onClick = onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, color = Cream2, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}

/** JSON first, plain text as a fallback, and never a crash on a chatty model. */
private fun parseListing(reply: String): Listing {
    val json = Json { ignoreUnknownKeys = true }
    val start = reply.indexOf('{')
    val end = reply.lastIndexOf('}')
    if (start >= 0 && end > start) {
        runCatching {
            return json.decodeFromString<Listing>(reply.substring(start, end + 1))
        }
    }
    val lines = reply.lines().map { it.trim() }.filter { it.isNotEmpty() }
    return Listing(
        title = lines.firstOrNull()?.removePrefix("#")?.trim().orEmpty(),
        description = lines.drop(1).joinToString("\n"),
    )
}

private val Ink2 = Color(0xFF0E0D0B)
private val Card2 = Color(0xFF1A1815)
private val Line2 = Color(0xFF2A2723)
private val Cream2 = Color(0xFFF4F1E9)
private val Muted2 = Color(0xFF9B958B)
private val Accent2 = Color(0xFFFF8A4C)
