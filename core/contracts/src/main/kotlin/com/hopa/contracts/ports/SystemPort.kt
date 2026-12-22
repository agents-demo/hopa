package com.hopa.contracts.ports

interface SystemPort {
    suspend fun setAlarm(hour: Int, minute: Int, label: String)

    suspend fun setTimer(seconds: Int, label: String)

    suspend fun addEvent(
        title: String,
        startMillis: Long,
        endMillis: Long,
        description: String,
        appPackage: String,
    )

    suspend fun openLink(url: String)

    suspend fun share(text: String)

    /**
     * Share text with one named app, without the chooser. The default refuses,
     * so a client that cannot target a package never pretends it did.
     */
    suspend fun shareTo(app: String, text: String) {
        throw UnsupportedOperationException("sharing to $app is not available here")
    }

    suspend fun sendMessage(target: String, text: String)

    suspend fun call(number: String)

    suspend fun delete(query: String)

    suspend fun uninstall(packageName: String)
}
