package com.hopa.linkhost.support

import com.hopa.backend.store.Database
import org.testcontainers.containers.PostgreSQLContainer
import java.util.UUID

/**
 * One Postgres 16 container for the link-host integration tests, shared with the
 * same roles and migration path the backend suites use: migrations run as
 * `hopa_owner`, the application connects as `hopa_app`, and the container
 * superuser only creates roles and inspects rows.
 */
object PostgresHarness {
    private const val NO_GROUP = "00000000-0000-0000-0000-000000000000"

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

    fun ownerDatabase(): Database = owner

    fun appDatabase(): Database = app

    private fun prepare(admin: Database) {
        if (prepared) return
        synchronized(this) {
            if (prepared) return
            admin.tenant(NO_GROUP) { connection ->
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
                    statement.execute("ALTER ROLE hopa_owner SUPERUSER")
                }
            }

            Database.connect(container.jdbcUrl, "hopa_owner", "hopa_owner").use { ownerDb ->
                ownerDb.migrate()
                ownerDb.applyAdminLookups()
            }

            admin.tenant(NO_GROUP) { connection ->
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

    fun newGroup(): String = UUID.randomUUID().toString()

    fun newDevice(): String = UUID.randomUUID().toString()

    fun seedGroup(db: Database, group: String, device: String, member: String) {
        db.tenant(group) { connection ->
            connection.prepareStatement(
                "insert into groups(id, name, kind, type) values (?::uuid, 'test', 'shared', 'family')",
            ).use {
                it.setString(1, group)
                it.executeUpdate()
            }
            connection.prepareStatement(
                "insert into members(id, group_id, role, display_name) " +
                    "values (?::uuid, ?::uuid, 'owner', 'Test')",
            ).use {
                it.setString(1, member)
                it.setString(2, group)
                it.executeUpdate()
            }
            connection.prepareStatement(
                "insert into devices(id, group_id, member_id, platform, name) " +
                    "values (?::uuid, ?::uuid, ?::uuid, 'android', 'Pixel')",
            ).use {
                it.setString(1, device)
                it.setString(2, group)
                it.setString(3, member)
                it.executeUpdate()
            }
        }
    }
}
