package com.hopa.app.debug

import android.app.appfunctions.AppFunctionManager
import android.app.appfunctions.AppFunctionMetadata
import android.app.appfunctions.AppFunctionSearchSpec
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.OutcomeReceiver
import android.util.Log

/**
 * Debug-only probe: can HOPA read the platform's AppFunction catalogue directly,
 * without the hidden-screen helper? The result goes to logcat as
 * `search=<count> sample=<package/function>`.
 */
class FunctionProbe : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        val manager = context.getSystemService(AppFunctionManager::class.java)
        if (manager == null) {
            Log.i(TAG, "search=null")
            pending.finish()
            return
        }
        val spec = AppFunctionSearchSpec.Builder().build()
        try {
            manager.searchAppFunctions(
                spec,
                context.mainExecutor,
                object : OutcomeReceiver<List<AppFunctionMetadata>, Exception> {
                    override fun onResult(result: List<AppFunctionMetadata>) {
                        val sample = result.take(4).joinToString("; ") {
                            it.name.packageName + "/" + it.name.functionIdentifier
                        }
                        Log.i(TAG, "search=${result.size} sample=$sample")
                        pending.finish()
                    }

                    override fun onError(error: Exception) {
                        Log.i(TAG, "search=error ${error.javaClass.simpleName}: ${error.message}")
                        pending.finish()
                    }
                },
            )
        } catch (error: Exception) {
            Log.i(TAG, "search=throw ${error.javaClass.simpleName}: ${error.message}")
            pending.finish()
        }
    }

    private companion object {
        const val TAG = "HopaFunctionProbe"
    }
}
