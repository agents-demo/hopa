package com.hopa.board.board

/**
 * What the server attests as the permissions of a seed member who did not change (ADR-0033
 * Amendment 3): their permissions in `seed.state.json`. Tests that build log entries by hand use it.
 */
object SeedPermissions {
    fun of(memberId: String): List<String> =
        FixtureLogs.seed.group.members.firstOrNull { it.id == memberId }?.permissions.orEmpty()
}
