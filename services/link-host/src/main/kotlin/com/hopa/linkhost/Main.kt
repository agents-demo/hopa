package com.hopa.linkhost

import kotlinx.coroutines.runBlocking
import java.io.InputStream
import java.io.OutputStream
import java.io.PrintStream
import kotlin.system.exitProcess

/** The process entry point: exit 0 after shutdown or EOF, 2 bad arguments, 3 unusable data directory. */
fun main(args: Array<String>) {
    exitProcess(Main.run(args, System.`in`, System.out, System.err))
}

object Main {
    fun run(
        args: Array<String>,
        input: InputStream,
        output: OutputStream,
        error: PrintStream,
        timing: Timing = Timing(),
        overrides: HostOverrides = HostOverrides(),
    ): Int {
        val config = when (val parsed = Cli.parse(args)) {
            is CliParse.Ok -> parsed.config
            is CliParse.Error -> {
                error.println("hopa-link-host: ${parsed.message}")
                error.flush()
                return 2
            }
        }
        val dataDir: DataDir
        val deviceKey: ByteArray
        val storedSession: StoredSession?
        val personalKey: ByteArray?
        try {
            dataDir = DataDir.open(config.dataDir)
            deviceKey = dataDir.loadOrCreateDeviceKey()
            storedSession = dataDir.loadSession()
            personalKey = dataDir.loadPersonalKey()
        } catch (failure: DataDirException) {
            error.println("hopa-link-host: ${failure.message ?: "data directory is unusable"}")
            error.flush()
            return 3
        }
        val writer = LineWriter(output)
        val events = EventWriter(writer)
        val diag: (String) -> Unit = { message ->
            error.println("hopa-link-host: $message")
            error.flush()
        }
        val host = try {
            LinkHost(
                config = config,
                dataDir = dataDir,
                devicePrivateKey = deviceKey,
                storedSession = storedSession,
                personalKey = personalKey,
                events = events,
                diag = diag,
                timing = timing,
                overrides = overrides,
            )
        } catch (failure: DataDirException) {
            error.println("hopa-link-host: ${failure.message ?: "data directory is unusable"}")
            error.flush()
            return 3
        }
        return runBlocking {
            host.printHello()
            host.start()
            try {
                Stdio(host, events, writer).run(input)
            } finally {
                events.close()
                host.stop()
            }
        }
    }
}
