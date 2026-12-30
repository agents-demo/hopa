package com.hopa.embed

import android.app.ActivityManager
import android.content.Context
import android.os.PowerManager
import com.hopa.engine.llama.AndroidLocalModelStore
import com.hopa.engine.llama.LocalModelStore
import com.hopa.inference.local.LocalModelCatalogue
import java.io.File

/**
 * The model files the embedded engine can run.
 *
 * The directory and naming match HOPA's app container (`filesDir/models`,
 * `<id>-<hash>.<format>`), so importing or downloading in the native settings
 * screen is picked up by the next turn without a restart.
 */
internal class EmbeddedLocalModels(context: Context) {
    private val appContext = context.applicationContext ?: context
    val store: LocalModelStore = AndroidLocalModelStore(appContext)
    private val directory = File(appContext.filesDir, MODEL_DIRECTORY)

    val ramGb: Int
        get() = run {
            val manager = appContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val info = ActivityManager.MemoryInfo()
            manager.getMemoryInfo(info)
            (info.totalMem / GIB).toInt()
        }

    val freeBytes: Long
        get() = appContext.filesDir.usableSpace

    fun thermalStatus(): Int =
        (appContext.getSystemService(Context.POWER_SERVICE) as PowerManager).currentThermalStatus

    /** The picked id wins; without one the newest file does. */
    fun activeFile(selectedId: String): File? {
        val files = installedFiles()
        if (selectedId.isNotBlank()) {
            files.firstOrNull { idOf(it) == selectedId }?.let { return it }
        }
        return files.maxByOrNull { it.lastModified() }
    }

    fun modelName(selectedId: String): String {
        val file = activeFile(selectedId) ?: return "on-device"
        val id = idOf(file).ifBlank { "on-device" }
        val name = LocalModelCatalogue.models.firstOrNull { it.id == id }?.name ?: id
        val version = file.name
            .substringAfterLast('-', "")
            .substringBeforeLast('.', "")
        return if (version.isBlank()) name else "$name ($version)"
    }

    private fun installedFiles(): List<File> = directory.listFiles()
        ?.filter { file ->
            file.isFile && MODEL_EXTENSIONS.any { extension ->
                file.name.endsWith(".$extension", ignoreCase = true)
            }
        }
        .orEmpty()

    private fun idOf(file: File): String =
        file.name.substringBeforeLast('-', missingDelimiterValue = "")

    private companion object {
        const val MODEL_DIRECTORY = "models"
        const val GIB = 1_073_741_824L
        val MODEL_EXTENSIONS = setOf("gguf", "litertlm", "task")
    }
}
