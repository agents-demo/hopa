package com.hopa.backend.identity

import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.PublicKey
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.time.Duration
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** A malformed or unreadable JWKS source; the message names the problem. */
class DmJwksException(message: String, cause: Throwable? = null) : IllegalArgumentException(message, cause)

/** One Ed25519 public key from a JWKS, usable for raw JWS signature checks. */
class DmPublicKey internal constructor(val kid: String, raw: ByteArray) {
    private val rawKey = raw.copyOf()
    private val publicKey: PublicKey = try {
        KeyFactory.getInstance("EdDSA").generatePublic(X509EncodedKeySpec(ED25519_SPKI_PREFIX + rawKey))
    } catch (problem: GeneralSecurityException) {
        throw DmJwksException("cannot build an Ed25519 public key for kid $kid", problem)
    }

    /** False for a wrong signature, wrong key, or signature of the wrong size; never throws. */
    fun verify(message: ByteArray, signature: ByteArray): Boolean {
        if (signature.size != SIGNATURE_BYTES) return false
        return try {
            Signature.getInstance("EdDSA").run {
                initVerify(publicKey)
                update(message)
                verify(signature)
            }
        } catch (_: GeneralSecurityException) {
            false
        }
    }

    private companion object {
        const val SIGNATURE_BYTES = 64

        /** X.509 SubjectPublicKeyInfo prefix for an Ed25519 raw public key (RFC 8410). */
        val ED25519_SPKI_PREFIX = byteArrayOf(
            0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00,
        )
    }
}

/** The narrow key lookup [DmAssertionVerifier] needs; tests can supply a static set. */
fun interface DmKeySet {
    fun key(kid: String): DmPublicKey?
}

/**
 * DigitalMate's JWKS: a file reloaded when its mtime/size changes, or a URL
 * cached for ten minutes (`https://` only, or `http://` on loopback).
 *
 * Malformed key sets fail with [DmJwksException]. Key ids must be the first 16
 * hex characters of SHA-256 over the raw 32-byte Ed25519 public key.
 */
class DmJwks private constructor(
    private val loader: Loader,
    initial: Snapshot?,
) : DmKeySet {
    @Volatile
    private var snapshot: Snapshot? = initial

    @Synchronized
    override fun key(kid: String): DmPublicKey? {
        val current = snapshot
        val loaded = loader.current(current)
        if (loaded !== current) snapshot = loaded
        return loaded.keys[kid]
    }

    private data class Snapshot(
        val keys: Map<String, DmPublicKey>,
        val mtime: FileTime? = null,
        val size: Long = 0,
        val fetchedAt: Long = 0,
    )

    private interface Loader {
        fun current(previous: Snapshot?): Snapshot
    }

    private class StaticLoader(private val loaded: Snapshot) : Loader {
        override fun current(previous: Snapshot?): Snapshot = previous ?: loaded
    }

    private class FileLoader(private val path: Path) : Loader {
        override fun current(previous: Snapshot?): Snapshot {
            val attrs = try {
                Files.readAttributes(path, BasicFileAttributes::class.java)
            } catch (problem: IOException) {
                throw DmJwksException("cannot read the JWKS file $path", problem)
            }
            if (
                previous != null &&
                previous.mtime == attrs.lastModifiedTime() &&
                previous.size == attrs.size()
            ) {
                return previous
            }
            val text = try {
                Files.readString(path, StandardCharsets.UTF_8)
            } catch (problem: IOException) {
                throw DmJwksException("cannot read the JWKS file $path", problem)
            }
            return Snapshot(
                keys = parseJwks(text),
                mtime = attrs.lastModifiedTime(),
                size = attrs.size(),
            )
        }
    }

    private class UrlLoader(
        private val uri: URI,
        private val clock: () -> Long,
        private val cacheTtlMs: Long,
    ) : Loader {
        override fun current(previous: Snapshot?): Snapshot {
            val now = clock()
            if (previous != null && now - previous.fetchedAt < cacheTtlMs) return previous
            return Snapshot(
                keys = parseJwks(fetchHttp(uri)),
                fetchedAt = now,
            )
        }
    }

    companion object {
        const val CACHE_TTL_MS = 10 * 60 * 1000L

        fun fromJson(json: String): DmJwks {
            val snapshot = Snapshot(keys = parseJwks(json))
            return DmJwks(StaticLoader(snapshot), snapshot)
        }

        fun fromFile(path: Path): DmJwks {
            val loader = FileLoader(path)
            val loaded = loader.current(null)
            return DmJwks(loader, loaded)
        }

        fun fromFile(path: String): DmJwks = fromFile(Paths.get(path))

        fun fromUrl(
            url: String,
            clock: () -> Long = System::currentTimeMillis,
            cacheTtlMs: Long = CACHE_TTL_MS,
        ): DmJwks {
            val uri = try {
                URI(url)
            } catch (problem: Exception) {
                throw DmJwksException("invalid JWKS URL", problem)
            }
            return fromUrl(uri, clock, cacheTtlMs)
        }

        fun fromUrl(
            uri: URI,
            clock: () -> Long = System::currentTimeMillis,
            cacheTtlMs: Long = CACHE_TTL_MS,
        ): DmJwks {
            validateJwksUrl(uri)
            return DmJwks(UrlLoader(uri, clock, cacheTtlMs), null)
        }

        /** Reads exactly one of `HOPA_DM_JWKS_FILE` or `HOPA_DM_JWKS_URL`. */
        fun fromEnvironment(
            env: Map<String, String> = System.getenv(),
            clock: () -> Long = System::currentTimeMillis,
        ): DmJwks {
            val file = env["HOPA_DM_JWKS_FILE"]?.takeIf { it.isNotBlank() }
            val url = env["HOPA_DM_JWKS_URL"]?.takeIf { it.isNotBlank() }
            if ((file == null) == (url == null)) {
                throw DmJwksException("set exactly one of HOPA_DM_JWKS_FILE or HOPA_DM_JWKS_URL")
            }
            return if (file != null) fromFile(file) else fromUrl(url!!, clock)
        }
    }
}

/** `kid` = first 16 hex characters of SHA-256 over the raw public key. */
internal fun sha256Hex(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

private fun parseJwks(json: String): Map<String, DmPublicKey> {
    val root = try {
        Json.parseToJsonElement(json)
    } catch (problem: Exception) {
        throw DmJwksException("JWKS is not valid JSON", problem)
    }
    val document = root as? JsonObject ?: throw DmJwksException("JWKS must be a JSON object")
    val entries = document["keys"] as? JsonArray ?: throw DmJwksException("JWKS must have a keys array")
    if (entries.isEmpty()) throw DmJwksException("JWKS keys array is empty")

    val keys = LinkedHashMap<String, DmPublicKey>(entries.size)
    entries.forEachIndexed { index, element ->
        val entry = element as? JsonObject ?: throw DmJwksException("JWKS key $index must be a JSON object")
        val kty = entry.requiredString(index, "kty")
        if (kty != "OKP") throw DmJwksException("JWKS key $index: kty must be OKP")
        val crv = entry.requiredString(index, "crv")
        if (crv != "Ed25519") throw DmJwksException("JWKS key $index: crv must be Ed25519")
        val x = entry.requiredString(index, "x")
        val raw = try {
            Base64.getUrlDecoder().decode(x)
        } catch (problem: IllegalArgumentException) {
            throw DmJwksException("JWKS key $index: x is not base64url", problem)
        }
        if (raw.size != 32) throw DmJwksException("JWKS key $index: x must be 32 bytes")
        val kid = entry.requiredString(index, "kid")
        val expectedKid = sha256Hex(raw).take(16)
        if (kid != expectedKid) {
            throw DmJwksException("JWKS key $index: kid does not match the SHA-256 prefix of x")
        }
        val use = entry.requiredString(index, "use")
        if (use != "sig") throw DmJwksException("JWKS key $index: use must be sig")
        val alg = entry.requiredString(index, "alg")
        if (alg != "EdDSA") throw DmJwksException("JWKS key $index: alg must be EdDSA")
        if (keys.containsKey(kid)) throw DmJwksException("JWKS has duplicate kid $kid")
        keys[kid] = DmPublicKey(kid, raw)
    }
    return keys
}

private fun JsonObject.requiredString(index: Int, field: String): String {
    val element = this[field] as? JsonPrimitive
    if (element == null || !element.isString || element.content.isEmpty()) {
        throw DmJwksException("JWKS key $index: $field is missing or not a non-empty string")
    }
    return element.content
}

private fun validateJwksUrl(uri: URI) {
    val scheme = uri.scheme?.lowercase()
    val host = uri.host?.lowercase()?.removeSurrounding("[", "]")
    if (host.isNullOrEmpty()) throw DmJwksException("JWKS URL needs a host")
    when (scheme) {
        "https" -> Unit
        "http" -> if (!isLoopbackHost(host)) {
            throw DmJwksException("JWKS URL over http is allowed only on loopback")
        }
        else -> throw DmJwksException("JWKS URL must use https, or http on loopback")
    }
}

private fun isLoopbackHost(host: String): Boolean {
    if (host == "localhost" || host == "::1") return true
    val parts = host.split('.')
    if (parts.size != 4 || parts[0] != "127") return false
    return parts.all { part ->
        part.isNotEmpty() && part.length <= 3 && part.all(Char::isDigit) && part.toInt() in 0..255
    }
}

private fun fetchHttp(uri: URI): String {
    val client = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(5))
        .followRedirects(HttpClient.Redirect.NEVER)
        .build()
    val request = HttpRequest.newBuilder(uri)
        .timeout(Duration.ofSeconds(5))
        .GET()
        .build()
    val response = try {
        client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
    } catch (problem: Exception) {
        if (problem is InterruptedException) Thread.currentThread().interrupt()
        throw DmJwksException("cannot fetch JWKS from $uri", problem)
    }
    if (response.statusCode() != 200) {
        throw DmJwksException("JWKS fetch from $uri returned HTTP ${response.statusCode()}")
    }
    return response.body()
}
