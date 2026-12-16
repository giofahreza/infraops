package dev.infraops.shared.integration

import dev.infraops.shared.model.ConnectionProfile
import dev.infraops.shared.model.CredentialPayload
import dev.infraops.shared.network.JsonApiClient
import dev.infraops.shared.network.parseEndpoint
import dev.infraops.shared.platform.createPlatformHttpClient
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.http.headers
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import io.ktor.websocket.send
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/** A short-lived Proxmox termproxy connection. Closing it also closes its HTTP client. */
class ProxmoxTerminalSession internal constructor(
    private val httpClient: io.ktor.client.HttpClient,
    private val socket: DefaultClientWebSocketSession,
) {
    private var handshakeComplete = false
    private var handshakeFragment = ""
    private var closed = false

    /** Receives terminal text while hiding Proxmox's initial `OK` auth response. */
    suspend fun receiveText(): String? {
        while (!closed) {
            val frame = socket.incoming.receiveCatching().getOrNull() ?: return null
            if (frame !is Frame.Text) continue
            val text = frame.readText()
            if (handshakeComplete) return text

            handshakeFragment += text
            if (handshakeFragment.startsWith("OK")) {
                handshakeComplete = true
                return handshakeFragment.substring(2).takeIf { it.isNotEmpty() }
            }
            if (!"OK".startsWith(handshakeFragment) || handshakeFragment.length > 32) {
                handshakeComplete = true
                return handshakeFragment.also { handshakeFragment = "" }
            }
        }
        return null
    }

    /** Proxmox stdin frames count UTF-8 bytes, not Kotlin UTF-16 characters. */
    suspend fun write(text: String) {
        check(!closed) { "The terminal session is closed" }
        val byteLength = text.encodeToByteArray().size
        socket.send(Frame.Text("0:$byteLength:$text"))
    }

    suspend fun resize(columns: Int, rows: Int) {
        check(!closed) { "The terminal session is closed" }
        require(columns > 0 && rows > 0) { "Terminal rows and columns must be positive" }
        socket.send(Frame.Text("1:$columns:$rows:"))
    }

    suspend fun close() {
        if (closed) return
        closed = true
        try {
            socket.close(CloseReason(CloseReason.Codes.NORMAL, "Closed by user"))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            // Closing a dropped connection is best-effort; release the client either way.
        } finally {
            httpClient.close()
        }
    }
}

/** Opens Proxmox host-shell and running-LXC termproxy sessions on native KMP targets. */
class ProxmoxTerminalService {
    suspend fun open(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
        featureId: String,
    ): ProxmoxTerminalSession {
        require(profile.product == dev.infraops.shared.model.ProductId.PROXMOX) { "This is not a Proxmox connection" }
        require(!profile.isDemo) { "Interactive terminals are disabled in demo mode" }
        val authentication = authenticateProxmox(profile, credentials)
        val parts = featureId.split(':')
        val target = when {
            parts.size == 3 && parts[0] == "terminal" && parts[1] == "node" -> Target(parts[2], null)
            parts.size == 4 && parts[0] == "terminal" && parts[1] == "lxc" && parts[3].toLongOrNull() != null -> Target(parts[2], parts[3])
            else -> throw IllegalArgumentException("Choose a Proxmox host or running container terminal")
        }
        require(target.node.isNotBlank()) { "The Proxmox node name is missing" }

        val node = encodePathSegment(target.node)
        val lxc = target.vmid?.let { "/lxc/$it" }.orEmpty()
        val baseApiPath = "nodes/$node$lxc"
        val api = JsonApiClient(
            profile = profile,
            basePath = "api2/json",
            defaultHeaders = authentication.headers,
            secretValues = authentication.secretValues,
            csrfPreventionToken = authentication.csrfPreventionToken,
        )
        val ticketResponse = try {
            api.post<JsonElement, JsonObject>("$baseApiPath/termproxy", JsonObject(emptyMap()))
        } finally {
            api.close()
        }
        val ticketData = ((ticketResponse as? JsonObject)?.get("data") as? JsonObject) ?: (ticketResponse as? JsonObject)
            ?: throw IllegalStateException("Proxmox returned an invalid terminal ticket")
        val ticket = ticketData.stringValue("ticket")?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Proxmox did not return a terminal ticket")
        val user = ticketData.stringValue("user")?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Proxmox did not return the terminal login identity")
        val port = ticketData.stringValue("port")
            ?.toIntOrNull()
            ?.takeIf { it in 1..65535 }
            ?.toString()
            ?: throw IllegalStateException("Proxmox returned an invalid terminal port")

        val endpoint = parseEndpoint(profile.endpoint)
        val hostClient = createPlatformHttpClient(
            allowedHost = endpoint.host,
            allowSelfSignedCertificate = profile.allowSelfSignedCertificate,
        )
        try {
            val url = buildString {
                append(profile.endpoint.trimEnd('/').replaceFirst("https://", "wss://", ignoreCase = true))
                append("/api2/json/nodes/")
                append(node)
                append(lxc)
                append("/vncwebsocket?port=")
                append(port)
                append("&vncticket=")
                append(encodeQueryComponent(ticket))
            }
            val socket = try {
                hostClient.webSocketSession(urlString = url) {
                    authentication.headers.forEach { (name, value) -> this.headers.append(name, value) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                throw IllegalStateException(
                    safeSocketError(error, ticket, *authentication.secretValues.toTypedArray()),
                )
            }
            socket.send(Frame.Text("$user:$ticket\n"))
            return ProxmoxTerminalSession(hostClient, socket)
        } catch (cancelled: CancellationException) {
            hostClient.close()
            throw cancelled
        } catch (error: Throwable) {
            hostClient.close()
            throw IllegalStateException(safeSocketError(error, ticket, *authentication.secretValues.toTypedArray()))
        }
    }

    private data class Target(val node: String, val vmid: String?)
}

private fun JsonObject.stringValue(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull

private fun encodePathSegment(value: String): String = encodeComponent(value, query = false)
private fun encodeQueryComponent(value: String): String = encodeComponent(value, query = true)

private fun safeSocketError(error: Throwable, vararg secrets: String): String {
    val message = error.message.orEmpty()
    val sanitized = secrets.filter(String::isNotBlank).fold(message) { current, secret ->
        current.replace(secret, "[redacted]", ignoreCase = false)
            .replace(encodeQueryComponent(secret), "[redacted]", ignoreCase = false)
    }
    return sanitized.ifBlank { "Could not open the authenticated Proxmox terminal WebSocket" }
}

private fun encodeComponent(value: String, query: Boolean): String = buildString {
    value.encodeToByteArray().forEach { byte ->
        val unsigned = byte.toInt() and 0xff
        val char = unsigned.toChar()
        val allowed = char in 'a'..'z' || char in 'A'..'Z' || char in '0'..'9' || char in "-._~"
        if (allowed) append(char)
        else if (query && char == ' ') append('+')
        else {
            append('%')
            append("0123456789ABCDEF"[unsigned ushr 4])
            append("0123456789ABCDEF"[unsigned and 0x0f])
        }
    }
}
