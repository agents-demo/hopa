package com.hopa.spaces

import com.hopa.contracts.json.HopaJson
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/**
 * App-private storage: one directory per Space, a small meta file for the
 * library, the current HTML and up to five archived versions. Writes are
 * atomic; a corrupt meta is skipped instead of crashing the library.
 */
class SpaceStore(private val root: File) {
    fun list(): List<SpaceSummary> {
        val dirs = root.listFiles { file -> file.isDirectory } ?: return emptyList()
        return dirs.mapNotNull(::summary).sortedByDescending { it.updatedAt }
    }

    fun load(id: String, version: Int? = null): Space? {
        if (!validId(id)) return null
        val dir = File(root, id)
        val meta = summary(dir) ?: return null
        val wanted = version ?: meta.version
        val html = readHtml(dir, meta, wanted) ?: return null
        return Space(
            id = meta.id,
            title = meta.title,
            prompt = meta.prompt,
            html = html,
            createdAt = meta.createdAt,
            updatedAt = meta.updatedAt,
            version = wanted,
            glyph = meta.glyph,
        )
    }

    fun save(space: Space): SaveOutcome {
        require(validId(space.id)) { "Invalid Space id" }
        val dir = File(root, space.id)
        val isNew = !dir.isDirectory
        var evicted: String? = null
        if (isNew) {
            while (list().size >= MAX_SPACES || totalBytes() + space.sizeBytes() > MAX_TOTAL_BYTES) {
                val oldest = list().lastOrNull() ?: break
                if (delete(oldest.id)) evicted = oldest.title else break
            }
        }
        dir.mkdirs()
        readMeta(dir)?.let { previous ->
            if (previous.version != space.version) archive(dir, previous)
        }
        writeAtomic(File(dir, HTML), space.html.toByteArray(Charsets.UTF_8))
        writeAtomic(
            File(dir, META),
            HopaJson.element.encodeToString(SpaceSummary.serializer(), space.summary())
                .toByteArray(Charsets.UTF_8),
        )
        return SaveOutcome(space.summary(), evicted)
    }

    fun history(id: String): List<SpaceVersion> {
        if (!validId(id)) return emptyList()
        val dir = File(root, id)
        val meta = readMeta(dir) ?: return emptyList()
        val current = SpaceVersion(
            version = meta.version,
            updatedAt = meta.updatedAt,
            sizeBytes = File(dir, HTML).length(),
        )
        return (listOf(current) + archived(dir)).sortedByDescending { it.version }
    }

    fun restore(id: String, version: Int): Boolean {
        if (!validId(id)) return false
        val dir = File(root, id)
        val meta = readMeta(dir) ?: return false
        if (version == meta.version) return true
        val html = readHtml(dir, meta, version) ?: return false
        val now = System.currentTimeMillis()
        save(
            Space(
                id = meta.id,
                title = meta.title,
                prompt = meta.prompt,
                html = html,
                createdAt = meta.createdAt,
                updatedAt = now,
                version = meta.version + 1,
            ),
        )
        return true
    }

    fun duplicate(id: String): SaveOutcome? {
        val source = load(id) ?: return null
        val now = System.currentTimeMillis()
        val copy = Space(
            id = UUID.randomUUID().toString(),
            title = copyTitle(source.title),
            prompt = source.prompt,
            html = source.html,
            createdAt = now,
            updatedAt = now,
            version = 1,
        )
        return save(copy)
    }

    fun delete(id: String): Boolean {
        if (!validId(id)) return false
        val dir = File(root, id)
        return dir.isDirectory && dir.deleteRecursively()
    }

    private fun readHtml(dir: File, meta: SpaceSummary, version: Int): String? {
        val file = if (version == meta.version) {
            File(dir, HTML)
        } else {
            File(File(dir, VERSIONS), "v$version.html")
        }
        if (!file.isFile) return null
        return runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
    }

    private fun archive(dir: File, previous: SpaceSummary) {
        val versions = File(dir, VERSIONS).apply { mkdirs() }
        val target = File(versions, "v${previous.version}.html")
        val current = File(dir, HTML)
        if (current.isFile && !target.exists()) {
            runCatching { current.copyTo(target, overwrite = false) }
        }
        pruneVersions(dir)
    }

    private fun archived(dir: File): List<SpaceVersion> {
        val files = File(dir, VERSIONS).listFiles() ?: return emptyList()
        return files.mapNotNull { file ->
            val match = VERSION_FILE.matchEntire(file.name) ?: return@mapNotNull null
            val version = match.groupValues[1].toIntOrNull() ?: return@mapNotNull null
            SpaceVersion(version, file.lastModified(), file.length())
        }
    }

    private fun pruneVersions(dir: File) {
        val versions = File(dir, VERSIONS).listFiles() ?: return
        versions
            .mapNotNull { file ->
                val match = VERSION_FILE.matchEntire(file.name) ?: return@mapNotNull null
                val version = match.groupValues[1].toIntOrNull() ?: return@mapNotNull null
                version to file
            }
            .sortedByDescending { it.first }
            .drop((MAX_VERSIONS - 1).coerceAtLeast(0))
            .forEach { it.second.delete() }
    }

    private fun readMeta(dir: File): SpaceSummary? {
        val file = File(dir, META)
        if (!file.isFile) return null
        return runCatching {
            HopaJson.element.decodeFromString(SpaceSummary.serializer(), file.readText())
        }.getOrNull()
    }

    /**
     * Older Spaces used the prompt as the title. Upgrade them in place from the
     * game's own <title>/<h1> the first time the library is opened.
     */
    private fun summary(dir: File): SpaceSummary? {
        var meta = readMeta(dir) ?: return null
        val needsUpgrade = meta.glyph.isBlank() || meta.title == SpaceTitle.fromPrompt(meta.prompt)
        if (!needsUpgrade) return meta
        val html = runCatching { File(dir, HTML).readText(Charsets.UTF_8) }.getOrNull()
        val title = html?.let(SpaceTitle::fromHtml) ?: meta.title
        val glyph = SpaceGlyph.of(title, meta.prompt)
        if (title == meta.title && glyph == meta.glyph) return meta
        meta = meta.copy(title = title, glyph = glyph)
        runCatching {
            writeAtomic(
                File(dir, META),
                HopaJson.element.encodeToString(SpaceSummary.serializer(), meta)
                    .toByteArray(Charsets.UTF_8),
            )
        }
        return meta
    }

    private fun writeAtomic(target: File, bytes: ByteArray) {
        val temp = File(target.parentFile, target.name + ".tmp")
        temp.writeBytes(bytes)
        runCatching {
            Files.move(
                temp.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
            )
        }.onFailure {
            if (!temp.renameTo(target)) {
                temp.delete()
                error("Could not write ${target.name}")
            }
        }
    }

    private fun totalBytes(): Long = list().sumOf { it.sizeBytes }

    private fun copyTitle(title: String): String {
        val copy = "Copy of $title"
        return if (copy.length <= 48) copy else copy.take(48).trimEnd() + "…"
    }

    private fun Space.sizeBytes(): Long = html.toByteArray(Charsets.UTF_8).size.toLong()

    private fun validId(id: String): Boolean = ID.matches(id)

    private companion object {
        const val MAX_SPACES = 50
        const val MAX_VERSIONS = 5
        const val MAX_TOTAL_BYTES = 10L * 1024L * 1024L
        const val META = "meta.json"
        const val HTML = "space.html"
        const val VERSIONS = "versions"
        val VERSION_FILE = Regex("^v(\\d+)\\.html$")
        val ID = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
    }
}
