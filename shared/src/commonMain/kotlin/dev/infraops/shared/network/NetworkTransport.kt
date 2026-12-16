package dev.infraops.shared.network

import io.ktor.client.HttpClient
import io.ktor.client.request.request
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpMethod
import io.ktor.http.Url
import io.ktor.client.request.setBody
import kotlinx.coroutines.CancellationException

data class NetworkResponse(
    val statusCode: Int,
    val body: String,
    val headers: Map<String, String> = emptyMap(),
) {
    val isSuccessful: Boolean get() = statusCode in 200..299
}

class NetworkException(
    message: String,
    val statusCode: Int? = null,
    cause: Throwable? = null,
) : Exception(message, cause)

interface NetworkTransport {
    suspend fun request(
        url: String,
        method: String = "GET",
        headers: Map<String, String> = emptyMap(),
        body: String? = null,
    ): NetworkResponse
}

/** Redirects are disabled so credentials and Access headers cannot escape the configured origin. */
class KtorNetworkTransport(
    private val client: HttpClient,
    private val allowedHost: String,
) : NetworkTransport {
    override suspend fun request(
        url: String,
        method: String,
        headers: Map<String, String>,
        body: String?,
    ): NetworkResponse {
        val parsed = try {
            Url(url)
        } catch (error: Throwable) {
            throw NetworkException("Invalid request address", cause = error)
        }
        if (!parsed.protocol.name.equals("https", ignoreCase = true)) {
            throw NetworkException("Connections must use HTTPS")
        }
        if (!parsed.host.equals(allowedHost, ignoreCase = true)) {
            throw NetworkException("Request host does not match the saved connection")
        }

        val response = try {
            client.request(url) {
                this.method = HttpMethod.parse(method)
                headers.forEach { (name, value) -> this.headers.append(name, value) }
                if (body != null) setBody(body)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            throw NetworkException("Could not connect to the configured server", cause = error)
        }
        return NetworkResponse(
            statusCode = response.status.value,
            body = response.bodyAsText(),
            headers = response.headers.entries().associate { it.key to it.value.joinToString(",") },
        )
    }
}
