package com.hopa.data.database.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * One decision of one turn, as the Run history card shows it. Alternatives are
 * stored one per line: the card only lists them, it never queries them.
 */
@Entity(tableName = "decision_trail", indices = [Index("runId")])
data class DecisionTrailEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val runId: String,
    val step: Int,
    val point: String,
    val decidedBy: String,
    val chosen: String,
    val reason: String,
    val why: String,
    val alternatives: String,
    val at: Long,
) {
    val alternativeList: List<String>
        get() = alternatives.split('\n').filter { it.isNotBlank() }
}
