package com.hopa.capabilities.apps

import android.app.appfunctions.AppFunctionManager
import android.app.appfunctions.AppFunctionMetadata
import android.app.appfunctions.AppFunctionSearchSpec
import android.app.appfunctions.AppFunctionService
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.OutcomeReceiver
import com.hopa.capabilities.display.client.AppFunctions
import com.hopa.capabilities.display.client.DeclaredFunction
import com.hopa.capabilities.display.client.ShellClient
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Reads the platform's AppFunctions catalogue. The system API is tried first
 * (no helper, no taps); when the platform refuses it, the hidden-screen helper
 * is asked package by package. Nothing is invented when both are unavailable.
 */
class SystemAppFunctionCatalog(
    private val context: Context,
    private val shell: ShellClient,
) : AppFunctionCatalog {

    override suspend fun snapshot(): AppFunctionsSnapshot {
        // An unprivileged app can get an empty list from the system API even when
        // apps declare functions, so an empty system answer is not final: the
        // helper is asked before saying there are none. The system call is
        // bounded, because a binder that never answers must not freeze the list.
        val system = withTimeoutOrNull(2_500) { system() }
        if (system != null && system.functions.isNotEmpty()) {
            return system
        }
        return helper()
    }

    private suspend fun system(): AppFunctionsSnapshot? {
        if (Build.VERSION.SDK_INT < 36) {
            return null
        }
        val manager = context.getSystemService(AppFunctionManager::class.java) ?: return null
        val spec = AppFunctionSearchSpec.Builder()
            .setScopes(
                setOf(
                    AppFunctionMetadata.SCOPE_GLOBAL,
                    AppFunctionMetadata.SCOPE_ACTIVITY,
                ),
            )
            .build()
        return suspendCancellableCoroutine<AppFunctionsSnapshot?> { continuation ->
            try {
                manager.searchAppFunctions(
                    spec,
                    context.mainExecutor,
                    object : OutcomeReceiver<List<AppFunctionMetadata>, Exception> {
                        override fun onResult(result: List<AppFunctionMetadata>) {
                            if (!continuation.isActive) {
                                return
                            }
                            val byPackage = result
                                .groupBy { it.name.packageName }
                                .mapValues { (_, metadata) ->
                                    metadata.map { item ->
                                        DeclaredFunction(
                                            packageName = item.name.packageName,
                                            name = item.schemaMetadata?.name
                                                ?: item.name.functionIdentifier,
                                            functionId = item.name.functionIdentifier,
                                            category = item.schemaMetadata?.category.orEmpty(),
                                            version = item.schemaMetadata?.version ?: 0L,
                                        )
                                    }
                                }
                            continuation.resume(
                                AppFunctionsSnapshot(byPackage, AppFunctionSource.SYSTEM),
                            )
                        }

                        override fun onError(error: Exception) {
                            if (continuation.isActive) {
                                continuation.resume(null)
                            }
                        }
                    },
                )
            } catch (error: Exception) {
                if (continuation.isActive) {
                    continuation.resume(null)
                }
            }
        }
    }

    private suspend fun helper(): AppFunctionsSnapshot {
        val connected = withContext(Dispatchers.IO) {
            runCatching { shell.connect() }.getOrDefault(false)
        }
        if (!connected) {
            return AppFunctionsSnapshot(
                reason = "The hidden screen is not running, so typed actions " +
                    "cannot be read. Links and versions below are still real.",
            )
        }
        val packages = candidatePackages()
        if (packages.isEmpty()) {
            return AppFunctionsSnapshot(reason = "No app on this phone declares typed actions.")
        }
        // One call for the whole phone; the helper lists every package at once.
        val (okAll, allJson) = withContext(Dispatchers.IO) { shell.appFunctions("") }
        if (okAll) {
            val all = AppFunctions.functions(allJson)
                .filter { it.packageName.isNotBlank() }
                .groupBy { it.packageName }
            if (all.isNotEmpty()) {
                return AppFunctionsSnapshot(all, AppFunctionSource.HELPER)
            }
        }
        // Older helpers only know one package per call: keep that path working.
        val found = linkedMapOf<String, List<DeclaredFunction>>()
        for (packageName in packages) {
            val (ok, json) = withContext(Dispatchers.IO) {
                shell.appFunctions(packageName)
            }
            if (ok) {
                AppFunctions.functions(json)
                    .takeIf { it.isNotEmpty() }
                    ?.let { found[packageName] = it }
            }
        }
        return AppFunctionsSnapshot(
            functions = found,
            source = AppFunctionSource.HELPER,
            reason = if (found.isEmpty()) "No app on this phone declares typed actions." else "",
        )
    }

    /** Apps that declare an AppFunctions service; visible via the manifest query. */
    private fun candidatePackages(): List<String> = runCatching {
        val manager = context.packageManager
        val actions = listOf(
            AppFunctionService.SERVICE_INTERFACE,
            "android.app.appsearch.functions.AppFunctionService",
        )
        actions.flatMap { action ->
            manager.queryIntentServices(Intent(action), 0)
                .mapNotNull { it.serviceInfo?.packageName }
        }.distinct()
    }.getOrDefault(emptyList())
}
