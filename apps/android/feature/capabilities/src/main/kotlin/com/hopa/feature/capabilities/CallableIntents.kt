package com.hopa.feature.capabilities

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri

/**
 * Which of the intents HOPA is allowed to see actually resolve to this app.
 * Android does not expose another app's manifest, so the list is a probe of the
 * standard intents declared in our `<queries>`; the label is what the person
 * can trigger, the value is the activity that answers it.
 */
object CallableIntents {
    fun probe(context: Context, packageName: String): List<ProbedIntent> {
        val manager = context.packageManager
        val probes = buildList {
            manager.getLaunchIntentForPackage(packageName)?.let {
                add(Probe("Open the app", Intent.ACTION_MAIN, it))
            }
            add(
                Probe(
                    "Open https",
                    Intent.ACTION_VIEW,
                    Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")),
                ),
            )
            add(
                Probe(
                    "Share text",
                    Intent.ACTION_SEND,
                    Intent(Intent.ACTION_SEND).setType("text/plain"),
                ),
            )
            add(
                Probe(
                    "Share image",
                    Intent.ACTION_SEND,
                    Intent(Intent.ACTION_SEND).setType("image/*"),
                ),
            )
            add(
                Probe(
                    "Share files",
                    Intent.ACTION_SEND_MULTIPLE,
                    Intent(Intent.ACTION_SEND_MULTIPLE).setType("*/*"),
                ),
            )
            add(
                Probe(
                    "Send SMS",
                    Intent.ACTION_SENDTO,
                    Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:12345")),
                ),
            )
            add(
                Probe(
                    "Dial",
                    Intent.ACTION_DIAL,
                    Intent(Intent.ACTION_DIAL, Uri.parse("tel:12345")),
                ),
            )
            add(
                Probe(
                    "Add event",
                    Intent.ACTION_INSERT,
                    Intent(Intent.ACTION_INSERT).setType("vnd.android.cursor.item/event"),
                ),
            )
            add(
                Probe(
                    "Add contact",
                    Intent.ACTION_INSERT_OR_EDIT,
                    Intent(Intent.ACTION_INSERT_OR_EDIT).setType("vnd.android.cursor.item/person"),
                ),
            )
            add(
                Probe(
                    "Set alarm",
                    "android.intent.action.SET_ALARM",
                    Intent("android.intent.action.SET_ALARM"),
                ),
            )
            add(
                Probe(
                    "Set timer",
                    "android.intent.action.SET_TIMER",
                    Intent("android.intent.action.SET_TIMER"),
                ),
            )
            add(
                Probe(
                    "Take photo",
                    "android.media.action.IMAGE_CAPTURE",
                    Intent("android.media.action.IMAGE_CAPTURE"),
                ),
            )
            add(
                Probe(
                    "Pick image",
                    Intent.ACTION_GET_CONTENT,
                    Intent(Intent.ACTION_GET_CONTENT).setType("image/*"),
                ),
            )
            add(
                Probe(
                    "Pick item",
                    Intent.ACTION_PICK,
                    Intent(Intent.ACTION_PICK).setType("*/*"),
                ),
            )
            add(
                Probe(
                    "Open document",
                    Intent.ACTION_OPEN_DOCUMENT,
                    Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*"),
                ),
            )
            add(
                Probe(
                    "Create document",
                    Intent.ACTION_CREATE_DOCUMENT,
                    Intent(Intent.ACTION_CREATE_DOCUMENT).setType("*/*"),
                ),
            )
            add(
                Probe(
                    "Play from search",
                    "android.intent.action.MEDIA_PLAY_FROM_SEARCH",
                    Intent("android.intent.action.MEDIA_PLAY_FROM_SEARCH"),
                ),
            )
        }
        return probes.mapNotNull { probe ->
            val resolved = runCatching {
                manager.queryIntentActivities(probe.intent, PackageManager.MATCH_DEFAULT_ONLY)
                    .firstOrNull { it.activityInfo?.packageName == packageName }
            }.getOrNull() ?: return@mapNotNull null
            ProbedIntent(
                label = probe.label,
                activity = resolved.activityInfo.name.substringAfterLast('.'),
                action = probe.action,
            )
        }
    }

    private data class Probe(val label: String, val action: String, val intent: Intent)
}
