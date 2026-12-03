package com.hopa.contracts.turn

/**
 * Where a shown comparison goes. The executor validates and cleans the rows;
 * the host stores them for the read-only table, so the engine never depends on
 * an Android store.
 */
interface ComparisonPort {
    fun show(rows: List<ComparisonRow>)
}
