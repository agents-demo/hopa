package com.hopa.backend.groups

import com.hopa.backend.members.Permissions

/** One invite kind a template offers, with the words a client shows. */
data class InviteTemplate(
    val label: String,
    val permissions: Set<String>,
)

/** The defaults a group type applies when the group is created or an invite is accepted. */
data class GroupTemplate(
    val type: String,
    val creator: Set<String>,
    val invites: Map<String, InviteTemplate>,
    val agent: Set<String>,
)

/**
 * The group templates (ADR-0034 §3). The server applies these only at creation
 * and at invite acceptance; after that it never branches on `groups.type`, so a
 * family and a team with the same rights behave identically.
 *
 * The canonical review copy is `spec/groups/templates.v1.json`; `TemplateTest`
 * fails if these values drift from it.
 */
object GroupTemplates {
    private fun lead(label: String) = InviteTemplate(label, Permissions.TEMPLATE_CREATOR)

    private fun member(label: String) = InviteTemplate(
        label,
        setOf(Permissions.BOARD_WRITE, Permissions.PRESENCE_SEE, Permissions.TASK_ASK),
    )

    val FAMILY = GroupTemplate(
        type = "family",
        creator = Permissions.TEMPLATE_CREATOR,
        invites = mapOf(
            "parent" to lead("Parent"),
            "child" to member("Child"),
            "member" to member("Member"),
        ),
        agent = Permissions.TEMPLATE_AGENT,
    )

    val TEAM = GroupTemplate(
        type = "team",
        creator = Permissions.TEMPLATE_CREATOR,
        invites = mapOf(
            "lead" to lead("Lead"),
            "member" to member("Member"),
        ),
        agent = Permissions.TEMPLATE_AGENT,
    )

    val ALL: List<GroupTemplate> = listOf(FAMILY, TEAM)

    private val byType: Map<String, GroupTemplate> = ALL.associateBy { it.type }

    /** The template for [type], or null when this release has no such template. */
    fun of(type: String): GroupTemplate? = byType[type]
}
