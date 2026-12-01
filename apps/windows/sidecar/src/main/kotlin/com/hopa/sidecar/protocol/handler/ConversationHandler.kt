package com.hopa.sidecar.protocol.handler

import com.hopa.sidecar.protocol.Protocol
import com.hopa.sidecar.protocol.Protocol.text
import com.hopa.sidecar.store.ChatStore
import com.hopa.sidecar.protocol.Stdio
import kotlinx.serialization.json.JsonObject

/** Listing, naming and archiving conversations; one message in, one reply out. */
internal class ConversationHandler(
    private val io: Stdio,
    private val store: ChatStore,
    /** A create, rename or delete is a local change the sync pass must send. */
    private val onLocalChange: (String) -> Unit = {},
) : MessageHandler {
    override fun handle(type: String, message: JsonObject): Boolean {
        when (type) {
            "conversations.list" -> io.send(
                Protocol.conversationList(
                    message.text("id"),
                    store.list(message.text("includeArchived").toBoolean()),
                ),
            )

            "conversation.pin" -> io.send(
                Protocol.conversationOpened(
                    message.text("id"),
                    store.setPinned(message.text("conversationId"), message.text("pinned").toBoolean()),
                ),
            )

            "conversation.archive" -> io.send(
                Protocol.conversationOpened(
                    message.text("id"),
                    store.setArchived(message.text("conversationId"), message.text("archived").toBoolean()),
                ),
            )

            "conversation.create" -> {
                val created = store.create()
                io.send(Protocol.conversationOpened(message.text("id"), created))
                onLocalChange(created.id)
            }

            "conversation.open" ->
                io.send(Protocol.conversationOpened(message.text("id"), store.get(message.text("conversationId"))))

            "conversation.search" ->
                io.send(Protocol.conversationList(message.text("id"), store.search(message.text("query"))))

            "conversation.rename" -> {
                val renamed = store.rename(message.text("conversationId"), message.text("title"))
                io.send(Protocol.conversationOpened(message.text("id"), renamed))
                renamed?.let { onLocalChange(it.id) }
            }

            "conversation.delete" -> {
                val conversationId = message.text("conversationId")
                val deleted = store.delete(conversationId)
                io.send(Protocol.conversationDeleted(message.text("id"), deleted))
                if (deleted) {
                    onLocalChange(conversationId)
                }
            }

            "conversation.export" -> io.send(
                Protocol.conversationExported(
                    message.text("id"),
                    store.get(message.text("conversationId")),
                ),
            )

            else -> return false
        }
        return true
    }
}
