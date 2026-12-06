package com.hopa.stores

/**
 * Signals from this process only: the last turn, StrictMode violations and the
 * surface that served it. Nothing here is persisted, so a restart forgets it;
 * the crash line is persisted by [CrashLog] because a crash ends the process.
 */
object DiagnosticsLog {
    private var turnAt: Long = 0
    private var turnSource: String = ""
    private var turnError: String = ""
    private var turnMillis: Long = 0
    private var turnTokens: Int = 0
    private var surface: String = ""
    private var strictCount: Int = 0
    private var strictDetail: String = ""

    fun turn(source: String, error: String, millis: Long, tokens: Int, surface: String) {
        synchronized(this) {
            turnAt = System.currentTimeMillis()
            turnSource = source
            turnError = error.take(300)
            turnMillis = millis
            turnTokens = tokens
            this.surface = surface
        }
    }

    fun strictMode(detail: String) {
        synchronized(this) {
            strictCount += 1
            strictDetail = detail.take(300)
        }
    }

    fun reset() {
        synchronized(this) {
            turnAt = 0
            turnSource = ""
            turnError = ""
            turnMillis = 0
            turnTokens = 0
            surface = ""
            strictCount = 0
            strictDetail = ""
        }
    }

    fun snapshot(): Snapshot = synchronized(this) {
        Snapshot(
            turnAt = turnAt,
            turnSource = turnSource,
            turnError = turnError,
            turnMillis = turnMillis,
            turnTokens = turnTokens,
            surface = surface,
            strictCount = strictCount,
            strictDetail = strictDetail,
        )
    }

    data class Snapshot(
        val turnAt: Long = 0,
        val turnSource: String = "",
        val turnError: String = "",
        val turnMillis: Long = 0,
        val turnTokens: Int = 0,
        val surface: String = "",
        val strictCount: Int = 0,
        val strictDetail: String = "",
    )
}
