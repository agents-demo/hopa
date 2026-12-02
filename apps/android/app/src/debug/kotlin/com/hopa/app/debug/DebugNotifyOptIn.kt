package com.hopa.app.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.hopa.app.HopaApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Debug-only: add one package to the notification opt-in list, so a device test
 * can post a notification from a package the consent UI does not list (the
 * shell). Never in a release.
 */
class DebugNotifyOptIn : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val packageName = intent.getStringExtra("package").orEmpty().trim()
        if (packageName.isBlank()) {
            return
        }
        val pending = goAsync()
        val container = (context.applicationContext as HopaApplication).container
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                container.settings.update { current ->
                    current.copy(notificationApps = current.notificationApps + packageName)
                }
                Log.i(TAG, "opted in $packageName")
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        const val TAG = "HopaDebugNotify"
    }
}
