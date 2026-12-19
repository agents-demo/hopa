package com.hopa.embed.overlay

/** Why a host answer failed; the overlay turns it into a card line. */
enum class AnswerError { UNREACHABLE, SIGN_IN_REQUIRED, REFUSED, STOPPED }
