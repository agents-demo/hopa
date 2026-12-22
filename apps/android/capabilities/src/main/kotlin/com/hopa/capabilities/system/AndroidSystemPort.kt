package com.hopa.capabilities.system

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.AlarmClock
import android.provider.CalendarContract
import com.hopa.catalog.routing.AppLinks
import com.hopa.contracts.ports.SystemPort

class AndroidSystemPort(
    private val context: Context,
) : SystemPort {
    override suspend fun setAlarm(hour: Int, minute: Int, label: String) {
        val intent = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, hour)
            .putExtra(AlarmClock.EXTRA_MINUTES, minute)
            .putExtra(AlarmClock.EXTRA_MESSAGE, label)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    override suspend fun addEvent(
        title: String,
        startMillis: Long,
        endMillis: Long,
        description: String,
        appPackage: String,
    ) {
        val intent = Intent(Intent.ACTION_INSERT)
            // The Calendar manifest filters are typed: without the MIME type
            // the probe resolves to nothing (anchor/external_api.md §4.1).
            // setDataAndType keeps both the URI and the type.
            .setDataAndType(CalendarContract.Events.CONTENT_URI, "vnd.android.cursor.dir/event")
            .putExtra(CalendarContract.Events.TITLE, title)
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, startMillis)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, endMillis)
            .putExtra(CalendarContract.Events.DESCRIPTION, description)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val target = appPackage.trim()
        if (target.isNotEmpty()) {
            intent.setPackage(target)
            if (intent.resolveActivity(context.packageManager) == null) {
                intent.setPackage(null)
            }
        }
        context.startActivity(intent)
    }

    override suspend fun setTimer(seconds: Int, label: String) {
        val intent = Intent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            .putExtra(AlarmClock.EXTRA_MESSAGE, label)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, false)
        start(intent)
    }

    override suspend fun openLink(url: String) {
        val uri = Uri.parse(url)
        val scheme = uri.scheme?.lowercase()
        // ACTION_SENDTO is the documented email-only intent for mailto:
        // (RFC 6068); it prefills the composer and never sends by itself.
        val view = if (scheme == "mailto") {
            Intent(Intent.ACTION_SENDTO, uri)
        } else {
            Intent(Intent.ACTION_VIEW, uri)
        }
        val manager = context.packageManager
        val target = AppLinks.targetPackage(url)
        if (target != null && isInstalled(target)) {
            val explicit = Intent(view).setPackage(target)
            if (explicit.resolveActivity(manager) != null && launch(explicit)) return
        }
        if ((scheme == "http" || scheme == "https") && view.resolveActivity(manager) == null) {
            throw UnsupportedOperationException("no app handles this link")
        }
        if (!launch(view)) {
            throw UnsupportedOperationException(
                if (target != null) {
                    com.hopa.catalog.routing.AppLinks.missingAppHint(target)
                } else {
                    "no app handles this link"
                },
            )
        }
    }

    override suspend fun share(text: String) {
        val send = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, text)
        start(Intent.createChooser(send, "Share"))
    }

    override suspend fun shareTo(app: String, text: String) {
        val send = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, text)
            .setPackage(app)
        if (send.resolveActivity(context.packageManager) == null) {
            throw UnsupportedOperationException("$app does not accept text shares")
        }
        start(send)
    }

    override suspend fun sendMessage(target: String, text: String) {
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$target"))
            .putExtra("sms_body", text)
        start(intent)
    }

    override suspend fun call(number: String) {
        start(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$number")))
    }

    override suspend fun delete(query: String) {
        throw UnsupportedOperationException("Android has no generic delete intent")
    }

    override suspend fun uninstall(packageName: String) {
        start(Intent(Intent.ACTION_DELETE, Uri.parse("package:$packageName")))
    }

    private fun start(intent: Intent) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (missing: android.content.ActivityNotFoundException) {
            // The executor maps this to UNSUPPORTED, so the person sees "no app
            // handles this link" instead of a generic device failure.
            throw UnsupportedOperationException("no app handles this action", missing)
        }
    }

    /** True when the target package is installed and visible to this app. */
    private fun isInstalled(packageName: String): Boolean =
        runCatching { context.packageManager.getPackageInfo(packageName, 0) }.isSuccess

    /** Launch without throwing; the caller decides whether to fall back. */
    private fun launch(intent: Intent): Boolean {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            true
        } catch (missing: android.content.ActivityNotFoundException) {
            false
        }
    }
}
