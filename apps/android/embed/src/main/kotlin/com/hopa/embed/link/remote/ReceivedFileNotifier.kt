package com.hopa.embed.link.remote

/**
 * App-only notification fallback when no installed app accepts a received
 * file's share sheet. HOPA's app posts its own notification; :embed leaves it
 * as a no-op.
 */
fun interface ReceivedFileNotifier {
    fun postReceivedFile()

    companion object {
        val NONE = ReceivedFileNotifier {}
    }
}
