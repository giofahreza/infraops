package dev.infraops.shared.integration

import dev.infraops.shared.model.ConnectionProfile
import dev.infraops.shared.model.CredentialPayload
import dev.infraops.shared.model.ProductId
import dev.infraops.shared.network.endpointFor
import dev.infraops.shared.network.parseEndpoint
import dev.infraops.shared.platform.createPlatformHttpClient
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.http.HttpHeaders
import io.ktor.http.URLBuilder
import io.ktor.http.URLProtocol
import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.InetSocketAddress
import io.ktor.network.sockets.ServerSocket
import io.ktor.network.sockets.Socket
import io.ktor.network.sockets.aSocket
import io.ktor.network.sockets.openReadChannel
import io.ktor.network.sockets.openWriteChannel
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import io.ktor.websocket.send
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import io.ktor.utils.io.readAvailable
import io.ktor.utils.io.writeFully

/** A single local TCP listener forwarding to one pod port. */
data class KubernetesPortForwardOptions(
    val namespace: String,
    val podName: String,
    val remotePort: Int,
    /** Use 0 to ask the OS for an available local port. */
    val localPort: Int = 0,
)

data class KubernetesPortForwardStatus(
    val localPort: Int,
    val isRunning: Boolean = true,
    val activeConnections: Int = 0,
    val lastError: String? = null,
)

/**
 * Owns a loopback-only TCP listener and one Kubernetes port-forward WebSocket
 * per accepted local connection. The listener remains in the foreground app
 * process and is not suitable for use after the mobile app is suspended.
 */
class KubernetesPortForwardSession internal constructor(
    private val listener: ServerSocket,
    private val selectorManager: SelectorManager,
    private val profile: ConnectionProfile,
    private val bearerToken: String,
    private val options: KubernetesPortForwardOptions,
    localPort: Int,
) {
    val localHost: String = LOOPBACK_HOST

    private val lifetime = SupervisorJob()
    private val scope = CoroutineScope(lifetime + Dispatchers.IO)
    private val closeMutex = Mutex()
    private val connectionSlots = Semaphore(MAX_ACTIVE_CONNECTIONS)
    private val mutableStatus = MutableStateFlow(KubernetesPortForwardStatus(localPort))

    val status: StateFlow<KubernetesPortForwardStatus> = mutableStatus.asStateFlow()

    init {
        scope.launch { acceptConnections() }
    }

    /** Stop accepting clients and close active TCP and WebSocket tunnels. */
    suspend fun close() = withContext(NonCancellable) {
        closeMutex.withLock {
            if (!lifetime.isActive) return@withLock
            mutableStatus.update { it.copy(isRunning = false) }
            runCatching { listener.close() }
            lifetime.cancelAndJoin()
            selectorManager.close()
        }
    }

    private suspend fun acceptConnections() {
        while (lifetime.isActive) {
            val localSocket = try {
                listener.accept()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                if (lifetime.isActive) {
                    mutableStatus.update { it.copy(isRunning = false) }
                    reportError("Could not accept a local connection: ${safeMessage(error)}")
                    runCatching { listener.close() }
                }
                return
            }

            if (!connectionSlots.tryAcquire()) {
                runCatching { localSocket.close() }
                reportError("The port-forward limit of $MAX_ACTIVE_CONNECTIONS connections is reached.")
                continue
            }

            mutableStatus.update { it.copy(activeConnections = it.activeConnections + 1) }
            scope.launch {
                try {
                    bridge(localSocket)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Throwable) {
                    reportError(safeMessage(error))
                } finally {
                    runCatching { localSocket.close() }
                    connectionSlots.release()
                    mutableStatus.update {
                        it.copy(activeConnections = (it.activeConnections - 1).coerceAtLeast(0))
                    }
                }
            }
        }
    }

    private suspend fun bridge(localSocket: Socket) {
        val endpoint = parseEndpoint(profile.endpoint)
        val client = createPlatformHttpClient(
            allowedHost = endpoint.host,
            allowSelfSignedCertificate = profile.allowSelfSignedCertificate,
        )
        var remoteSocket: DefaultClientWebSocketSession? = null
        try {
            val url = URLBuilder(
                endpointFor(
                    profile,
                    "api/v1/namespaces/${options.namespace}/pods/${options.podName}/portforward",
                ),
            ).apply {
                protocol = URLProtocol.WSS
                parameters.append("ports", options.remotePort.toString())
            }.buildString()

            remoteSocket = try {
                client.webSocketSession(urlString = url) {
                    headers.append(HttpHeaders.Authorization, "Bearer $bearerToken")
                    // Kubernetes chooses the newest port-forward channel protocol it supports.
                    headers.append(HttpHeaders.SecWebSocketProtocol, OFFERED_SUBPROTOCOLS.joinToString(", "))
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                throw handshakeError(error)
            }

            val negotiated = remoteSocket.call.response.headers[HttpHeaders.SecWebSocketProtocol]
            if (negotiated == null || negotiated !in SUPPORTED_SUBPROTOCOLS) {
                throw KubernetesPortForwardException(
                    statusCode = null,
                    possibleUnsupportedTransport = true,
                    message = "The API server did not negotiate a supported Kubernetes port-forward WebSocket protocol. " +
                        "Check WebSocket proxy support; this client does not implement SPDY fallback.",
                )
            }

            awaitPortAnnouncements(remoteSocket)
            mutableStatus.update { it.copy(lastError = null) }
            relay(localSocket, remoteSocket)
        } finally {
            withContext(NonCancellable) {
                try {
                    remoteSocket?.close(CloseReason(CloseReason.Codes.NORMAL, "Local port-forward connection closed"))
                } catch (_: Throwable) {
                    // Closing a dropped connection is best-effort.
                } finally {
                    client.close()
                    runCatching { localSocket.close() }
                }
            }
        }
    }

    private suspend fun awaitPortAnnouncements(socket: DefaultClientWebSocketSession) {
        val announced = mutableSetOf<Int>()
        withTimeoutOrNull(PORT_ANNOUNCEMENT_TIMEOUT_MILLIS) {
            while (announced.size < 2) {
                val frame = socket.incoming.receiveCatching().getOrNull()
                    ?: throw KubernetesPortForwardException(null, false, "Kubernetes closed the port-forward stream before it was ready.")
                when (frame) {
                    is Frame.Binary -> {
                        val bytes = frame.data
                        if (bytes.isEmpty()) continue
                        val channel = bytes[0].toInt() and 0xff
                        val payload = bytes.copyOfRange(1, bytes.size)
                        if (channel !in 0..1) {
                            throw KubernetesPortForwardException(null, true, "Kubernetes sent an unsupported port-forward channel ($channel).")
                        }
                        if (channel !in announced) {
                            if (payload.size != 2) {
                                throw KubernetesPortForwardException(null, true, "Kubernetes sent an invalid port-forward announcement.")
                            }
                            val announcedPort = (payload[0].toInt() and 0xff) or ((payload[1].toInt() and 0xff) shl 8)
                            if (announcedPort != options.remotePort) {
                                throw KubernetesPortForwardException(null, true, "Kubernetes announced port $announcedPort instead of ${options.remotePort}.")
                            }
                            announced += channel
                        } else if (channel == ERROR_CHANNEL && payload.isNotEmpty()) {
                            throw KubernetesPortForwardException(null, false, "Kubernetes could not forward port ${options.remotePort}: ${decodeError(payload)}")
                        } else if (channel == DATA_CHANNEL && payload.isNotEmpty()) {
                            throw KubernetesPortForwardException(null, true, "Kubernetes sent port data before the local TCP connection was attached.")
                        }
                    }
                    is Frame.Text -> throw KubernetesPortForwardException(
                        null,
                        true,
                        "Kubernetes sent an unexpected text frame during port-forward setup: ${frame.readText().take(MAX_ERROR_CHARS)}",
                    )
                    is Frame.Close -> throw KubernetesPortForwardException(null, false, "Kubernetes closed the port-forward stream before it was ready.")
                    else -> Unit
                }
            }
        } ?: throw KubernetesPortForwardException(
            null,
            false,
            "Timed out waiting for Kubernetes to establish the port-forward stream.",
        )
    }

    private suspend fun relay(localSocket: Socket, remoteSocket: DefaultClientWebSocketSession) = coroutineScope {
        val remoteToLocal = launch {
            try {
                pumpRemoteToLocal(remoteSocket, localSocket)
            } finally {
                // A remote close must release the blocked local read pump too.
                runCatching { localSocket.close() }
            }
        }
        val localToRemote = launch {
            try {
                pumpLocalToRemote(localSocket, remoteSocket)
            } catch (error: Throwable) {
                if (remoteToLocal.isActive) throw error
            }
        }

        localToRemote.join()
        if (remoteToLocal.isActive) {
            val remoteFinished = withTimeoutOrNull(LOCAL_HALF_CLOSE_DRAIN_MILLIS) {
                remoteToLocal.join()
                true
            } ?: false
            if (!remoteFinished) {
                try {
                    remoteSocket.close(CloseReason(CloseReason.Codes.NORMAL, "Local TCP input closed"))
                } finally {
                    remoteToLocal.cancelAndJoin()
                }
            }
        }
    }

    private suspend fun pumpLocalToRemote(localSocket: Socket, remoteSocket: DefaultClientWebSocketSession) {
        val input = localSocket.openReadChannel()
        val buffer = ByteArray(COPY_BUFFER_SIZE)
        while (true) {
            val count = input.readAvailable(buffer, 0, buffer.size)
            if (count < 0) return
            if (count == 0) {
                yield()
                continue
            }
            val frame = ByteArray(count + 1)
            frame[0] = DATA_CHANNEL.toByte()
            buffer.copyInto(frame, destinationOffset = 1, startIndex = 0, endIndex = count)
            remoteSocket.send(Frame.Binary(fin = true, data = frame))
        }
    }

    private suspend fun pumpRemoteToLocal(remoteSocket: DefaultClientWebSocketSession, localSocket: Socket) {
        val output = localSocket.openWriteChannel(autoFlush = true)
        while (true) {
            val frame = remoteSocket.incoming.receiveCatching().getOrNull() ?: return
            when (frame) {
                is Frame.Binary -> {
                    val bytes = frame.data
                    if (bytes.isEmpty()) continue
                    val channel = bytes[0].toInt() and 0xff
                    val payload = bytes.copyOfRange(1, bytes.size)
                    when (channel) {
                        DATA_CHANNEL -> if (payload.isNotEmpty()) output.writeFully(payload)
                        ERROR_CHANNEL -> if (payload.isNotEmpty()) {
                            throw KubernetesPortForwardException(
                                null,
                                false,
                                "Kubernetes could not forward port ${options.remotePort}: ${decodeError(payload)}",
                            )
                        }
                        else -> throw KubernetesPortForwardException(null, true, "Kubernetes sent an unsupported port-forward channel ($channel).")
                    }
                }
                is Frame.Text -> throw KubernetesPortForwardException(
                    null,
                    true,
                    "Kubernetes sent an unexpected text frame: ${frame.readText().take(MAX_ERROR_CHARS)}",
                )
                is Frame.Close -> return
                else -> Unit
            }
        }
    }

    private fun reportError(message: String) {
        mutableStatus.update { it.copy(lastError = message.take(MAX_ERROR_CHARS)) }
    }

    private fun safeMessage(error: Throwable): String {
        val raw = buildString {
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
        }.ifBlank { "The Kubernetes port-forward connection failed." }
        return raw
            .replace(bearerToken, "[redacted]")
            .replace(Regex("Bearer\\s+\\S+", RegexOption.IGNORE_CASE), "Bearer [redacted]")
            .replace(Regex("wss?://\\S+", RegexOption.IGNORE_CASE), "[WebSocket URL]")
            .take(MAX_ERROR_CHARS)
    }

    private fun handshakeError(error: Throwable): KubernetesPortForwardException {
        val message = safeMessage(error)
        val statusCode = Regex("(?:HTTP(?:/1\\.1)?\\s+|status(?:\\s+code)?[\\s:=]+|(?:was|got|received|returned)\\s+['\"]?)([1-5][0-9]{2})", RegexOption.IGNORE_CASE)
            .findAll(message)
            .mapNotNull { it.groupValues[1].toIntOrNull() }
            .lastOrNull { it != 101 }
        val summary = when (statusCode) {
            401 -> "Kubernetes rejected the bearer token (401 Unauthorized)."
            403 -> "Kubernetes RBAC denied pods/portforward (403 Forbidden). Grant the required create permission on the pod subresource."
            404 -> "The Kubernetes pod or port-forward endpoint was not found (404). Verify the namespace, pod, and API server version."
            400, 405, 426, 501 -> "The API server or a proxy rejected the port-forward WebSocket upgrade ($statusCode)."
            else -> "Could not open the Kubernetes port-forward WebSocket${statusCode?.let { " (HTTP $it)" } ?: "."} Check the network, bearer token, API server, and WebSocket proxy."
        }
        return KubernetesPortForwardException(
            statusCode = statusCode,
            possibleUnsupportedTransport = statusCode != null && statusCode in setOf(400, 405, 426, 501),
            message = summary,
        )
    }

    private fun decodeError(payload: ByteArray): String =
        payload.decodeToString().replace(bearerToken, "[redacted]").trim().take(MAX_ERROR_CHARS)

    companion object {
        private const val LOOPBACK_HOST = "127.0.0.1"
        private const val DATA_CHANNEL = 0
        private const val ERROR_CHANNEL = 1
        private const val COPY_BUFFER_SIZE = 16 * 1024
        private const val MAX_ACTIVE_CONNECTIONS = 16
        private const val MAX_ERROR_CHARS = 500
        private const val MAX_CAUSE_DEPTH = 5
        private const val PORT_ANNOUNCEMENT_TIMEOUT_MILLIS = 15_000L
        private const val LOCAL_HALF_CLOSE_DRAIN_MILLIS = 30_000L
    }
}

/** Opens a loopback listener that forwards each local TCP connection to one pod port. */
class KubernetesPortForwardService {
    suspend fun open(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
        options: KubernetesPortForwardOptions,
    ): KubernetesPortForwardSession {
        require(profile.product == ProductId.KUBERNETES) { "This is not a Kubernetes connection" }
        require(!profile.isDemo) { "Interactive Kubernetes port forwarding is disabled in demo mode" }
        val token = credentials.apiToken.trim()
        require(token.isNotBlank()) { "A Kubernetes bearer token is required" }
        require(token.none { it <= '\u001f' || it == '\u007f' }) {
            "The Kubernetes bearer token contains invalid control characters"
        }
        require(isDnsLabel(options.namespace)) { "Invalid Kubernetes namespace" }
        require(isDnsSubdomain(options.podName)) { "Invalid Kubernetes pod name" }
        require(options.remotePort in 1..65_535) { "Remote port must be between 1 and 65535" }
        require(options.localPort in 0..65_535) { "Local port must be between 0 and 65535" }

        val selectorManager = SelectorManager(Dispatchers.IO)
        val listener = try {
            aSocket(selectorManager).tcp().bind(LOOPBACK_HOST, options.localPort)
        } catch (cancelled: CancellationException) {
            selectorManager.close()
            throw cancelled
        } catch (error: Throwable) {
            selectorManager.close()
            throw KubernetesPortForwardException(null, false, "Could not bind a local loopback port: ${error.message ?: "address unavailable"}")
        }
        val localPort = (listener.localAddress as? InetSocketAddress)?.port
        if (localPort == null) {
            listener.close()
            selectorManager.close()
            throw KubernetesPortForwardException(null, true, "The platform did not report the bound local TCP port.")
        }
        return KubernetesPortForwardSession(
            listener = listener,
            selectorManager = selectorManager,
            profile = profile,
            bearerToken = token,
            options = options,
            localPort = localPort,
        )
    }

    private fun isDnsLabel(value: String): Boolean {
        if (value.length !in 1..63 || !isLowerAlphaNumeric(value.first()) || !isLowerAlphaNumeric(value.last())) return false
        return value.all { isLowerAlphaNumeric(it) || it == '-' }
    }

    private fun isDnsSubdomain(value: String): Boolean =
        value.length in 1..253 && value.split('.').all(::isDnsLabel)

    private fun isLowerAlphaNumeric(char: Char): Boolean = char in 'a'..'z' || char in '0'..'9'

    private companion object {
        const val LOOPBACK_HOST = "127.0.0.1"
    }
}

class KubernetesPortForwardException(
    val statusCode: Int?,
    val possibleUnsupportedTransport: Boolean,
    message: String,
) : Exception(message)

private val OFFERED_SUBPROTOCOLS = listOf(
    "v5.channel.k8s.io",
    "v4.channel.k8s.io",
    "v3.channel.k8s.io",
    "v2.channel.k8s.io",
    "channel.k8s.io",
)
private val SUPPORTED_SUBPROTOCOLS = OFFERED_SUBPROTOCOLS.drop(1).toSet()
