package com.hopa.backend.identity

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir

class DmJwksTest {
    private val fixture = Json.parseToJsonElement(
        requireNotNull(javaClass.getResource("/fixtures/dm-assertion.json")) { "fixture missing" }.readText(),
    ).jsonObject
    private val fixtureJwks = fixture["jwks"]!!.toString()
    private val fixtureKid = fixture["testKey"]!!.jsonObject["kid"]!!.jsonPrimitive.content
    private val validAssertion = fixture["cases"]!!.jsonArray
        .map { it.jsonObject }
        .single { it["name"]!!.jsonPrimitive.content == "valid" }["assertion"]!!.jsonPrimitive.content

    @Test
    fun `parses the fixture JWKS and verifies the fixture signature`() {
        val jwks = DmJwks.fromJson(fixtureJwks)
        val key = jwks.key(fixtureKid)
        assertNotNull(key)
        val (header, payload, signature) = validAssertion.split('.')
        val signingInput = "$header.$payload".toByteArray(StandardCharsets.US_ASCII)
        val signatureBytes = Base64.getUrlDecoder().decode(signature)

        assertTrue(key!!.verify(signingInput, signatureBytes))
        assertFalse(key.verify("other".toByteArray(StandardCharsets.US_ASCII), signatureBytes))
        assertFalse(key.verify(signingInput, signatureBytes.copyOf(signatureBytes.size - 1)))
        assertNull(jwks.key("0000000000000000"))
    }

    @Test
    fun `refuses a key whose kid is not the sha256 prefix of x`() {
        val bad = fixtureJwks.replace(fixtureKid, "0000000000000000")
        val thrown = assertThrows<DmJwksException> { DmJwks.fromJson(bad) }
        assertTrue(thrown.message!!.contains("kid"), thrown.message)
    }

    @Test
    fun `rejects malformed JWKS documents with a clear failure`() {
        val raw = Base64.getUrlDecoder().decode(fixture["testKey"]!!.jsonObject["publicKey"]!!.jsonPrimitive.content)
        val x = Base64.getUrlEncoder().withoutPadding().encodeToString(raw)
        val shortX = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(31))
        val goodKey = """{"kty":"OKP","crv":"Ed25519","x":"$x","kid":"$fixtureKid","use":"sig","alg":"EdDSA"}"""
        val docs = mapOf(
            "invalid JSON" to "{",
            "not an object" to "[]",
            "missing keys" to "{}",
            "empty keys" to """{"keys":[]}""",
            "keys not an array" to """{"keys":{}}""",
            "key not an object" to """{"keys":[1]}""",
            "wrong kty" to """{"keys":[$goodKey]}""".replace("\"OKP\"", "\"RSA\""),
            "wrong crv" to """{"keys":[$goodKey]}""".replace("Ed25519", "X25519"),
            "short x" to """{"keys":[$goodKey]}""".replace(x, shortX),
            "bad x base64" to """{"keys":[$goodKey]}""".replace(x, "!!!!"),
            "missing use" to """{"keys":[$goodKey]}""".replace(",\"use\":\"sig\"", ""),
            "wrong use" to """{"keys":[$goodKey]}""".replace("\"use\":\"sig\"", "\"use\":\"enc\""),
            "wrong alg" to """{"keys":[$goodKey]}""".replace("\"alg\":\"EdDSA\"", "\"alg\":\"ES256\""),
            "missing kid" to """{"keys":[$goodKey]}""".replace(",\"kid\":\"$fixtureKid\"", ""),
            "duplicate kid" to """{"keys":[$goodKey,$goodKey]}""",
        )
        for ((name, doc) in docs) {
            assertThrows<DmJwksException>(name) { DmJwks.fromJson(doc) }
        }
    }

    @Test
    fun `reloads a JWKS file when its content and mtime change`(@TempDir dir: Path) {
        val (x2, kid2) = generatedPublicKey()
        val secondJwks = """{"keys":[{"kty":"OKP","crv":"Ed25519","x":"$x2","kid":"$kid2","use":"sig","alg":"EdDSA"}]}"""
        val file = dir.resolve("jwks.json")
        Files.writeString(file, fixtureJwks)

        val jwks = DmJwks.fromFile(file)
        assertNotNull(jwks.key(fixtureKid))
        assertNull(jwks.key(kid2))

        val oldTime = Files.getLastModifiedTime(file)
        Files.writeString(file, secondJwks)
        Files.setLastModifiedTime(file, FileTime.fromMillis(oldTime.toMillis() + 2000))

        assertNull(jwks.key(fixtureKid))
        assertEquals(kid2, jwks.key(kid2)?.kid)
    }

    @Test
    fun `a malformed or missing JWKS file fails clearly`(@TempDir dir: Path) {
        val malformed = dir.resolve("bad.json")
        Files.writeString(malformed, "{}")
        assertThrows<DmJwksException> { DmJwks.fromFile(malformed) }
        assertThrows<DmJwksException> { DmJwks.fromFile(dir.resolve("missing.json")) }
    }

    @Test
    fun `caches a fetched JWKS for ten minutes and refreshes after the ttl`() {
        val (x2, kid2) = generatedPublicKey()
        val secondJwks = """{"keys":[{"kty":"OKP","crv":"Ed25519","x":"$x2","kid":"$kid2","use":"sig","alg":"EdDSA"}]}"""
        var body = fixtureJwks
        var requests = 0
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/jwks.json") { exchange ->
            requests += 1
            val bytes = body.toByteArray(StandardCharsets.UTF_8)
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.start()
        try {
            var now = 1_000_000L
            val jwks = DmJwks.fromUrl(
                "http://127.0.0.1:${server.address.port}/jwks.json",
                clock = { now },
            )

            assertEquals(fixtureKid, jwks.key(fixtureKid)?.kid)
            assertEquals(1, requests)

            now += 10 * 60 * 1000L - 1
            assertEquals(fixtureKid, jwks.key(fixtureKid)?.kid)
            assertEquals(1, requests)

            body = secondJwks
            now += 1
            assertNull(jwks.key(fixtureKid))
            assertEquals(kid2, jwks.key(kid2)?.kid)
            assertEquals(2, requests)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `refuses non-https or non-loopback http JWKS URLs`() {
        val refused = listOf(
            "http://example.com/jwks.json",
            "http://10.0.0.2/jwks.json",
            "http://127.0.0.1.example.com/jwks.json",
            "file:///tmp/jwks.json",
            "ftp://127.0.0.1/jwks.json",
            "not a url",
        )
        for (url in refused) {
            assertThrows<DmJwksException>(url) { DmJwks.fromUrl(url) }
        }
        assertNotNull(DmJwks.fromUrl("https://issuer.example.com/.well-known/jwks.json"))
        assertNotNull(DmJwks.fromUrl("http://127.0.0.1:18094/.well-known/jwks.json"))
        assertNotNull(DmJwks.fromUrl("http://localhost:18094/.well-known/jwks.json"))
        assertNotNull(DmJwks.fromUrl("http://[::1]:18094/.well-known/jwks.json"))
    }

    @Test
    fun `a malformed or failing JWKS URL document fails clearly`() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/bad.json") { exchange ->
            val bytes = "{}".toByteArray(StandardCharsets.UTF_8)
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        server.createContext("/down") { exchange ->
            exchange.sendResponseHeaders(500, -1)
            exchange.close()
        }
        server.start()
        try {
            val bad = DmJwks.fromUrl("http://127.0.0.1:${server.address.port}/bad.json")
            assertThrows<DmJwksException> { bad.key(fixtureKid) }
            val down = DmJwks.fromUrl("http://127.0.0.1:${server.address.port}/down")
            assertThrows<DmJwksException> { down.key(fixtureKid) }
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `requires exactly one of HOPA_DM_JWKS_FILE or HOPA_DM_JWKS_URL`(@TempDir dir: Path) {
        val file = dir.resolve("jwks.json")
        Files.writeString(file, fixtureJwks)

        assertNotNull(
            DmJwks.fromEnvironment(mapOf("HOPA_DM_JWKS_FILE" to file.toString())).key(fixtureKid),
        )
        assertNotNull(
            DmJwks.fromEnvironment(
                mapOf("HOPA_DM_JWKS_URL" to "https://issuer.example.com/.well-known/jwks.json"),
            ),
        )
        assertThrows<DmJwksException> { DmJwks.fromEnvironment(emptyMap()) }
        assertThrows<DmJwksException> {
            DmJwks.fromEnvironment(
                mapOf(
                    "HOPA_DM_JWKS_FILE" to file.toString(),
                    "HOPA_DM_JWKS_URL" to "https://issuer.example.com/.well-known/jwks.json",
                ),
            )
        }
    }

    private fun generatedPublicKey(): Pair<String, String> {
        val pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
        val raw = pair.public.encoded.let { it.copyOfRange(it.size - 32, it.size) }
        val x = Base64.getUrlEncoder().withoutPadding().encodeToString(raw)
        val kid = MessageDigest.getInstance("SHA-256").digest(raw)
            .joinToString("") { "%02x".format(it) }
            .take(16)
        return x to kid
    }
}
