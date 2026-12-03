package com.hopa.capabilities.apps

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build

object AppSurfaceCatalog {

    /** The permissions a person actually notices when an action runs. */
    private val INTERESTING = linkedMapOf(
        "android.permission.POST_NOTIFICATIONS" to "Notifications",
        "android.permission.SCHEDULE_EXACT_ALARM" to "Exact alarms",
        "android.permission.USE_EXACT_ALARM" to "Exact alarms",
        "android.permission.INTERNET" to "Internet",
        "android.permission.READ_CONTACTS" to "Contacts",
        "android.permission.CAMERA" to "Camera",
        "android.permission.RECORD_AUDIO" to "Microphone",
        "android.permission.ACCESS_FINE_LOCATION" to "Location",
        "android.permission.READ_MEDIA_IMAGES" to "Photos",
        "android.permission.READ_EXTERNAL_STORAGE" to "Files",
        "android.permission.QUERY_ALL_PACKAGES" to "All apps",
    )

    private data class MimeProbe(val label: String, val action: String, val type: String)

    private val MIME_PROBES = listOf(
        MimeProbe("Text", Intent.ACTION_SEND, "text/plain"),
        MimeProbe("Photos", Intent.ACTION_SEND, "image/*"),
        MimeProbe("Video", Intent.ACTION_SEND, "video/*"),
        MimeProbe("Audio", Intent.ACTION_SEND, "audio/*"),
        MimeProbe("PDFs", Intent.ACTION_SEND, "application/pdf"),
        MimeProbe("Several photos", Intent.ACTION_SEND_MULTIPLE, "image/*"),
    )

    fun read(context: Context, packages: Set<String>): Map<String, AppSurface> {
        val manager = context.packageManager
        val defaults = defaultHandlers(manager)
        val mime = mimeSupport(manager, packages)
        val widgets = widgets(context)
        val tiles = handlers(manager, Intent("android.service.quicksettings.action.QS_TILE"))
        val media = handlers(manager, Intent("android.media.browse.MediaBrowserService"))
        return packages.mapNotNull { packageName ->
            val info = runCatching { info(manager, packageName) }.getOrNull()
                ?: return@mapNotNull null
            packageName to surface(
                info = info,
                manager = manager,
                defaults = defaults[info.packageName].orEmpty(),
                mime = mime[info.packageName].orEmpty(),
                widget = info.packageName in widgets,
                tile = info.packageName in tiles,
                media = info.packageName in media,
            )
        }.toMap()
    }

    @Suppress("DEPRECATION")
    private fun info(manager: PackageManager, packageName: String): PackageInfo? =
        if (Build.VERSION.SDK_INT >= 33) {
            manager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(FLAGS))
        } else {
            manager.getPackageInfo(packageName, FLAGS.toInt())
        }

    private fun surface(
        info: PackageInfo,
        manager: PackageManager,
        defaults: List<String>,
        mime: List<String>,
        widget: Boolean,
        tile: Boolean,
        media: Boolean,
    ): AppSurface {
        val app = info.applicationInfo
        val activities = info.activities.orEmpty()
        val open = activities.filter { it.exported }
        return AppSurface(
            mimeTypes = mime,
            permissions = permissions(info),
            defaults = defaults,
            components = AppComponents(
                activities = activities.size,
                services = info.services?.size ?: 0,
                receivers = info.receivers?.size ?: 0,
                providers = info.providers?.size ?: 0,
                widget = widget,
                tile = tile,
                media = media,
                exported = open.size,
                openScreens = open.map { it.name.substringAfterLast('.') }
                    .distinct()
                    .sorted()
                    .take(MAX_OPEN_SCREENS),
            ),
            tech = AppTech(
                versionCode = info.longVersionCode,
                targetSdk = app?.targetSdkVersion ?: 0,
                minSdk = app?.minSdkVersion ?: 0,
                installer = installer(manager, info),
                updatedAt = info.lastUpdateTime,
                uid = app?.uid ?: 0,
                enabled = app?.enabled ?: true,
            ),
        )
    }

    private fun permissions(info: PackageInfo): List<AppPermission> {
        val names = info.requestedPermissions ?: return emptyList()
        val flags = info.requestedPermissionsFlags ?: IntArray(names.size)
        return names.mapIndexedNotNull { index, name ->
            val label = INTERESTING[name] ?: return@mapIndexedNotNull null
            val granted = index < flags.size &&
                flags[index] and PackageInfo.REQUESTED_PERMISSION_GRANTED != 0
            AppPermission(label, granted)
        }.distinctBy { it.label }
    }

    /** Each probed MIME the app accepts, so "Photos" is a fact, not a guess. */
    private fun mimeSupport(
        manager: PackageManager,
        packages: Set<String>,
    ): Map<String, List<String>> {
        val found = mutableMapOf<String, MutableList<String>>()
        for (probe in MIME_PROBES) {
            val intent = Intent(probe.action).setType(probe.type)
            val handlers = runCatching {
                manager.queryIntentActivities(intent, 0)
                    .map { it.activityInfo.packageName }
                    .toSet()
            }.getOrDefault(emptySet())
            for (packageName in handlers) {
                if (packageName in packages) {
                    found.getOrPut(packageName) { mutableListOf() }.add(probe.label)
                }
            }
        }
        return found.mapValues { (_, list) -> list.distinct() }
    }

    private fun handlers(manager: PackageManager, intent: Intent): Set<String> = runCatching {
        manager.queryIntentServices(intent, 0)
            .mapNotNull { it.serviceInfo?.packageName }
            .toSet()
    }.getOrDefault(emptySet())

    private fun widgets(context: Context): Set<String> = runCatching {
        AppWidgetManager.getInstance(context).installedProviders
            .map { it.provider.packageName }
            .toSet()
    }.getOrDefault(emptySet())

    @Suppress("DEPRECATION")
    private fun installer(manager: PackageManager, info: PackageInfo): String {
        val source = if (Build.VERSION.SDK_INT >= 30) {
            runCatching {
                manager.getInstallSourceInfo(info.packageName).installingPackageName
            }.getOrNull()
        } else {
            runCatching { manager.getInstallerPackageName(info.packageName) }.getOrNull()
        }
        return when (source) {
            null, "com.android.vending" -> "Play Store"
            "com.sec.android.app.samsungapps", "com.samsung.android.galaxy" -> "Galaxy Store"
            else -> source.orEmpty()
        }
    }

    /** Which package currently answers the four system roles a phone uses daily. */
    private fun defaultHandlers(manager: PackageManager): Map<String, List<String>> {
        val found = mutableMapOf<String, MutableList<String>>()
        val probes = listOf(
            "Browser" to Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")),
            "Dialer" to Intent(Intent.ACTION_DIAL, Uri.parse("tel:0")),
            "Messages" to Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:0")),
            "Home" to Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
        )
        for ((role, intent) in probes) {
            val packageName = runCatching {
                manager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
                    ?.activityInfo
                    ?.packageName
            }.getOrNull() ?: continue
            found.getOrPut(packageName) { mutableListOf() }.add(role)
        }
        return found
    }

    private const val MAX_OPEN_SCREENS = 40

    private const val FLAGS = PackageManager.GET_ACTIVITIES.toLong() or
        PackageManager.GET_SERVICES.toLong() or
        PackageManager.GET_RECEIVERS.toLong() or
        PackageManager.GET_PROVIDERS.toLong() or
        PackageManager.GET_PERMISSIONS.toLong()
}
