package com.hopa.embed

/** The synchronous facts [HopaEngine.status] reports. */
internal interface EngineStatusSource {
    fun model(): ModelState

    fun screenAccess(): Boolean

    fun hiddenScreen(): Boolean
}
