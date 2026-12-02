package com.hopa.stores

import kotlinx.serialization.json.Json
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Today's notifications, for the digest only.
 *
 * The body is never stored: the digest shows the title and the actions a person
 * may press, and a reply reads the text the person types, not the notification.
 * Entries older than the local day are dropped on every read and write, so a
 * file left for a week cannot grow into a history.
 */
class NotificationDigest(
    private val file: File,
    private val now: () -> Long = System::currentTimeMillis,
    private val zone: ZoneId = ZoneId.systemDefault(),
    private val limit: Int = 200,
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun record(
        packageName: String,
        app: String,
        title: String,
        postedAt: Long,
        actions: List<String> = emptyList(),
        key: String = "",
    ) {
        if (packageName.isBlank() || title.isBlank()) {
            return
        }
        val kept = today().filterNot { it.packageName == packageName && it.postedAt == postedAt }
        val entry = DigestEntry(
            packageName = packageName,
            app = app,
            title = title.take(160),
            postedAt = postedAt,
            actions = actions.take(3),
            key = key,
        )
        write((kept + entry).takeLast(limit))
    }

    fun today(): List<DigestEntry> {
        val day = dayOf(now())
        return all()
            .filter { dayOf(it.postedAt) == day }
            .sortedByDescending { it.postedAt }
    }

    fun clear() {
        write(emptyList())
    }

    fun clearOne(postedAt: Long) {
        write(all().filterNot { it.postedAt == postedAt })
    }

    private fun dayOf(millis: Long): LocalDate = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()

    private fun all(): List<DigestEntry> {
        if (!file.exists()) {
            return emptyList()
        }
        return runCatching { json.decodeFromString<List<DigestEntry>>(file.readText()) }
            .getOrDefault(emptyList())
    }

    private fun write(entries: List<DigestEntry>) {
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(json.encodeToString(entries))
        }
    }
}
