package com.hopa.backend.harness

import com.hopa.backend.store.Database
import java.util.UUID
import org.testcontainers.containers.PostgreSQLContainer

/**
 * One Postgres 16 container for the whole test JVM.
 *
 * Migrations run as `hopa_owner`, a NOSUPERUSER NOBYPASSRLS role, so the tables
 * are owned by a role the policies actually apply to — that is what makes
 * `FORCE ROW LEVEL SECURITY` a real assertion rather than decoration. The app
 * under test connects as `hopa_app`, a second non-superuser role. The container
 * superuser is used only to create the two login roles and the non-login
 * `hopa_admin` role (BYPASSRLS) that owns the admin lookup functions; the
 * migration grants and then revokes its own temporary membership in it.
 */
object PostgresHarness {
    private const val NO_HOUSEHOLD = "00000000-0000-0000-0000-000000000000"

    private val container by lazy {
        PostgreSQLContainer<Nothing>("postgres:16-alpine").apply {
            withDatabaseName("hopa")
            withUsername("postgres")
            withPassword("postgres")
            start()
        }
    }

    private var prepared = false

    private val admin: Database by lazy {
        Database.connect(container.jdbcUrl, "postgres", "postgres").also { prepare(it) }
    }

    private val owner: Database by lazy {
        adminDatabase()
        Database.connect(container.jdbcUrl, "hopa_owner", "hopa_owner")
    }

    private val app: Database by lazy {
        adminDatabase()
        Database.connect(container.jdbcUrl, "hopa_app", "hopa_app")
    }

    fun adminDatabase(): Database = admin

    /** The role that owns the tables: the deploy role on Render. */
    fun ownerDatabase(): Database = owner

    /** The role the application connects as. */
    fun appDatabase(): Database = app

    /**
     * The whole database as `pg_dump` renders it (data only), run inside the
     * container so a test can scan the stored bytes for a plaintext leak without
     * opening a policy-scoped connection. The database name and the superuser are
     * the container's own.
     */
    fun dumpDataOnly(): String {
        val result = container.execInContainer(
            "sh",
            "-c",
            "PGPASSWORD=postgres pg_dump --data-only --no-owner --no-privileges -U postgres -d hopa",
        )
        check(result.exitCode == 0) { "pg_dump failed: ${result.stderr}" }
        return result.stdout
    }

    /**
     * A new, empty database in the same container, owned by `hopa_owner` (a
     * non-superuser, as the deploy role), for a test that migrates step by step
     * with data in it. Returns its name; open it with [scratchConnect].
     */
    fun scratchDatabase(): String {
        val name = "scratch_" + UUID.randomUUID().toString().replace("-", "")
        adminDatabase().dataSource.connection.use { connection ->
            connection.autoCommit = true
            connection.createStatement().use { it.execute("create database $name owner hopa_owner") }
        }
        return name
    }

    /** A connection pool to the scratch database [name] as [user] (password = user name). The caller closes it. */
    fun scratchConnect(name: String, user: String): Database =
        Database.connect(container.jdbcUrl.replace("/hopa", "/$name"), user, user, maxPoolSize = 2)

    private fun prepare(admin: Database) {
        if (prepared) return
        synchronized(this) {
            if (prepared) return
            admin.tenant(NO_HOUSEHOLD) { connection ->
                connection.createStatement().use { statement ->
                    statement.execute(
                        """
                        DO $$ BEGIN
                          IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'hopa_owner') THEN
                            CREATE ROLE hopa_owner LOGIN PASSWORD 'hopa_owner' NOSUPERUSER NOBYPASSRLS;
                          END IF;
                          IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'hopa_app') THEN
                            CREATE ROLE hopa_app LOGIN PASSWORD 'hopa_app' NOSUPERUSER NOBYPASSRLS;
                          END IF;
                          IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname = 'hopa_admin') THEN
                            CREATE ROLE hopa_admin NOLOGIN BYPASSRLS;
                          END IF;
                        END $$;
                        """.trimIndent(),
                    )
                    statement.execute(
                        "GRANT USAGE, CREATE ON SCHEMA public TO hopa_owner WITH GRANT OPTION",
                    )
                    statement.execute("GRANT USAGE ON SCHEMA public TO hopa_app")
                    // Migrate through the superuser provisioning path the deploy
                    // guide allows: hopa_owner is briefly SUPERUSER so it can
                    // create the BYPASSRLS owner and alter function owners
                    // without a bootstrap ADMIN OPTION. It is demoted below,
                    // before any test runs, so FORCE RLS binds it again. A
                    // non-superuser deploy role must instead hold ADMIN OPTION
                    // only for the migration and lose it before the guard at
                    // the end of V2.
                    statement.execute("ALTER ROLE hopa_owner SUPERUSER")
                }
            }

            Database.connect(container.jdbcUrl, "hopa_owner", "hopa_owner").use { owner ->
                owner.migrate()
                owner.applyAdminLookups()
            }

            admin.tenant(NO_HOUSEHOLD) { connection ->
                connection.createStatement().use { statement ->
                    statement.execute("ALTER ROLE hopa_owner NOSUPERUSER")
                    statement.execute(
                        "GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO hopa_app",
                    )
                    statement.execute(
                        "GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO hopa_app",
                    )
                }
            }
            prepared = true
        }
    }
}

fun newHousehold(): String = UUID.randomUUID().toString()

fun newDevice(): String = UUID.randomUUID().toString()

/** A household with one owner member and one device, inserted under its own tenant. */
fun seedHousehold(db: Database, household: String, device: String, member: String) {
    db.tenant(household) { connection ->
        connection.prepareStatement("insert into households(id, name) values (?::uuid, 'test')").use {
            it.setString(1, household)
            it.executeUpdate()
        }
        connection.prepareStatement(
            "insert into members(id, household_id, role, display_name) " +
                "values (?::uuid, ?::uuid, 'owner', 'Test')",
        ).use {
            it.setString(1, member)
            it.setString(2, household)
            it.executeUpdate()
        }
        connection.prepareStatement(
            "insert into devices(id, household_id, member_id, platform, name) " +
                "values (?::uuid, ?::uuid, ?::uuid, 'android', 'Pixel')",
        ).use {
            it.setString(1, device)
            it.setString(2, household)
            it.setString(3, member)
            it.executeUpdate()
        }
    }
}

/**
 * Adds a member with one device to an existing household. Multi-member
 * households and permissions are seeded here, never through a production
 * route (O2: no members or roles write API in this work).
 */
fun seedMember(db: Database, household: String, member: String, device: String, permissions: Set<String> = emptySet()) {
    db.tenant(household) { connection ->
        connection.prepareStatement(
            "insert into members(id, household_id, role, display_name) " +
                "values (?::uuid, ?::uuid, 'member', 'Test')",
        ).use {
            it.setString(1, member)
            it.setString(2, household)
            it.executeUpdate()
        }
        grantPermissions(connection, household, member, permissions)
        connection.prepareStatement(
            "insert into devices(id, household_id, member_id, platform, name) " +
                "values (?::uuid, ?::uuid, ?::uuid, 'android', 'Pixel')",
        ).use {
            it.setString(1, device)
            it.setString(2, household)
            it.setString(3, member)
            it.executeUpdate()
        }
    }
}

/** Grants [permissions] to [member], as the founder grant or a manager's change would. */
fun grantPermissions(db: Database, household: String, member: String, permissions: Set<String>) {
    db.tenant(household) { connection -> grantPermissions(connection, household, member, permissions) }
}

private fun grantPermissions(connection: java.sql.Connection, household: String, member: String, permissions: Set<String>) {
    connection.prepareStatement(
        "insert into member_permissions(household_id, member_id, permission) values (?::uuid, ?::uuid, ?)",
    ).use {
        for (permission in permissions.sorted()) {
            it.setString(1, household)
            it.setString(2, member)
            it.setString(3, permission)
            it.executeUpdate()
        }
    }
}
