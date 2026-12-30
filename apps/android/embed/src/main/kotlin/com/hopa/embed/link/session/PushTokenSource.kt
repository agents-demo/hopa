package com.hopa.embed.link.session

/**
 * The host's push registration token (FCM in HOPA's app), held in memory and
 * handed to `device.hello`; it is never logged. :embed has no Firebase
 * dependency, so the host app implements this narrow port.
 */
fun interface PushTokenSource {
    fun current(): String?

    companion object {
        val NONE = PushTokenSource { null }
    }
}
