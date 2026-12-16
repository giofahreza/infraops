package dev.infraops.shared.integration

import dev.infraops.shared.model.ConnectionProfile
import dev.infraops.shared.model.CredentialPayload
import dev.infraops.shared.model.ProductId
import dev.infraops.shared.network.JsonApiClient
import dev.infraops.shared.network.endpointFor
import dev.infraops.shared.network.parseEndpoint
import dev.infraops.shared.platform.createPlatformHttpClient
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import io.ktor.http.headers
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.send
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/** An immutable ARGB framebuffer snapshot delivered by [ProxmoxVncSession.receive]. */
data class ProxmoxVncFramebuffer(
    val width: Int,
    val height: Int,
    /** Row-major pixels in 0xAARRGGBB format. */
    val pixels: IntArray,
    val desktopName: String,
)

sealed interface ProxmoxVncEvent {
    data class Framebuffer(val value: ProxmoxVncFramebuffer) : ProxmoxVncEvent
    data object Bell : ProxmoxVncEvent
    data class Clipboard(val text: String) : ProxmoxVncEvent
    data class PointerPosition(val x: Int, val y: Int) : ProxmoxVncEvent
    data class Disconnected(val reason: String) : ProxmoxVncEvent
}

/**
 * Creates a short-lived QEMU VNC ticket and opens an authenticated Proxmox
 * WebSocket. Proxmox and Cloudflare Access authentication headers are sent only to the
 * configured host. Each call obtains a fresh ticket, which is required for
 * reconnecting after the session closes.
 */
class ProxmoxVncService {
    suspend fun open(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
        featureId: String,
    ): ProxmoxVncSession {
        require(profile.product == ProductId.PROXMOX) { "This is not a Proxmox connection" }
        require(!profile.isDemo) { "Interactive VM consoles are disabled in demo mode" }

        val target = parseQemuConsoleTarget(featureId)
        val node = encodePathSegment(target.node)
        val authentication = authenticateProxmox(profile, credentials)
        val endpoint = parseEndpoint(profile.endpoint)
        val client = createPlatformHttpClient(
            allowedHost = endpoint.host,
            allowSelfSignedCertificate = profile.allowSelfSignedCertificate,
        )
        val api = JsonApiClient(
            profile = profile,
            allowedHost = endpoint.host,
            httpClient = client,
            basePath = "api2/json",
            defaultHeaders = authentication.headers,
            secretValues = authentication.secretValues,
            csrfPreventionToken = authentication.csrfPreventionToken,
        )
        var issuedTicket = ""
        var consolePassword = ""
        try {
            val status = unwrapData(api.get<JsonElement>("nodes/$node/qemu/${target.vmid}/status/current")).asObject()
            val state = status.string("status") ?: status.string("qmpstatus")
            require(state == "running" || state == "paused") {
                "The VM console is available only while a non-template VM is running or paused"
            }
            val config = unwrapData(api.get<JsonElement>("nodes/$node/qemu/${target.vmid}/config")).asObject()
            require(!config.booleanLike("template")) { "VM templates do not have a remote console" }

            val response = client.request(endpointFor(profile, "api2/json/nodes/$node/qemu/${target.vmid}/vncproxy")) {
                method = HttpMethod.Post
                contentType(ContentType.Application.FormUrlEncoded)
                this.headers.append("Accept", "application/json")
                authentication.headers.forEach { (name, value) -> this.headers.append(name, value) }
                authentication.csrfPreventionToken?.let {
                    this.headers.append("CSRFPreventionToken", it)
                }
                setBody("websocket=1&generate-password=1")
            }
            if (response.status.value !in 200..299) {
                throw IllegalStateException("Proxmox vncproxy failed with HTTP ${response.status.value}")
            }
            val responseData = unwrapData(Json.parseToJsonElement(response.bodyAsText())).asObject()
            issuedTicket = responseData.string("ticket")?.takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("Proxmox did not return a console ticket")
            consolePassword = responseData.string("password")?.takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("Proxmox did not return a console password. Check VM.Console permission.")
            val port = responseData.string("port")?.toIntOrNull()?.takeIf { it in 1..65535 }
                ?: throw IllegalStateException("Proxmox returned an invalid console port")

            val ticket = VncTicket(issuedTicket, consolePassword, port)
            val url = buildVncWebSocketUrl(profile, target, ticket)
            val socket = client.webSocketSession(urlString = url) {
                authentication.headers.forEach { (name, value) -> this.headers.append(name, value) }
            }
            val session = ProxmoxVncSession(client, socket, ticket.password)
            try {
                session.start()
                return session
            } catch (error: Throwable) {
                session.close()
                throw error
            }
        } catch (error: CancellationException) {
            client.close()
            throw error
        } catch (error: Throwable) {
            client.close()
            val encodedTicket = issuedTicket.takeIf { it.isNotBlank() }?.let(::encodeQueryComponent).orEmpty()
            throw IllegalStateException(
                redactVncError(error.message, listOf(
                    *authentication.secretValues.toTypedArray(), issuedTicket, encodedTicket, consolePassword,
                )) ?: "Could not open the Proxmox console WebSocket. Check VM.Console permission, Access, and TLS trust.",
            )
        }
    }
}

/**
 * A small common Kotlin RFB 3.x client for the operations needed by a VM
 * console: VNC ticket authentication, raw/copy rectangles, resize requests,
 * keyboard and pointer input, clipboard text, and framebuffer updates.
 */
class ProxmoxVncSession internal constructor(
    private val httpClient: io.ktor.client.HttpClient,
    private val socket: DefaultClientWebSocketSession,
    password: String,
) {
    private val reader = RfbWebSocketReader(socket)
    private var closed = false
    private var width = 0
    private var height = 0
    private var desktopName = ""
    private var pixels = IntArray(0)
    private var authenticatedPassword = password
    private var supportsRemoteResize = false
    private var pendingRemoteSize: Pair<Int, Int>? = null

    val framebufferWidth: Int get() = width
    val framebufferHeight: Int get() = height
    val remoteDesktopName: String get() = desktopName

    internal suspend fun start() {
        val protocol = reader.readExact(12).decodeToString()
        require(protocol.startsWith("RFB ") && protocol.endsWith("\n")) { "Proxmox returned an invalid RFB protocol version" }
        val serverMinor = protocol.substring(8, 11).toIntOrNull()
            ?: throw IllegalStateException("Proxmox returned an invalid RFB protocol version")
        val clientMinor = when {
            serverMinor >= 8 -> 8
            serverMinor >= 7 -> 7
            else -> 3
        }
        sendText("RFB 003.${clientMinor.toString().padStart(3, '0')}\n")

        val securityType = if (clientMinor < 7) {
            val selected = reader.readU32().toInt()
            require(selected == 1 || selected == 2) { "Proxmox selected an unsupported RFB security type" }
            selected
        } else {
            val count = reader.readU8()
            if (count == 0) {
                val length = reader.readU32().checkedLength(MAX_REASON_BYTES)
                val reason = reader.readExact(length).decodeToString()
                throw IllegalStateException(reason.ifBlank { "Proxmox rejected the RFB connection" })
            }
            val offered = reader.readExact(count).map { it.toInt() and 0xff }
            when {
                2 in offered -> 2
                1 in offered -> 1
                else -> throw IllegalStateException("Proxmox offered no supported RFB authentication method")
            }.also { sendBytes(byteArrayOf(it.toByte())) }
        }

        if (securityType == 2) {
            val challenge = reader.readExact(16)
            sendBytes(VncDes.response(challenge, authenticatedPassword))
        }
        authenticatedPassword = ""

        if (securityType != 1 || clientMinor >= 8) {
            val result = reader.readU32()
            if (result != 0L) {
                val reason = if (clientMinor >= 8) {
                    val length = reader.readU32().checkedLength(MAX_REASON_BYTES)
                    reader.readExact(length).decodeToString()
                } else ""
                throw IllegalStateException(reason.ifBlank { "Proxmox rejected RFB authentication" })
            }
        }

        sendBytes(byteArrayOf(1)) // ClientInit: share the VM display.
        width = reader.readU16()
        height = reader.readU16()
        validateFramebufferSize(width, height)
        reader.readExact(16) // ServerInit pixel format; we request a known format below.
        val nameLength = reader.readU32().checkedLength(MAX_DESKTOP_NAME_BYTES)
        desktopName = reader.readExact(nameLength).decodeToString()
        pixels = IntArray(width * height)

        sendBytes(setPixelFormatMessage())
        sendBytes(setEncodingsMessage())
        requestFramebufferUpdate(incremental = false)
    }

    /** Waits for the next framebuffer, clipboard, bell, or disconnect event. */
    suspend fun receive(): ProxmoxVncEvent {
        check(!closed) { "The VM console session is closed" }
        try {
            while (!closed) {
                when (val type = reader.readU8()) {
                    SERVER_FRAMEBUFFER_UPDATE -> {
                        reader.readU8() // Padding.
                        val count = reader.readU16()
                        var pointerPosition: Pair<Int, Int>? = null
                        var lastRect = false
                        for (rectIndex in 0 until count) {
                            val x = reader.readU16()
                            val y = reader.readU16()
                            val rectWidth = reader.readU16()
                            val rectHeight = reader.readU16()
                            val encoding = reader.readU32().toInt()
                            when (encoding) {
                                ENCODING_RAW -> readRawRectangle(x, y, rectWidth, rectHeight)
                                ENCODING_COPY_RECT -> readCopyRectangle(x, y, rectWidth, rectHeight)
                                ENCODING_DESKTOP_SIZE -> resizeFramebuffer(rectWidth, rectHeight)
                                ENCODING_EXTENDED_DESKTOP_SIZE -> readExtendedDesktopSize(rectWidth, rectHeight)
                                ENCODING_POINTER_POS -> pointerPosition = x to y
                                ENCODING_CURSOR -> skipCursor(rectWidth, rectHeight)
                                ENCODING_LAST_RECT -> lastRect = true
                                else -> throw IllegalStateException("The RFB server sent an unsupported encoding: $encoding")
                            }
                            if (lastRect) break
                        }
                        requestFramebufferUpdate(incremental = true)
                        pointerPosition?.let { return ProxmoxVncEvent.PointerPosition(it.first, it.second) }
                        if (count == 0) return ProxmoxVncEvent.Framebuffer(framebufferSnapshot())
                        return framebufferEvent()
                    }
                    SERVER_COLOR_MAP -> {
                        reader.readExact(1) // Padding.
                        reader.readU16() // First color.
                        val count = reader.readU16()
                        reader.skip(count * 6)
                    }
                    SERVER_BELL -> return ProxmoxVncEvent.Bell
                    SERVER_CUT_TEXT -> {
                        reader.readExact(3)
                        val length = reader.readU32().checkedLength(MAX_CLIPBOARD_BYTES)
                        return ProxmoxVncEvent.Clipboard(reader.readExact(length).decodeToString())
                    }
                    else -> throw IllegalStateException("The RFB server sent an unsupported message: $type")
                }
            }
        } catch (error: RfbDisconnectedException) {
            closed = true
            authenticatedPassword = ""
            httpClient.close()
            return ProxmoxVncEvent.Disconnected(error.message ?: "The VM console connection closed")
        }
        return ProxmoxVncEvent.Disconnected("The VM console session is closed")
    }

    /** Sends an incremental or full update request for a framebuffer region. */
    suspend fun requestFramebufferUpdate(
        incremental: Boolean = true,
        x: Int = 0,
        y: Int = 0,
        requestWidth: Int = width,
        requestHeight: Int = height,
    ) {
        checkOpen()
        require(x in 0..65535 && y in 0..65535) { "Framebuffer coordinates are out of range" }
        require(requestWidth in 1..65535 && requestHeight in 1..65535) { "Framebuffer dimensions are out of range" }
        val message = ByteArray(10)
        message[0] = CLIENT_FRAMEBUFFER_UPDATE_REQUEST.toByte()
        message[1] = if (incremental) 1 else 0
        message.putU16(2, x)
        message.putU16(4, y)
        message.putU16(6, requestWidth)
        message.putU16(8, requestHeight)
        sendBytes(message)
    }

    /** Sends one RFB key press or release using the supplied X11 keysym. */
    suspend fun sendKey(keySym: Int, down: Boolean) {
        checkOpen()
        val message = ByteArray(8)
        message[0] = CLIENT_KEY_EVENT.toByte()
        message[1] = if (down) 1 else 0
        message.putU32(4, keySym.toLong() and 0xffffffffL)
        sendBytes(message)
    }

    /** Sends the VM console's standard Ctrl+Alt+Delete key sequence. */
    suspend fun sendCtrlAltDelete() {
        sendKey(KEYSYM_CONTROL_LEFT, true)
        try {
            sendKey(KEYSYM_ALT_LEFT, true)
            try {
                sendKey(KEYSYM_DELETE, true)
                sendKey(KEYSYM_DELETE, false)
            } finally {
                sendKey(KEYSYM_ALT_LEFT, false)
            }
        } finally {
            sendKey(KEYSYM_CONTROL_LEFT, false)
        }
    }

    /**
     * Sends an RFB pointer event. Button-mask bits follow the protocol: left,
     * middle, right, wheel-up, and wheel-down occupy bits 0 through 4.
     */
    suspend fun sendPointer(buttonMask: Int, x: Int, y: Int) {
        checkOpen()
        require(buttonMask in 0..255) { "Pointer button mask is out of range" }
        require(x in 0..65535 && y in 0..65535) { "Pointer coordinates are out of range" }
        val message = ByteArray(6)
        message[0] = CLIENT_POINTER_EVENT.toByte()
        message[1] = buttonMask.toByte()
        message.putU16(2, x)
        message.putU16(4, y)
        sendBytes(message)
    }

    /** Sends clipboard text to the VM using the RFB ClientCutText message. */
    suspend fun sendClipboard(text: String) {
        checkOpen()
        val data = text.encodeToByteArray()
        require(data.size <= MAX_CLIPBOARD_BYTES) { "Clipboard text is too large" }
        val message = ByteArray(8 + data.size)
        message[0] = CLIENT_CUT_TEXT.toByte()
        message.putU32(4, data.size.toLong())
        data.copyInto(message, destinationOffset = 8)
        sendBytes(message)
    }

    /**
     * Requests a guest display size through the RFB ExtendedDesktopSize
     * message, then asks for a full framebuffer refresh. Some guest display
     * drivers ignore this request; the caller should keep fit-to-screen as a
     * local view option as well.
     */
    suspend fun resize(newWidth: Int, newHeight: Int) {
        checkOpen()
        validateFramebufferSize(newWidth, newHeight)
        if (!supportsRemoteResize) {
            pendingRemoteSize = newWidth to newHeight
            return
        }
        sendDesktopSize(newWidth, newHeight)
        requestFramebufferUpdate(incremental = false, requestWidth = newWidth, requestHeight = newHeight)
    }

    private suspend fun sendDesktopSize(newWidth: Int, newHeight: Int) {
        val message = ByteArray(20)
        message[0] = CLIENT_SET_DESKTOP_SIZE.toByte()
        message.putU16(2, newWidth)
        message.putU16(4, newHeight)
        message[6] = 1 // One screen.
        message.putU32(8, 0L) // Screen id.
        message.putU16(12, 0)
        message.putU16(14, 0)
        message.putU16(16, newWidth)
        message.putU16(18, newHeight)
        sendBytes(message)
    }

    suspend fun close() {
        if (closed) return
        closed = true
        authenticatedPassword = ""
        pixels = IntArray(0)
        width = 0
        height = 0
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

    private suspend fun readRawRectangle(x: Int, y: Int, rectWidth: Int, rectHeight: Int) {
        validateRectangle(x, y, rectWidth, rectHeight)
        val byteCount = rectWidth.toLong() * rectHeight * BYTES_PER_PIXEL
        require(byteCount <= MAX_WEBSOCKET_MESSAGE_BYTES) { "The RFB rectangle is too large" }
        val data = reader.readExact(byteCount.toInt())
        var offset = 0
        for (row in 0 until rectHeight) {
            val destinationY = y + row
            for (column in 0 until rectWidth) {
                val blue = data[offset].toInt() and 0xff
                val green = data[offset + 1].toInt() and 0xff
                val red = data[offset + 2].toInt() and 0xff
                offset += BYTES_PER_PIXEL
                val destinationX = x + column
                if (destinationX < width && destinationY < height) {
                    pixels[destinationY * width + destinationX] = 0xff000000.toInt() or (red shl 16) or (green shl 8) or blue
                }
            }
        }
    }

    private suspend fun readCopyRectangle(x: Int, y: Int, rectWidth: Int, rectHeight: Int) {
        validateRectangle(x, y, rectWidth, rectHeight)
        val sourceX = reader.readU16()
        val sourceY = reader.readU16()
        val copyWidth = minOf(rectWidth, width - x, width - sourceX)
        val copyHeight = minOf(rectHeight, height - y, height - sourceY)
        if (copyWidth <= 0 || copyHeight <= 0) return
        val copy = IntArray(copyWidth * copyHeight)
        for (row in 0 until copyHeight) {
            pixels.copyInto(copy, row * copyWidth, (sourceY + row) * width + sourceX, (sourceY + row) * width + sourceX + copyWidth)
        }
        for (row in 0 until copyHeight) {
            copy.copyInto(pixels, (y + row) * width + x, row * copyWidth, (row + 1) * copyWidth)
        }
    }

    private suspend fun readExtendedDesktopSize(rectWidth: Int, rectHeight: Int) {
        resizeFramebuffer(rectWidth, rectHeight)
        val screens = reader.readU8()
        reader.skip(3)
        reader.skip(screens * 16)
        supportsRemoteResize = true
        pendingRemoteSize?.let { (requestedWidth, requestedHeight) ->
            pendingRemoteSize = null
            sendDesktopSize(requestedWidth, requestedHeight)
            requestFramebufferUpdate(incremental = false, requestWidth = requestedWidth, requestHeight = requestedHeight)
        }
    }

    private suspend fun skipCursor(cursorWidth: Int, cursorHeight: Int) {
        val pixelBytes = cursorWidth.toLong() * cursorHeight * BYTES_PER_PIXEL
        val maskBytes = ((cursorWidth + 7) / 8).toLong() * cursorHeight
        val total = pixelBytes + maskBytes
        require(total <= MAX_WEBSOCKET_MESSAGE_BYTES) { "The RFB cursor image is too large" }
        reader.skip(total.toInt())
    }

    private fun resizeFramebuffer(newWidth: Int, newHeight: Int) {
        validateFramebufferSize(newWidth, newHeight)
        if (newWidth == width && newHeight == height) return
        width = newWidth
        height = newHeight
        pixels = IntArray(width * height)
    }

    private fun validateRectangle(x: Int, y: Int, rectWidth: Int, rectHeight: Int) {
        require(rectWidth >= 0 && rectHeight >= 0) { "The RFB rectangle has invalid dimensions" }
        require(x <= width && y <= height) { "The RFB rectangle starts outside the framebuffer" }
        require(rectWidth.toLong() * rectHeight <= MAX_FRAMEBUFFER_PIXELS) { "The RFB rectangle is too large" }
    }

    private fun framebufferEvent() = ProxmoxVncEvent.Framebuffer(framebufferSnapshot())

    private fun framebufferSnapshot() = ProxmoxVncFramebuffer(width, height, pixels.copyOf(), desktopName)

    private suspend fun sendText(text: String) = sendBytes(text.encodeToByteArray())

    private suspend fun sendBytes(data: ByteArray) {
        checkOpen()
        socket.send(Frame.Binary(true, data))
    }

    private fun checkOpen() {
        check(!closed) { "The VM console session is closed" }
    }

    private fun setPixelFormatMessage(): ByteArray = byteArrayOf(
        CLIENT_SET_PIXEL_FORMAT.toByte(), 0, 0, 0,
        32, 24, 0, 1,
        0, 255.toByte(), 0, 255.toByte(), 0, 255.toByte(),
        16, 8, 0, 0, 0, 0,
    )

    private fun setEncodingsMessage(): ByteArray {
        val encodings = intArrayOf(
            ENCODING_RAW,
            ENCODING_COPY_RECT,
            ENCODING_DESKTOP_SIZE,
            ENCODING_EXTENDED_DESKTOP_SIZE,
            ENCODING_CURSOR,
            ENCODING_POINTER_POS,
            ENCODING_LAST_RECT,
        )
        val message = ByteArray(4 + encodings.size * 4)
        message[0] = CLIENT_SET_ENCODINGS.toByte()
        message.putU16(2, encodings.size)
        encodings.forEachIndexed { index, value -> message.putU32(4 + index * 4, value.toLong() and 0xffffffffL) }
        return message
    }

    companion object {
        private const val BYTES_PER_PIXEL = 4
        private const val MAX_FRAMEBUFFER_PIXELS = 16_000_000L
        private const val MAX_WEBSOCKET_MESSAGE_BYTES = 64 * 1024 * 1024L
        private const val MAX_REASON_BYTES = 4096
        private const val MAX_DESKTOP_NAME_BYTES = 4096
        private const val MAX_CLIPBOARD_BYTES = 1024 * 1024

        private const val SERVER_FRAMEBUFFER_UPDATE = 0
        private const val SERVER_COLOR_MAP = 1
        private const val SERVER_BELL = 2
        private const val SERVER_CUT_TEXT = 3
        private const val CLIENT_SET_PIXEL_FORMAT = 0
        private const val CLIENT_SET_ENCODINGS = 2
        private const val CLIENT_FRAMEBUFFER_UPDATE_REQUEST = 3
        private const val CLIENT_KEY_EVENT = 4
        private const val CLIENT_POINTER_EVENT = 5
        private const val CLIENT_CUT_TEXT = 6
        private const val CLIENT_SET_DESKTOP_SIZE = 251

        private const val ENCODING_RAW = 0
        private const val ENCODING_COPY_RECT = 1
        private const val ENCODING_DESKTOP_SIZE = -223
        private const val ENCODING_POINTER_POS = -232
        private const val ENCODING_LAST_RECT = -224
        private const val ENCODING_CURSOR = -239
        private const val ENCODING_EXTENDED_DESKTOP_SIZE = -308
        private const val KEYSYM_CONTROL_LEFT = 0xffe3
        private const val KEYSYM_ALT_LEFT = 0xffe9
        private const val KEYSYM_DELETE = 0xffff

        private fun validateFramebufferSize(width: Int, height: Int) {
            require(width in 1..65535 && height in 1..65535) { "The RFB framebuffer dimensions are invalid" }
            require(width.toLong() * height <= MAX_FRAMEBUFFER_PIXELS) { "The RFB framebuffer exceeds the 16 megapixel safety limit" }
        }
    }
}

private class RfbWebSocketReader(private val socket: DefaultClientWebSocketSession) {
    private var current = ByteArray(0)
    private var offset = 0

    suspend fun readU8(): Int = readExact(1)[0].toInt() and 0xff

    suspend fun readU16(): Int {
        val bytes = readExact(2)
        return ((bytes[0].toInt() and 0xff) shl 8) or (bytes[1].toInt() and 0xff)
    }

    suspend fun readU32(): Long {
        val bytes = readExact(4)
        return ((bytes[0].toLong() and 0xff) shl 24) or
            ((bytes[1].toLong() and 0xff) shl 16) or
            ((bytes[2].toLong() and 0xff) shl 8) or
            (bytes[3].toLong() and 0xff)
    }

    suspend fun readExact(length: Int): ByteArray {
        require(length >= 0) { "The RFB message length is invalid" }
        val output = ByteArray(length)
        var copied = 0
        while (copied < length) {
            if (offset >= current.size) {
                current = readBinaryMessage()
                offset = 0
            }
            val count = minOf(length - copied, current.size - offset)
            current.copyInto(output, copied, offset, offset + count)
            copied += count
            offset += count
        }
        return output
    }

    suspend fun skip(length: Int) {
        require(length >= 0) { "The RFB message length is invalid" }
        var remaining = length
        while (remaining > 0) {
            val part = minOf(remaining, 4096)
            readExact(part)
            remaining -= part
        }
    }

    private suspend fun readBinaryMessage(): ByteArray {
        while (true) {
            val frame = socket.incoming.receiveCatching().getOrNull()
                ?: throw RfbDisconnectedException("The Proxmox console WebSocket closed")
            val bytes = when (frame) {
                is Frame.Binary -> frame.data
                is Frame.Close -> throw RfbDisconnectedException("The Proxmox console WebSocket closed")
                else -> throw IllegalStateException("The Proxmox console sent a non-binary RFB frame")
            }
            require(frame.fin) { "The WebSocket engine returned a fragmented RFB frame" }
            require(bytes.size <= 64 * 1024 * 1024) { "The Proxmox console sent an oversized WebSocket frame" }
            if (bytes.isNotEmpty()) return bytes
        }
    }
}

private class RfbDisconnectedException(message: String) : Exception(message)

private object VncDes {
    private val initialPermutation = intArrayOf(58, 50, 42, 34, 26, 18, 10, 2, 60, 52, 44, 36, 28, 20, 12, 4, 62, 54, 46, 38, 30, 22, 14, 6, 64, 56, 48, 40, 32, 24, 16, 8, 57, 49, 41, 33, 25, 17, 9, 1, 59, 51, 43, 35, 27, 19, 11, 3, 61, 53, 45, 37, 29, 21, 13, 5, 63, 55, 47, 39, 31, 23, 15, 7)
    private val finalPermutation = intArrayOf(40, 8, 48, 16, 56, 24, 64, 32, 39, 7, 47, 15, 55, 23, 63, 31, 38, 6, 46, 14, 54, 22, 62, 30, 37, 5, 45, 13, 53, 21, 61, 29, 36, 4, 44, 12, 52, 20, 60, 28, 35, 3, 43, 11, 51, 19, 59, 27, 34, 2, 42, 10, 50, 18, 58, 26, 33, 1, 41, 9, 49, 17, 57, 25)
    private val expansion = intArrayOf(32, 1, 2, 3, 4, 5, 4, 5, 6, 7, 8, 9, 8, 9, 10, 11, 12, 13, 12, 13, 14, 15, 16, 17, 16, 17, 18, 19, 20, 21, 20, 21, 22, 23, 24, 25, 24, 25, 26, 27, 28, 29, 28, 29, 30, 31, 32, 1)
    private val permutation = intArrayOf(16, 7, 20, 21, 29, 12, 28, 17, 1, 15, 23, 26, 5, 18, 31, 10, 2, 8, 24, 14, 32, 27, 3, 9, 19, 13, 30, 6, 22, 11, 4, 25)
    private val permutedChoice1 = intArrayOf(57, 49, 41, 33, 25, 17, 9, 1, 58, 50, 42, 34, 26, 18, 10, 2, 59, 51, 43, 35, 27, 19, 11, 3, 60, 52, 44, 36, 63, 55, 47, 39, 31, 23, 15, 7, 62, 54, 46, 38, 30, 22, 14, 6, 61, 53, 45, 37, 29, 21, 13, 5, 28, 20, 12, 4)
    private val permutedChoice2 = intArrayOf(14, 17, 11, 24, 1, 5, 3, 28, 15, 6, 21, 10, 23, 19, 12, 4, 26, 8, 16, 7, 27, 20, 13, 2, 41, 52, 31, 37, 47, 55, 30, 40, 51, 45, 33, 48, 44, 49, 39, 56, 34, 53, 46, 42, 50, 36, 29, 32)
    private val shifts = intArrayOf(1, 1, 2, 2, 2, 2, 2, 2, 1, 2, 2, 2, 2, 2, 2, 1)
    private val boxes = arrayOf(
        intArrayOf(14,4,13,1,2,15,11,8,3,10,6,12,5,9,0,7,0,15,7,4,14,2,13,1,10,6,12,11,9,5,3,8,4,1,14,8,13,6,2,11,15,12,9,7,3,10,5,0,15,12,8,2,4,9,1,7,5,11,3,14,10,0,6,13),
        intArrayOf(15,1,8,14,6,11,3,4,9,7,2,13,12,0,5,10,3,13,4,7,15,2,8,14,12,0,1,10,6,9,11,5,0,14,7,11,10,4,13,1,5,8,12,6,9,3,2,15,13,8,10,1,3,15,4,2,11,6,7,12,0,5,14,9),
        intArrayOf(10,0,9,14,6,3,15,5,1,13,12,7,11,4,2,8,13,7,0,9,3,4,6,10,2,8,5,14,12,11,15,1,13,6,4,9,8,15,3,0,11,1,2,12,5,10,14,7,1,10,13,0,6,9,8,7,4,15,14,3,11,5,2,12),
        intArrayOf(7,13,14,3,0,6,9,10,1,2,8,5,11,12,4,15,13,8,11,5,6,15,0,3,4,7,2,12,1,10,14,9,10,6,9,0,12,11,7,13,15,1,3,14,5,2,8,4,3,15,0,6,10,1,13,8,9,4,5,11,12,7,2,14),
        intArrayOf(2,12,4,1,7,10,11,6,8,5,3,15,13,0,14,9,14,11,2,12,4,7,13,1,5,0,15,10,3,9,8,6,4,2,1,11,10,13,7,8,15,9,12,5,6,3,0,14,11,8,12,7,1,14,2,13,6,15,0,9,10,4,5,3),
        intArrayOf(12,1,10,15,9,2,6,8,0,13,3,4,14,7,5,11,10,15,4,2,7,12,9,5,6,1,13,14,0,11,3,8,9,14,15,5,2,8,12,3,7,0,4,10,1,13,11,6,4,3,2,12,9,5,15,10,11,14,1,7,6,0,8,13),
        intArrayOf(4,11,2,14,15,0,8,13,3,12,9,7,5,10,6,1,13,0,11,7,4,9,1,10,14,3,5,12,2,15,8,6,1,4,11,13,12,3,7,14,10,15,6,8,0,5,9,2,6,11,13,8,1,4,10,7,9,5,0,15,14,2,3,12),
        intArrayOf(13,2,8,4,6,15,11,1,10,9,3,14,5,0,12,7,1,15,13,8,10,3,7,4,12,5,6,11,0,14,9,2,7,11,4,1,9,12,14,2,0,6,10,13,15,3,5,8,2,1,14,7,4,10,8,13,15,12,9,0,3,5,6,11),
    )

    fun response(challenge: ByteArray, password: String): ByteArray {
        require(challenge.size == 16) { "The RFB challenge must contain 16 bytes" }
        val passwordBytes = password.encodeToByteArray()
        val key = ByteArray(8)
        for (index in 0 until minOf(8, passwordBytes.size)) key[index] = reverseBits(passwordBytes[index])
        val subkeys = keySchedule(readLong(key, 0))
        val response = ByteArray(16)
        for (block in 0 until 2) writeLong(encryptBlock(readLong(challenge, block * 8), subkeys), response, block * 8)
        key.fill(0)
        passwordBytes.fill(0)
        return response
    }

    private fun keySchedule(key: Long): LongArray {
        val selected = permute(key, 64, permutedChoice1)
        var left = (selected ushr 28) and 0x0fffffffL
        var right = selected and 0x0fffffffL
        return LongArray(16) { index ->
            left = rotate28(left, shifts[index])
            right = rotate28(right, shifts[index])
            permute((left shl 28) or right, 56, permutedChoice2)
        }
    }

    private fun encryptBlock(block: Long, keys: LongArray): Long {
        val initial = permute(block, 64, initialPermutation)
        var left = ((initial ushr 32) and 0xffffffffL).toInt()
        var right = (initial and 0xffffffffL).toInt()
        for (key in keys) {
            val nextLeft = right
            val nextRight = left xor feistel(right, key)
            left = nextLeft
            right = nextRight
        }
        val swapped = ((right.toLong() and 0xffffffffL) shl 32) or (left.toLong() and 0xffffffffL)
        return permute(swapped, 64, finalPermutation)
    }

    private fun feistel(value: Int, key: Long): Int {
        val expanded = permute(value.toLong() and 0xffffffffL, 32, expansion) xor key
        var substituted = 0
        for (box in 0 until 8) {
            val six = ((expanded ushr (42 - box * 6)) and 0x3f).toInt()
            val row = ((six and 0x20) ushr 4) or (six and 1)
            val column = (six ushr 1) and 0xf
            substituted = (substituted shl 4) or boxes[box][row * 16 + column]
        }
        return permute(substituted.toLong() and 0xffffffffL, 32, permutation).toInt()
    }

    private fun permute(value: Long, inputBits: Int, table: IntArray): Long {
        var output = 0L
        table.forEach { bit -> output = (output shl 1) or ((value ushr (inputBits - bit)) and 1L) }
        return output
    }

    private fun rotate28(value: Long, count: Int): Long = ((value shl count) or (value ushr (28 - count))) and 0x0fffffffL

    private fun reverseBits(value: Byte): Byte {
        var input = value.toInt() and 0xff
        var output = 0
        repeat(8) { output = (output shl 1) or (input and 1); input = input ushr 1 }
        return output.toByte()
    }

    private fun readLong(bytes: ByteArray, offset: Int): Long {
        var result = 0L
        for (index in 0 until 8) result = (result shl 8) or (bytes[offset + index].toLong() and 0xff)
        return result
    }

    private fun writeLong(value: Long, bytes: ByteArray, offset: Int) {
        for (index in 0 until 8) bytes[offset + index] = (value ushr (56 - index * 8)).toByte()
    }
}

private data class ParsedConsoleTarget(val node: String, val vmid: Int)

private data class VncTicket(val value: String, val password: String, val port: Int)

private fun parseQemuConsoleTarget(featureId: String): ParsedConsoleTarget {
    val parts = featureId.split(':', limit = 4)
    require(parts.size == 4 && parts[0] == "console" && parts[1] == "qemu") { "Choose a QEMU virtual machine console" }
    val vmid = parts[3].toIntOrNull()?.takeIf { it >= 100 } ?: throw IllegalArgumentException("The VM ID is invalid")
    require(parts[2].isNotBlank()) { "The Proxmox node name is missing" }
    return ParsedConsoleTarget(parts[2], vmid)
}

private fun buildVncWebSocketUrl(profile: ConnectionProfile, target: ParsedConsoleTarget, ticket: VncTicket): String {
    val endpoint = parseEndpoint(profile.endpoint)
    val host = if (endpoint.host.contains(':')) "[${endpoint.host}]" else endpoint.host
    val port = endpoint.port?.let { ":$it" }.orEmpty()
    val basePath = endpoint.basePath.trimEnd('/')
    return "wss://$host$port$basePath/api2/json/nodes/${encodePathSegment(target.node)}/qemu/${target.vmid}/vncwebsocket" +
        "?port=${ticket.port}&vncticket=${encodeQueryComponent(ticket.value)}"
}

private fun unwrapData(element: JsonElement): JsonElement = (element as? JsonObject)?.get("data") ?: element

private fun redactVncError(message: String?, secrets: List<String>): String? = message?.let { text ->
    secrets.filter { it.isNotBlank() }.fold(text) { safe, secret -> safe.replace(secret, "[redacted]") }
}

private fun JsonElement.asObject(): JsonObject = this as? JsonObject ?: throw IllegalStateException("Proxmox returned an invalid response")

private fun JsonObject.string(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull

private fun JsonObject.booleanLike(key: String): Boolean = string(key) in setOf("1", "true", "yes", "on")

private fun Long.checkedLength(maximum: Int): Int {
    require(this in 0L..maximum.toLong()) { "The RFB message length is invalid" }
    return toInt()
}

private fun ByteArray.putU16(offset: Int, value: Int) {
    this[offset] = (value ushr 8).toByte()
    this[offset + 1] = value.toByte()
}

private fun ByteArray.putU32(offset: Int, value: Long) {
    this[offset] = (value ushr 24).toByte()
    this[offset + 1] = (value ushr 16).toByte()
    this[offset + 2] = (value ushr 8).toByte()
    this[offset + 3] = value.toByte()
}

private fun encodePathSegment(value: String): String = encodeUrlComponent(value)

private fun encodeQueryComponent(value: String): String = encodeUrlComponent(value)

private fun encodeUrlComponent(value: String): String = buildString {
    value.encodeToByteArray().forEach { byte ->
        val unsigned = byte.toInt() and 0xff
        val char = unsigned.toChar()
        if (char in 'a'..'z' || char in 'A'..'Z' || char in '0'..'9' || char in "-._~") append(char)
        else {
            append('%')
            append("0123456789ABCDEF"[unsigned ushr 4])
            append("0123456789ABCDEF"[unsigned and 0x0f])
        }
    }
}
