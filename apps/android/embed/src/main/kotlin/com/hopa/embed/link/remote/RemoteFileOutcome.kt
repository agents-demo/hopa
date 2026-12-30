package com.hopa.embed.link.remote

import java.io.File

/** What one file handoff came to: a saved file, or a named refusal. */
sealed interface RemoteFileOutcome {
    data class Saved(val file: File, val name: String) : RemoteFileOutcome

    data class Failed(val code: String, val retryable: Boolean, val message: String) : RemoteFileOutcome
}
