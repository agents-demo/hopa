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
            kind = meta.kind,
            pinned = meta.pinned,
            lastOpenedAt = meta.lastOpenedAt,
            kindManual = meta.kindManual,
        )
    }

    fun save(space: Space): SaveOutcome {
        require(validId(space.id)) { "Invalid Space id" }
        val dir = File(root, space.id)
        val isNew = !dir.isDirectory
        var evicted: String? = null
        if (isNew) {
            while (list().size >= MAX_SPACES || totalBytes() + space.sizeBytes() > MAX_TOTAL_BYTES) {
                val oldest = evictionCandidate() ?: break
                if (delete(oldest.id)) evicted = oldest.title else break
            }
        }
        dir.mkdirs()
        val previous = readMeta(dir)
        previous?.let {
            if (it.version != space.version) archive(dir, it)
        }
        writeAtomic(File(dir, HTML), space.html.toByteArray(Charsets.UTF_8))
        // Rebuilding a page must not undo a pin or a Games/Tools choice.
        val summary = space.summary().let { fresh ->
            val manual = previous?.kindManual == true || fresh.kindManual
            fresh.copy(
                kind = when {
                    fresh.kindManual -> fresh.kind
                    previous?.kindManual == true -> previous.kind
                    else -> fresh.kind
                },
                kindManual = manual,
                pinned = previous?.pinned ?: fresh.pinned,
                lastOpenedAt = previous?.lastOpenedAt ?: fresh.lastOpenedAt,
            )
        }
        writeMeta(dir, summary)
        return SaveOutcome(summary, evicted)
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
                glyph = meta.glyph,
                kind = meta.kind,
                pinned = meta.pinned,
                lastOpenedAt = meta.lastOpenedAt,
                kindManual = meta.kindManual,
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
            glyph = source.glyph,
            kind = source.kind,
            kindManual = source.kindManual,
            pinned = false,
            lastOpenedAt = null,
        )
        return save(copy)
    }

    fun delete(id: String): Boolean {
        if (!validId(id)) return false
        val dir = File(root, id)
        return dir.isDirectory && dir.deleteRecursively()
    }

    /** Records an open for the "Continue" row; the HTML stays untouched. */
    fun markOpened(id: String, now: Long = System.currentTimeMillis()): SpaceSummary? =
        updateMeta(id) { it.copy(lastOpenedAt = now) }

    fun setPinned(id: String, pinned: Boolean): SpaceSummary? = updateMeta(id) { it.copy(pinned = pinned) }

    /** A person's Games/Tools choice wins over the heuristic for good. */
    fun setKind(id: String, kind: SpaceKind): SpaceSummary? = updateMeta(id) { it.copy(kind = kind, kindManual = true) }

    /** Rename keeps the page, the kind and the glyph untouched. */
    fun rename(id: String, title: String): SpaceSummary? {
        val clean = title.trim().take(48).trimEnd()
        if (clean.isBlank()) return null
        return updateMeta(id) { it.copy(title = clean) }
    }

    private fun updateMeta(id: String, change: (SpaceSummary) -> SpaceSummary): SpaceSummary? {
        if (!validId(id)) return null
        val dir = File(root, id)
        val meta = summary(dir) ?: return null
        val updated = change(meta)
        writeMeta(dir, updated)
        return updated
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

    private fun writeMeta(dir: File, meta: SpaceSummary) {
        runCatching {
            writeAtomic(
                File(dir, META),
                HopaJson.element.encodeToString(SpaceSummary.serializer(), meta)
                    .toByteArray(Charsets.UTF_8),
            )
        }
    }

    /**
     * Brings an older meta up to date on first read: the title comes from the
     * page's own <title>/<h1>, and a Space written before kind/pin existed gets
     * a kind and an "opened" stamp so the library can sort it.
     */
    private fun summary(dir: File): SpaceSummary? {
        var meta = readMeta(dir) ?: return null
        var changed = false

        val needsTitle = meta.glyph.isBlank() || meta.title == SpaceTitle.fromPrompt(meta.prompt)
        val needsKind = meta.schema < SpaceSummary.SCHEMA && !meta.kindManual
        val html = if (needsTitle || needsKind) {
            runCatching { File(dir, HTML).readText(Charsets.UTF_8) }.getOrNull()
        } else {
            null
        }

        if (needsTitle) {
            val title = html?.let(SpaceTitle::fromHtml) ?: meta.title
            val glyph = SpaceGlyph.of(title, meta.prompt)
            if (title != meta.title || glyph != meta.glyph) {
                meta = meta.copy(title = title, glyph = glyph)
                changed = true
            }
        }

        if (meta.schema < SpaceSummary.SCHEMA) {
            // v2 split Games and Tools from words alone, which put games with
            // unusual names under Tools; v3 also reads the page. v4 refreshes
            // the glyph so new tool icons apply to older Spaces.
            val kind = if (meta.kindManual) {
                meta.kind
            } else {
                SpaceKind.of(meta.title, meta.prompt, html.orEmpty())
            }
            meta = meta.copy(
                kind = kind,
                glyph = SpaceGlyph.of(meta.title, meta.prompt),
                lastOpenedAt = meta.lastOpenedAt ?: meta.updatedAt,
                schema = SpaceSummary.SCHEMA,
            )
            changed = true
        }

        if (changed) writeMeta(dir, meta)
        return meta
    }

    /** The least recently used unpinned Space; pinned ones survive the cap. */
    private fun evictionCandidate(): SpaceSummary? = list()
        .filterNot { it.pinned }
        .minByOrNull { it.lastOpenedAt ?: it.updatedAt }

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
