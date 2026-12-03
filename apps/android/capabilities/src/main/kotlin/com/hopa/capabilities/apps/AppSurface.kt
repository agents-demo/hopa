package com.hopa.capabilities.apps

/** One permission that changes what an action can do, and whether the app holds it. */
data class AppPermission(
    val label: String,
    val granted: Boolean,
)

/** What the app declares structurally: components, widgets, tiles, media. */
data class AppComponents(
    val activities: Int,
    val services: Int,
    val receivers: Int,
    val providers: Int,
    val widget: Boolean,
    val tile: Boolean,
    val media: Boolean,
    /** Activities other apps may start, and their class names (capped). */
    val exported: Int = 0,
    val openScreens: List<String> = emptyList(),
)

/** Build facts that explain behaviour and compatibility. */
data class AppTech(
    val versionCode: Long,
    val targetSdk: Int,
    val minSdk: Int,
    val installer: String,
    val updatedAt: Long,
    val uid: Int,
    val enabled: Boolean,
)

/**
 * What the phone can prove about an app beyond launch: the MIME types it really
 * answers (probed, not the full manifest), permissions that gate an action, the
 * system role it holds, components and build facts.
 */
data class AppSurface(
    val mimeTypes: List<String> = emptyList(),
    val permissions: List<AppPermission> = emptyList(),
    val defaults: List<String> = emptyList(),
    val components: AppComponents = AppComponents(0, 0, 0, 0, false, false, false),
    val tech: AppTech = AppTech(0, 0, 0, "", 0, 0, true),
)
