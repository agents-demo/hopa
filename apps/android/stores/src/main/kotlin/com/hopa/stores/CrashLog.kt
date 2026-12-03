package com.hopa.stores

import java.io.File

/**
 * The last uncaught exception, in one small local file. A crash ends the
 * process, so this cannot live in memory; it carries the exception class and a
 * bounded message, never a screen body or a token.
 */
class CrashLog(
    private val file: File,
    private val now: () -> Long = System::currentTimeMillis,
) {
    fun record(thread: String, error: Throwable) {
        runCatching {
            file.parentFile?.mkdirs()
            val line = "${now()}\t$thread\t${error.javaClass.name}: " +
                error.message.orEmpty().take(300).replace('\n', ' ')
            file.writeText(line)
        }
    }

    fun read(): String = runCatching {
        file.takeIf { it.exists() }?.readText().orEmpty()
    }.getOrDefault("")

    fun clear() {
        runCatching { file.delete() }
    }
}
