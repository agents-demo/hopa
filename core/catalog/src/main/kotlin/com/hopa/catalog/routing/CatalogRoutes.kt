package com.hopa.catalog.routing

import com.hopa.contracts.ports.InstalledApp
import com.hopa.catalog.data.CatalogApp
import com.hopa.catalog.data.CatalogTarget
import com.hopa.catalog.store.CatalogSnapshot

/**
 * The catalog is one list for every platform; this is where a client asks for
 * the launch target that belongs to it. A platform with no mapping gets an
 * empty target, which the router hint reports instead of inventing one.
 *
 * The status says what a surface can honestly offer: `ready` when the app opens
 * on this device, `unconfirmed` when the catalog names a target the device does
 * not have, `none` when there is no target for this platform at all. The
 * catalog's id is kept in `target` either way, so a missing app can be offered
 * somewhere to install it from.
 */
object CatalogRoutes {
    fun targets(
        installed: List<InstalledApp> = emptyList(),
        platform: String = "",
        knowledge: CatalogSnapshot,
    ): List<RouteTarget> {
        val apps = knowledge.catalog.map { app ->
            val chosen = platformTarget(app, platform)
            val launch = launchTarget(app, chosen, platform, installed)
            RouteTarget(
                name = app.id,
                display = app.display,
                kind = "app",
                bundle = launch.first,
                aliases = app.aliases,
                purpose = app.purpose,
                actions = app.actions,
                status = launch.second,
                target = chosen?.id.orEmpty(),
            )
        }
        val sites = knowledge.sites.map { site ->
            RouteTarget(
                name = site.id,
                display = site.display,
                kind = "site",
                domains = site.domains,
                aliases = site.aliases,
                purpose = site.purpose,
                actions = site.actions,
                status = if (site.domains.isEmpty()) "none" else "ready",
            )
        }
        return apps + sites
    }

    /**
     * Add the installed apps the catalog does not name, but only when the goal
     * or a remembered choice makes them relevant. A bare installed list is not
     * enough: a courier app must not become the answer to "order dinner" just
     * because it is installed.
     */
    fun withInstalled(
        targets: List<RouteTarget>,
        installed: List<InstalledApp>,
        include: (InstalledApp) -> Boolean,
    ): List<RouteTarget> {
        val known = targets
            .filter { it.bundle.isNotBlank() }
            .map { it.bundle.lowercase() }
            .toSet()
        val extra = installed
            .filter { it.packageName.lowercase() !in known && include(it) }
            .distinctBy { it.packageName.lowercase() }
            .map { app ->
                RouteTarget(
                    name = app.packageName,
                    display = app.label,
                    kind = "app",
                    bundle = app.packageName,
                    aliases = listOf(app.label),
                    status = "ready",
                    target = app.packageName,
                )
            }
        return targets + extra
    }

    /** The catalog block for this platform; null when the platform is unknown. */
    private fun platformTarget(app: CatalogApp, platform: String): CatalogTarget? = when (platform.lowercase()) {
        "android" -> app.android
        "windows" -> app.windows
        "harmonyos", "harmony" -> app.harmonyos
        else -> null
    }

    private fun launchTarget(
        app: CatalogApp,
        chosen: CatalogTarget?,
        platform: String,
        installed: List<InstalledApp>,
    ): Pair<String, String> {
        if (chosen == null || chosen.id.isBlank()) {
            return "" to "none"
        }
        if (!platform.equals("android", ignoreCase = true)) {
            return chosen.id to "ready"
        }
        // On a phone the installed list is the authority: an unconfirmed package
        // is only used when it is really there, otherwise a label match decides.
        val present = installed.any { it.packageName.equals(chosen.id, ignoreCase = true) }
        if (chosen.verified || present) {
            return chosen.id to "ready"
        }
        val byLabel = installedPackage(app.display, app.aliases, installed)
        return if (byLabel.isEmpty()) "" to "unconfirmed" else byLabel to "ready"
    }

    /** The phone's own package for a catalog name; empty when the app is not installed. */
    private fun installedPackage(display: String, aliases: List<String>, installed: List<InstalledApp>): String {
        if (installed.isEmpty()) {
            return ""
        }
        val names = (listOf(display) + aliases).map(::normalizedLabel).filter { it.isNotEmpty() }
        installed.firstOrNull { app ->
            names.contains(normalizedLabel(app.label))
        }?.let { return it.packageName }
        // The same app can carry extra words on an OEM build: the catalog's
        // "Files" is Samsung's "My Files", and "Drive" can be "Google Drive".
        // Match at word level so the router names the installed package
        // instead of telling the model the app is missing.
        return installed.mapNotNull { app ->
            val label = normalizedLabel(app.label)
            if (label.isEmpty()) {
                return@mapNotNull null
            }
            val labelWords = wordsOf(label)
            var extraWords = Int.MAX_VALUE
            for (name in names) {
                val nameWords = wordsOf(name)
                if (nameWords.isEmpty()) {
                    continue
                }
                when {
                    labelWords.containsAll(nameWords) ->
                        extraWords = minOf(extraWords, labelWords.size - nameWords.size)
                    nameWords.containsAll(labelWords) && labelWords.any { it.length >= 3 } ->
                        extraWords = minOf(extraWords, nameWords.size - labelWords.size)
                }
            }
            if (extraWords == Int.MAX_VALUE) {
                null
            } else {
                app to extraWords
            }
        }.sortedWith(
            compareBy(
                { it.second },
                { it.first.label.length },
                { it.first.packageName },
            ),
        ).firstOrNull()?.first?.packageName.orEmpty()
    }

    private fun normalizedLabel(value: String): String = value.trim().lowercase()

    private fun wordsOf(value: String): Set<String> =
        value.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }.toSet()
}
