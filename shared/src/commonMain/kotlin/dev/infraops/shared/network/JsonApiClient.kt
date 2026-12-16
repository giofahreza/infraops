package dev.infraops.shared.network

import dev.infraops.shared.integration.ErrorKind
import dev.infraops.shared.integration.InfraError
import dev.infraops.shared.integration.InfraResult
import dev.infraops.shared.model.ConnectionProfile
import dev.infraops.shared.platform.createPlatformHttpClient
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.coroutines.CancellationException

class JsonApiClient(
    private val profile: ConnectionProfile,
    private val allowedHost: String = parseEndpoint(profile.endpoint).host,
    private val httpClient: io.ktor.client.HttpClient = createPlatformHttpClient(
        allowedHost = allowedHost,
        allowSelfSignedCertificate = profile.allowSelfSignedCertificate,
    ),
    private val transport: NetworkTransport = KtorNetworkTransport(httpClient, allowedHost),
    private val basePath: String = "",
    private val defaultHeaders: Map<String, String> = emptyMap(),
    private val secretValues: List<String> = emptyList(),
    private val csrfPreventionToken: String? = null,
    @PublishedApi internal val json: Json = Json { ignoreUnknownKeys = true; explicitNulls = false },
) {
    fun close() = httpClient.close()

    suspend inline fun <reified T> get(path: String, headers: Map<String, String> = emptyMap()): T =
        decode(request("GET", path, headers = headers))

    suspend inline fun <reified T, reified B> post(
        path: String,
        body: B,
        headers: Map<String, String> = emptyMap(),
    ): T = decode(request("POST", path, body = encode(body), headers = headers))

    suspend inline fun <reified T> postForm(
        path: String,
        fields: Map<String, String>,
        headers: Map<String, String> = emptyMap(),
    ): T = decode(
        request(
            "POST",
            path,
            body = fields.entries.joinToString("&") { (key, value) ->
                "${formEncode(key)}=${formEncode(value)}"
            },
            headers = buildMap {
                put("Content-Type", "application/x-www-form-urlencoded")
                putAll(headers)
            },
        ),
    )

    suspend inline fun <reified T, reified B> put(
        path: String,
        body: B,
        headers: Map<String, String> = emptyMap(),
    ): T = decode(request("PUT", path, body = encode(body), headers = headers))

    suspend fun delete(path: String, headers: Map<String, String> = emptyMap()) {
        request("DELETE", path, headers = headers)
    }

    @PublishedApi
    internal suspend fun request(
        method: String,
        path: String,
        body: String? = null,
        headers: Map<String, String> = emptyMap(),
    ): String {
        require(!path.contains("://") && !path.startsWith("//")) { "API path must be relative to the connection" }
        val fullPath = listOf(basePath.trim('/'), path.trim('/')).filter { it.isNotBlank() }.joinToString("/")
        val url = endpointFor(profile, fullPath)
        val requestHeaders = buildMap {
            put("Accept", "application/json")
            if (body != null) put("Content-Type", "application/json")
            putAll(defaultHeaders)
            if (method in setOf("POST", "PUT", "PATCH", "DELETE")) {
                csrfPreventionToken?.let { put("CSRFPreventionToken", it) }
            }
            putAll(headers)
        }
        val response = transport.request(url, method, requestHeaders, body)
        if (!response.isSuccessful) {
            val message = extractErrorMessage(response.body)
            val kind = when (response.statusCode) {
                401 -> ErrorKind.AUTHENTICATION
                403 -> ErrorKind.PERMISSION
                in 400..499 -> ErrorKind.VALIDATION
                in 500..599 -> ErrorKind.SERVER
                else -> ErrorKind.UNKNOWN
            }
            throw ApiCallException(InfraError(kind, message, retryable = response.statusCode >= 500, statusCode = response.statusCode))
        }
        return response.body
    }

    @PublishedApi
    internal inline fun <reified T> decode(source: String): T = json.decodeFromString(source)

    @PublishedApi
    internal inline fun <reified T> encode(value: T): String = json.encodeToString(value)

    private fun extractErrorMessage(body: String): String {
        if (body.isBlank()) return "The server returned an error"
        return try {
            val root = json.parseToJsonElement(body)
            redact(root.toString()).take(500)
        } catch (_: Throwable) {
            redact(body).take(500)
        }
    }

    private fun redact(value: String): String = secretValues
        .filter { it.isNotBlank() }
        .fold(value) { result, secret -> result.replace(secret, "[redacted]") }
}

@PublishedApi
internal fun formEncode(value: String): String = buildString {
    value.encodeToByteArray().forEach { byte ->
        val unsigned = byte.toInt() and 0xff
        val char = unsigned.toChar()
        when {
            char == ' ' -> append('+')
            char in 'a'..'z' || char in 'A'..'Z' || char in '0'..'9' || char in "*-._" -> append(char)
            else -> {
                append('%')
                append("0123456789ABCDEF"[unsigned ushr 4])
                append("0123456789ABCDEF"[unsigned and 0x0f])
            }
        }
    }
}

class ApiCallException(val error: InfraError) : Exception(error.message)

suspend inline fun <T> apiResult(crossinline block: suspend () -> T): InfraResult<T> = try {
    InfraResult.Success(block())
} catch (error: ApiCallException) {
    InfraResult.Failure(error.error)
} catch (error: NetworkException) {
    val tlsFailure = error.isTlsSecurityFailure()
    InfraResult.Failure(InfraError(
        kind = if (tlsFailure) ErrorKind.TLS else ErrorKind.NETWORK,
        message = if (tlsFailure) {
            "TLS security check failed. Verify the server certificate, hostname, and TLS configuration."
        } else error.message ?: "Network request failed",
        retryable = !tlsFailure,
    ))
} catch (error: IllegalArgumentException) {
    InfraResult.Failure(InfraError(ErrorKind.VALIDATION, error.message ?: "Invalid request"))
} catch (error: CancellationException) {
    throw error
} catch (error: Throwable) {
    InfraResult.Failure(InfraError(ErrorKind.UNKNOWN, error.message ?: "The request failed"))
}

@PublishedApi
internal fun NetworkException.isTlsSecurityFailure(): Boolean {
    val indicators = listOf(
        "ssl", "tls", "certificate", "certpath", "trust anchor", "trustmanager",
        "unknown_ca", "unknown ca", "bad_certificate", "bad certificate", "peer not authenticated",
        "hostname verification", "hostname mismatch", "secure connection",
    )
    var current: Throwable? = this
    var depth = 0
    while (current != null && depth < 8) {
        val details = current.toString().lowercase()
        if (indicators.any { it in details }) return true
        current = current.cause
        depth++
    }
    return false
}
