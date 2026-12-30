package com.hopa.embed.link.remote

import android.content.Context
import android.content.Intent
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import java.io.File

/**
 * Offers a received file to the person: the share sheet via [FileProvider] when
 * an app accepts `ACTION_SEND`, otherwise the existing notification path (the
 * plan's fallback). The file lives under the app's own files directory, which
 * the provider already maps, and the name is shown only on this device — the
 * runner's reply never carries it.
 */
object ReceivedFileOffer {
    fun offer(
        context: Context,
        file: File,
        name: String,
        notifier: ReceivedFileNotifier = ReceivedFileNotifier.NONE,
    ) {
        val authority = "${context.packageName}.fileprovider"
        val uri = FileProvider.getUriForFile(context, authority, file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mimeTypeOf(name)
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val resolved = send.resolveActivity(context.packageManager)
        if (resolved == null) {
            notifier.postReceivedFile()
            return
        }
        val chooser = Intent.createChooser(send, "Open the file")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(chooser)
    }

    private fun mimeTypeOf(name: String): String =
        name.substringAfterLast('.', "")
            .takeIf { it.isNotBlank() }
            ?.let { MimeTypeMap.getSingleton().getMimeTypeFromExtension(it.lowercase()) }
            ?: "application/octet-stream"
}
