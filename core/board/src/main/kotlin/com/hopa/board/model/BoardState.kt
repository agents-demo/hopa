package com.hopa.board.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/**
 * The board one device holds after replaying the op log (`spec/schemas/board/state.v1.schema.json`).
 * Stored on the device only. A device without the private key holds `scopes.shared` only, and
 * that part must be identical on every device (D11). The scope names are the server's (D18); what a
 * screen calls them is its own business.
 *
 * Optional fields default to null and are left out when written, so a state written here is
 * byte-for-byte the JSON every other client writes, and hashes the same.
 */
@Serializable
data class BoardState(
    val schemaVersion: Int,
    val group: Group,
    val scopes: Scopes,
) {
    fun partition(scope: Scope): Partition? = when (scope) {
        Scope.SHARED -> scopes.shared
        Scope.PRIVATE -> scopes.private
    }

    fun withPartition(scope: Scope, partition: Partition): BoardState = when (scope) {
        Scope.SHARED -> copy(scopes = scopes.copy(shared = partition))
        Scope.PRIVATE -> copy(scopes = scopes.copy(private = partition))
    }

    /** What a device that holds only [held] keeps of this state. */
    fun viewOf(held: Set<Scope>): BoardState =
        copy(scopes = Scopes(shared = scopes.shared, private = scopes.private.takeIf { Scope.PRIVATE in held }))

    companion object {
        /** 2: a partition may hold other capabilities' state (`ns`). v1 states read as they are. */
        const val SCHEMA_VERSION = 2
    }
}

@Serializable
data class Scopes(
    val shared: Partition,
    val private: Partition? = null,
)

/**
 * One scope's board: its items, in the order the reducer added them, and one activity per applied
 * op. [ns] holds the state of every other capability in this scope (shopping, rules, ...), by
 * namespace name, each in the shape its namespace defines; absent until a capability's first op,
 * so a board-only state is byte for byte what v1 wrote.
 */
@Serializable
data class Partition(
    val items: List<Item>,
    val activity: List<Activity>,
    val ns: Map<String, JsonObject>? = null,
)

/** The board scopes (D18): `shared` is every member's, `private` that of the holders of `board.private`. */
@Serializable
enum class Scope {
    @SerialName("shared")
    SHARED,

    @SerialName("private")
    PRIVATE,
}

@Serializable
data class Group(
    val id: String,
    val name: String,
    val nameZh: String? = null,
    val timezone: String,
    val members: List<Member>,
)

/**
 * A member of the group as `GET /v1/groups/{id}/members` lists it (D17): their [permissions], never a role. A
 * holder of `board.private` reads and writes the private scope; the screens choose what to call a
 * holder.
 */
@Serializable
data class Member(
    val id: String,
    val name: String,
    val nameZh: String? = null,
    val permissions: List<String>,
    val hasAccount: Boolean,
) {
    /** Holds `board.private` in this roster (today's rights; an op is judged by its attested ones). */
    val holdsPrivate: Boolean get() = Permissions.BOARD_PRIVATE in permissions
}
