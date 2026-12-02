package com.hopa.app.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.hopa.app.HopaApplication
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Debug-only: install a local sandbox provider and link it through the real
 * OAuth flow, so the provider API channel can be exercised on a device against
 * a local server (adb reverse) instead of a production provider. Never in a
 * release.
 */
class DebugProviderSandbox : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val apiBase = intent.getStringExtra("apiBase")
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: "http://127.0.0.1:8080"
        val pending = goAsync()
        val container = (context.applicationContext as HopaApplication).container
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val file = File(context.filesDir, "providers.json")
                file.writeText(providers(apiBase))
                val authorize = container.oauth.start("sandbox")
                if (authorize == null) {
                    Log.i(TAG, "link=failed: no sandbox provider")
                    return@launch
                }
                val state = Regex("(?:^|[?&])state=([^&]+)")
                    .find(authorize)
                    ?.groupValues
                    ?.get(1)
                    ?: run {
                        Log.i(TAG, "link=failed: no state")
                        return@launch
                    }
                val result = container.oauth.complete("hopa://oauth?code=dev&state=$state")
                Log.i(TAG, "link=$result")
            } catch (error: Exception) {
                Log.i(TAG, "link=failed: ${error.message}")
            } finally {
                pending.finish()
            }
        }
    }

    private fun providers(apiBase: String): String = """
        {"version":1,"providers":[{
          "id":"sandbox","app":"com.hopa.sandbox",
          "authorizeUrl":"$apiBase/authorize","tokenUrl":"$apiBase/token",
          "clientId":"hopa-device","scopes":["read","act"],
          "grantScopes":{"read":"read","act":"act"},
          "apiBase":"$apiBase","sandbox":true,
          "operations":[
            {"id":"hotels.search","method":"GET","path":"/hotels","scope":"read",
             "requiredParams":["city"],"response":"json","requiredFields":["hotels"],
             "description":"Search hotels for a city.","version":"1"},
            {"id":"orders.create","method":"POST","path":"/orders","scope":"act",
             "write":true,"response":"json","requiredFields":["id"],
             "description":"Create an order.","version":"1"}
          ]
        }]}
    """.trimIndent()

    private companion object {
        const val TAG = "HopaDebugProvider"
    }
}
