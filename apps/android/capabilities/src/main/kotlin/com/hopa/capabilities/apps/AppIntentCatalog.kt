package com.hopa.capabilities.apps

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.MediaStore

/**
 * Which of the sixteen hand-off actions an installed app answers. One query per
 * action, grouped by package, so a phone with a hundred apps costs sixteen
 * queries rather than sixteen hundred.
 *
 * The list is what the app declares; it is not a promise that the action
 * returns data. Only file, camera and picker hand-offs return a result.
 */
object AppIntentCatalog {

    fun supported(context: Context, packages: Set<String>): Map<String, List<HandoffCapability>> {
        val found = linkedMapOf<String, MutableList<HandoffCapability>>()
        for (spec in SPECS) {
            val handlers = runCatching {
                context.packageManager.queryIntentActivities(spec.intent(), 0)
                    .map { it.activityInfo.packageName }
                    .toSet()
            }.getOrDefault(emptySet())
            for (packageName in handlers) {
                if (packageName in packages) {
                    found.getOrPut(packageName) { mutableListOf() }
                        .add(HandoffCapability(spec.label, spec.action))
                }
            }
        }
        return found.mapValues { (_, list) -> list.distinctBy { it.action } }
    }

    private data class Spec(
        val label: String,
        val action: String,
        val intent: () -> Intent,
    )

    private val SPECS = listOf(
        Spec("Open a link", Intent.ACTION_VIEW) {
            Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com"))
        },
        Spec("Share text", Intent.ACTION_SEND) {
            Intent(Intent.ACTION_SEND).setType("text/plain")
        },
        Spec("Send a message", Intent.ACTION_SENDTO) {
            Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:000"))
        },
        Spec("Open the dialer", Intent.ACTION_DIAL) {
            Intent(Intent.ACTION_DIAL, Uri.parse("tel:000"))
        },
        Spec("Set an alarm", AlarmClock.ACTION_SET_ALARM) {
            Intent(AlarmClock.ACTION_SET_ALARM)
        },
        Spec("Add to Calendar", Intent.ACTION_INSERT) {
            Intent(Intent.ACTION_INSERT)
                .setData(CalendarContract.Events.CONTENT_URI)
                .setType("vnd.android.cursor.dir/event")
        },
        Spec("Open a file", Intent.ACTION_OPEN_DOCUMENT) {
            Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*")
        },
        Spec("Save a file", Intent.ACTION_CREATE_DOCUMENT) {
            Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*")
        },
        Spec("Take a photo", "android.media.action.IMAGE_CAPTURE") {
            Intent("android.media.action.IMAGE_CAPTURE")
        },
        Spec("Pick a photo", Intent.ACTION_PICK) {
            Intent(Intent.ACTION_PICK).setData(MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
        },
        Spec("Pick a file", Intent.ACTION_GET_CONTENT) {
            Intent(Intent.ACTION_GET_CONTENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*")
        },
        Spec("Share several files", Intent.ACTION_SEND_MULTIPLE) {
            Intent(Intent.ACTION_SEND_MULTIPLE).setType("image/*")
        },
        Spec("Set a timer", "android.intent.action.SET_TIMER") {
            Intent("android.intent.action.SET_TIMER")
        },
        Spec("Play media", "android.intent.action.MEDIA_PLAY_FROM_SEARCH") {
            Intent("android.intent.action.MEDIA_PLAY_FROM_SEARCH")
        },
        Spec("Add a contact", Intent.ACTION_INSERT_OR_EDIT) {
            Intent(Intent.ACTION_INSERT_OR_EDIT)
                .setType("vnd.android.cursor.item/person")
        },
    )

    /** Every action the screen probes, in a stable order, for technical views. */
    val ALL: List<HandoffCapability> = SPECS.map { HandoffCapability(it.label, it.action) }
}
