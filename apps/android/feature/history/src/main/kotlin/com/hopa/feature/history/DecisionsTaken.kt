package com.hopa.feature.history

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hopa.data.database.entity.DecisionTrailEntity
import com.hopa.runlog.trail.DecisionPoint
import com.hopa.ui.theme.HopaColor

/**
 * The collapsible "Decisions taken" section of one Run history card: every
 * decision the turn noted, in order, with who made it, why, and what lost.
 * [entries] is null until the section is opened for the first time.
 */
@Composable
fun DecisionsTaken(
    count: Int,
    entries: List<DecisionTrailEntity>?,
    onToggle: () -> Unit,
) {
    val open = entries != null
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button, onClick = onToggle)
                .padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                "Decisions taken ($count)",
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = HopaColor.Primary,
            )
            Icon(
                imageVector = if (open) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                contentDescription = if (open) "Hide decisions" else "Show decisions",
                tint = HopaColor.Primary,
            )
        }
        AnimatedVisibility(visible = open) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                HorizontalDivider(color = HopaColor.Divider)
                entries.orEmpty().forEach { entry -> DecisionLine(entry) }
            }
        }
    }
}

@Composable
private fun DecisionLine(entry: DecisionTrailEntity) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            listOf(where(entry.step), label(entry.point), entry.decidedBy).joinToString(" · "),
            fontSize = 11.sp,
            color = HopaColor.TextHint,
        )
        Text(
            entry.chosen,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = if (entry.point == DecisionPoint.GUARD || entry.reason == "declined") {
                HopaColor.Warning
            } else {
                HopaColor.TextPrimary
            },
        )
        if (entry.why.isNotBlank()) {
            Text(entry.why, fontSize = 12.sp, color = HopaColor.TextSecondary)
        }
        val alternatives = entry.alternativeList
        if (alternatives.isNotEmpty()) {
            Text(
                "Passed over: " + alternatives.joinToString("; "),
                fontSize = 11.sp,
                color = HopaColor.TextHint,
            )
        }
    }
}

private fun where(step: Int): String = if (step < 0) "Turn" else "Step ${step + 1}"

private fun label(point: String): String = when (point) {
    DecisionPoint.PLAN -> "Plan"
    DecisionPoint.SOURCE -> "Answered by"
    DecisionPoint.PROPOSE -> "Proposed"
    DecisionPoint.LAYER -> "Decision layer"
    DecisionPoint.REWRITE -> "Adjusted"
    DecisionPoint.GUARD -> "Safety rule"
    DecisionPoint.APPROVAL -> "Approval"
    DecisionPoint.END -> "Ended"
    else -> point
}
