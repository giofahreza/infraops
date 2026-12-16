package dev.infraops.shared.integration

import dev.infraops.shared.model.ConnectionProfile
import dev.infraops.shared.model.CredentialPayload
import dev.infraops.shared.model.ProductId
import dev.infraops.shared.network.endpointFor
import dev.infraops.shared.network.parseEndpoint
import dev.infraops.shared.platform.createPlatformHttpClient
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.http.HttpHeaders
import io.ktor.http.URLBuilder
import io.ktor.http.URLProtocol
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import io.ktor.websocket.send
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/** Selects whether a stream starts a process or attaches to PID 1's stdio. */
enum class KubernetesPodStreamMode {
    EXEC,
    ATTACH,
}

/**
 * Options for a Kubernetes pod terminal.
 *
 * [tty] defaults to `true` for [KubernetesPodStreamMode.EXEC]. For ATTACH it
 * must be supplied from the selected container's actual `tty` setting; a
 * mismatch can produce a silent stream on Kubernetes. ATTACH connects to the
 * container's existing process and may affect that process when stdin is used.
 */
data class KubernetesPodExecOptions(
    val namespace: String,
    val podName: String,
    val container: String? = null,
    val mode: KubernetesPodStreamMode = KubernetesPodStreamMode.EXEC,
    val command: List<String> = listOf("sh"),
    val tty: Boolean? = null,
    val stdin: Boolean = true,
)

enum class KubernetesPodOutputChannel {
    STDOUT,
    STDERR,
}

/** Messages decoded from the Kubernetes remotecommand channel protocol. */
sealed interface KubernetesPodExecEvent {
    data class Output(
        val channel: KubernetesPodOutputChannel,
        val text: String,
    ) : KubernetesPodExecEvent

    /** Channel 3 carries a Kubernetes Status object, including successful exits. */
    data class Status(
        val status: String?,
        val reason: String?,
        val message: String?,
        val code: String?,
    ) : KubernetesPodExecEvent

    /** Reports an unexpected channel so protocol changes do not silently vanish. */
    data class ProtocolIssue(val message: String) : KubernetesPodExecEvent
}

/**
 * Owns one Kubernetes exec/attach WebSocket and its short-lived HTTP client.
 * Call [close] when the terminal view or owning connection goes away.
 */
class KubernetesPodExecStreamSession internal constructor(
    private val httpClient: HttpClient,
    private val socket: DefaultClientWebSocketSession,
    private val stdinEnabled: Boolean,
    private val tty: Boolean,
) {
    private var closed = false

    /** Receives one decoded output/status event, or null when the server closes the stream. */
    suspend fun receiveEvent(): KubernetesPodExecEvent? {
        if (closed) return null
        try {
            while (!closed) {
                val frame = socket.incoming.receiveCatching().getOrNull() ?: run {
                    close()
                    return null
                }
                when (frame) {
                    is Frame.Binary -> decodeChannelFrame(frame.data)?.let { return it }
                    is Frame.Text -> return KubernetesPodExecEvent.Output(
                        KubernetesPodOutputChannel.STDOUT,
                        frame.readText(),
                    )
                    is Frame.Close -> {
                        close()
                        return null
                    }
                    else -> Unit // Ping and pong frames are handled by Ktor.
                }
            }
            return null
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) { close() }
            throw cancelled
        }
    }

    /** Sends UTF-8 bytes to channel 0 (stdin). */
    suspend fun write(text: String) = writeBytes(text.encodeToByteArray())

    /** Sends raw bytes to channel 0 (stdin), for terminal input from a native keyboard. */
    suspend fun writeBytes(bytes: ByteArray) {
        check(!closed) { "The Kubernetes terminal session is closed" }
        check(stdinEnabled) { "Stdin is disabled for this Kubernetes terminal session" }
        sendChannel(STDIN_CHANNEL, bytes)
    }

    /** Sends the Kubernetes channel 4 terminal-size message. No-op for non-TTY attach sessions. */
    suspend fun resize(columns: Int, rows: Int) {
        check(!closed) { "The Kubernetes terminal session is closed" }
        require(columns in 1..MAX_TERMINAL_DIMENSION && rows in 1..MAX_TERMINAL_DIMENSION) {
            "Terminal rows and columns must be between 1 and $MAX_TERMINAL_DIMENSION"
        }
        if (!tty) return
        val payload = "{\"Width\":$columns,\"Height\":$rows}".encodeToByteArray()
        sendChannel(RESIZE_CHANNEL, payload)
    }

    /** Closes the WebSocket and releases the per-session HTTP client. Safe to call repeatedly. */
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

    private suspend fun sendChannel(channel: Int, payload: ByteArray) {
        val frame = ByteArray(payload.size + 1)
        frame[0] = channel.toByte()
        payload.copyInto(frame, destinationOffset = 1)
        try {
            socket.send(Frame.Binary(fin = true, data = frame))
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) { close() }
            throw cancelled
        }
    }

    private fun decodeChannelFrame(bytes: ByteArray): KubernetesPodExecEvent? {
        if (bytes.isEmpty()) return null
        val channel = bytes[0].toInt() and 0xff
        val payload = bytes.copyOfRange(1, bytes.size).decodeToString()
        return when (channel) {
            STDOUT_CHANNEL -> KubernetesPodExecEvent.Output(KubernetesPodOutputChannel.STDOUT, payload)
            STDERR_CHANNEL -> KubernetesPodExecEvent.Output(KubernetesPodOutputChannel.STDERR, payload)
            ERROR_CHANNEL -> parseStatus(payload)
            else -> KubernetesPodExecEvent.ProtocolIssue("Kubernetes sent an unsupported terminal channel ($channel)")
        }
    }

    private fun parseStatus(payload: String): KubernetesPodExecEvent.Status {
        val status = runCatching { Json.parseToJsonElement(payload) as? JsonObject }.getOrNull()
        return KubernetesPodExecEvent.Status(
            status = status?.stringValue("status"),
            reason = status?.stringValue("reason"),
            message = status?.stringValue("message") ?: payload.takeIf { status == null },
            code = status?.stringValue("code"),
        )
    }

    private companion object {
        const val STDIN_CHANNEL = 0
        const val STDOUT_CHANNEL = 1
        const val STDERR_CHANNEL = 2
        const val ERROR_CHANNEL = 3
        const val RESIZE_CHANNEL = 4
        const val MAX_TERMINAL_DIMENSION = 1_000
    }
}

/**
 * Opens a pod exec/attach stream over Kubernetes' WebSocket remotecommand
 * protocol (`v5.channel.k8s.io`). This KMP service uses the native Authorization
 * header so the bearer token is never copied into a WebSocket subprotocol or URL.
 *
 * SPDY fallback is intentionally unsupported. The API server and any proxy in
 * front of it must accept the WebSocket upgrade and the v5 subprotocol.
 */
class KubernetesPodExecStreamService {
    suspend fun open(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
        options: KubernetesPodExecOptions,
    ): KubernetesPodExecStreamSession {
        require(profile.product == ProductId.KUBERNETES) { "This is not a Kubernetes connection" }
        require(!profile.isDemo) { "Interactive Kubernetes terminals are disabled in demo mode" }
        val token = credentials.apiToken.trim()
        require(token.isNotBlank()) { "A Kubernetes bearer token is required" }
        require(token.none { it <= '\u001f' || it == '\u007f' }) {
            "The Kubernetes bearer token contains invalid control characters"
        }

        validateTarget(options)
        val tty = when (options.mode) {
            KubernetesPodStreamMode.EXEC -> options.tty ?: true
            KubernetesPodStreamMode.ATTACH -> options.tty
                ?: throw IllegalArgumentException("Attach requires the selected container's actual TTY setting")
        }
        val path = buildPath(options)
        val endpoint = parseEndpoint(profile.endpoint)
        val client = createPlatformHttpClient(
            allowedHost = endpoint.host,
            allowSelfSignedCertificate = profile.allowSelfSignedCertificate,
        )
        val url = URLBuilder(endpointFor(profile, path)).apply {
            protocol = URLProtocol.WSS
            options.container?.let { parameters.append("container", it) }
            if (options.mode == KubernetesPodStreamMode.EXEC) {
                options.command.forEach { parameters.append("command", it) }
            }
            parameters.append("stdin", options.stdin.toString())
            parameters.append("stdout", "true")
            // TTY merges stderr into stdout; Kubernetes remotecommand must not be asked for a separate stderr channel.
            if (!tty) parameters.append("stderr", "true")
            parameters.append("tty", tty.toString())
        }.buildString()

        val socket = try {
            client.webSocketSession(urlString = url) {
                headers.append(HttpHeaders.Authorization, "Bearer $token")
                headers.append(HttpHeaders.SecWebSocketProtocol, WEBSOCKET_SUBPROTOCOL)
            }
        } catch (cancelled: CancellationException) {
            client.close()
            throw cancelled
        } catch (error: Throwable) {
            client.close()
            throw handshakeError(error, token, options.mode)
        }

        val selectedProtocol = socket.call.response.headers[HttpHeaders.SecWebSocketProtocol]
        if (selectedProtocol != WEBSOCKET_SUBPROTOCOL) {
            runCatching {
                socket.close(CloseReason(CloseReason.Codes.PROTOCOL_ERROR, "Kubernetes subprotocol was not negotiated"))
            }
            client.close()
            throw KubernetesPodExecStreamException(
                statusCode = null,
                message = "The API server did not negotiate $WEBSOCKET_SUBPROTOCOL. " +
                    "Check Kubernetes WebSocket and proxy support; this client has no SPDY fallback.",
                possibleUnsupportedTransport = true,
            )
        }

        return KubernetesPodExecStreamSession(
            httpClient = client,
            socket = socket,
            stdinEnabled = options.stdin,
            tty = tty,
        )
    }

    private fun validateTarget(options: KubernetesPodExecOptions) {
        require(isDnsLabel(options.namespace)) { "Invalid Kubernetes namespace" }
        require(isDnsSubdomain(options.podName)) { "Invalid Kubernetes pod name" }
        require(options.container == null || isDnsLabel(options.container)) { "Invalid Kubernetes container name" }
        when (options.mode) {
            KubernetesPodStreamMode.EXEC -> {
                require(options.command.isNotEmpty()) { "Choose a command to execute in the pod" }
                require(options.command.size <= MAX_COMMAND_ARGUMENTS) { "The command has too many arguments" }
                require(options.command.none { it.isEmpty() || '\u0000' in it }) {
                    "Command arguments must be non-empty and cannot contain NUL bytes"
                }
                require(options.command.sumOf { it.encodeToByteArray().size } <= MAX_COMMAND_BYTES) {
                    "The command is too long"
                }
            }
            KubernetesPodStreamMode.ATTACH -> Unit
        }
    }

    private fun buildPath(options: KubernetesPodExecOptions): String {
        val operation = when (options.mode) {
            KubernetesPodStreamMode.EXEC -> "exec"
            KubernetesPodStreamMode.ATTACH -> "attach"
        }
        return "api/v1/namespaces/${encodePathSegment(options.namespace)}" +
            "/pods/${encodePathSegment(options.podName)}/$operation"
    }

    private fun handshakeError(
        error: Throwable,
        token: String,
        mode: KubernetesPodStreamMode,
    ): KubernetesPodExecStreamException {
        val detail = errorMessages(error, token)
        val statusCode = statusCodeFrom(detail)
        val subresource = if (mode == KubernetesPodStreamMode.EXEC) "pods/exec" else "pods/attach"
        val message = when (statusCode) {
            401 -> "Kubernetes rejected the bearer token (401 Unauthorized)."
            403 -> "Kubernetes RBAC denied $subresource (403 Forbidden). Grant the required get/create permission " +
                "on this pod subresource to the service account."
            404 -> "The pod or $subresource endpoint was not found (404). Verify the namespace, pod, and API server version."
            400, 405, 426, 501 -> "The API server or a proxy did not accept the Kubernetes WebSocket upgrade " +
                "($statusCode). This client requires $WEBSOCKET_SUBPROTOCOL and does not implement SPDY fallback."
            else -> "Could not open the Kubernetes pod terminal" +
                (statusCode?.let { " (HTTP $it)" } ?: ".") +
                " Check the network, bearer token, API server, and any WebSocket proxy."
        }
        val unsupported = statusCode != null && statusCode in setOf(400, 405, 426, 501)
        return KubernetesPodExecStreamException(statusCode, message, unsupported)
    }

    private fun errorMessages(error: Throwable, token: String): String = buildString {
        var current: Throwable? = error
        var depth = 0
        while (current != null && depth < MAX_CAUSE_DEPTH) {
            current.message?.takeIf(String::isNotBlank)?.let {
                if (isNotEmpty()) append("; ")
                append(it)
            }
            current = current.cause
            depth++
        }
    }.replace(token, "[redacted]")
        .replace(Regex("Bearer\\s+\\S+", RegexOption.IGNORE_CASE), "Bearer [redacted]")
        .replace(Regex("wss?://\\S+", RegexOption.IGNORE_CASE), "[WebSocket URL]")
        .take(MAX_ERROR_CHARS)

    private fun statusCodeFrom(message: String): Int? =
        Regex(
            "(?:HTTP(?:/1\\.1)?\\s+|status(?:\\s+code)?[\\s:=]+|(?:was|got|received|returned)\\s+['\"]?)([1-5][0-9]{2})",
            RegexOption.IGNORE_CASE,
        ).findAll(message)
            .mapNotNull { it.groupValues[1].toIntOrNull() }
            .lastOrNull { it != 101 }

    private companion object {
        const val WEBSOCKET_SUBPROTOCOL = "v5.channel.k8s.io"
        const val MAX_COMMAND_ARGUMENTS = 64
        const val MAX_COMMAND_BYTES = 4_096
        const val MAX_CAUSE_DEPTH = 5
        const val MAX_ERROR_CHARS = 500
    }
}

class KubernetesPodExecStreamException(
    val statusCode: Int?,
    message: String,
    val possibleUnsupportedTransport: Boolean = false,
) : Exception(message)

private fun JsonObject.stringValue(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull

private fun isDnsLabel(value: String): Boolean {
    if (value.length !in 1..63 || !isLowerAlphaNumeric(value.first()) || !isLowerAlphaNumeric(value.last())) return false
    return value.all { isLowerAlphaNumeric(it) || it == '-' }
}

private fun isDnsSubdomain(value: String): Boolean =
    value.length in 1..253 && value.split('.').all(::isDnsLabel)

private fun isLowerAlphaNumeric(char: Char): Boolean = char in 'a'..'z' || char in '0'..'9'

private fun encodePathSegment(value: String): String = buildString {
    value.encodeToByteArray().forEach { byte ->
        val unsigned = byte.toInt() and 0xff
        val char = unsigned.toChar()
        if (char in 'a'..'z' || char in 'A'..'Z' || char in '0'..'9' || char in "-._~") {
            append(char)
        } else {
            append('%')
            append("0123456789ABCDEF"[unsigned ushr 4])
            append("0123456789ABCDEF"[unsigned and 0x0f])
        }
    }
}
