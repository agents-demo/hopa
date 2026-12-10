package com.hopa.feature.spaces

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.hopa.spaces.Space
import java.io.File

/** Writes a static HTML copy and hands it to the system share sheet. */
object SpaceExporter {
    fun share(context: Context, space: Space): Boolean {
        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
        val file = File(dir, "${safe(space.title)}-v${space.version}.html")
        file.writeText(space.html, Charsets.UTF_8)
        val uri = runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }.getOrNull() ?: return false
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/html"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(intent, "Export Space").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching { context.startActivity(chooser) }.isSuccess
    }

    private fun safe(title: String): String {
        val cleaned = title.replace(Regex("[^A-Za-z0-9._-]+"), "-").trim('-')
        return (cleaned.ifBlank { "space" }).take(40)
    }
}
