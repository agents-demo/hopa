package com.hopa.embed.overlay

/** The callbacks a [HostAnswerPort] sends while answering one question. */
interface AnswerSink {
    /** Text streamed so far or an appended chunk; the card shows the answer. */
    fun onDelta(text: String)

    fun onDone(fullText: String)

    fun onNeedsHost(reason: String)

    fun onError(kind: AnswerError)
}
