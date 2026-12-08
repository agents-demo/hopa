package com.hopa.app.studio

import android.content.ClipData
import android.content.ClipboardManager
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
 * A listing the way a person would actually write one: a hook, three facts,
 * an honest condition line, and the logistics. Text only — nothing but the
 * typed facts leaves the phone, and the screen says so.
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
                ask = { facts, tone -> container.model.complete(request(facts, tone)).text },
            )
        }
    }

    private fun request(facts: String, tone: String) = ModelRequest(
        messages = listOf(
            ModelMessage(
                role = "system",
                content = "You write second-hand marketplace listings that get replies. " +
                    "Answer with strict JSON only: " +
                    "{\"title\":\"\",\"bullets\":[\"\",\"\",\"\"],\"condition\":\"\",\"keywords\":[]}. " +
                    "Title: the item plus the one fact that sells it (sealed, size, limited); under 70 " +
                    "characters; never 'good condition'. Exactly three bullets: the facts a buyer asks " +
                    "about first (size, colour, wear, what is included), each under 80 characters, no full " +
                    "sentences. Condition: one honest line. Keywords: 4 to 6 words a buyer would actually " +
                    "search for; never repeat the title. Tone: $tone. Never invent measurements, materials " +
                    "or defects; if a fact is missing, leave it out.",
            ),
            ModelMessage(role = "user", content = facts),
        ),
        maxTokens = 2000,
        // Reasoning eats the whole budget on a small max: keep it short here.
        reasoningEffort = "low",
    )
}

@Serializable
private data class Listing(
    val title: String = "",
    val bullets: List<String> = emptyList(),
    val condition: String = "",
    val keywords: List<String> = emptyList(),
    /** Older shape, kept so a chatty model still renders something. */
    val description: String = "",
)

/** The form and the last draft, so leaving the screen does not lose them. */
@Serializable
private data class DraftState(
    val item: String = "",
    val brand: String = "",
    val price: String = "",
    val colour: String = "",
    val material: String = "",
    val defects: String = "",
    val reason: String = "",
    val delivery: String = "",
    val condition: String = "Good",
    val tone: String = "Minimal",
    val draft: Listing? = null,
)

private object ListingStore {
    private const val FILE = "listing_drafts"
    private const val KEY = "last"

    fun load(context: android.content.Context): DraftState? =
        context.getSharedPreferences(FILE, android.content.Context.MODE_PRIVATE)
            .getString(KEY, null)
            ?.let { text ->
                runCatching {
                    Json { ignoreUnknownKeys = true }.decodeFromString<DraftState>(text)
                }.getOrNull()
            }

    fun save(context: android.content.Context, state: DraftState) {
        runCatching {
            context.getSharedPreferences(FILE, android.content.Context.MODE_PRIVATE)
                .edit()
                .putString(KEY, Json.encodeToString(state))
                .apply()
        }
    }
}

@Composable
private fun DraftScreen(
    provider: String,
    ask: suspend (String, String) -> String,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val restored = remember { ListingStore.load(context) }
    var item by remember { mutableStateOf(restored?.item.orEmpty()) }
    var brand by remember { mutableStateOf(restored?.brand.orEmpty()) }
    var price by remember { mutableStateOf(restored?.price.orEmpty()) }
    var colour by remember { mutableStateOf(restored?.colour.orEmpty()) }
    var material by remember { mutableStateOf(restored?.material.orEmpty()) }
    var defects by remember { mutableStateOf(restored?.defects.orEmpty()) }
    var reason by remember { mutableStateOf(restored?.reason.orEmpty()) }
    var delivery by remember { mutableStateOf(restored?.delivery.orEmpty()) }
    var condition by remember { mutableStateOf(restored?.condition ?: "Good") }
    var tone by remember { mutableStateOf(restored?.tone ?: "Minimal") }
    var more by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var draft by remember { mutableStateOf(restored?.draft) }

    fun persist(next: Listing?) {
        ListingStore.save(
            context,
            DraftState(
                item = item,
                brand = brand,
                price = price,
                colour = colour,
                material = material,
                defects = defects,
                reason = reason,
                delivery = delivery,
                condition = condition,
                tone = tone,
                draft = next,
            ),
        )
    }

    fun facts(): String = buildString {
        appendLine("Item: $item")
        if (brand.isNotBlank()) appendLine("Brand: $brand")
        if (colour.isNotBlank()) appendLine("Colour: $colour")
        if (material.isNotBlank()) appendLine("Material: $material")
        appendLine("Condition: $condition")
        if (price.isNotBlank()) appendLine("Price: $price")
        if (defects.isNotBlank()) appendLine("Defects: $defects")
        if (reason.isNotBlank()) appendLine("Reason for selling: $reason")
        if (delivery.isNotBlank()) appendLine("Delivery: $delivery")
    }

    fun write() {
        busy = true
        error = null
        scope.launch {
            runCatching { ask(facts(), tone) }
                .onSuccess { reply ->
                    val parsed = parseListing(reply)
                    draft = parsed
                    persist(parsed)
                }
                .onFailure { error = it.message ?: "Could not reach the model" }
            busy = false
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Paper)
            .systemBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp),
    ) {
        Text(
            text = "New listing",
            color = Ink2,
            fontSize = 24.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(top = 18.dp),
        )
        Text(
            text = "We write the words. Your text goes to $provider; the photo stays on this phone.",
            color = Muted2,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            modifier = Modifier.padding(top = 4.dp, bottom = 16.dp),
        )

        Field("What are you selling?", item) { item = it }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.weight(1f)) { Field("Brand", brand) { brand = it } }
            Box(Modifier.weight(1f)) { Field("Price", price) { price = it } }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf("New", "Like new", "Good", "Fair").forEach { option ->
                Chip2(option, condition == option) { condition = option }
            }
        }
        Text(
            text = if (more) "Fewer details" else "Add colour, defects, delivery…",
            color = Accent2,
            fontSize = 12.sp,
            modifier = Modifier
                .clickable { more = !more }
                .padding(vertical = 10.dp),
        )
        if (more) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.weight(1f)) { Field("Colour", colour) { colour = it } }
                Box(Modifier.weight(1f)) { Field("Material", material) { material = it } }
            }
            Field("Defects (be honest)", defects) { defects = it }
            Field("Why are you selling?", reason) { reason = it }
            Field("Delivery", delivery) { delivery = it }
        }

        Text(
            text = "Tone",
            color = Muted2,
            fontSize = 11.sp,
            modifier = Modifier.padding(top = 12.dp, bottom = 6.dp),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Minimal", "Playful", "Premium").forEach { option ->
                Chip2(option, tone == option) { tone = option }
            }
        }

        error?.let {
            Text(it, color = Danger, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp))
        }

        Spacer(Modifier.height(16.dp))
        PrimaryButton(if (busy) "Writing…" else "Write the draft", item.isNotBlank() && !busy) {
            write()
        }

        draft?.let { listing ->
            Spacer(Modifier.height(20.dp))
            Text(
                text = "Saved on this phone · copy or share to keep it elsewhere",
                color = Muted2,
                fontSize = 11.sp,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(Color.White)
                    .border(1.dp, Line2, RoundedCornerShape(22.dp))
                    .padding(16.dp),
            ) {
                Text(
                    text = listing.title,
                    color = Ink2,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = 23.sp,
                )
                val bullets = listing.bullets.ifEmpty {
                    listing.description.lines().filter { it.isNotBlank() }
                }
                bullets.forEach { line ->
                    Row(Modifier.padding(top = 8.dp)) {
                        Text("•", color = Accent2, fontSize = 14.sp)
                        Text(
                            text = line,
                            color = Ink2,
                            fontSize = 14.sp,
                            lineHeight = 19.sp,
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                }
                if (listing.condition.isNotBlank()) {
                    Text(
                        text = listing.condition,
                        color = Muted2,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(top = 10.dp),
                    )
                }
                if (listing.keywords.isNotEmpty()) {
                    Text(
                        text = listing.keywords.joinToString("  "),
                        color = Accent2,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GhostButton("Copy", Modifier.weight(1f)) {
                    val clipboard = context.getSystemService(ClipboardManager::class.java)
                    clipboard?.setPrimaryClip(ClipData.newPlainText("Listing", plainText(listing)))
                    Toast.makeText(context, "Copied", Toast.LENGTH_SHORT).show()
                }
                GhostButton("Share", Modifier.weight(1f)) {
                    context.startActivity(
                        Intent.createChooser(
                            Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, plainText(listing))
                            },
                            "Share the listing",
                        ),
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                text = "Regenerate with another tone",
                color = Muted2,
                fontSize = 12.sp,
                modifier = Modifier
                    .clickable { write() }
                    .padding(vertical = 6.dp),
            )
        }
        Spacer(Modifier.height(28.dp))
    }
}

private fun plainText(listing: Listing): String = buildString {
    appendLine(listing.title)
    appendLine()
    listing.bullets.ifEmpty {
        listing.description.lines().filter { it.isNotBlank() }
    }.forEach { appendLine("• $it") }
    if (listing.condition.isNotBlank()) appendLine()
    if (listing.condition.isNotBlank()) appendLine(listing.condition)
}

@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label, fontSize = 12.sp) },
        singleLine = true,
        shape = RoundedCornerShape(16.dp),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = Color.White,
            unfocusedContainerColor = Color.White,
            focusedTextColor = Ink2,
            unfocusedTextColor = Ink2,
            focusedLabelColor = Muted2,
            unfocusedLabelColor = Muted2,
            cursorColor = Accent2,
            focusedIndicatorColor = Accent2,
            unfocusedIndicatorColor = Line2,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
    )
}

@Composable
private fun Chip2(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(if (selected) Ink2 else Color.White)
            .border(1.dp, if (selected) Ink2 else Line2, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
    ) {
        Text(label, color = if (selected) Paper else Ink2, fontSize = 12.sp)
    }
}

@Composable
private fun PrimaryButton(text: String, enabled: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(52.dp)
            .clip(RoundedCornerShape(26.dp))
            .background(if (enabled) Accent2 else Line2)
            .clickable(enabled = enabled, onClick = onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            color = if (enabled) Color.White else Muted2,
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
            .background(Color.White)
            .border(1.dp, Line2, RoundedCornerShape(23.dp))
            .clickable(onClick = onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, color = Ink2, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}

/** JSON first, prose as a fallback, never a crash on a chatty model. */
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

private val Paper = Color(0xFFFBFAF7)
private val Ink2 = Color(0xFF1A1815)
private val Line2 = Color(0xFFE2DED4)
private val Muted2 = Color(0xFF6B645B)
private val Accent2 = Color(0xFFFF8A4C)
private val Danger = Color(0xFFB3261E)
