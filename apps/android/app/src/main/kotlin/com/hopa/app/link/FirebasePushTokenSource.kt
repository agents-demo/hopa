package com.hopa.app.link

import com.hopa.app.link.push.FirebaseToken
import com.hopa.embed.link.session.PushTokenSource

/** HOPA's implementation of the embed push-token port: the in-memory FCM token. */
object FirebasePushTokenSource : PushTokenSource {
    override fun current(): String? = FirebaseToken.current()
}
