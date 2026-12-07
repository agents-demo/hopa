package com.hopa.data.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import com.hopa.data.database.entity.DecisionTrailEntity

@Dao
interface DecisionTrailDao {
    @Insert
    suspend fun insert(row: DecisionTrailEntity)

    /** Every entry of one run, in the order it was written. */
    @Query("SELECT * FROM decision_trail WHERE runId = :runId ORDER BY id")
    suspend fun forRun(runId: String): List<DecisionTrailEntity>

    @Query("SELECT runId, COUNT(*) AS n FROM decision_trail WHERE runId IN (:runIds) GROUP BY runId")
    suspend fun counts(runIds: List<String>): List<TrailCount>

    @Query(
        "DELETE FROM decision_trail WHERE id NOT IN " +
            "(SELECT id FROM decision_trail ORDER BY id DESC LIMIT :keep)",
    )
    suspend fun prune(keep: Int)

    @Query("DELETE FROM decision_trail")
    suspend fun clearAll()

    /** One transaction: a row is never written without the prune that follows it. */
    @Transaction
    suspend fun insertAndPrune(row: DecisionTrailEntity, keep: Int) {
        insert(row)
        prune(keep)
    }
}

/** How many decisions one run has; the card shows the number before it expands. */
data class TrailCount(val runId: String, val n: Int)
