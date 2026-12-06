package com.hopa.spaces

import com.hopa.contracts.json.HopaJson
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * App-private storage: one directory per Space, a small meta file for the
 * library and the HTML next to it. Writes are atomic; a corrupt meta is skipped
 * instead of crashing the library.
 */
class SpaceStore(private val root: File) {
    fun list(): List<SpaceSummary> {
        val dirs = root.listFiles { file -> file.isDirectory } ?: return emptyList()
        return dirs.mapNotNull(::readMeta).sortedByDescending { it.updatedAt }
    }

    fun load(id: String): Space? {
        if (!validId(id)) return null
        val dir = File(root, id)
        val meta = readMeta(dir) ?: return null
        val htmlFile = File(dir, HTML)
        if (!htmlFile.isFile) return null
        val html = runCatching { htmlFile.readText(Charsets.UTF_8) }.getOrNull() ?: return null
        return Space(
            id = meta.id,
            title = meta.title,
            prompt = meta.prompt,
            html = html,
            createdAt = meta.createdAt,
            updatedAt = meta.updatedAt,
            version = meta.version,
        )
    }

    fun save(space: Space): SpaceSummary {
        require(validId(space.id)) { "Invalid Space id" }
        val dir = File(root, space.id)
        val isNew = !dir.isDirectory
        if (isNew && list().size >= MAX_SPACES) {
            error("You have reached the $MAX_SPACES Space limit.")
        }
        dir.mkdirs()
        writeAtomic(File(dir, HTML), space.html.toByteArray(Charsets.UTF_8))
        writeAtomic(
            File(dir, META),
            HopaJson.element.encodeToString(SpaceSummary.serializer(), space.summary())
                .toByteArray(Charsets.UTF_8),
        )
        return space.summary()
    }

    fun delete(id: String): Boolean {
        if (!validId(id)) return false
        val dir = File(root, id)
        return dir.isDirectory && dir.deleteRecursively()
    }

    private fun readMeta(dir: File): SpaceSummary? {
        val file = File(dir, META)
        if (!file.isFile) return null
        return runCatching {
            HopaJson.element.decodeFromString(SpaceSummary.serializer(), file.readText())
        }.getOrNull()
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

    private fun validId(id: String): Boolean = ID.matches(id)

    private companion object {
        const val MAX_SPACES = 50
        const val META = "meta.json"
        const val HTML = "space.html"
        val ID = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
    }
}
