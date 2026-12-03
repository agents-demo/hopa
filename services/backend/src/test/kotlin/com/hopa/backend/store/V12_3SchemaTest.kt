package com.hopa.backend.store

import com.hopa.backend.harness.PostgresHarness
import com.hopa.backend.harness.preRenameTenant
import java.sql.Connection
import java.sql.SQLException
import java.util.UUID
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/**
 * Schema v12.3: every account gets a personal space.
 *
 * The upgrade drains in-flight work in shared groups, creates one personal
 * group per account, moves devices, tokens, pairing sessions and vouched
 * pending rows there, and renames the old household key table to
 * `personal_key_wraps` (empty; V12 creates no personal key).
 */
class V12_3SchemaTest {
    private val db = PostgresHarness.appDatabase()

    @Test
    fun `v12_3 renames the personal wrap table and enforces the personal guards`() {
        val tables = PostgresHarness.adminDatabase().dataSource.connection.use { connection ->
            connection.strings(
                "select table_name from information_schema.tables " +
                    "where table_schema = 'public' and table_name in ('household_key_wraps', 'personal_key_wraps') " +
                    "order by table_name",
            )
        }
        assertEquals(listOf("personal_key_wraps"), tables)

        val columns = PostgresHarness.adminDatabase().dataSource.connection.use { connection ->
            connection.strings(
                "select column_name || ':' || data_type || ':' || is_nullable " +
                    "from information_schema.columns " +
                    "where table_schema = 'public' and table_name = 'personal_key_wraps' " +
                    "order by ordinal_position",
            )
        }
        assertEquals(
            listOf(
                "group_id:uuid:NO",
                "device_id:uuid:NO",
                "wrapped_key:bytea:NO",
                "wrapped_at:timestamp with time zone:NO",
                "wrapper_device_id:uuid:YES",
            ),
            columns,
        )

        val primaryKey = PostgresHarness.adminDatabase().dataSource.connection.use { connection ->
            connection.strings(
                "select pg_get_constraintdef(oid) from pg_constraint " +
                    "where conrelid = 'personal_key_wraps'::regclass and contype = 'p'",
            ).single()
        }
        assertEquals("PRIMARY KEY (device_id)", primaryKey)

        val indexes = PostgresHarness.adminDatabase().dataSource.connection.use { connection ->
            connection.strings(
                "select indexname from pg_indexes " +
                    "where schemaname = 'public' and tablename = 'personal_key_wraps' order by indexname",
            )
        }
        assertEquals(
            listOf("personal_key_wraps_group_idx", "personal_key_wraps_pkey"),
            indexes,
        )

        val policy = PostgresHarness.adminDatabase().dataSource.connection.use { connection ->
            connection.strings(
                "select policyname from pg_policies " +
                    "where schemaname = 'public' and tablename = 'personal_key_wraps'",
            )
        }
        assertEquals(listOf("personal_key_wraps_own"), policy)

        val forced = PostgresHarness.adminDatabase().dataSource.connection.use { connection ->
            connection.strings(
                "select relname || ':' || relrowsecurity || ':' || relforcerowsecurity " +
                    "from pg_class where relname = 'personal_key_wraps'",
            ).single()
        }
        assertEquals("personal_key_wraps:true:true", forced)

        val guard = PostgresHarness.adminDatabase().dataSource.connection.use { connection ->
            connection.strings(
                "select pg_get_constraintdef(oid) from pg_constraint " +
                    "where conrelid = 'groups'::regclass and conname = 'groups_type_kind_check'",
            ).single()
        }
        assertTrue(guard.contains("owner_account_id IS NOT NULL"), guard)

        val triggers = PostgresHarness.adminDatabase().dataSource.connection.use { connection ->
            connection.strings(
                "select tgname from pg_trigger " +
                    "where not tgisinternal and tgname like 'personal_space_%' order by tgname",
            )
        }
        assertEquals(
            listOf("personal_space_device_guard", "personal_space_member_guard"),
            triggers,
        )
    }

    @Test
    fun `the upgrade moves each account's space and drains shared in-flight work`() {
        val name = PostgresHarness.scratchDatabase()
        val home = UUID.randomUUID().toString()
        val work = UUID.randomUUID().toString()
        val accountA = UUID.randomUUID().toString()
        val accountB = UUID.randomUUID().toString()
        val aHome = UUID.randomUUID().toString()
        val aWork = UUID.randomUUID().toString()
        val bWork = UUID.randomUUID().toString()
        val cWork = UUID.randomUUID().toString()
        val aHomeDevice = UUID.randomUUID().toString()
        val aWorkDevice = UUID.randomUUID().toString()
        val bDevice = UUID.randomUUID().toString()
        val cDevice = UUID.randomUUID().toString()
        val q1 = UUID.randomUUID().toString()
        val d1 = UUID.randomUUID().toString()
        val q2 = UUID.randomUUID().toString()
        val p2 = UUID.randomUUID().toString()
        val a2 = UUID.randomUUID().toString()
        val n2 = UUID.randomUUID().toString()
        val f2 = UUID.randomUUID().toString()
        val x2 = UUID.randomUUID().toString()
        val keep = UUID.randomUUID().toString()
        val pairing = UUID.randomUUID().toString()
        val pendingGrouped = UUID.randomUUID().toString()
        val pendingFree = UUID.randomUUID().toString()

        PostgresHarness.scratchConnect(name, "hopa_owner").use { owner ->
            migrate(owner, "11")
            preRenameTenant(owner, home) { connection ->
                connection.createStatement().use { statement ->
                    statement.execute(
                        "insert into accounts(id, phone, password_hash) values " +
                            "('$accountA', '+972500000101', 'hash'), ('$accountB', '+972500000102', 'hash')",
                    )
                    statement.execute("insert into households(id, name) values ('$home', 'Home')")
                    statement.execute(
                        "insert into members(id, household_id, role, display_name, account_id, created_at) values " +
                            "('$aHome', '$home', 'owner', 'Ana', '$accountA', '2026-01-01T09:00:00Z')",
                    )
                    statement.execute(
                        "insert into devices(id, household_id, member_id, platform, name) values " +
                            "('$aHomeDevice', '$home', '$aHome', 'android', 'Ana phone')",
                    )
                    statement.execute(
                        "insert into access_tokens(id, device_id, household_id, token_hash, expires_at) values " +
                            "('${UUID.randomUUID()}', '$aHomeDevice', '$home', decode(repeat('a1', 32), 'hex'), now() + interval '1 hour')",
                    )
                    statement.execute(
                        "insert into refresh_tokens(id, device_id, household_id, token_hash, expires_at) values " +
                            "('${UUID.randomUUID()}', '$aHomeDevice', '$home', decode(repeat('b1', 32), 'hex'), now() + interval '1 day')",
                    )
                    statement.execute(
                        "insert into tasks(id, household_id, member_id, from_device, to_device, message_id, " +
                            "state, trace_id, body, deadline_at) values " +
                            "('$q1', '$home', '$aHome', '$aHomeDevice', '$aHomeDevice', '${UUID.randomUUID()}', " +
                            "'queued', 'trace', decode('00', 'hex'), now()), " +
                            "('$d1', '$home', '$aHome', '$aHomeDevice', '$aHomeDevice', '${UUID.randomUUID()}', " +
                            "'done', 'trace', decode('00', 'hex'), now())",
                    )
                    statement.execute(
                        "insert into household_key_wraps(household_id, device_id, wrapped_key) values " +
                            "('$home', '$aHomeDevice', decode(repeat('c1', 60), 'hex'))",
                    )
                }
            }
            preRenameTenant(owner, work) { connection ->
                connection.createStatement().use { statement ->
                    statement.execute("insert into households(id, name) values ('$work', 'Work')")
                    statement.execute(
                        "insert into members(id, household_id, role, display_name, account_id, created_at) values " +
                            "('$aWork', '$work', 'member', 'Ana Work', '$accountA', '2026-02-01T09:00:00Z'), " +
                            "('$bWork', '$work', 'owner', 'Ben', '$accountB', '2026-02-02T09:00:00Z'), " +
                            "('$cWork', '$work', 'member', 'Casey', null, '2026-02-03T09:00:00Z')",
                    )
                    statement.execute(
                        "insert into devices(id, household_id, member_id, platform, name) values " +
                            "('$aWorkDevice', '$work', '$aWork', 'windows', 'Ana PC'), " +
                            "('$bDevice', '$work', '$bWork', 'android', 'Ben phone'), " +
                            "('$cDevice', '$work', '$cWork', 'android', 'Shared tablet')",
                    )
                    statement.execute(
                        "insert into access_tokens(id, device_id, household_id, token_hash, expires_at) values " +
                            "('${UUID.randomUUID()}', '$aWorkDevice', '$work', decode(repeat('a2', 32), 'hex'), now() + interval '1 hour'), " +
                            "('${UUID.randomUUID()}', '$bDevice', '$work', decode(repeat('b2', 32), 'hex'), now() + interval '1 hour'), " +
                            "('${UUID.randomUUID()}', '$cDevice', '$work', decode(repeat('c2', 32), 'hex'), now() + interval '1 hour')",
                    )
                    statement.execute(
                        "insert into refresh_tokens(id, device_id, household_id, token_hash, expires_at) values " +
                            "('${UUID.randomUUID()}', '$aWorkDevice', '$work', decode(repeat('d2', 32), 'hex'), now() + interval '1 day'), " +
                            "('${UUID.randomUUID()}', '$bDevice', '$work', decode(repeat('e2', 32), 'hex'), now() + interval '1 day'), " +
                            "('${UUID.randomUUID()}', '$cDevice', '$work', decode(repeat('f2', 32), 'hex'), now() + interval '1 day')",
                    )
                    statement.execute(
                        "insert into tasks(id, household_id, member_id, from_device, to_device, message_id, " +
                            "state, trace_id, body, deadline_at) values " +
                            "('$q2', '$work', '$bWork', '$bDevice', '$bDevice', '${UUID.randomUUID()}', " +
                            "'queued', 'trace', decode('00', 'hex'), now()), " +
                            "('$p2', '$work', '$bWork', '$bDevice', '$bDevice', '${UUID.randomUUID()}', " +
                            "'progress', 'trace', decode('00', 'hex'), now()), " +
                            "('$a2', '$work', '$bWork', '$bDevice', '$bDevice', '${UUID.randomUUID()}', " +
                            "'acked', 'trace', decode('00', 'hex'), now()), " +
                            "('$n2', '$work', '$bWork', '$bDevice', '$bDevice', '${UUID.randomUUID()}', " +
                            "'needs_approval', 'trace', decode('00', 'hex'), now()), " +
                            "('$f2', '$work', '$bWork', '$bDevice', '$bDevice', '${UUID.randomUUID()}', " +
                            "'failed', 'trace', decode('00', 'hex'), now()), " +
                            "('$x2', '$work', '$bWork', '$bDevice', '$bDevice', '${UUID.randomUUID()}', " +
                            "'cancelled', 'trace', decode('00', 'hex'), now()), " +
                            "('$keep', '$work', '$cWork', '$cDevice', '$cDevice', '${UUID.randomUUID()}', " +
                            "'queued', 'trace', decode('00', 'hex'), now())",
                    )
                    statement.execute(
                        "insert into pairing_sessions(id, household_id, member_id, code_hash, expires_at) values " +
                            "('$pairing', '$work', '$bWork', decode(repeat('11', 32), 'hex'), now() + interval '5 minutes')",
                    )
                    // An ungrouped pending row has no tenant yet; its insert is
                    // allowed by the presented-hash branch, as the mint route does.
                    statement.execute("select set_config('hopa.token_hash', repeat('44', 32), true)")
                    statement.execute(
                        "insert into pending_pairings(id, code_hash, platform, name, public_key, alg, household_id, " +
                            "member_id, vouched_at, expires_at) values " +
                            "('$pendingGrouped', decode(repeat('22', 32), 'hex'), 'windows', 'PC', " +
                            "decode(repeat('33', 32), 'hex'), 'x25519', '$work', '$bWork', now(), now() + interval '5 minutes'), " +
                            "('$pendingFree', decode(repeat('44', 32), 'hex'), 'windows', 'PC2', " +
                            "decode(repeat('55', 32), 'hex'), 'x25519', null, null, null, now() + interval '5 minutes')",
                    )
                    statement.execute(
                        "insert into household_key_wraps(household_id, device_id, wrapped_key) values " +
                            "('$work', '$aWorkDevice', decode(repeat('66', 60), 'hex')), " +
                            "('$work', '$bDevice', decode(repeat('77', 60), 'hex')), " +
                            "('$work', '$cDevice', decode(repeat('88', 60), 'hex'))",
                    )
                }
            }
            migrate(owner, null)
        }

        PostgresHarness.scratchConnect(name, "postgres").use { admin ->
            admin.dataSource.connection.use { connection ->
                // The two old family groups keep their ids and kind/type.
                val families = connection.strings(
                    "select id::text || ':' || kind || ':' || type from groups " +
                        "where id in ('$home', '$work')",
                ).toSet()
                assertEquals(setOf("$home:shared:family", "$work:shared:family"), families)

                // One personal group per account, named from the earliest member row.
                val personal = connection.prepareStatement(
                    "select owner_account_id::text, name from groups where kind = 'personal'",
                ).use { statement ->
                    statement.executeQuery().use { rows ->
                        buildMap {
                            while (rows.next()) put(rows.getString(1), rows.getString(2))
                        }
                    }
                }
                assertEquals(mapOf(accountA to "Ana", accountB to "Ben"), personal)

                val aPersonal = connection.strings(
                    "select id::text from groups where owner_account_id = '$accountA' and kind = 'personal'",
                ).single()
                val bPersonal = connection.strings(
                    "select id::text from groups where owner_account_id = '$accountB' and kind = 'personal'",
                ).single()
                val aMember = connection.strings(
                    "select id::text from members where group_id = '$aPersonal'",
                ).single()
                val bMember = connection.strings(
                    "select id::text from members where group_id = '$bPersonal'",
                ).single()

                // Every account device is in its owner's personal group and
                // names the owner's personal member; an account-less device stays.
                val devices = connection.prepareStatement(
                    "select id::text || ':' || group_id::text || ':' || member_id::text from devices order by id::text",
                ).use { statement ->
                    statement.executeQuery().use { rows ->
                        buildMap {
                            while (rows.next()) {
                                val parts = rows.getString(1).split(':')
                                put(parts[0], parts[1] to parts[2])
                            }
                        }
                    }
                }
                assertEquals(aPersonal to aMember, devices.getValue(aHomeDevice))
                assertEquals(aPersonal to aMember, devices.getValue(aWorkDevice))
                assertEquals(bPersonal to bMember, devices.getValue(bDevice))
                assertEquals(work to cWork, devices.getValue(cDevice))

                val stranded = connection.count(
                    "select count(*) from devices d join members m on m.id = d.member_id " +
                        "join groups g on g.id = d.group_id " +
                        "where m.account_id is not null and g.kind = 'shared'",
                )
                assertEquals(0, stranded)

                // Tokens follow their device.
                val access = connection.prepareStatement(
                    "select d.id::text || ':' || t.group_id::text from devices d " +
                        "join access_tokens t on t.device_id = d.id " +
                        "where d.id in ('$aHomeDevice','$aWorkDevice','$bDevice','$cDevice')",
                ).use { statement ->
                    statement.executeQuery().use { rows ->
                        buildMap {
                            while (rows.next()) {
                                val (device, group) = rows.getString(1).split(':')
                                put(device, group)
                            }
                        }
                    }
                }
                assertEquals(aPersonal, access.getValue(aHomeDevice))
                assertEquals(aPersonal, access.getValue(aWorkDevice))
                assertEquals(bPersonal, access.getValue(bDevice))
                assertEquals(work, access.getValue(cDevice))

                val refresh = connection.prepareStatement(
                    "select d.id::text || ':' || t.group_id::text from devices d " +
                        "join refresh_tokens t on t.device_id = d.id " +
                        "where d.id in ('$aHomeDevice','$aWorkDevice','$bDevice','$cDevice')",
                ).use { statement ->
                    statement.executeQuery().use { rows ->
                        buildMap {
                            while (rows.next()) {
                                val (device, group) = rows.getString(1).split(':')
                                put(device, group)
                            }
                        }
                    }
                }
                assertEquals(aPersonal, refresh.getValue(aHomeDevice))
                assertEquals(aPersonal, refresh.getValue(aWorkDevice))
                assertEquals(bPersonal, refresh.getValue(bDevice))
                assertEquals(work, refresh.getValue(cDevice))

                // The pairing session and the vouched pending row move to the account's space.
                assertEquals(
                    listOf("$bPersonal:$bMember"),
                    connection.strings(
                        "select group_id::text || ':' || member_id::text from pairing_sessions where id = '$pairing'",
                    ),
                )
                assertEquals(
                    listOf("$bPersonal:$bMember"),
                    connection.strings(
                        "select group_id::text || ':' || member_id::text from pending_pairings where id = '$pendingGrouped'",
                    ),
                )
                assertEquals(
                    listOf("null:null"),
                    connection.strings(
                        "select coalesce(group_id::text, 'null') || ':' || coalesce(member_id::text, 'null') " +
                            "from pending_pairings where id = '$pendingFree'",
                    ),
                )

                // Every non-terminal shared task whose target device moves is
                // cancelled; terminal history and an account-less device's task
                // stay as they are.
                val tasks = connection.prepareStatement(
                    "select id::text, state from tasks where id in " +
                        "('$q1','$d1','$q2','$p2','$a2','$n2','$f2','$x2','$keep')",
                ).use { statement ->
                    statement.executeQuery().use { rows ->
                        buildMap {
                            while (rows.next()) put(rows.getString(1), rows.getString(2))
                        }
                    }
                }
                assertEquals("cancelled", tasks.getValue(q1))
                assertEquals("done", tasks.getValue(d1))
                assertEquals("cancelled", tasks.getValue(q2))
                assertEquals("cancelled", tasks.getValue(p2))
                assertEquals("cancelled", tasks.getValue(a2))
                assertEquals("cancelled", tasks.getValue(n2))
                assertEquals("failed", tasks.getValue(f2))
                assertEquals("cancelled", tasks.getValue(x2))
                assertEquals("queued", tasks.getValue(keep), "a task to an account-less device stays deliverable")
                val inFlight = connection.count(
                    "select count(*) from tasks t " +
                        "join groups g on g.id = t.group_id " +
                        "join devices d on d.id = t.to_device " +
                        "join members dm on dm.id = d.member_id " +
                        "where g.kind = 'shared' and dm.account_id is not null " +
                        "and t.state not in ('done','failed','cancelled')",
                )
                assertEquals(0, inFlight, "no task whose device moved is left in flight")

                // The old key table is gone, its replacement empty, and V12.2's
                // shared copy of the family key survives in the old groups.
                assertEquals(
                    emptyList<String>(),
                    connection.strings(
                        "select table_name from information_schema.tables " +
                            "where table_schema = 'public' and table_name = 'household_key_wraps'",
                    ),
                )
                assertEquals(0, connection.count("select count(*) from personal_key_wraps"))
                assertEquals(
                    setOf(home, work),
                    connection.strings(
                        "select distinct group_id::text from scope_key_wraps where scope = 'shared'",
                    ).toSet(),
                )
                assertEquals(4, connection.count("select count(*) from scope_key_wraps where scope = 'shared'"))

                // Each personal member got the founder set.
                assertEquals(
                    setOf(aMember, bMember),
                    connection.strings(
                        "select member_id::text from member_permissions " +
                            "where permission = 'group.manage' and member_id in ('$aMember','$bMember')",
                    ).toSet(),
                )
            }
        }
    }

    @Test
    fun `personal guards refuse a foreign member, a second member and a misplaced device`() {
        val account = UUID.randomUUID().toString()
        val other = UUID.randomUUID().toString()
        db.read { connection ->
            connection.prepareStatement(
                "insert into accounts(id, phone, password_hash) values (?::uuid, ?, 'hash'), (?::uuid, ?, 'hash')",
            ).use {
                it.setString(1, account)
                it.setString(2, "+1555" + account.filter(Char::isDigit).padEnd(10, '0').take(10))
                it.setString(3, other)
                it.setString(4, "+1555" + other.filter(Char::isDigit).padEnd(10, '0').take(10))
                it.executeUpdate()
            }
        }
        val personal = UUID.randomUUID().toString()
        val member = UUID.randomUUID().toString()
        db.tenant(personal) { connection ->
            connection.prepareStatement(
                "insert into groups(id, name, kind, owner_account_id) values (?::uuid, 'Me', 'personal', ?::uuid)",
            ).use {
                it.setString(1, personal)
                it.setString(2, account)
                it.executeUpdate()
            }
            connection.prepareStatement(
                "insert into members(id, group_id, role, display_name, account_id) " +
                    "values (?::uuid, ?::uuid, 'owner', 'Me', ?::uuid)",
            ).use {
                it.setString(1, member)
                it.setString(2, personal)
                it.setString(3, account)
                it.executeUpdate()
            }
        }

        // A personal group needs an owner account.
        assertThrows<SQLException> {
            PostgresHarness.adminDatabase().dataSource.connection.use { connection ->
                connection.createStatement().use {
                    it.execute(
                        "insert into groups(id, name, kind) values ('${UUID.randomUUID()}', 'No owner', 'personal')",
                    )
                }
            }
        }

        // The only member must be the owner account, and there can be no second.
        db.tenant(personal) { connection ->
            assertThrows<SQLException> {
                connection.prepareStatement(
                    "insert into members(id, group_id, role, display_name, account_id) " +
                        "values (?::uuid, ?::uuid, 'member', 'Other', ?::uuid)",
                ).use {
                    it.setString(1, UUID.randomUUID().toString())
                    it.setString(2, personal)
                    it.setString(3, other)
                    it.executeUpdate()
                }
            }
            assertThrows<SQLException> {
                connection.prepareStatement(
                    "insert into members(id, group_id, role, display_name, account_id) " +
                        "values (?::uuid, ?::uuid, 'member', 'Again', ?::uuid)",
                ).use {
                    it.setString(1, UUID.randomUUID().toString())
                    it.setString(2, personal)
                    it.setString(3, account)
                    it.executeUpdate()
                }
            }
            assertThrows<SQLException> {
                connection.prepareStatement("update members set account_id = ?::uuid where id = ?::uuid").use {
                    it.setString(1, other)
                    it.setString(2, member)
                    it.executeUpdate()
                }
            }
        }

        // A device must sit in its own member's group. The superuser sees both
        // groups, so the mismatch is the guard's answer, not RLS hiding a member.
        val sharedOne = UUID.randomUUID().toString()
        val sharedTwo = UUID.randomUUID().toString()
        val memberOne = UUID.randomUUID().toString()
        val memberTwo = UUID.randomUUID().toString()
        PostgresHarness.adminDatabase().dataSource.connection.use { connection ->
            connection.createStatement().use {
                it.execute("insert into groups(id, name, kind, type) values ('$sharedOne', 'One', 'shared', 'team')")
                it.execute("insert into groups(id, name, kind, type) values ('$sharedTwo', 'Two', 'shared', 'team')")
                it.execute(
                    "insert into members(id, group_id, role, display_name) values ('$memberOne', '$sharedOne', 'owner', 'A')",
                )
                it.execute(
                    "insert into members(id, group_id, role, display_name) values ('$memberTwo', '$sharedTwo', 'owner', 'B')",
                )
            }
            assertThrows<SQLException> {
                connection.createStatement().use {
                    it.execute(
                        "insert into devices(id, group_id, member_id, platform, name) " +
                            "values ('${UUID.randomUUID()}', '$sharedOne', '$memberTwo', 'android', 'Misplaced')",
                    )
                }
            }
            // An account-less founder may still live in its shared group.
            connection.createStatement().use {
                it.execute(
                    "insert into devices(id, group_id, member_id, platform, name) " +
                        "values ('${UUID.randomUUID()}', '$sharedOne', '$memberOne', 'android', 'Founder')",
                )
            }
            // An account-owned member's device must live in the personal space,
            // even when it sits in the member's own shared group (R51).
            val owned = UUID.randomUUID().toString()
            connection.createStatement().use {
                it.execute(
                    "insert into members(id, group_id, role, display_name, account_id) " +
                        "values ('$owned', '$sharedOne', 'member', 'C', '$account')",
                )
            }
            assertThrows<SQLException> {
                connection.createStatement().use {
                    it.execute(
                        "insert into devices(id, group_id, member_id, platform, name) " +
                            "values ('${UUID.randomUUID()}', '$sharedOne', '$owned', 'android', 'Wrong space')",
                    )
                }
            }
        }
    }

    private fun Connection.strings(sql: String): List<String> =
        createStatement().use { statement ->
            statement.executeQuery(sql).use { rows ->
                buildList { while (rows.next()) add(rows.getString(1)) }
            }
        }

    private fun Connection.count(sql: String): Int =
        createStatement().use { statement ->
            statement.executeQuery(sql).use { rows -> rows.next(); rows.getInt(1) }
        }

    private fun migrate(database: Database, target: String?) {
        Flyway.configure()
            .dataSource(database.dataSource)
            .locations("classpath:db/migration")
            .apply { if (target != null) target(target) }
            .load()
            .migrate()
    }
}
