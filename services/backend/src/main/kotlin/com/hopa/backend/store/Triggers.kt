package com.hopa.backend.store

/**
 * The SQLSTATE every V12.6 invariant trigger raises. The service maps it to a
 * stable refusal instead of letting a limit surface as a 500.
 */
internal const val TRIGGER_REFUSAL = "P0001"
