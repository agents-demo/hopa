package com.hopa.app.link.sync

import java.util.Base64

/** The 32-byte household key both ends of these tests share. */
internal val TEST_CONTENT_KEY: ByteArray = ByteArray(32) { index -> index.toByte() }

internal val TEST_CONTENT_KEY_BASE64: String =
    Base64.getEncoder().encodeToString(TEST_CONTENT_KEY)

/** Another household's key, for the "never mix two pairings" cases. */
internal val OTHER_CONTENT_KEY_BASE64: String =
    Base64.getEncoder().encodeToString(ByteArray(32) { index -> (index + 64).toByte() })
