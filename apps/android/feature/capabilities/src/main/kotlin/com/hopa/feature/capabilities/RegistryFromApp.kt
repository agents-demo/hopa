package com.hopa.feature.capabilities

import com.hopa.catalog.registry.CapabilityAction

/**
 * Fills the one registry shape from what the phone proved about one app: its
 * typed functions, the Android hand-offs it answers and the links it opens.
 * The app version travels with every entry, so a saved action is refused after
 * an update instead of being replayed blindly.
 */
object RegistryFromApp {
    fun entries(app: AppCapability): List<CapabilityAction> = buildList {
        app.functions.forEach { function ->
            add(
                CapabilityAction(
                    app = app.packageName,
                    action = "app.function:${function.name}",
                    parameters = emptyList(),
                    version = app.version,
                ),
            )
        }
        app.handoffs.forEach { handoff ->
            add(
                CapabilityAction(
                    app = app.packageName,
                    action = handoff.action,
                    parameters = listOf("text"),
                    version = app.version,
                ),
            )
        }
        app.links.forEach { link ->
            add(
                CapabilityAction(
                    app = app.packageName,
                    action = "link:$link",
                    version = app.version,
                ),
            )
        }
    }
}
