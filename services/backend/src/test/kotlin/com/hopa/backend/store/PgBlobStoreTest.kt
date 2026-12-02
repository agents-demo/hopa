package com.hopa.backend.store

import com.hopa.backend.files.FILE_TTL_MS
import com.hopa.backend.harness.PostgresHarness
import com.hopa.backend.harness.newDevice
import com.hopa.backend.harness.newHousehold
import com.hopa.backend.harness.seedHousehold
import java.util.UUID
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** The blob store over Postgres (V11): round trip, tenant isolation and expiry. */
class PgBlobStoreTest {
    private val db = PostgresHarness.appDatabase()
    private val store = PgBlobStore(db)

    @Test
    fun `a stored blob opens the same bytes within its household`() {
        val household = newHousehold()
        val member = UUID.randomUUID().toString()
        seedHousehold(db, household, newDevice(), member)
        val payload = ByteArray(1024) { (it * 7 % 251).toByte() }

        val stored = store.put(household, member, payload, System.currentTimeMillis())

        assertArrayEquals(payload, store.open(household, stored.id))
    }

    @Test
    fun `another household's id opens null`() {
        val home = newHousehold()
        val other = newHousehold()
        val homeMember = UUID.randomUUID().toString()
        val otherMember = UUID.randomUUID().toString()
        seedHousehold(db, home, newDevice(), homeMember)
        seedHousehold(db, other, newDevice(), otherMember)

        val stored = store.put(home, homeMember, byteArrayOf(1), System.currentTimeMillis())

        assertNull(store.open(other, stored.id))
    }

    @Test
    fun `an expired blob opens null`() {
        val household = newHousehold()
        val member = UUID.randomUUID().toString()
        seedHousehold(db, household, newDevice(), member)

        val stored = store.put(
            household,
            member,
            byteArrayOf(1),
            System.currentTimeMillis() - 2 * FILE_TTL_MS,
        )

        assertNull(store.open(household, stored.id))
    }

    @Test
    fun `sweep deletes only this tenant's expired rows`() {
        val home = newHousehold()
        val other = newHousehold()
        val homeMember = UUID.randomUUID().toString()
        val otherMember = UUID.randomUUID().toString()
        seedHousehold(db, home, newDevice(), homeMember)
        seedHousehold(db, other, newDevice(), otherMember)

        val now = System.currentTimeMillis()
        val homeExpired = store.put(home, homeMember, byteArrayOf(1), now - 2 * FILE_TTL_MS)
        val homeFresh = store.put(home, homeMember, byteArrayOf(2), now)
        store.put(other, otherMember, byteArrayOf(3), now - 2 * FILE_TTL_MS)

        val swept = store.sweepExpired(home, now)

        assertEquals(1, swept)
        assertNull(store.open(home, homeExpired.id))
        assertArrayEquals(byteArrayOf(2), store.open(home, homeFresh.id))
        // The other tenant's expired row was untouched: it is still there for its own sweep.
        assertEquals(1, store.sweepExpired(other, now))
    }
}
