package com.hopa.capabilities.apps

import com.hopa.capabilities.display.client.DeclaredFunction

/** Where the typed actions on this phone were read from. */
enum class AppFunctionSource { SYSTEM, HELPER, NONE }

/**
 * One package's declared functions, or why none could be read. A missing helper
 * is a normal state: the screen still shows versions and links.
 */
data class AppFunctionsSnapshot(
    val functions: Map<String, List<DeclaredFunction>> = emptyMap(),
    val source: AppFunctionSource = AppFunctionSource.NONE,
    val reason: String = "",
)

interface AppFunctionCatalog {
    suspend fun snapshot(): AppFunctionsSnapshot
}
