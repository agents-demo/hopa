package com.hopa.feature.capabilities

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hopa.contracts.turn.ComparisonRow
import com.hopa.ui.component.HopaPageHeader
import com.hopa.ui.theme.HopaColor
import java.text.DateFormat
import java.util.Date

/** The last comparison: read-only rows, each with its own source and time. */
@Composable
fun ComparisonScreen(
    state: ComparisonUiState,
    onBack: () -> Unit,
    onClear: () -> Unit,
) {
    val context = LocalContext.current
    Scaffold(
        containerColor = HopaColor.Bg,
        topBar = {
            HopaPageHeader(title = stringResource(R.string.comparison_title), onBack = onBack)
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
            item { ReadOnlyCard() }
            if (state.rows.isNotEmpty()) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = pluralStringResource(
                                R.plurals.comparison_sources,
                                state.rows.size,
                                state.rows.size,
                                date(state.createdAt),
                            ),
                            fontSize = 11.sp,
                            color = HopaColor.TextHint,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = onClear) {
                            Text(
                                stringResource(R.string.comparison_clear),
                                fontSize = 12.sp,
                                color = HopaColor.TextSecondary,
                            )
                        }
                    }
                }
            }
            if (state.loading) {
                item {
                    Text(
                        stringResource(R.string.comparison_loading),
                        fontSize = 13.sp,
                        color = HopaColor.TextHint,
                    )
                }
            } else if (state.rows.isEmpty()) {
                item {
                    Text(
                        stringResource(R.string.comparison_empty),
                        fontSize = 13.sp,
                        color = HopaColor.TextHint,
                    )
                }
            } else {
                items(state.rows) { row ->
                    ComparisonCard(
                        row = row,
                        onOpen = {
                            runCatching {
                                context.startActivity(
                                    Intent(Intent.ACTION_VIEW, Uri.parse(row.url))
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun ReadOnlyCard() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(HopaColor.Surface, RoundedCornerShape(16.dp))
            .border(1.dp, HopaColor.Divider, RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = stringResource(R.string.comparison_sources_title),
            fontSize = 16.sp,
            fontWeight = FontWeight.Medium,
            color = HopaColor.TextPrimary,
        )
        Text(
            text = stringResource(R.string.comparison_sources_body),
            fontSize = 11.5.sp,
            color = HopaColor.TextHint,
        )
    }
}

@Composable
private fun ComparisonCard(
    row: ComparisonRow,
    onOpen: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(HopaColor.Surface, RoundedCornerShape(14.dp))
            .border(1.dp, HopaColor.Divider, RoundedCornerShape(14.dp))
            .padding(start = 14.dp, top = 10.dp, bottom = 6.dp, end = 6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = row.source,
            fontSize = 10.5.sp,
            color = HopaColor.TextHint,
        )
        Text(
            text = row.title,
            fontSize = 14.5.sp,
            color = HopaColor.TextPrimary,
        )
        Text(
            text = price(row),
            fontSize = 13.sp,
            color = HopaColor.TextPrimary,
        )
        val detail = listOf(row.availability, time(row.capturedAt))
            .filter { it.isNotBlank() }
            .joinToString(" · ")
        if (detail.isNotBlank()) {
            Text(
                text = detail,
                fontSize = 11.sp,
                color = HopaColor.TextSecondary,
            )
        }
        TextButton(onClick = onOpen) {
            Text(stringResource(R.string.comparison_open), fontSize = 12.sp)
        }
    }
}

private fun price(row: ComparisonRow): String =
    "${row.currency} ${"%.2f".format(row.price)}"

private fun time(millis: Long): String =
    DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(millis))

private fun date(millis: Long): String =
    DateFormat.getDateInstance(DateFormat.SHORT).format(Date(millis))
