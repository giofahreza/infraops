package dev.infraops.shared.integration

import dev.infraops.shared.model.ConnectionProfile
import dev.infraops.shared.model.CredentialPayload
import dev.infraops.shared.model.ProductId
import dev.infraops.shared.network.endpointFor
import dev.infraops.shared.network.parseEndpoint
import dev.infraops.shared.platform.createPlatformHttpClient
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.URLBuilder
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.cancel
import io.ktor.utils.io.readUTF8Line
import kotlinx.coroutines.CancellationException

/** A Kubernetes pod log stream. Close it when its screen or owning connection goes away. */
class KubernetesPodLogStreamSession internal constructor(
    private val httpClient: HttpClient,
    private val channel: ByteReadChannel,
) {
    private var closed = false

    /** Returns the next log line, including a normalized trailing newline, or null at EOF. */
    suspend fun receiveText(): String? {
        if (closed) return null
        return channel.readUTF8Line()?.plus("\n")
    }

    fun close() {
        if (closed) return
        closed = true
        channel.cancel()
        httpClient.close()
    }
}

/** Opens the Kubernetes pod log endpoint with `follow=true` over the saved HTTPS connection. */
class KubernetesPodLogStreamService {
    suspend fun open(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
        namespace: String,
        podName: String,
        container: String? = null,
        tailLines: Int = DEFAULT_TAIL_LINES,
    ): KubernetesPodLogStreamSession {
        require(profile.product == ProductId.KUBERNETES) { "This is not a Kubernetes connection" }
        require(!profile.isDemo) { "Interactive streams are disabled in demo mode" }
        require(credentials.apiToken.isNotBlank()) { "A Kubernetes bearer token is required" }
        require(isSafeSegment(namespace)) { "Invalid Kubernetes namespace" }
        require(isSafeSegment(podName)) { "Invalid Kubernetes pod name" }
        require(container == null || isSafeSegment(container)) { "Invalid Kubernetes container name" }
        require(tailLines in 1..MAX_TAIL_LINES) { "Tail line count must be between 1 and $MAX_TAIL_LINES" }

        val endpoint = parseEndpoint(profile.endpoint)
        val token = credentials.apiToken.trim()
        val httpClient = createPlatformHttpClient(
            allowedHost = endpoint.host,
            allowSelfSignedCertificate = profile.allowSelfSignedCertificate,
        )
        try {
            val path = "api/v1/namespaces/$namespace/pods/$podName/log"
            val url = URLBuilder(endpointFor(profile, path)).apply {
                parameters.append("follow", "true")
                parameters.append("tailLines", tailLines.toString())
                parameters.append("timestamps", "true")
                container?.let { parameters.append("container", it) }
            }.buildString()
            val response = httpClient.get(url) {
                headers.append(HttpHeaders.Authorization, "Bearer $token")
                headers.append(HttpHeaders.Accept, "text/plain")
            }
            if (response.status.value !in 200..299) {
                val body = runCatching { response.bodyAsText() }.getOrDefault("")
                throw KubernetesPodLogStreamException(
                    statusCode = response.status.value,
                    message = streamErrorMessage(response.status.value, body, token),
                )
            }
            return KubernetesPodLogStreamSession(httpClient, response.bodyAsChannel())
        } catch (cancelled: CancellationException) {
            httpClient.close()
            throw cancelled
        } catch (error: Throwable) {
            httpClient.close()
            throw error
        }
    }

    private fun streamErrorMessage(status: Int, body: String, token: String): String {
        val details = body
            .replace(token, "[redacted]")
            .trim()
            .take(MAX_ERROR_CHARS)
        val reason = when (status) {
            401 -> "Kubernetes rejected the bearer token (401 Unauthorized)"
            403 -> "Kubernetes RBAC denied access to pod logs (403 Forbidden)"
            404 -> "The Kubernetes pod or log endpoint was not found (404)"
            else -> "Kubernetes pod log request failed (HTTP $status)"
        }
        return if (details.isBlank()) reason else "$reason: $details"
    }

    private fun isSafeSegment(value: String): Boolean =
        value.matches(Regex("[A-Za-z0-9][A-Za-z0-9_.-]{0,252}")) && value != "." && value != ".."

    private companion object {
        const val DEFAULT_TAIL_LINES = 200
        const val MAX_TAIL_LINES = 10_000
        const val MAX_ERROR_CHARS = 500
    }
}

class KubernetesPodLogStreamException(
    val statusCode: Int,
    message: String,
) : Exception(message)
