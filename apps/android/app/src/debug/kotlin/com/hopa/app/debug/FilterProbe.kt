package com.hopa.app.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.util.Log

/**
 * Debug-only probe: is the full intent-filter list of another app readable on
 * this Android build? The public SDK hides `intentFilters`, but the framework
 * class may still expose it to reflection. The result goes to logcat.
 */
class FilterProbe : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val manager = context.packageManager
        val packageName = intent.getStringExtra("package") ?: "com.whatsapp"
        val info = runCatching {
            manager.getPackageInfo(
                packageName,
                PackageManager.GET_ACTIVITIES or
                    PackageManager.GET_SERVICES or
                    PackageManager.GET_RECEIVERS or
                    PackageManager.GET_INTENT_FILTERS,
            )
        }.getOrElse {
            Log.i(TAG, "info=error ${it.javaClass.simpleName}: ${it.message}")
            return
        }
        val components = listOfNotNull(
            info.activities?.asList(),
            info.services?.asList(),
            info.receivers?.asList(),
        ).flatten()
        val filters = mutableListOf<IntentFilter>()
        var error = ""
        for (component in components) {
            val value = readField(component.javaClass, component) ?: continue
            if (value is Array<*>) {
                filters += value.filterIsInstance<IntentFilter>()
            } else {
                error = "value is ${value.javaClass.simpleName}"
            }
        }
        val hosts = filters.flatMap { filter ->
            (0 until filter.countDataAuthorities()).mapNotNull {
                filter.getDataAuthority(it)?.host
            }
        }.distinct().take(12)
        val schemes = filters.flatMap { filter ->
            (0 until filter.countDataSchemes()).mapNotNull { filter.getDataScheme(it) }
        }.distinct().take(12)
        val types = filters.flatMap { filter ->
            (0 until filter.countDataTypes()).mapNotNull { filter.getDataType(it) }
        }.distinct().take(12)
        Log.i(
            TAG,
            "package=$packageName filters=${filters.size} " +
                "hosts=$hosts schemes=$schemes types=$types error=$error",
        )
    }

    /** Try the public field, then the declared one, with no hidden-API bypass. */
    private fun readField(type: Class<*>, target: Any): Any? {
        for (name in listOf("intentFilters")) {
            val field = runCatching { type.getField(name) }.getOrNull()
                ?: runCatching { type.getDeclaredField(name) }.getOrNull()
                ?: continue
            val value = runCatching { field.get(target) }.getOrElse {
                Log.i(TAG, "field=$name error=${it.javaClass.simpleName}: ${it.message}")
                return null
            }
            Log.i(TAG, "field=$name ok on ${type.simpleName}")
            return value
        }
        Log.i(TAG, "field=intentFilters missing on ${type.simpleName}")
        return null
    }

    private companion object {
        const val TAG = "HopaFilterProbe"
    }
}
