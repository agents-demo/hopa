package com.hopa.backend.protocol

import com.hopa.backend.auth.DeviceIdentity
import com.hopa.backend.harness.MapMembership
import com.hopa.backend.members.GroupAccess
import com.hopa.backend.members.GroupResolution
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

private data class FixtureCase(
    val name: String,
    val accepted: Boolean,
    val message: String,
)

class GatewayCodecTest {
    private fun cases(): List<FixtureCase> {
        val raw = requireNotNull(javaClass.getResource("/fixtures/gateway-v0.json")) {
            "fixtures are not on the test classpath"
        }.readText()
        return Json.parseToJsonElement(raw).jsonObject["cases"]!!.jsonArray.map { element ->
            val case = element.jsonObject
            FixtureCase(
                name = case["name"]!!.jsonPrimitive.content,
                accepted = case["ok"]!!.jsonPrimitive.boolean,
                message = case["message"]!!.jsonObject.toString(),
            )
        }
    }

    @Test
    fun `every accepted fixture decodes and re-decodes identically`() {
        val accepted = cases().filter { it.accepted }
        assertTrue(accepted.size >= 10, "expected at least ten accepted vectors")

        for (case in accepted) {
            val first = GatewayCodec.decode(case.message)
            assertTrue(first is DecodeResult.Ok, case.name)

            val envelope = (first as DecodeResult.Ok).envelope
            assertTrue(envelope.id.isNotEmpty(), case.name)

            val again = GatewayCodec.decode(GatewayCodec.encode(envelope))
            assertEquals(envelope, (again as DecodeResult.Ok).envelope, case.name)
        }
    }

    @Test
    fun `a malformed message is a schema failure, not an exception`() {
        val result = GatewayCodec.decode("{not json")

        assertTrue(result is DecodeResult.Failed)
        assertEquals("E_SCHEMA", (result as DecodeResult.Failed).error.code)
    }

    @Test
    fun `unknown fields are dropped on re-encode`() {
        val raw = """
            {"v":1,"id":"018f3a5e-6b1c-7c3a-9d2e-4f5a6b7c8d9e","type":"task.create",
             "ts":1,"to":"dev-1","group":"hh_evil","body":{}}
        """.trimIndent()

        val envelope = (GatewayCodec.decode(raw) as DecodeResult.Ok).envelope

        assertFalse(GatewayCodec.encode(envelope).contains("group"))
        assertEquals("dev-1", envelope.to)
    }

    @Test
    fun `a frame carries an optional group id through the codec`() {
        val raw = """
            {"v":1,"id":"018f3a5e-6b1c-7c3a-9d2e-4f5a6b7c8d9e","type":"task.create",
             "ts":1,"to":"dev-1","groupId":"11111111-1111-4111-8111-111111111111","body":{}}
        """.trimIndent()

        val envelope = (GatewayCodec.decode(raw) as DecodeResult.Ok).envelope

        assertEquals("11111111-1111-4111-8111-111111111111", envelope.groupId)
        assertEquals(envelope, (GatewayCodec.decode(GatewayCodec.encode(envelope)) as DecodeResult.Ok).envelope)
    }

    @Test
    fun `a malformed group id is a schema failure`() {
        val raw = """
            {"v":1,"id":"018f3a5e-6b1c-7c3a-9d2e-4f5a6b7c8d9e","type":"task.create",
             "ts":1,"to":"dev-1","groupId":"not-a-uuid","body":{}}
        """.trimIndent()

        val envelope = (GatewayCodec.decode(raw) as DecodeResult.Ok).envelope
        val error = EnvelopeValidator.validate(raw, envelope)

        assertEquals("E_SCHEMA", error?.code)
    }

    /**
     * The fixture files are the contract: every named-group vector must either
     * open for a member/default group or be refused with the code it names.
     */
    @Test
    fun `the group vectors resolve as the fixtures say`() {
        val membership = MapMembership(mapOf("account-a" to setOf("33333333-3333-4333-8333-333333333333")))
        val access = GroupAccess(membership)
        var positives = 0
        var foreign = 0
        var malformed = 0

        for (file in listOf("gateway-v0", "gateway-board", "gateway-sync")) {
            val raw = requireNotNull(javaClass.getResource("/fixtures/$file.json")) { "$file is missing" }.readText()
            for (element in Json.parseToJsonElement(raw).jsonObject["cases"]!!.jsonArray) {
                val case = element.jsonObject
                val name = case["name"]!!.jsonPrimitive.content
                val message = case["message"]!!.jsonObject
                val groupId = message["groupId"]?.jsonPrimitive?.content ?: continue
                val decoded = GatewayCodec.decode(message.toString())
                assertTrue(decoded is DecodeResult.Ok, name)
                val envelope = (decoded as DecodeResult.Ok).envelope
                val schemaValid = case["schema"]!!.jsonPrimitive.boolean

                if (!schemaValid) {
                    assertEquals("E_SCHEMA", EnvelopeValidator.validate(message.toString(), envelope)?.code, name)
                    malformed++
                    continue
                }

                if (case["ok"]!!.jsonPrimitive.boolean) {
                    // A positive vector is the caller's own group: it needs no account.
                    val caller = DeviceIdentity("device", groupId, "member", accountId = null)
                    val resolution = access.resolve(caller, null)
                    assertTrue(resolution is GroupResolution.Allowed, name)
                    assertEquals(groupId, (resolution as GroupResolution.Allowed).grant.groupId, name)
                    positives++
                } else {
                    val caller = DeviceIdentity(
                        "device",
                        "99999999-9999-4999-8999-999999999999",
                        "member",
                        accountId = "account-a",
                    )
                    val resolution = access.resolve(caller, groupId)
                    assertEquals("E_TENANT", case["error"]!!.jsonPrimitive.content, name)
                    assertTrue(resolution is GroupResolution.Refused, name)
                    assertEquals("E_TENANT", (resolution as GroupResolution.Refused).error.code, name)
                    foreign++
                }
            }
        }

        assertTrue(positives >= 3, "expected a positive groupId vector in each fixture, saw $positives")
        assertTrue(foreign >= 3, "expected a foreign-group vector in each fixture, saw $foreign")
        assertTrue(malformed >= 1, "expected a malformed-groupId vector")
    }
}
