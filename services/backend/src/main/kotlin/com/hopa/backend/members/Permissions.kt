package com.hopa.backend.members

/**
 * What a member may do in their group (V7, ADR-0033 Amendment 1; ADR-0034 §4).
 * A group is a group, and the server knows only permissions: how a client names
 * the members who hold them is the client's business.
 *
 * One permission is different: [APPROVE_FOR] names the member whose approvals
 * the holder may answer, so it is stored with a subject and may appear once per
 * subject.
 */
object Permissions {
    /** Change the members' permissions, remove members and admit an agent. */
    const val GROUP_MANAGE = "group.manage"

    /** Create an invite for this group. */
    const val MEMBER_INVITE = "member.invite"

    /** Append a `shared` board op; reading the shared board needs only membership. */
    const val BOARD_WRITE = "board.write"

    /** Read and write the private board scope and hold its key. */
    const val BOARD_PRIVATE = "board.private"

    /** Send a task to another member's device in this group. */
    const val TASK_ASK = "task.ask"

    /** Answer approvals raised on the subject member's devices. Always has a subject. */
    const val APPROVE_FOR = "approve.for"

    /** See which members' devices are online. */
    const val PRESENCE_SEE = "presence.see"

    /** Every permission a member may hold. */
    val ALL: Set<String> = setOf(
        GROUP_MANAGE,
        MEMBER_INVITE,
        BOARD_WRITE,
        BOARD_PRIVATE,
        TASK_ASK,
        APPROVE_FOR,
        PRESENCE_SEE,
    )

    /**
     * What an account's personal-space member keeps (R27): it manages its own
     * space and holds its private board key. Deliberately not [ALL]:
     * `approve.for` needs a subject, and a personal space has exactly one member.
     */
    val FOUNDER: Set<String> = setOf(GROUP_MANAGE, BOARD_PRIVATE)

    /** The six permissions a shared-group creator gets from its template. */
    val TEMPLATE_CREATOR: Set<String> = setOf(
        GROUP_MANAGE,
        MEMBER_INVITE,
        BOARD_WRITE,
        BOARD_PRIVATE,
        TASK_ASK,
        PRESENCE_SEE,
    )

    /** What every member of a family or team template gets. */
    val TEMPLATE_MEMBER: Set<String> = setOf(BOARD_WRITE)

    /** What the optional group agent gets by default (ADR-0034 §9). */
    val TEMPLATE_AGENT: Set<String> = setOf(BOARD_WRITE, TASK_ASK)
}
