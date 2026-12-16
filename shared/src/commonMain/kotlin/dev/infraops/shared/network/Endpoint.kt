package dev.infraops.shared.network

import dev.infraops.shared.model.ConnectionProfile
import io.ktor.http.Url

data class Endpoint(val scheme: String, val host: String, val port: Int?, val basePath: String)

fun parseEndpoint(raw: String): Endpoint {
    val trimmed = raw.trim().trimEnd('/')
    val normalized = if (trimmed.contains("://")) trimmed else "https://$trimmed"
    val url = try {
        Url(normalized)
    } catch (error: Throwable) {
        throw IllegalArgumentException("Enter a valid server address", error)
    }
    require(url.protocol.name.equals("https", ignoreCase = true)) {
        "Use HTTPS. InfraOps will not send credentials over HTTP."
    }
    require(url.host.isNotBlank()) { "Enter a server address" }
    val explicitPort = explicitPort(normalized)
    return Endpoint(url.protocol.name, url.host, explicitPort, url.encodedPath.trimEnd('/'))
}

fun normalizeEndpoint(raw: String, defaultPort: Int? = null): String {
    val endpoint = parseEndpoint(raw)
    val port = endpoint.port ?: defaultPort
    val renderedPort = port?.let { ":$it" }.orEmpty()
    return "https://${endpoint.host}$renderedPort${endpoint.basePath}"
}

fun endpointFor(profile: ConnectionProfile, path: String): String {
    require(!path.startsWith("//") && !path.contains("://")) { "API path must be relative to the connection" }
    return profile.endpoint.trimEnd('/') + "/" + path.trimStart('/')
}

/** Ktor's parsed URL exposes the scheme's default port even when the user omitted it. */
private fun explicitPort(url: String): Int? {
    val afterScheme = url.substringAfter("://", url)
    val authorityEnd = listOf('/', '?', '#').map { afterScheme.indexOf(it) }
        .filter { it >= 0 }
        .minOrNull() ?: afterScheme.length
    val authority = afterScheme.substring(0, authorityEnd).substringAfterLast('@')
    val portText = if (authority.startsWith('[')) {
        val closingBracket = authority.indexOf(']')
        if (closingBracket < 0) return null
        authority.substring(closingBracket + 1).takeIf { it.startsWith(':') }?.drop(1)
    } else {
        val colon = authority.lastIndexOf(':')
        if (colon < 0) null else authority.substring(colon + 1)
    } ?: return null

    val port = portText.toIntOrNull()
        ?: throw IllegalArgumentException("Enter a valid server port")
    require(port in 1..65535) { "Enter a valid server port" }
    return port
}
