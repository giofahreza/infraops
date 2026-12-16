package dev.infraops.shared.integration

import dev.infraops.shared.model.ConnectionProfile
import dev.infraops.shared.model.CredentialPayload
import dev.infraops.shared.model.DataValue
import dev.infraops.shared.model.MachineSummary
import dev.infraops.shared.model.ProductId
import dev.infraops.shared.model.ProductSummary
import dev.infraops.shared.model.ResourceCount
import dev.infraops.shared.network.JsonApiClient
import dev.infraops.shared.network.apiResult
import dev.infraops.shared.network.normalizeEndpoint
import dev.infraops.shared.platform.currentEpochMillis
import io.ktor.http.Url
import io.ktor.http.encodeURLParameter
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put

private val hostingJson = Json { ignoreUnknownKeys = true; explicitNulls = false }

private fun text(value: JsonElement?, vararg keys: String): String? {
    val obj = value as? JsonObject
    for (key in keys) {
        val element = obj?.get(key) ?: continue
        val scalar = (element as? JsonPrimitive)?.contentOrNull
        if (!scalar.isNullOrBlank() && scalar != "null") return scalar
    }
    return null
}

private fun number(value: JsonElement?, vararg keys: String): Double? {
    val obj = value as? JsonObject
    for (key in keys) {
        val element = obj?.get(key) ?: continue
        val primitive = element as? JsonPrimitive ?: continue
        primitive.doubleOrNull?.let { return it }
        primitive.contentOrNull?.replace(',', '.')?.toDoubleOrNull()?.let { return it }
    }
    return null
}

private fun flag(value: JsonElement?, vararg keys: String): Boolean? {
    val obj = value as? JsonObject
    for (key in keys) {
        val element = obj?.get(key) ?: continue
        val primitive = element as? JsonPrimitive ?: continue
        primitive.booleanOrNull?.let { return it }
        primitive.contentOrNull?.let {
            when (it.lowercase()) {
                "true", "1", "yes", "active", "enabled", "running" -> return true
                "false", "0", "no", "inactive", "disabled", "stopped" -> return false
            }
        }
    }
    return null
}

private fun objectRows(payload: JsonElement?, vararg arrayKeys: String): List<JsonObject> {
    var current = payload
    repeat(3) {
        when (current) {
            is JsonArray -> return current.mapNotNull { it as? JsonObject }
            is JsonObject -> {
                val obj = current as JsonObject
                val next = arrayKeys.firstNotNullOfOrNull { key -> obj[key] as? JsonArray }
                    ?: (obj["data"] as? JsonArray)
                if (next != null) return next.mapNotNull { it as? JsonObject }
                val wrapped = obj["data"]
                if (wrapped is JsonObject || wrapped is JsonArray) {
                    current = wrapped
                } else return listOf(obj)
            }
            else -> return emptyList()
        }
    }
    return emptyList()
}

private fun unwrapPanelica(payload: JsonElement): JsonElement {
    val obj = payload as? JsonObject ?: return payload
    if (flag(obj, "success") == false || text(obj, "status") == "error") {
        val reason = text(obj["error"], "message", "reason") ?: text(obj, "message", "error")
        throw IllegalStateException(reason ?: "Panelica rejected the request")
    }
    return obj["data"] ?: payload
}

private fun arrayParam(name: String, value: String): String = "$name=${value.encodeURLParameter()}"

private fun rowsToContent(title: String, payload: JsonElement, vararg arrayKeys: String): FeatureContent =
    FeatureContent(title, objectRows(payload, *arrayKeys).mapIndexed { index, row ->
        val id = text(row, "id", "uuid", "domain_id", "account_id", "email", "filename", "file", "fullpath", "name", "path") ?: index.toString()
        val label = text(row, "name", "domain_name", "domain", "username", "login", "email", "filename", "file", "fullpath") ?: id
        val status = text(row, "status", "state", "health", "type")
            ?: flag(row, "suspended")?.let { if (it) "suspended" else "active" }
        val subtitle = text(row, "description", "path", "owner", "user", "plan_name", "created_at", "modified_at")
        val fields = mapOfNotNull(
            "Domain" to text(row, "domain", "domain_name"),
            "Email" to text(row, "email"),
            "User" to text(row, "username", "user", "login"),
            "Owner" to text(row, "owner", "owner_login", "owner_name"),
            "Plan" to text(row, "plan_name", "plan", "package"),
            "Status" to status,
            "IP address" to text(row, "ip", "ip_address", "ipaddr"),
            "Path" to text(row, "path", "fullpath", "document_root", "docroot"),
            "Type" to text(row, "type", "domain_type", "filetype"),
            "Size" to text(row, "size", "size_bytes", "disk_usage", "real_size"),
            "Permissions" to text(row, "mode", "permissions"),
            "Quota" to text(row, "quota", "quota_mb", "diskspace_limit"),
            "Created" to text(row, "created_at", "created", "creation_date", "unix_startdate"),
            "Modified" to text(row, "modified_at", "mtime", "updated_at"),
            "SSL" to flag(row, "ssl", "ssl_enabled", "sslEnabled")?.let { if (it) "Enabled" else "Disabled" },
            "PHP version" to text(row, "php_version", "phpVersion"),
            "Document root" to text(row, "document_root", "www_root", "docroot"),
        )
        FeatureItem(id, label, subtitle, status, fields)
    })

private fun required(value: String?, label: String): String =
    value?.takeIf { it.isNotBlank() } ?: throw IllegalArgumentException("$label is required")

private fun safeFileName(value: String, label: String = "File name"): String {
    val name = required(value, label).trim()
    require(name !in setOf(".", "..") && '/' !in name && '\\' !in name && '\u0000' !in name) {
        "$label must be a single path component"
    }
    return name
}

private fun safeCpanelUser(value: String): String {
    val user = required(value, "cPanel account")
    require(Regex("^[a-zA-Z0-9_]{1,16}$").matches(user)) { "Invalid cPanel account name" }
    return user
}

private data class EmailAddressParts(val local: String, val domain: String)

private fun emailAddressParts(value: String): EmailAddressParts {
    val address = required(value, "Email address").trim()
    val separator = address.indexOf('@')
    require(separator > 0 && separator == address.lastIndexOf('@') && separator < address.lastIndex) {
        "Use a full email address"
    }
    val local = address.substring(0, separator)
    val domain = address.substring(separator + 1)
    require(address.none { it.isWhitespace() || it.code < 0x20 || it.code == 0x7f } && '/' !in address && '\\' !in address) {
        "Email address contains an invalid character"
    }
    return EmailAddressParts(local, domain)
}

private fun normalizedFileMode(value: String): String {
    val mode = required(value, "Permissions").trim()
    require(Regex("^(?:0[0-7]{3}|[0-7]{3})$").matches(mode)) { "Permissions must be an octal mode such as 0644" }
    return if (mode.length == 4) mode else "0$mode"
}

private fun pleskXmlFailure(packet: String): String? {
    if (!Regex("(?is)^\\s*(?:<\\?xml[^>]*>\\s*)?<packet(?:\\s|>)").containsMatchIn(packet)) {
        return "Plesk returned an unexpected XML response"
    }
    val system = Regex("(?is)<system(?:\\s[^>]*)?>(.*?)</system>").find(packet)?.groupValues?.get(1)
    val blocks = buildList {
        system?.let(::add)
        Regex("(?is)<result(?:\\s[^>]*)?>(.*?)</result>").findAll(packet).forEach { add(it.groupValues[1]) }
    }
    for (block in blocks) {
        val status = Regex("(?is)<status(?:\\s[^>]*)?>(.*?)</status>").find(block)?.groupValues?.get(1)
            ?.let(::xmlUnescape)?.trim()?.lowercase() ?: continue
        if (status != "ok") {
            val code = Regex("(?is)<errcode(?:\\s[^>]*)?>(.*?)</errcode>").find(block)?.groupValues?.get(1)
                ?.let(::xmlUnescape)?.trim().orEmpty()
            val message = Regex("(?is)<errtext(?:\\s[^>]*)?>(.*?)</errtext>").find(block)?.groupValues?.get(1)
                ?.let(::xmlUnescape)?.replace(Regex("(?is)<[^>]+>"), "")?.trim().orEmpty()
            return buildString {
                append("Plesk XML API error")
                if (code.isNotBlank()) append(" $code")
                append(if (message.isNotBlank()) ": $message" else ": request failed")
            }
        }
    }
    return null
}

private data class PanelicaPairingAddress(val serverUrl: String, val token: String)

/** Accepts UniPanel's panelica:// deep link and legacy HTTPS pairing QR. */
private fun parsePanelicaPairingAddress(value: String): PanelicaPairingAddress? {
    val url = runCatching { Url(value.trim()) }.getOrNull() ?: return null
    val token = url.parameters["token"]?.takeIf { it.isNotBlank() } ?: return null
    val server = when (url.protocol.name.lowercase()) {
        "panelica" -> url.parameters["server"]?.takeIf { it.isNotBlank() } ?: return null
        "https" -> buildString {
            append("https://")
            append(url.host)
            if (url.port != 0 && url.port != 443) append(":${url.port}")
        }
        else -> return null
    }
    return PanelicaPairingAddress(server, token)
}

private const val base64Alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

/** Common Kotlin implementation so Basic-auth exchanges work on every KMP target. */
private fun basicAuthorization(username: String, password: String): String {
    val bytes = "$username:$password".encodeToByteArray()
    val encoded = StringBuilder(((bytes.size + 2) / 3) * 4)
    var index = 0
    while (index < bytes.size) {
        val first = bytes[index].toInt() and 0xff
        val hasSecond = index + 1 < bytes.size
        val hasThird = index + 2 < bytes.size
        val second = if (hasSecond) bytes[index + 1].toInt() and 0xff else 0
        val third = if (hasThird) bytes[index + 2].toInt() and 0xff else 0
        encoded.append(base64Alphabet[first ushr 2])
        encoded.append(base64Alphabet[((first and 0x03) shl 4) or (second ushr 4)])
        encoded.append(if (hasSecond) base64Alphabet[((second and 0x0f) shl 2) or (third ushr 6)] else '=')
        encoded.append(if (hasThird) base64Alphabet[third and 0x3f] else '=')
        index += 3
    }
    return "Basic $encoded"
}

private fun unsupported(message: String): Nothing =
    throw dev.infraops.shared.network.ApiCallException(InfraError(ErrorKind.UNSUPPORTED, message))

private fun primitiveText(value: JsonElement?): String? = when (value) {
    is JsonPrimitive -> value.contentOrNull
    is JsonObject -> text(value, "content", "data", "message")
    else -> null
}

private fun confirmed(action: PanelAction) {
    if (action.requiresConfirmation && action.parameters["confirmed"]?.toString() != "true") {
        throw IllegalArgumentException("Confirm this action before continuing")
    }
}

private fun requireExplicitConfirmation(action: PanelAction, message: String) {
    if (flag(action.parameters, "confirmed") != true) throw IllegalArgumentException(message)
}

private fun param(action: PanelAction, vararg names: String): String? = text(action.parameters, *names)
private fun paramBoolean(action: PanelAction, name: String, fallback: Boolean = false): Boolean =
    flag(action.parameters, name) ?: fallback

private fun stringList(action: PanelAction, name: String): List<String> =
    (action.parameters[name] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()

private fun safeFilePath(value: String): String {
    val path = required(value, "File path")
    val normalized = path.replace('\\', '/')
    require('\u0000' !in normalized && normalized.split('/').none { it == "." || it == ".." }) {
        "File path cannot leave the selected account or domain root"
    }
    return normalized
}

private fun normalizeServiceState(value: String?): String? {
    val normalized = value?.trim()?.lowercase()?.replace('-', '_')?.replace(' ', '_') ?: return null
    return when {
        normalized in setOf("running", "started", "active", "online", "up", "true", "1") -> "running"
        normalized in setOf("stopped", "inactive", "offline", "down", "disabled", "false", "0") -> "stopped"
        normalized.contains("running") || normalized.contains("started") -> "running"
        normalized.contains("stopped") || normalized.contains("inactive") -> "stopped"
        else -> normalized.takeIf { it.isNotBlank() }
    }
}

/**
 * Panelica External API adapter. The signature uses the API-visible `/v1/...`
 * path (not `/api/external`) and a per-request timestamp. The secret is only
 * used to calculate the signature and is never placed in headers or messages.
 */
class PanelicaAdapter : ProductAdapter {
    override val product = ProductId.PANELICA
    override val features = featuresFor(product)

    private fun endpoint(profile: ConnectionProfile) = profile.copy(endpoint = normalizeEndpoint(profile.endpoint, 8443))
    private fun client(profile: ConnectionProfile, credentials: CredentialPayload) = JsonApiClient(
        endpoint(profile), basePath = "api/external", secretValues = listOf(credentials.apiToken, credentials.apiSecret),
    )

    private suspend fun call(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
        method: String,
        path: String,
        body: JsonElement? = null,
    ): JsonElement {
        val apiKey = required(credentials.apiToken, "Panelica API token")
        val secret = required(credentials.apiSecret, "Panelica API secret")
        val stamp = (currentEpochMillis() / 1000L).toString()
        val signatureBody = if (method == "POST" || method == "PUT" || method == "PATCH") body?.toString() ?: "{}" else ""
        val wireBody = when (method) {
            "POST", "PUT", "PATCH" -> body?.toString() ?: "{}"
            "DELETE" -> body?.toString()
            else -> null
        }
        val signature = hmacSha256Hex(secret, method + path + stamp + signatureBody)
        val response = client(profile, credentials).request(
            method,
            path.removePrefix("/"),
            body = wireBody,
            headers = mapOf(
                "X-API-Key" to apiKey,
                "X-Timestamp" to stamp,
                "X-Signature" to signature,
                "Cache-Control" to "no-cache, no-store",
                "Pragma" to "no-cache",
            ),
        )
        val parsed = try { hostingJson.parseToJsonElement(response) } catch (_: Throwable) {
            if (response.isBlank()) JsonObject(emptyMap()) else throw IllegalStateException("Panelica returned an invalid response")
        }
        return unwrapPanelica(parsed)
    }

    private suspend fun get(profile: ConnectionProfile, credentials: CredentialPayload, path: String) =
        call(profile, credentials, "GET", path)

    private suspend fun post(profile: ConnectionProfile, credentials: CredentialPayload, path: String, body: JsonObject = JsonObject(emptyMap())) =
        call(profile, credentials, "POST", path, body)

    private suspend fun contentWithPlans(profile: ConnectionProfile, credentials: CredentialPayload, title: String, path: String, key: String): FeatureContent {
        val rows = get(profile, credentials, path)
        val plans = runCatching { get(profile, credentials, "/v1/plans") }.getOrNull()
        val names = objectRows(plans, "plans").mapNotNull { row -> text(row, "name", "plan_name", "package_name", "title") }
        return rowsToContent(title, rows, key).copy(fields = names.takeIf { it.isNotEmpty() }?.let { mapOf("Available plans" to it.joinToString(", ")) } ?: emptyMap())
    }

    private suspend fun panelicaDomains(profile: ConnectionProfile, credentials: CredentialPayload): FeatureContent {
        val rows = objectRows(get(profile, credentials, "/v1/domains"), "domains")
        return FeatureContent("Domains", rows.mapIndexedNotNull { index, row ->
            val id = text(row, "id", "domain_id", "uuid") ?: return@mapIndexedNotNull null
            val name = text(row, "domain_name", "domainName", "name") ?: id
            val ssl = text(row, "ssl_status", "sslStatus") ?: flag(row, "ssl_enabled", "sslEnabled", "ssl")?.let { if (it) "Enabled" else "Disabled" }
            FeatureItem(
                id = id,
                title = name,
                subtitle = listOfNotNull(text(row, "username", "user_name"), text(row, "plan_name", "plan")).joinToString(" · ").ifBlank { null },
                status = text(row, "status", "state"),
                fields = mapOf(
                    "Domain" to name,
                    "Hosting user" to text(row, "username", "user_name", "user_id", "userId"),
                    "Status" to text(row, "status", "state"),
                    "SSL" to ssl,
                    "SSL provider" to text(row, "ssl_provider", "sslProvider"),
                    "SSL expiry" to text(row, "ssl_expiry_date", "sslExpiryDate", "ssl_expiry"),
                    "Force HTTPS" to flag(row, "force_https", "forceHttps")?.let { if (it) "Enabled" else "Disabled" },
                    "Auto-renew SSL" to flag(row, "auto_renew_ssl", "autoRenewSsl")?.let { if (it) "Enabled" else "Disabled" },
                    "PHP version" to text(row, "php_version", "phpVersion"),
                    "Web server" to text(row, "web_server", "webServer"),
                    "Document root" to text(row, "document_root", "documentRoot"),
                    "Created" to text(row, "created_at", "createdAt"),
                ).filterValues { it != null },
            )
        })
    }

    private suspend fun panelicaSnapshots(profile: ConnectionProfile, credentials: CredentialPayload): FeatureContent {
        val rows = objectRows(get(profile, credentials, "/v1/snapshots"), "snapshots")
        return FeatureContent(
            "Domain snapshots",
            rows.mapIndexedNotNull { index, row ->
                val id = text(row, "id", "snapshot_id") ?: return@mapIndexedNotNull null
                val domainName = text(row, "domain_name", "domainName", "domain")
                val created = text(row, "created_at", "createdAt", "date")
                val size = number(row, "size_bytes")?.let { "${it.toLong()} bytes" }
                    ?: number(row, "size_mb")?.let { "${it} MB" }
                    ?: number(row, "size", "file_size", "snapshot_size")?.let { "${it.toLong()} bytes" }
                FeatureItem(
                    id = id,
                    title = domainName ?: text(row, "description") ?: "Snapshot $id",
                    subtitle = listOfNotNull(text(row, "description"), created).joinToString(" · ").ifBlank { null },
                    status = text(row, "status", "state"),
                    fields = mapOf(
                        "Snapshot ID" to id,
                        "Domain" to domainName,
                        "Domain ID" to text(row, "domain_id", "domainId"),
                        "Description" to text(row, "description"),
                        "Status" to text(row, "status", "state"),
                        "Size" to size,
                        "Created" to created,
                        "Completed" to text(row, "completed_at", "completedAt"),
                    ).filterValues { it != null },
                )
            },
        )
    }

    private suspend fun panelicaBackups(profile: ConnectionProfile, credentials: CredentialPayload): FeatureContent {
        val rows = objectRows(get(profile, credentials, "/v1/backups"), "backups")
        val content = rowsToContent("Backups", JsonArray(rows), "backups")
        return content.copy(items = content.items.mapIndexed { index, item ->
            val row = rows[index]
            val capabilities = buildMap {
                flag(row, "can_restore", "canRestore", "restorable", "is_restorable", "restore_supported", "restore_allowed")
                    ?.let { put("Can restore", if (it) "Yes" else "No") }
                flag(row, "can_delete", "canDelete", "deletable", "is_deletable", "delete_supported", "delete_allowed")
                    ?.let { put("Can delete", if (it) "Yes" else "No") }
            }
            item.copy(fields = item.fields + capabilities)
        })
    }

    private suspend fun completePairing(profile: ConnectionProfile, serverUrl: String, pairingToken: String): Verification {
        // The QR's server URL is authoritative. When it omits a port UniPanel
        // sends the request to HTTPS's standard port instead of forcing the
        // panel's internal listener port.
        val normalized = normalizeEndpoint(serverUrl)
        val pairingProfile = profile.copy(endpoint = normalized)
        val response = JsonApiClient(
            pairingProfile,
            basePath = "api/v1/mobile/pairing",
            secretValues = listOf(pairingToken),
        ).request("POST", "complete-by-token", buildJsonObject {
            put("token", pairingToken)
            // UniPanel's API accepts only ios/android. Android is its documented
            // fallback for non-native/web clients, including desktop browsers.
            put("device_name", "InfraOps")
            put("device_platform", "android")
            put("device_model", "InfraOps Kotlin Multiplatform")
        }.toString())
        val root = try { hostingJson.parseToJsonElement(response) } catch (_: Throwable) {
            throw IllegalStateException("Panelica returned an invalid pairing response")
        }
        val data = unwrapPanelica(root)
        val apiKey = required(text(data, "api_key"), "Panelica pairing API key")
        val apiSecret = required(text(data, "api_secret"), "Panelica pairing API secret")
        val verifiedCredentials = CredentialPayload(apiToken = apiKey, apiSecret = apiSecret)
        // Verify the exchanged key before saving it. The pairing token itself
        // remains short-lived and is never persisted as an API credential.
        val metrics = get(pairingProfile, verifiedCredentials, "/v1/metrics/native")
        return Verification(
            suggestedName = text(metrics, "hostname", "host_name", "server_name") ?: profile.displayName,
            normalizedEndpoint = normalized,
            productVersion = text(metrics, "panel_version", "version"),
            credentialsAfterVerification = verifiedCredentials,
        )
    }

    override suspend fun verify(profile: ConnectionProfile, credentials: CredentialPayload): InfraResult<Verification> = apiResult {
        val rawPairingInput = credentials.apiToken.trim()
        val qrAddress = parsePanelicaPairingAddress(rawPairingInput)
        val endpointQrAddress = parsePanelicaPairingAddress(profile.endpoint)
        if (endpointQrAddress != null) return@apiResult completePairing(profile, endpointQrAddress.serverUrl, endpointQrAddress.token)
        require(!rawPairingInput.contains("://") || qrAddress != null) {
            "Paste a secure Panelica pairing QR URL or its pairing token"
        }
        if (qrAddress != null) return@apiResult completePairing(profile, qrAddress.serverUrl, qrAddress.token)
        if (credentials.apiSecret.isBlank()) {
            return@apiResult completePairing(profile, endpoint(profile).endpoint, required(rawPairingInput, "Panelica pairing token"))
        }
        val data = get(profile, credentials, "/v1/metrics/native")
        Verification(
            suggestedName = text(data, "hostname", "host_name", "server_name") ?: profile.displayName,
            normalizedEndpoint = endpoint(profile).endpoint,
            productVersion = text(data, "panel_version", "version"),
        )
    }

    override suspend fun loadSummary(profile: ConnectionProfile, credentials: CredentialPayload): InfraResult<ProductSummary> = apiResult {
        val metrics = get(profile, credentials, "/v1/metrics/native")
        val data = metrics as? JsonObject ?: JsonObject(emptyMap())
        val memoryTotal = number(data, "memory_total_bytes")
        val memoryAvailable = number(data, "memory_available_bytes")
        val domains = runCatching { get(profile, credentials, "/v1/domains") }.getOrNull()
        val accounts = runCatching { get(profile, credentials, "/v1/accounts") }.getOrNull()
        ProductSummary.Machine(MachineSummary(
            cpuPercent = number(data, "cpu_usage_percent")?.let { DataValue.Available(it) } ?: DataValue.Missing,
            cpuLabel = number(data, "cpu_cores")?.let { DataValue.Available("$it CPU cores") } ?: DataValue.Missing,
            memoryUsedBytes = if (memoryTotal != null && memoryAvailable != null) DataValue.Available((memoryTotal - memoryAvailable).toLong()) else DataValue.Missing,
            memoryTotalBytes = memoryTotal?.let { DataValue.Available(it.toLong()) } ?: DataValue.Missing,
            diskUsedBytes = number(data, "disk_used_bytes")?.let { DataValue.Available(it.toLong()) } ?: DataValue.Missing,
            diskTotalBytes = number(data, "disk_total_bytes")?.let { DataValue.Available(it.toLong()) } ?: DataValue.Missing,
            loadAverage = listOf("load_1m", "load_5m", "load_15m").mapNotNull { number(data, it)?.toString() }.takeIf { it.isNotEmpty() }?.joinToString(" · ")?.let { DataValue.Available(it) } ?: DataValue.Missing,
            networkReceivedBytes = number(data, "network_rx_bytes_total")?.let { DataValue.Available(it.toLong()) } ?: DataValue.Missing,
            networkSentBytes = number(data, "network_tx_bytes_total")?.let { DataValue.Available(it.toLong()) } ?: DataValue.Missing,
            counts = buildList {
                domains?.let { add(ResourceCount("Domains", DataValue.Available(objectRows(it, "domains").size))) }
                accounts?.let { add(ResourceCount("Accounts", DataValue.Available(objectRows(it, "accounts").size))) }
            },
        ))
    }

    override suspend fun loadFeature(profile: ConnectionProfile, credentials: CredentialPayload, featureId: String): InfraResult<FeatureContent> = apiResult {
        when (featureId) {
            "overview" -> {
                val metrics = get(profile, credentials, "/v1/metrics/native")
                val license = runCatching { get(profile, credentials, "/v1/license/status") }.getOrNull()
                val m = metrics as? JsonObject ?: JsonObject(emptyMap())
                FeatureContent("Server overview", fields = buildMap {
                    put("CPU", number(m, "cpu_usage_percent")?.let { "$it%" })
                    put("Memory", number(m, "memory_used_bytes")?.let { used -> number(m, "memory_total_bytes")?.let { "$used / $it bytes" } })
                    put("Disk", number(m, "disk_used_bytes")?.let { used -> number(m, "disk_total_bytes")?.let { "$used / $it bytes" } })
                    put("License", text(license, "status", "plan_name", "license_plan"))
                }.filterValues { it != null })
            }
            "services" -> rowsToContent("Services", get(profile, credentials, "/v1/server/services"), "services")
            "domains" -> panelicaDomains(profile, credentials)
            "users" -> contentWithPlans(profile, credentials, "Users", "/v1/accounts", "accounts")
            "email" -> rowsToContent("Email accounts", get(profile, credentials, "/v1/email-accounts"), "email_accounts", "accounts")
            "files" -> {
                val user = paramFromProfileOrDefault(profile, credentials, "/v1/accounts", "accounts")
                val response = get(profile, credentials, "/v1/files?${arrayParam("user_id", user)}")
                rowsToContent("Files · $user", response, "files", "items", "data")
            }
            "backups" -> panelicaBackups(profile, credentials)
            "snapshots" -> panelicaSnapshots(profile, credentials)
            "tools" -> {
                val licenseResult = runCatching { get(profile, credentials, "/v1/license/status") }
                val antivirusResult = runCatching { get(profile, credentials, "/v1/antivirus/status") }
                val license = licenseResult.getOrNull()
                val antivirus = antivirusResult.getOrNull()
                val antivirusState = text(antivirus, "status") ?: flag(antivirus, "daemon_running", "enabled", "is_enabled")
                    ?.let { if (it) "Active" else "Inactive" }
                FeatureContent(
                    "Server tools",
                    fields = mapOfNotNull(
                        "License status" to text(license, "status", "validity"),
                        "License plan" to text(license, "plan_name", "license_plan", "plan"),
                        "License expiry" to text(license, "expires_at", "expiry_date", "expiresAt"),
                        "Antivirus" to antivirusState,
                        "Antivirus engine" to text(antivirus, "engine_version", "engineVersion", "version"),
                        "Signatures" to text(antivirus, "signatures_version", "signaturesVersion", "db_version"),
                        "Last update" to text(antivirus, "last_update", "lastUpdate", "updated_at"),
                        "Last scan" to text(antivirus, "last_scan", "lastScan", "last_scan_date"),
                        "Running scans" to number(antivirus, "running_scans", "runningScans")?.toString(),
                        "Active threats" to number(antivirus, "active_threats", "threats_detected", "threatsDetected")?.toString(),
                        "Quarantined files" to number(antivirus, "quarantined_files", "quarantine_items", "quarantineItems")?.toString(),
                    ),
                    warning = buildList {
                        licenseResult.exceptionOrNull()?.let { add("License details unavailable: ${it.message ?: "API request failed"}") }
                        antivirusResult.exceptionOrNull()?.let { add("Antivirus details unavailable: ${it.message ?: "API request failed"}") }
                    }.takeIf { it.isNotEmpty() }?.joinToString(" "),
                )
            }
            "terminal" -> FeatureContent("SSH terminal", warning = "Panelica does not expose a terminal through its External API. Configure an SSH connection to use a terminal.")
            else -> if (featureId.startsWith("files:")) {
                val parts = featureId.removePrefix("files:").split(':', limit = 2)
                val user = requirePanelicaAccount(profile, credentials, required(parts.firstOrNull(), "File manager account"))
                val path = parts.getOrNull(1)?.takeIf { it.isNotBlank() }?.let(::safeFilePath)
                val query = buildList {
                    add(arrayParam("user_id", user))
                    path?.let { add(arrayParam("path", it)) }
                }.joinToString("&")
                rowsToContent("Files · $user", get(profile, credentials, "/v1/files?$query"), "files", "items", "data")
            } else throw IllegalArgumentException("Unknown Panelica feature: $featureId")
        }
    }

    override suspend fun performAction(profile: ConnectionProfile, credentials: CredentialPayload, action: PanelAction): InfraResult<ActionReceipt> = apiResult {
        confirmed(action)
        val id = action.targetId?.encodeURLParameter()
        val fileUser = if (action.id.startsWith("file.")) {
            requirePanelicaAccount(profile, credentials, required(param(action, "user_id", "userId", "account_id", "accountId", "account", "scope"), "User"))
        } else null
        when (action.id) {
            "service.start", "service.stop", "service.restart" -> {
                val name = required(action.targetId, "Service")
                val listed = objectRows(get(profile, credentials, "/v1/server/services"), "services")
                    .firstOrNull { text(it, "id", "name", "service") == action.targetId }
                    ?: throw IllegalArgumentException("This service is not currently listed by Panelica")
                val operation = action.id.substringAfter('.')
                val advertised: List<String> = (listed["actions"] as? JsonArray)
                    ?.mapNotNull { item -> primitiveText(item) }
                    ?.map { actionName -> actionName.lowercase() }
                    .orEmpty()
                if (advertised.isNotEmpty() && operation !in advertised) {
                    unsupported("Panelica does not advertise $operation for this service")
                }
                val supported = flag(listed, "can_$operation", "supports_$operation", "${operation}_supported")
                if (supported == false) unsupported("Panelica does not support $operation for this service")
                val result = post(profile, credentials, "/v1/server/services/${name.encodeURLParameter()}/${action.id.substringAfter('.')}")
                val operationReceipt = panelicaOperationReceipt(
                    result,
                    acceptedMessage = "${action.id.substringAfter('.')} request accepted; service state was refreshed",
                    completedMessage = "${action.id.substringAfter('.')} completed",
                    defaultCompleted = true,
                )
                val refreshed = runCatching { objectRows(get(profile, credentials, "/v1/server/services"), "services") }
                    .getOrNull().orEmpty()
                    .firstOrNull { text(it, "id", "name", "service") == name }
                val observed = text(refreshed, "status", "state")
                    ?: flag(refreshed, "running", "is_running", "active")?.let { if (it) "running" else "stopped" }
                val normalizedObserved = normalizeServiceState(observed)
                val expected = if (operation == "stop") "stopped" else "running"
                val reached = normalizedObserved == expected
                val completed = reached && operationReceipt.completed
                ActionReceipt(
                    message = when {
                        completed -> "${operation.replaceFirstChar { it.uppercase() }} completed; service is $normalizedObserved"
                        reached -> "${operation.replaceFirstChar { it.uppercase() }} was accepted; refreshed service state is $normalizedObserved"
                        normalizedObserved != null -> "${operation.replaceFirstChar { it.uppercase() }} was accepted; refreshed service state is $normalizedObserved"
                        else -> "${operation.replaceFirstChar { it.uppercase() }} was accepted; refreshed service state is unavailable"
                    },
                    completed = completed,
                )
            }
            "domain.suspend", "domain.resume", "domain.delete" -> {
                val target = required(id, "Domain")
                val suffix = when (action.id) { "domain.suspend" -> "suspend"; "domain.resume" -> "unsuspend"; else -> null }
                if (suffix == null) call(profile, credentials, "DELETE", "/v1/domains/$target")
                else post(profile, credentials, "/v1/domains/$target/$suffix")
                receipt("Domain action completed")
            }
            "domain.create" -> {
                val domainName = required(param(action, "domain_name", "name"), "Domain name")
                val userId = required(param(action, "user_id", "userId"), "User")
                val planId = required(param(action, "plan_id", "planId"), "Hosting plan")
                post(profile, credentials, "/v1/domains", buildJsonObject {
                    put("name", domainName); put("user_id", userId); put("plan_id", planId)
                    param(action, "php_version", "phpVersion")?.let { put("php_version", it) }
                    param(action, "web_server", "webServer")?.let { put("web_server", it) }
                })
                receipt("Domain created")
            }
            "user.create" -> {
                val planId = required(param(action, "plan_id", "planId"), "Hosting plan")
                post(profile, credentials, "/v1/accounts", buildJsonObject {
                    param(action, "username")?.let { put("username", it) }
                    param(action, "email")?.let { put("email", it) }
                    param(action, "password")?.let { put("password", it) }
                    put("plan_id", planId)
                })
                receipt("User created")
            }
            "user.suspend", "user.resume", "user.delete" -> {
                val target = required(id, "User")
                when (action.id) {
                    "user.suspend" -> post(profile, credentials, "/v1/accounts/$target/suspend")
                    "user.resume" -> post(profile, credentials, "/v1/accounts/$target/unsuspend")
                    else -> call(profile, credentials, "DELETE", "/v1/accounts/$target")
                }
                receipt("User action completed")
            }
            "email.create" -> {
                val email = required(param(action, "email"), "Email address")
                val emailParts = email.split('@', limit = 2)
                require(emailParts.size == 2 && emailParts[0].isNotBlank() && emailParts[1].isNotBlank()) { "Use a full email address" }
                val domains = objectRows(get(profile, credentials, "/v1/domains"), "domains")
                val domainId = param(action, "domain_id", "domainId") ?: run {
                    val emailDomain = emailParts[1].lowercase()
                    required(
                        domains.firstOrNull { text(it, "name", "domain_name", "domain")?.equals(emailDomain, ignoreCase = true) == true }
                            ?.let { text(it, "id", "domain_id") },
                        "Hosted email domain",
                    )
                }
                val selectedDomain = domains.firstOrNull { text(it, "id", "domain_id") == domainId }
                    ?: throw IllegalArgumentException("Select a domain hosted by this Panelica server")
                require(text(selectedDomain, "name", "domain_name", "domain")?.equals(emailParts[1], ignoreCase = true) == true) {
                    "Email address domain does not match the selected hosted domain"
                }
                val quotaInput = param(action, "quota_mb", "quotaMb", "quota")
                val quota = quotaInput?.toLongOrNull()
                require(quotaInput.isNullOrBlank() || quota != null) { "Email quota must be a whole number of megabytes" }
                require(quota == null || quota >= 0L) { "Email quota cannot be negative" }
                post(profile, credentials, "/v1/email-accounts", buildJsonObject {
                    put("domain_id", domainId)
                    put("email", email)
                    param(action, "username")?.let { put("username", it) }
                    put("password", required(param(action, "password"), "Mailbox password"))
                    quota?.let { put("quota_mb", it) }
                })
                receipt("Email account created")
            }
            "email.suspend", "email.resume", "email.delete", "email.password" -> {
                val target = required(id, "Email account")
                when (action.id) {
                    "email.suspend" -> call(profile, credentials, "PATCH", "/v1/email-accounts/$target", buildJsonObject { put("status", "suspended") })
                    "email.resume" -> call(profile, credentials, "PATCH", "/v1/email-accounts/$target", buildJsonObject { put("status", "active") })
                    "email.delete" -> call(profile, credentials, "DELETE", "/v1/email-accounts/$target")
                    else -> post(profile, credentials, "/v1/email-accounts/$target/change-password", buildJsonObject { put("password", required(param(action, "password"), "Password")) })
                }
                receipt("Email account action completed")
            }
            "snapshot.create" -> {
                val domainId = required(param(action, "domain_id", "domainId") ?: action.targetId, "Hosted domain")
                val domains = objectRows(get(profile, credentials, "/v1/domains"), "domains")
                require(domains.any { text(it, "id", "domain_id", "uuid") == domainId }) {
                    "Select a domain hosted by this Panelica server"
                }
                val snapshot = post(profile, credentials, "/v1/snapshots", buildJsonObject {
                    put("domain_id", domainId)
                    param(action, "description")?.trim()?.takeIf { it.isNotBlank() }?.let { put("description", it) }
                })
                panelicaOperationReceipt(
                    snapshot,
                    acceptedMessage = "Snapshot creation accepted; refresh snapshot status for completion",
                    completedMessage = "Snapshot created",
                    defaultCompleted = false,
                )
            }
            "snapshot.restore" -> {
                requireExplicitConfirmation(action, "Confirm replacing this domain with the selected snapshot")
                val snapshotId = required(action.targetId, "Snapshot")
                val result = post(profile, credentials, "/v1/snapshots/${snapshotId.encodeURLParameter()}/restore")
                panelicaOperationReceipt(
                    result,
                    acceptedMessage = "Snapshot restore accepted; refresh snapshot status for completion",
                    completedMessage = "Snapshot restore completed",
                    defaultCompleted = false,
                )
            }
            "snapshot.delete" -> {
                requireExplicitConfirmation(action, "Confirm deleting this snapshot")
                val snapshotId = required(action.targetId, "Snapshot")
                call(profile, credentials, "DELETE", "/v1/snapshots/${snapshotId.encodeURLParameter()}")
                receipt("Snapshot deleted")
            }
            "file.create" -> {
                val user = required(fileUser, "User")
                post(profile, credentials, "/v1/files", buildJsonObject {
                    put("user_id", user); put("path", safeFilePath(param(action, "path") ?: "/"))
                    put("name", safeFileName(required(param(action, "name"), "File name"))); put("type", param(action, "type") ?: "file")
                    param(action, "content")?.let { put("content", it) }
                })
                receipt("File created")
            }
            "file.write", "file.upload" -> {
                call(profile, credentials, "PUT", "/v1/files/content", buildJsonObject {
                    put("user_id", required(fileUser, "User")); put("path", safeFilePath(required(param(action, "path"), "File path")))
                    put("content", param(action, "content") ?: "")
                })
                receipt("File saved")
            }
            "file.read", "file.download" -> {
                val user = required(fileUser, "User")
                val path = safeFilePath(required(param(action, "path"), "File path"))
                val content = get(profile, credentials, "/v1/files/content?${arrayParam("user_id", user)}&${arrayParam("path", path)}")
                ActionReceipt(message = primitiveText(content) ?: content.toString(), completed = true)
            }
            "file.delete" -> {
                call(profile, credentials, "DELETE", "/v1/files", buildJsonObject {
                    put("user_id", required(fileUser, "User")); put("paths", JsonArray(listOf(JsonPrimitive(safeFilePath(required(param(action, "path"), "File path"))))))
                    put("permanent", false)
                })
                receipt("File moved to trash")
            }
            "file.rename" -> {
                call(profile, credentials, "PATCH", "/v1/files/rename", buildJsonObject {
                    put("user_id", required(fileUser, "User")); put("path", safeFilePath(required(param(action, "path"), "File path"))); put("new_name", safeFileName(required(param(action, "new_name", "newName"), "New name"), "New name"))
                })
                receipt("File renamed")
            }
            "file.copy", "file.move" -> {
                val endpoint = if (action.id == "file.copy") "/v1/files/copy" else "/v1/files/move"
                val sources = stringList(action, "source_paths")
                if (sources.isEmpty()) throw IllegalArgumentException("Select at least one file")
                val response = post(profile, credentials, endpoint, buildJsonObject {
                    put("user_id", required(fileUser, "User"))
                    put("source_paths", JsonArray(sources.map { JsonPrimitive(safeFilePath(it)) }))
                    put("destination_path", safeFilePath(required(param(action, "destination_path", "destination"), "Destination path")))
                })
                receipt(text(response, "message") ?: "File operation completed")
            }
            "file.permissions" -> {
                call(profile, credentials, "PATCH", "/v1/files/permissions", buildJsonObject {
                    put("user_id", required(fileUser, "User"))
                    put("path", safeFilePath(required(param(action, "path"), "File path")))
                    put("permissions", required(param(action, "permissions"), "Permissions"))
                    put("recursive", paramBoolean(action, "recursive"))
                })
                receipt("Permissions updated")
            }
            "file.archive" -> {
                val response = post(profile, credentials, "/v1/files/compress", buildJsonObject {
                    put("user_id", required(fileUser, "User"))
                    val sources = stringList(action, "source_paths")
                    if (sources.isEmpty()) throw IllegalArgumentException("Select at least one file")
                    put("source_paths", JsonArray(sources.map { JsonPrimitive(safeFilePath(it)) }))
                    put("archive_path", safeFilePath(required(param(action, "archive_path", "destination"), "Archive path")))
                    put("format", param(action, "format") ?: "zip")
                })
                receipt(text(response, "message") ?: "Archive created")
            }
            "file.extract" -> {
                val response = post(profile, credentials, "/v1/files/extract", buildJsonObject {
                    put("user_id", required(fileUser, "User"))
                    put("archive_path", safeFilePath(required(param(action, "archive_path", "path"), "Archive path")))
                    put("destination_path", safeFilePath(required(param(action, "destination_path", "destination"), "Destination path")))
                    put("remove_archive", paramBoolean(action, "remove_archive"))
                })
                receipt(text(response, "message") ?: "Archive extracted")
            }
            "backup.create" -> {
                val requestedScope = param(action, "scope")?.trim().orEmpty()
                val requestedDomainIds = (stringList(action, "domain_ids") + listOfNotNull(param(action, "domain_id", "domainId"))).toMutableList()
                var normalizedAccountId = param(action, "account_id", "accountId")?.let {
                    requirePanelicaAccount(profile, credentials, it)
                }
                var listedDomains: List<JsonObject>? = null
                if (requestedScope.isNotBlank() && !requestedScope.equals("server", ignoreCase = true)) {
                    val domains = objectRows(get(profile, credentials, "/v1/domains"), "domains")
                    listedDomains = domains
                    val matchingDomain = domains.firstOrNull {
                        text(it, "id", "domain_id") == requestedScope || text(it, "name", "domain_name", "domain")?.equals(requestedScope, ignoreCase = true) == true
                    }
                    if (matchingDomain != null) {
                        requestedDomainIds += required(text(matchingDomain, "id", "domain_id"), "Panelica domain id")
                    } else {
                        val accounts = objectRows(get(profile, credentials, "/v1/accounts"), "accounts")
                        val account = accounts.firstOrNull { text(it, "id", "account_id", "user_id", "username", "user_name") == requestedScope }
                            ?: throw IllegalArgumentException("Select a hosted domain, account, or enter server")
                        val accountId = required(text(account, "id", "account_id", "user_id", "username"), "Panelica account id")
                        normalizedAccountId = accountId
                        val accountDomains = get(profile, credentials, "/v1/accounts/${accountId.encodeURLParameter()}/domains")
                        requestedDomainIds += objectRows(accountDomains, "domains").mapNotNull { text(it, "id", "domain_id") }
                        if (requestedDomainIds.isEmpty()) throw IllegalArgumentException("The selected account has no domains to back up")
                    }
                }
                val domainIds = if (requestedDomainIds.isEmpty()) emptyList() else {
                    val domains = listedDomains ?: objectRows(get(profile, credentials, "/v1/domains"), "domains")
                    requestedDomainIds.distinct().map { requestedId ->
                        required(
                            domains.firstOrNull { text(it, "id", "domain_id") == requestedId }
                                ?.let { text(it, "id", "domain_id") },
                            "Selected Panelica domain is not available to this connection",
                        )
                    }
                }
                val result = post(profile, credentials, "/v1/backups", buildJsonObject {
                    param(action, "name", "backup_name")?.let { put("backup_name", it) }
                    if (domainIds.isNotEmpty()) put("domain_ids", JsonArray(domainIds.map { JsonPrimitive(it) }))
                    normalizedAccountId?.let { put("account_id", it) }
                })
                panelicaOperationReceipt(
                    result,
                    acceptedMessage = "Backup creation accepted; refresh the backup list for completion",
                    completedMessage = "Backup created",
                    defaultCompleted = false,
                )
            }
            "backup.restore", "backup.delete" -> {
                val target = required(action.targetId, "Backup")
                val row = objectRows(get(profile, credentials, "/v1/backups"), "backups")
                    .mapIndexedNotNull { index, backup -> (panelicaBackupId(backup) ?: index.toString()).takeIf { it == target }?.let { backup } }
                    .firstOrNull()
                    ?: throw IllegalArgumentException("The selected backup is no longer available")
                val filename = required(text(row, "filename", "file_name", "file"), "Backup filename")
                if (action.id == "backup.delete") {
                    if (flag(row, "can_delete", "canDelete", "deletable", "is_deletable", "delete_supported", "delete_allowed") == false) {
                        unsupported("Panelica does not permit deleting this backup record")
                    }
                    val result = call(profile, credentials, "DELETE", "/v1/backups/${filename.encodeURLParameter()}")
                    panelicaOperationReceipt(
                        result,
                        acceptedMessage = "Backup deletion accepted",
                        completedMessage = "Backup deleted",
                        defaultCompleted = true,
                    )
                } else {
                    if (flag(row, "can_restore", "canRestore", "restorable", "is_restorable", "restore_supported", "restore_allowed") == false) {
                        unsupported("Panelica does not permit restoring this backup record")
                    }
                    val result = post(profile, credentials, "/v1/backups/${filename.encodeURLParameter()}/restore")
                    panelicaOperationReceipt(
                        result,
                        acceptedMessage = "Backup restore accepted; refresh backup status for completion",
                        completedMessage = "Backup restore completed",
                        defaultCompleted = false,
                    )
                }
            }
            "tools.antivirus.scan" -> {
                val result = post(profile, credentials, "/v1/antivirus/scan", buildJsonObject {
                    put("type", "quick")
                    put("path", "/home/")
                    put("action_on_threat", "quarantine")
                })
                panelicaOperationReceipt(
                    result,
                    acceptedMessage = "Antivirus scan accepted",
                    completedMessage = "Antivirus scan completed",
                    defaultCompleted = false,
                    operationType = OperationType.PANELICA_ANTIVIRUS_SCAN,
                )
            }
            "terminal.open" -> unsupported("Panelica External API does not provide terminal sessions")
            else -> unsupported("Panelica action is not supported: ${action.id}")
        }
    }

    override suspend fun pollOperation(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
        operationId: String,
        operationType: String?,
        metadata: Map<String, String>,
    ): InfraResult<OperationStatus> = apiResult {
        if (operationType != OperationType.PANELICA_ANTIVIRUS_SCAN) unsupported("Panelica does not support polling this operation")
        val id = required(operationId, "Antivirus scan id")
        val scan = get(profile, credentials, "/v1/antivirus/scan/${id.encodeURLParameter()}")
        val status = text(scan, "status", "state", "task_status")?.trim()?.lowercase()?.replace('-', '_')?.replace(' ', '_')
        val state = when (status) {
            "queued", "accepted", "pending", "scheduled", "waiting" -> OperationState.PENDING
            "running", "in_progress", "processing", "started" -> OperationState.RUNNING
            "completed", "complete", "success", "succeeded", "done", "finished" -> OperationState.SUCCEEDED
            "failed", "failure", "error", "cancelled", "canceled", "aborted" -> OperationState.FAILED
            else -> OperationState.UNKNOWN
        }
        val percent = number(scan, "progress", "progress_percent", "percent")?.coerceIn(0.0, 100.0)
        val details = mapOfNotNull(
            "Files scanned" to number(scan, "files_scanned", "filesScanned")?.toLong()?.toString(),
            "Threats found" to number(scan, "threats_found", "threatsFound")?.toLong()?.toString(),
            "Started" to text(scan, "started_at", "startedAt", "created_at"),
            "Completed" to text(scan, "completed_at", "completedAt"),
        )
        OperationStatus(
            operationId = text(scan, "id", "scan_id") ?: id,
            state = state,
            message = text(scan, "message", "error", "reason") ?: status?.replace('_', ' ')?.replaceFirstChar { it.uppercase() }
                ?: "Panelica did not return a scan status",
            progressPercent = percent,
            details = details,
        )
    }

    private suspend fun paramFromProfileOrDefault(profile: ConnectionProfile, credentials: CredentialPayload, path: String, key: String): String {
        val users = objectRows(get(profile, credentials, path), key)
        val first = users.firstOrNull() ?: throw IllegalArgumentException("File manager account is unavailable")
        return required(text(first, "id", "account_id", "user_id", "username", "user_name"), "File manager account")
    }

    private suspend fun requirePanelicaAccount(profile: ConnectionProfile, credentials: CredentialPayload, identifier: String): String {
        val accounts = objectRows(get(profile, credentials, "/v1/accounts"), "accounts")
        val account = accounts.firstOrNull { row ->
            listOf("id", "account_id", "user_id", "username", "user_name").any { text(row, it) == identifier }
        } ?: throw IllegalArgumentException("The selected Panelica account is not available to this connection")
        return required(text(account, "id", "account_id", "user_id", "username", "user_name"), "Panelica account id")
    }

    private fun panelicaBackupId(row: JsonObject): String? =
        text(row, "id", "uuid", "domain_id", "account_id", "email", "filename", "file", "fullpath", "name", "path")

    private fun panelicaOperationReceipt(
        response: JsonElement,
        acceptedMessage: String,
        completedMessage: String,
        defaultCompleted: Boolean,
        fallbackOperationId: String? = null,
        operationType: String? = null,
        operationMetadata: Map<String, String> = emptyMap(),
    ): ActionReceipt {
        val operation = response.let { (it as? JsonObject)?.get("operation") ?: (it as? JsonObject)?.get("task") ?: it }
        val status = text(operation, "status", "state", "task_status", "operation_status")
            ?.trim()?.lowercase()?.replace('-', '_')?.replace(' ', '_')
            ?: text(response, "status", "state", "task_status", "operation_status")?.trim()?.lowercase()?.replace('-', '_')?.replace(' ', '_')
        val taskId = text(operation, "operation_id", "task_id", "job_id", "request_id", "scan_id")
            ?: text(response, "operation_id", "task_id", "job_id", "request_id", "scan_id")
        val operationId = taskId
            ?: text(operation, "id", "backup_id", "snapshot_id")
            ?: text(response, "id", "backup_id", "snapshot_id")
            ?: fallbackOperationId
        if (status in setOf("failed", "failure", "error", "cancelled", "canceled", "aborted")) {
            throw IllegalStateException(text(operation, "error", "message", "reason")
                ?: text(response, "error", "message", "reason")
                ?: "Panelica operation failed")
        }
        val explicitCompletion = flag(operation, "completed", "is_completed", "done")
            ?: flag(response, "completed", "is_completed", "done")
        val completed = when {
            explicitCompletion != null -> explicitCompletion
            status in setOf("completed", "complete", "success", "succeeded", "done", "finished", "ready") -> true
            status in setOf("queued", "accepted", "pending", "running", "started", "in_progress", "processing", "scheduled", "waiting") -> false
            taskId != null -> false
            else -> defaultCompleted
        }
        return ActionReceipt(
            operationId = operationId,
            message = if (completed) completedMessage else acceptedMessage,
            completed = completed,
            operationType = operationType.takeIf { !completed && operationId != null },
            operationMetadata = operationMetadata,
        )
    }

    private fun receipt(message: String, operationId: String? = null, completed: Boolean = true) =
        ActionReceipt(operationId = operationId, message = message, completed = completed)
}

/** Plesk REST v2 plus the XML-RPC and CLI endpoints UniPanel uses for services, metrics, mail and backups. */
class PleskAdapter : ProductAdapter {
    override val product = ProductId.PLESK
    override val features = featuresFor(product)

    private fun endpoint(profile: ConnectionProfile) = profile.copy(endpoint = normalizeEndpoint(profile.endpoint, 8443))
    private fun client(profile: ConnectionProfile, credentials: CredentialPayload) = JsonApiClient(
        endpoint(profile), basePath = "api/v2", defaultHeaders = mapOf("X-API-Key" to required(credentials.apiToken, "Plesk API key")),
        secretValues = listOf(credentials.apiToken, credentials.password),
    )

    private suspend fun rest(profile: ConnectionProfile, credentials: CredentialPayload, method: String, path: String, body: JsonElement? = null): JsonElement {
        val api = client(profile, credentials)
        val raw = when (method) {
            "GET" -> api.request(method, path.removePrefix("/"))
            "DELETE" -> api.request(method, path.removePrefix("/"))
            else -> api.request(method, path.removePrefix("/"), body?.toString() ?: "{}")
        }
        if (raw.isBlank()) return JsonObject(emptyMap())
        val parsed = try { hostingJson.parseToJsonElement(raw) } catch (_: Throwable) { throw IllegalStateException("Plesk returned an invalid response") }
        return parsed
    }

    private suspend fun xml(profile: ConnectionProfile, credentials: CredentialPayload, packet: String): String = JsonApiClient(
        endpoint(profile), secretValues = listOf(credentials.apiToken, credentials.password),
    ).request(
        "POST", "enterprise/control/agent.php", packet,
        mapOf("KEY" to required(credentials.apiToken, "Plesk API key"), "Content-Type" to "text/xml", "Accept" to "text/xml"),
    ).also { response ->
        pleskXmlFailure(response)?.let { throw IllegalStateException(it) }
    }

    private suspend fun cli(profile: ConnectionProfile, credentials: CredentialPayload, command: String, args: List<String>): JsonElement {
        val result = rest(profile, credentials, "POST", "/cli/$command/call", buildJsonObject { put("params", JsonArray(args.map { JsonPrimitive(it) })) })
        val code = number(result, "code") ?: throw IllegalStateException("Plesk returned no status for the $command command")
        if (code != 0.0) throw IllegalStateException(text(result, "stderr", "stdout") ?: "Plesk command failed")
        return result
    }

    private suspend fun findDomain(profile: ConnectionProfile, credentials: CredentialPayload, scope: String): JsonObject {
        val needle = scope.trim('/')
        return objectRows(rest(profile, credentials, "GET", "/domains"), "domains")
            .firstOrNull {
                text(it, "id") == needle || text(it, "name", "domain_name")?.equals(needle, ignoreCase = true) == true
            }
            ?: throw IllegalArgumentException("Plesk domain root not found")
    }

    private suspend fun requireListedService(profile: ConnectionProfile, credentials: CredentialPayload, name: String): String {
        val packet = xml(profile, credentials, "<packet><server><get><services_state/></get></server></packet>")
        val listed = xmlElements(packet, "srv").mapNotNull { service ->
            xmlText(service, "id")?.takeIf { xmlText(service, "state") != "none" }
        }
        return listed.firstOrNull { it == name }
            ?: throw IllegalArgumentException("This Plesk service is not currently listed as available")
    }

    private fun pleskDomainContent(payload: JsonElement): FeatureContent = FeatureContent(
        "Domains and subscriptions",
        objectRows(payload, "domains").mapIndexed { index, row ->
            val id = text(row, "id", "domain_id") ?: index.toString()
            val name = text(row, "name", "domain_name") ?: id
            val hosting = row["hosting_settings"] ?: row["hosting"] ?: row["physicalHosting"]
            val owner = row["owner_client"]
            val status = text(row, "status", "state")
            FeatureItem(
                id = id,
                title = name,
                subtitle = listOfNotNull(text(owner, "login", "username") ?: text(row, "owner_login"), text(row, "hosting_type", "type"))
                    .joinToString(" · ").ifBlank { null },
                status = status,
                fields = mapOfNotNull(
                    "Domain" to name,
                    "Customer" to (text(owner, "login", "username") ?: text(row, "owner_login")),
                    "Status" to status,
                    "Hosting type" to text(row, "hosting_type", "type"),
                    "IP address" to text(row, "ip", "ip_address", "ipaddr"),
                    "Document root" to text(hosting, "www_root", "document_root", "docroot"),
                    "PHP version" to text(hosting, "php_handler_id", "php_version", "php"),
                    "SSL" to flag(hosting, "ssl", "ssl_enabled")?.let { if (it) "Enabled" else "Disabled" },
                    "FTP username" to text(hosting, "ftp_login", "ftp_username"),
                    "Created" to text(row, "created_at", "created", "creation_date"),
                ),
            )
        },
    )

    private fun pleskClientsContent(payload: JsonElement): FeatureContent = FeatureContent(
        "Customers and users",
        objectRows(payload, "clients").mapIndexed { index, row ->
            val id = text(row, "id", "client_id") ?: index.toString()
            val login = text(row, "login", "username") ?: id
            val status = text(row, "status", "state") ?: flag(row, "suspended")?.let { if (it) "suspended" else "active" }
            FeatureItem(
                id = id,
                title = text(row, "name", "company") ?: login,
                subtitle = text(row, "email", "contact_email"),
                status = status,
                fields = mapOfNotNull(
                    "Login" to login,
                    "Name" to text(row, "name", "company"),
                    "Email" to text(row, "email", "contact_email"),
                    "Status" to status,
                    "Type" to text(row, "type", "role"),
                    "Phone" to text(row, "phone", "phone_number"),
                    "Created" to text(row, "created_at", "created"),
                ),
            )
        },
    )

    private suspend fun domainBackupPath(profile: ConnectionProfile, credentials: CredentialPayload, scope: String, archiveName: String): String {
        val domain = findDomain(profile, credentials, scope)
        val domainName = safeFileName(required(text(domain, "name", "domain_name"), "Domain name"), "Domain name")
        val ownerObject = domain["owner_client"]
        var ownerLogin = text(ownerObject, "login", "username") ?: text(domain, "owner_login", "owner")
        val ownerId = text(ownerObject, "id") ?: text(domain, "owner_client_id", "owner_id")
        if (ownerLogin.isNullOrBlank() && ownerId != null) {
            val clients = objectRows(rest(profile, credentials, "GET", "/clients"), "clients")
            ownerLogin = clients.firstOrNull { text(it, "id") == ownerId }?.let { text(it, "login", "username") }
                ?: throw IllegalStateException("Could not resolve the Plesk customer that owns $domainName")
        }
        val root = if (ownerLogin.isNullOrBlank() || ownerLogin.equals("admin", ignoreCase = true)) {
            "domains/$domainName"
        } else {
            "clients/${safeFileName(ownerLogin, "Customer login")}/domains/$domainName"
        }
        return "/var/lib/psa/dumps/$root/${safeFileName(archiveName, "Backup archive")}" 
    }

    override suspend fun verify(profile: ConnectionProfile, credentials: CredentialPayload): InfraResult<Verification> = apiResult {
        var verifiedCredentials = credentials
        var exchangedCredentials: CredentialPayload? = null
        if (credentials.apiToken.isBlank()) {
            val login = required(credentials.username, "Plesk administrator username")
            val password = required(credentials.password, "Plesk administrator password")
            val response = JsonApiClient(
                endpoint(profile),
                defaultHeaders = mapOf("Authorization" to basicAuthorization(login, password)),
                secretValues = listOf(password),
            ).request("POST", "api/v2/auth/keys", buildJsonObject { put("description", "InfraOps Mobile") }.toString())
            val key = try {
                text(hostingJson.parseToJsonElement(response), "key")
            } catch (_: Throwable) {
                null
            } ?: throw IllegalStateException("Plesk did not return an API key")
            verifiedCredentials = CredentialPayload(apiToken = key)
            exchangedCredentials = verifiedCredentials
        }
        val server = rest(profile, verifiedCredentials, "GET", "/server")
        val persistedCredentials = CredentialPayload(apiToken = verifiedCredentials.apiToken)
        Verification(
            suggestedName = text(server, "hostname") ?: profile.displayName,
            normalizedEndpoint = endpoint(profile).endpoint,
            productVersion = text(server, "panel_version", "version"),
            credentialsAfterVerification = if (exchangedCredentials != null || credentials.password.isNotBlank()) persistedCredentials else null,
        )
    }

    override suspend fun loadSummary(profile: ConnectionProfile, credentials: CredentialPayload): InfraResult<ProductSummary> = apiResult {
        val stat = xml(profile, credentials, "<packet><server><get><stat/></get></server></packet>")
        val memTotal = xmlNumber(stat, "mem", "total")
        val memUsed = xmlNumber(stat, "mem", "used")
        val diskDevices = xmlElements(xmlSection(stat, "diskspace"), "device")
        val diskTotal = diskDevices.sumOf { xmlNumber(it, "total") ?: 0.0 }
        val diskUsed = diskDevices.sumOf { xmlNumber(it, "used") ?: 0.0 }
        val load = listOf("l1", "l5", "l15").mapNotNull { xmlNumber(stat, "load_avg", it)?.div(100.0) }
        ProductSummary.Machine(MachineSummary(
            cpuPercent = DataValue.Missing,
            cpuLabel = xmlText(stat, "other", "cpu")?.let { DataValue.Available(it) } ?: DataValue.Missing,
            memoryUsedBytes = memUsed?.let { DataValue.Available(it.toLong()) } ?: DataValue.Missing,
            memoryTotalBytes = memTotal?.let { DataValue.Available(it.toLong()) } ?: DataValue.Missing,
            diskUsedBytes = diskUsed.takeIf { it > 0 }?.let { DataValue.Available(it.toLong()) } ?: DataValue.Missing,
            diskTotalBytes = diskTotal.takeIf { it > 0 }?.let { DataValue.Available(it.toLong()) } ?: DataValue.Missing,
            loadAverage = load.takeIf { it.isNotEmpty() }?.joinToString(" · ")?.let { DataValue.Available(it) } ?: DataValue.Missing,
            counts = listOfNotNull(
                runCatching { ResourceCount("Domains", DataValue.Available(objectRows(rest(profile, credentials, "GET", "/domains"), "domains").size)) }.getOrNull(),
                runCatching { ResourceCount("Customers", DataValue.Available(objectRows(rest(profile, credentials, "GET", "/clients"), "clients").size)) }.getOrNull(),
            ),
        ))
    }

    override suspend fun loadFeature(profile: ConnectionProfile, credentials: CredentialPayload, featureId: String): InfraResult<FeatureContent> = apiResult {
        when (featureId) {
            "overview" -> {
                val server = rest(profile, credentials, "GET", "/server")
                val stat = xml(profile, credentials, "<packet><server><get><stat/></get></server></packet>")
                FeatureContent("Server overview", fields = mapOfNotNull(
                    "Hostname" to text(server, "hostname"), "Plesk" to text(server, "panel_version", "version"),
                    "Load" to listOf("l1", "l5", "l15").mapNotNull { xmlNumber(stat, "load_avg", it)?.div(100.0)?.toString() }.takeIf { it.isNotEmpty() }?.joinToString(" · "),
                    "Memory used" to xmlText(stat, "mem", "used"),
                ))
            }
            "services" -> {
                val packet = xml(profile, credentials, "<packet><server><get><services_state/></get></server></packet>")
                FeatureContent("Services", xmlElements(packet, "srv").mapNotNull { srv ->
                    val name = xmlText(srv, "id") ?: return@mapNotNull null
                    val state = xmlText(srv, "state") ?: "unknown"
                    if (state == "none") null else FeatureItem(name, xmlText(srv, "title") ?: name, status = state)
                })
            }
            "domains" -> pleskDomainContent(rest(profile, credentials, "GET", "/domains"))
            "users" -> pleskClientsContent(rest(profile, credentials, "GET", "/clients"))
            "email" -> {
                val domains = objectRows(rest(profile, credentials, "GET", "/domains"), "domains")
                val warnings = mutableListOf<String>()
                val mailboxes = domains.flatMap { domain ->
                    val id = text(domain, "id") ?: return@flatMap emptyList()
                    val name = text(domain, "name", "domain_name") ?: id
                    runCatching {
                        val packet = xml(profile, credentials, "<packet><mail><get_info><filter><site-id>${xmlEscape(id)}</site-id></filter><mailbox/></get_info></mail></packet>")
                        xmlElements(packet, "mailname").map { mailbox ->
                            val username = xmlText(mailbox, "name") ?: ""
                            val address = if ('@' in username) username else "$username@$name"
                            val quotaBytes = xmlText(mailbox, "mailbox", "quota")?.toLongOrNull()
                            val enabled = xmlText(mailbox, "mailbox", "enabled")
                            FeatureItem(
                                address,
                                address,
                                listOfNotNull(name, quotaBytes?.takeIf { it > 0 }?.let { "${it / 1_048_576} MB" }).joinToString(" · "),
                                if (enabled == "false") "disabled" else "active",
                                mapOfNotNull(
                                    "Email" to address,
                                    "Domain" to name,
                                    "Status" to if (enabled == "false") "disabled" else "active",
                                    "Quota" to quotaBytes?.takeIf { it >= 0 }?.let { "${it / 1_048_576} MB" },
                                    "Antivirus" to xmlText(mailbox, "antivir"),
                                ),
                            )
                        }
                    }.onFailure { error ->
                        warnings += "$name mailboxes unavailable: ${error.message ?: "Plesk API request failed"}"
                    }.getOrDefault(emptyList())
                }
                FeatureContent(
                    "Email accounts",
                    mailboxes,
                    warning = warnings.takeIf { it.isNotEmpty() }?.take(5)?.joinToString(" "),
                )
            }
            "files" -> {
                val domains = objectRows(rest(profile, credentials, "GET", "/domains"), "domains")
                FeatureContent("Domain roots", domains.mapNotNull { domain ->
                    val id = text(domain, "id") ?: return@mapNotNull null
                    val name = text(domain, "name", "domain_name") ?: id
                    FeatureItem("/$name", name, "httpdocs", "domain root")
                }, warning = "Files are scoped to a domain root. Plesk does not provide archive creation or extraction.")
            }
            "backups" -> {
                val response = cli(profile, credentials, "backup-storage", listOf("--list-backups", "server"))
                val stdout = text(response, "stdout") ?: ""
                val backups = parsePleskBackupRows(stdout, "server").toMutableList()
                val warnings = mutableListOf<String>()
                val domains = objectRows(rest(profile, credentials, "GET", "/domains"), "domains")
                for (domain in domains) {
                    val name = text(domain, "name", "domain_name") ?: continue
                    val result = runCatching { cli(profile, credentials, "backup-storage", listOf("--list-backups", "server", "-subscription", name)) }
                    if (result.isFailure) warnings += "$name backup listing unavailable"
                    val rows = parsePleskBackupRows(text(result.getOrNull(), "stdout") ?: "", name)
                    backups.addAll(rows.filter { item -> backups.none { existing -> existing.subtitle == item.subtitle && existing.title == item.title } })
                }
                FeatureContent("Backups", backups, warning = warnings.takeIf { it.isNotEmpty() }?.take(5)?.joinToString(" "))
            }
            "terminal" -> FeatureContent("SSH terminal", warning = "Plesk has no terminal session endpoint in the panel API. Configure an SSH connection to use a terminal.")
            else -> if (featureId.startsWith("files:")) {
                val parts = featureId.removePrefix("files:").split(':', limit = 2)
                val scope = required(parts.firstOrNull(), "Domain root")
                val domain = findDomain(profile, credentials, scope)
                val domainId = required(text(domain, "id"), "Plesk domain id")
                val domainName = text(domain, "name", "domain_name") ?: scope.trim('/')
                val path = parts.getOrNull(1)?.takeIf { it.isNotBlank() } ?: "/$domainName/httpdocs"
                val relative = pleskRelativePath(domainName, path)
                val entries = rest(profile, credentials, "GET", "/domains/${domainId.encodeURLParameter()}/fs/list?path=${relative.encodeURLParameter()}")
                rowsToContent("Files · $domainName", entries, "files", "items", "data")
            } else throw IllegalArgumentException("Unknown Plesk feature: $featureId")
        }
    }

    override suspend fun performAction(profile: ConnectionProfile, credentials: CredentialPayload, action: PanelAction): InfraResult<ActionReceipt> = apiResult {
        confirmed(action)
        val id = action.targetId.orEmpty()
        when (action.id) {
            "service.start", "service.stop", "service.restart" -> {
                val service = requireListedService(profile, credentials, required(id, "Service"))
                val verb = when (action.id) { "service.start" -> "--start"; "service.stop" -> "--stop"; else -> "--restart" }
                cli(profile, credentials, "service", listOf(verb, service))
                val refreshed = runCatching {
                    xml(profile, credentials, "<packet><server><get><services_state/></get></server></packet>")
                }.getOrNull().orEmpty()
                val stateRow = xmlElements(refreshed, "srv").firstOrNull { xmlText(it, "id") == service }
                val observed = normalizeServiceState(xmlText(stateRow.orEmpty(), "state"))
                val expected = if (action.id == "service.stop") "stopped" else "running"
                val reached = observed == expected
                ActionReceipt(
                    message = when {
                        reached -> "Service action completed; $service is $observed"
                        observed != null -> "Service action was accepted; refreshed state for $service is $observed"
                        else -> "Service action was accepted; refreshed state for $service is unavailable"
                    },
                    completed = reached,
                )
            }
            "domain.suspend", "domain.resume" -> {
                val encoded = required(id, "Domain").encodeURLParameter()
                val status = if (action.id == "domain.suspend") "suspended" else "active"
                rest(profile, credentials, "PUT", "/domains/$encoded/status", buildJsonObject { put("status", status) })
                receipt("Domain status changed")
            }
            "domain.delete" -> { rest(profile, credentials, "DELETE", "/domains/${required(id, "Domain").encodeURLParameter()}"); receipt("Domain deleted") }
            "domain.create" -> {
                val body = buildJsonObject {
                    put("name", required(param(action, "domain_name", "name", "domain"), "Domain name")); put("hosting_type", "virtual")
                    val ownerLogin = param(action, "owner_login", "ownerLogin")
                    val owner = param(action, "user_id", "owner_id") ?: ownerLogin?.let { login ->
                        if (login.toLongOrNull() != null) login
                        else objectRows(rest(profile, credentials, "GET", "/clients"), "clients")
                            .firstOrNull { text(it, "login") == login }
                            ?.let { text(it, "id") }
                            ?: throw IllegalArgumentException("Plesk customer was not found")
                    }
                    if (owner != null) put("owner_client", buildJsonObject { put("id", owner.toLongOrNull() ?: throw IllegalArgumentException("Plesk customer id must be numeric")) })
                    put("hosting_settings", buildJsonObject {
                        put("ftp_login", required(param(action, "ftp_login"), "FTP username")); put("ftp_password", required(param(action, "ftp_password"), "FTP password"))
                    })
                }
                rest(profile, credentials, "POST", "/domains", body)
                receipt("Domain created")
            }
            "user.create" -> {
                rest(profile, credentials, "POST", "/clients", buildJsonObject {
                    val username = required(param(action, "username", "login"), "Customer login")
                    put("name", param(action, "name") ?: username); put("login", username); put("password", required(param(action, "password"), "Password"))
                    put("email", required(param(action, "email"), "Email")); put("type", "customer")
                })
                receipt("Customer created")
            }
            "user.suspend", "user.resume", "user.delete" -> {
                val encoded = required(id, "Customer").encodeURLParameter()
                when (action.id) {
                    "user.suspend" -> rest(profile, credentials, "PUT", "/clients/$encoded/suspend")
                    "user.resume" -> rest(profile, credentials, "PUT", "/clients/$encoded/activate")
                    else -> rest(profile, credentials, "DELETE", "/clients/$encoded")
                }
                receipt("Customer action completed")
            }
            "email.create", "email.delete", "email.suspend", "email.resume", "email.password" -> {
                val emailId = if (action.id == "email.create") required(param(action, "email") ?: id, "Email address") else required(id, "Email account")
                if (action.id == "email.create") {
                    val parts = emailAddressParts(emailId)
                    findDomain(profile, credentials, parts.domain)
                }
                val quotaInput = param(action, "quota_mb", "quotaMb", "quota")
                val quotaMb = quotaInput?.toIntOrNull()
                require(quotaInput.isNullOrBlank() || quotaMb != null) { "Mailbox quota must be a whole number of megabytes" }
                require(quotaMb == null || quotaMb >= 0) { "Mailbox quota cannot be negative" }
                val args = when (action.id) {
                    "email.create" -> listOf("--create", emailId, "-passwd", required(param(action, "password"), "Password"), "-mailbox", "true")
                    "email.delete" -> listOf("--remove", emailId)
                    "email.suspend" -> listOf("--update", emailId, "-mailbox", "false")
                    "email.resume" -> listOf("--update", emailId, "-mailbox", "true")
                    else -> listOf("--update", emailId, "-passwd", required(param(action, "password"), "Password"))
                }
                cli(profile, credentials, "mail", args)
                if (action.id == "email.create" && quotaMb != null && quotaMb > 0) {
                    try {
                        cli(profile, credentials, "mail", listOf("--update", emailId, "-mbox_quota", "${quotaMb}M"))
                    } catch (error: Throwable) {
                        throw IllegalStateException(
                            "Mailbox $emailId was created, but its quota could not be applied: ${error.message ?: "Plesk rejected the quota"}",
                        )
                    }
                }
                receipt("Email action completed")
            }
            "file.delete" -> {
                val path = required(param(action, "path") ?: id, "File path")
                val domain = findDomain(profile, credentials, required(param(action, "domain_id", "scope"), "Domain root"))
                val domainId = required(text(domain, "id"), "Plesk domain id")
                val domainName = text(domain, "name", "domain_name") ?: ""
                val relative = pleskRelativePath(domainName, path)
                rest(profile, credentials, "DELETE", "/domains/${domainId.encodeURLParameter()}/fs?path=${relative.encodeURLParameter()}")
                receipt("File deleted")
            }
            "file.rename" -> {
                val domain = findDomain(profile, credentials, required(param(action, "domain_id", "scope"), "Domain root"))
                val domainId = required(text(domain, "id"), "Plesk domain id")
                val domainName = text(domain, "name", "domain_name") ?: ""
                val source = pleskRelativePath(domainName, required(param(action, "path") ?: id, "File path"))
                val parent = source.substringBeforeLast('/', "..")
                val name = safeFileName(required(param(action, "new_name", "newName"), "New name"), "New name")
                val destination = if (parent == "..") "../$name" else "$parent/$name"
                rest(profile, credentials, "POST", "/domains/${domainId.encodeURLParameter()}/fs/move", buildJsonObject {
                    put("source", source); put("destination", destination); put("overwrite", false)
                })
                receipt("File renamed")
            }
            "file.create" -> {
                val domain = findDomain(profile, credentials, required(param(action, "domain_id", "scope", "user_id"), "Domain root"))
                val domainId = required(text(domain, "id"), "Plesk domain id")
                val domainName = text(domain, "name", "domain_name") ?: ""
                val parent = param(action, "path") ?: "/$domainName/httpdocs"
                val leaf = safeFileName(required(param(action, "name"), "File name"))
                val target = "${parent.trimEnd('/')}/$leaf"
                val relative = pleskRelativePath(domainName, target)
                if (param(action, "type") == "folder") {
                    rest(profile, credentials, "POST", "/domains/${domainId.encodeURLParameter()}/fs/mkdir?path=${relative.encodeURLParameter()}")
                    receipt("Directory created")
                } else {
                    client(profile, credentials).request("PUT", "domains/${domainId.encodeURLParameter()}/fs/content?path=${relative.encodeURLParameter()}", param(action, "content") ?: "", mapOf("X-API-Key" to required(credentials.apiToken, "Plesk API key"), "Content-Type" to "text/plain"))
                    receipt("File created")
                }
            }
            "file.write", "file.upload" -> {
                val domain = findDomain(profile, credentials, required(param(action, "domain_id", "scope"), "Domain root"))
                val domainId = required(text(domain, "id"), "Plesk domain id")
                val domainName = text(domain, "name", "domain_name") ?: ""
                val path = pleskRelativePath(domainName, required(param(action, "path") ?: id, "File path"))
                client(profile, credentials).request("PUT", "domains/${domainId.encodeURLParameter()}/fs/content?path=${path.encodeURLParameter()}", param(action, "content") ?: "", mapOf("X-API-Key" to required(credentials.apiToken, "Plesk API key"), "Content-Type" to "text/plain"))
                receipt("File saved")
            }
            "file.read", "file.download" -> {
                val domain = findDomain(profile, credentials, required(param(action, "domain_id", "scope"), "Domain root"))
                val domainId = required(text(domain, "id"), "Plesk domain id")
                val domainName = text(domain, "name", "domain_name") ?: ""
                val path = pleskRelativePath(domainName, required(param(action, "path") ?: id, "File path"))
                val content = client(profile, credentials).request("GET", "domains/${domainId.encodeURLParameter()}/fs/content?path=${path.encodeURLParameter()}", headers = mapOf("X-API-Key" to required(credentials.apiToken, "Plesk API key")))
                ActionReceipt(message = content, completed = true)
            }
            "file.copy", "file.move" -> {
                val domain = findDomain(profile, credentials, required(param(action, "domain_id", "scope"), "Domain root"))
                val domainId = required(text(domain, "id"), "Plesk domain id")
                val domainName = text(domain, "name", "domain_name") ?: ""
                val sources = stringList(action, "source_paths")
                if (sources.isEmpty()) throw IllegalArgumentException("Select at least one file")
                val destination = pleskRelativePath(domainName, required(param(action, "destination_path", "destination"), "Destination path"))
                for (source in sources) {
                    val relative = pleskRelativePath(domainName, source)
                    rest(profile, credentials, "POST", "/domains/${domainId.encodeURLParameter()}/fs/${if (action.id == "file.copy") "copy" else "move"}", buildJsonObject {
                        put("source", relative); put("destination", destination); put("overwrite", paramBoolean(action, "overwrite", true))
                    })
                }
                receipt("File operation completed")
            }
            "file.permissions" -> {
                val domain = findDomain(profile, credentials, required(param(action, "domain_id", "scope"), "Domain root"))
                val domainId = required(text(domain, "id"), "Plesk domain id")
                val domainName = text(domain, "name", "domain_name") ?: ""
                val path = pleskRelativePath(domainName, required(param(action, "path") ?: id, "File path"))
                val mode = normalizedFileMode(required(param(action, "permissions"), "Permissions"))
                rest(profile, credentials, "PUT", "/domains/${domainId.encodeURLParameter()}/fs/chmod?path=${path.encodeURLParameter()}", buildJsonObject { put("mode", mode) })
                receipt("Permissions updated")
            }
            "backup.create" -> {
                val requestedScope = param(action, "scope")?.trim().orEmpty()
                val selectedScope = requestedScope.takeUnless { it.isBlank() || it.equals("server", ignoreCase = true) }
                val selectedIds = (stringList(action, "domain_ids") + listOfNotNull(param(action, "domain_id", "domainId", "domain")) + listOfNotNull(selectedScope)).distinct()
                if (selectedIds.isEmpty()) {
                    val args = buildList {
                        add("--server")
                        if (paramBoolean(action, "incremental")) add("-incremental")
                        param(action, "name")?.let { addAll(listOf("-description", it)) }
                    }
                    cli(profile, credentials, "pleskbackup", args)
                } else {
                    val domains = objectRows(rest(profile, credentials, "GET", "/domains"), "domains")
                    for (selected in selectedIds) {
                        val domain = domains.firstOrNull {
                            text(it, "id") == selected || text(it, "name", "domain_name")?.equals(selected, ignoreCase = true) == true
                        } ?: throw IllegalArgumentException("Selected Plesk domain was not found")
                        val domainId = required(text(domain, "id"), "Plesk domain id")
                        val args = buildList {
                            addAll(listOf("--domains-id", domainId))
                            if (paramBoolean(action, "incremental")) add("-incremental")
                            param(action, "name")?.let { addAll(listOf("-description", it)) }
                        }
                        cli(profile, credentials, "pleskbackup", args)
                    }
                }
                // pleskbackup runs synchronously through the CLI endpoint; a successful
                // return means the selected scope(s) have completed their backup.
                receipt(if (selectedIds.isEmpty()) "Server backup completed" else "Domain backup completed")
            }
            "backup.restore" -> {
                requireExplicitConfirmation(action, "Confirm restoring this Plesk backup")
                val target = required(param(action, "filename") ?: action.targetId, "Backup filename")
                val parts = target.split(':', limit = 3)
                val scope = if (parts.size == 3 && parts[0] == "backup") parts[1] else null
                val archiveName = if (scope != null) parts[2] else target
                val archivePath = when {
                    scope == "server" -> "/var/lib/psa/dumps/${safeFileName(archiveName, "Backup archive")}" 
                    scope != null -> domainBackupPath(profile, credentials, scope, archiveName)
                    archiveName.startsWith("/var/lib/psa/dumps/") -> {
                        require(archiveName.split('/').none { it == "." || it == ".." }) { "Backup path cannot leave the Plesk dump directory" }
                        archiveName
                    }
                    archiveName.startsWith('/') -> throw IllegalArgumentException("Backup path must be inside /var/lib/psa/dumps")
                    else -> "/var/lib/psa/dumps/${safeFileName(archiveName, "Backup archive")}" 
                }
                require(archivePath.endsWith(".xml", ignoreCase = true) && archivePath.contains("backup_info_")) {
                    "Select a Plesk backup archive from the list"
                }
                val requestedDomains = stringList(action, "domain_names")
                val domains = if (scope != null && scope != "server" && requestedDomains.isEmpty()) listOf(scope) else requestedDomains
                val checkedDomains = domains.map { name ->
                    val domain = findDomain(profile, credentials, name)
                    required(text(domain, "name", "domain_name"), "Plesk domain name")
                }.distinct()
                if (scope != null && scope != "server") {
                    require(checkedDomains.all { it.equals(scope, ignoreCase = true) }) {
                        "A domain-scoped backup can restore only its own domain"
                    }
                }
                val args = buildList {
                    addAll(listOf("--restore", archivePath, "-level", if (checkedDomains.isEmpty()) "server" else "domains"))
                    if (checkedDomains.isNotEmpty()) addAll(listOf("-filter", "list:${checkedDomains.joinToString(",")}"))
                    add("-async")
                }
                val result = cli(profile, credentials, "pleskrestore", args)
                val taskId = text(result, "stdout")?.trim()?.takeIf { value -> Regex("^\\d+$").matches(value) }
                    ?: throw IllegalStateException("Plesk did not return a restore task id")
                ActionReceipt(
                    operationId = taskId,
                    message = "Plesk restore queued",
                    completed = false,
                    operationType = OperationType.PLESK_RESTORE,
                )
            }
            "backup.delete" -> unsupported("Plesk does not expose backup deletion")
            "file.archive", "file.extract" -> unsupported("Plesk does not expose file archive or extraction operations")
            "terminal.open" -> unsupported("Plesk panel APIs do not expose terminal sessions")
            else -> unsupported("Plesk action is not supported: ${action.id}")
        }
    }

    override suspend fun pollOperation(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
        operationId: String,
        operationType: String?,
        metadata: Map<String, String>,
    ): InfraResult<OperationStatus> = apiResult {
        if (operationType != OperationType.PLESK_RESTORE) unsupported("Plesk does not support polling this operation")
        val taskId = required(operationId, "Plesk restore task id")
        require(Regex("^\\d+$").matches(taskId)) { "Invalid Plesk restore task id" }
        // The CLI exit code is the status: 200 means still running, 204 means
        // finished. Do not pass this request through cli(), which treats any
        // non-zero status as an error.
        val response = rest(profile, credentials, "POST", "/cli/pleskrestore/call", buildJsonObject {
            put("params", JsonArray(listOf(JsonPrimitive("--get-restore-task-status"), JsonPrimitive(taskId))))
        })
        val code = number(response, "code")?.toInt()
            ?: throw IllegalStateException("Plesk returned no status for restore task $taskId")
        val stdout = text(response, "stdout").orEmpty()
        val stderr = text(response, "stderr").orEmpty()
        when {
            code == 200 -> {
                val current = Regex("(?is)<current-object[^>]*>([^<]+)</current-object>")
                    .find(stdout)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() }
                OperationStatus(
                    operationId = taskId,
                    state = OperationState.RUNNING,
                    message = current?.let { "Restoring $it" } ?: "Plesk restore is running",
                    details = mapOfNotNull("Current object" to current),
                )
            }
            code == 204 && Regex("(?i)status=\"error\"").containsMatchIn(stdout) -> OperationStatus(
                operationId = taskId,
                state = OperationState.FAILED,
                message = "Plesk restore finished with errors; check the panel log",
            )
            code == 204 && Regex("(?i)status=\"warnings\"").containsMatchIn(stdout) -> OperationStatus(
                operationId = taskId,
                state = OperationState.SUCCEEDED,
                message = "Plesk restore completed with warnings",
            )
            code == 204 -> OperationStatus(
                operationId = taskId,
                state = OperationState.SUCCEEDED,
                message = "Plesk restore completed",
            )
            Regex("(?i)no task found").containsMatchIn("$stdout $stderr") -> OperationStatus(
                operationId = taskId,
                state = OperationState.FAILED,
                message = "Plesk restore task $taskId was not found",
            )
            else -> OperationStatus(
                operationId = taskId,
                state = OperationState.UNKNOWN,
                message = "Plesk returned task status code $code",
                details = mapOfNotNull("CLI output" to stdout.takeIf { it.isNotBlank() }, "CLI error" to stderr.takeIf { it.isNotBlank() }),
            )
        }
    }

    private fun receipt(message: String) = ActionReceipt(message = message, completed = true)
}

/** cPanel/WHM adapter. WHM is server-scoped; account operations use UAPI via cpanel_jsonapi_user. */
class CpanelAdapter : ProductAdapter {
    override val product = ProductId.CPANEL
    override val features = featuresFor(product)

    private fun endpoint(profile: ConnectionProfile) = profile.copy(endpoint = normalizeEndpoint(profile.endpoint, 2087))
    private val restartableServices = setOf("httpd", "exim", "imap", "mysql", "ftpd", "crond", "spamd")
    private data class CpanelAccountHome(val user: String, val path: String)

    private fun homePath(user: String, path: String, homeDirectory: String = "/home/${safeCpanelUser(user)}"): String {
        val account = safeCpanelUser(user)
        val clean = path.trim().replace('\\', '/')
        require('\u0000' !in clean) { "File path contains an invalid character" }
        val home = homeDirectory.trimEnd('/').ifBlank { "/home/$account" }
        val relative = when {
            clean == home || clean.startsWith("$home/") -> clean.removePrefix(home).trimStart('/')
            clean == "/$account" || clean.startsWith("/$account/") -> clean.removePrefix("/$account").trimStart('/')
            else -> clean.trimStart('/')
        }
        require(relative.split('/').none { it == "." || it == ".." }) { "File path cannot leave the cPanel account home directory" }
        return if (relative.isBlank()) home else "$home/$relative"
    }
    private fun accountFilePath(account: CpanelAccountHome, path: String, allowHome: Boolean = false): String =
        homePath(account.user, path, account.path).also { absolute ->
            require(allowHome || absolute != account.path) { "Select a path inside the cPanel account home directory" }
        }
    private suspend fun requireListedAccount(profile: ConnectionProfile, credentials: CredentialPayload, rawUser: String): CpanelAccountHome {
        val user = safeCpanelUser(rawUser)
        val accounts = objectRows(whm(profile, credentials, "listaccts"), "acct")
        val row = accounts.firstOrNull { text(it, "user") == user }
            ?: throw IllegalArgumentException("The selected cPanel account is not available on this server")
        val rawHome = text(row, "homedir", "home_dir", "home_directory") ?: "/home/$user"
        val home = rawHome.trim().replace('\\', '/').trimEnd('/').ifBlank { "/home/$user" }
        require(home.startsWith('/') && home != "/" && '\u0000' !in home && home.split('/').none { it == "." || it == ".." }) {
            "WHM returned an invalid home directory for this account"
        }
        return CpanelAccountHome(user, home)
    }
    private fun token(credentials: CredentialPayload): String {
        val raw = required(credentials.apiToken, "WHM API token")
        return if (':' in raw) raw else "${credentials.username.ifBlank { "root" }}:$raw"
    }
    private fun client(profile: ConnectionProfile, credentials: CredentialPayload) = JsonApiClient(
        endpoint(profile), defaultHeaders = mapOf("Authorization" to "whm ${token(credentials)}"),
        secretValues = listOf(credentials.apiToken, token(credentials), credentials.password),
    )

    private fun query(values: List<Pair<String, String>>): String = values.joinToString("&") { (key, value) -> "${key.encodeURLParameter()}=${value.encodeURLParameter()}" }

    private suspend fun whm(profile: ConnectionProfile, credentials: CredentialPayload, function: String, params: List<Pair<String, String>> = emptyList()): JsonElement {
        val path = "/json-api/${function}?" + query(listOf("api.version" to "1") + params)
        val parsed = hostingJson.parseToJsonElement(client(profile, credentials).request("GET", path.removePrefix("/")))
        val root = parsed as? JsonObject ?: throw IllegalStateException("WHM returned an invalid response")
        val metadata = root["metadata"] as? JsonObject ?: throw IllegalStateException("WHM returned no operation status")
        val success = number(metadata, "result") == 1.0
        if (!success) throw IllegalStateException(text(metadata, "reason") ?: "WHM API call failed: $function")
        return root["data"] ?: JsonObject(emptyMap())
    }

    private suspend fun uapi(profile: ConnectionProfile, credentials: CredentialPayload, user: String, module: String, function: String, params: List<Pair<String, String>> = emptyList()): JsonElement {
        val path = "/json-api/cpanel?" + query(listOf(
            "cpanel_jsonapi_user" to safeCpanelUser(user), "cpanel_jsonapi_apiversion" to "3", "cpanel_jsonapi_module" to module, "cpanel_jsonapi_func" to function,
        ) + params)
        val parsed = hostingJson.parseToJsonElement(client(profile, credentials).request("GET", path.removePrefix("/")))
        val root = parsed as? JsonObject ?: throw IllegalStateException("cPanel returned an invalid response")
        val result = root["result"] as? JsonObject ?: throw IllegalStateException(text(root, "error") ?: "cPanel UAPI call failed: $module::$function")
        if (number(result, "status") != 1.0) throw IllegalStateException(text(result, "errors", "message") ?: "cPanel UAPI call failed: $module::$function")
        return result["data"] ?: JsonArray(emptyList())
    }

    private suspend fun uapiPost(profile: ConnectionProfile, credentials: CredentialPayload, user: String, module: String, function: String, params: List<Pair<String, String>>): JsonElement {
        val values = listOf(
            "cpanel_jsonapi_user" to safeCpanelUser(user), "cpanel_jsonapi_apiversion" to "3", "cpanel_jsonapi_module" to module, "cpanel_jsonapi_func" to function,
        ) + params
        val form = query(values)
        val raw = client(profile, credentials).request(
            "POST", "json-api/cpanel", form,
            mapOf("Content-Type" to "application/x-www-form-urlencoded"),
        )
        val root = hostingJson.parseToJsonElement(raw) as? JsonObject ?: throw IllegalStateException("cPanel returned an invalid response")
        val result = root["result"] as? JsonObject ?: throw IllegalStateException(text(root, "error") ?: "cPanel UAPI call failed: $module::$function")
        if (number(result, "status") != 1.0) throw IllegalStateException(text(result, "errors", "message") ?: "cPanel UAPI call failed: $module::$function")
        return result["data"] ?: JsonArray(emptyList())
    }

    private suspend fun backupConfig(profile: ConnectionProfile, credentials: CredentialPayload): JsonObject {
        val data = whm(profile, credentials, "backup_config_get") as? JsonObject
            ?: throw IllegalStateException("WHM returned no scheduled backup configuration")
        return data["backup_config"] as? JsonObject ?: data
    }

    private fun backupPolicyFields(config: JsonObject): Map<String, String?> = mapOfNotNull(
        "Scheduled backups" to flag(config, "backupenable")?.let { if (it) "Enabled" else "Disabled" },
        "Backup type" to text(config, "backuptype"),
        "Backup directory" to text(config, "backupdir"),
        "Daily schedule" to flag(config, "backup_daily_enable")?.let { if (it) "Enabled" else "Disabled" },
        "Daily days" to text(config, "backupdays"),
        "Daily retention" to number(config, "backup_daily_retention")?.toInt()?.toString(),
        "Weekly schedule" to flag(config, "backup_weekly_enable")?.let { if (it) "Enabled" else "Disabled" },
        "Weekly day" to number(config, "backup_weekly_day")?.toInt()?.toString(),
        "Weekly retention" to number(config, "backup_weekly_retention")?.toInt()?.toString(),
        "Monthly schedule" to flag(config, "backup_monthly_enable")?.let { if (it) "Enabled" else "Disabled" },
        "Monthly dates" to text(config, "backup_monthly_dates"),
        "Monthly retention" to number(config, "backup_monthly_retention")?.toInt()?.toString(),
    )

    private suspend fun serverInformationRows(profile: ConnectionProfile, credentials: CredentialPayload): List<JsonObject> {
        val accounts = objectRows(whm(profile, credentials, "listaccts"), "acct")
        val user = accounts.firstOrNull { text(it, "user") != null && flag(it, "suspended") != true }
            ?.let { text(it, "user") }
            ?: accounts.firstOrNull()?.let { text(it, "user") }
            ?: throw IllegalStateException("ServerInformation requires an existing cPanel account")
        return objectRows(uapi(profile, credentials, user, "ServerInformation", "get_information"), "data")
    }

    private fun checkFileop(payload: JsonElement, operation: String) {
        val row = objectRows(payload).firstOrNull()
        text(row, "err")?.takeIf { it.isNotBlank() }?.let { throw IllegalStateException(it) }
        val output = text(row, "output").orEmpty()
        when {
            output.contains("does not support extracting", ignoreCase = true) -> unsupported("cPanel cannot extract this archive type")
            listOf("cannot find or open", "permission denied", "no such file", "not recoverable", "cannot open", "read error", "quota exceeded", "disk quota")
                .any { output.contains(it, ignoreCase = true) } -> throw IllegalStateException("$operation failed on the server")
        }
    }

    override suspend fun verify(profile: ConnectionProfile, credentials: CredentialPayload): InfraResult<Verification> = apiResult {
        var verifiedCredentials = credentials
        var exchangedCredentials: CredentialPayload? = null
        if (credentials.apiToken.isBlank()) {
            val login = required(credentials.username, "WHM administrator username")
            val password = required(credentials.password, "WHM administrator password")
            val tokenName = "infraops_mobile_${currentEpochMillis()}"
            val path = "/json-api/api_token_create?${query(listOf("api.version" to "1", "token_name" to tokenName))}"
            val response = JsonApiClient(
                endpoint(profile),
                defaultHeaders = mapOf("Authorization" to basicAuthorization(login, password)),
                secretValues = listOf(password),
            ).request("GET", path.removePrefix("/"))
            val root = try { hostingJson.parseToJsonElement(response) as? JsonObject } catch (_: Throwable) { null }
                ?: throw IllegalStateException("cPanel returned an invalid token response")
            val metadata = root["metadata"] as? JsonObject
            val tokenValue = text(root["data"], "token")
            if (number(metadata, "result") != 1.0 || tokenValue.isNullOrBlank()) {
                throw IllegalStateException(text(metadata, "reason") ?: "cPanel did not return an API token")
            }
            // WHM expects the login and generated token together in its auth value.
            verifiedCredentials = CredentialPayload(apiToken = "$login:$tokenValue")
            exchangedCredentials = verifiedCredentials
        }
        val host = whm(profile, verifiedCredentials, "gethostname")
        val version = runCatching { whm(profile, verifiedCredentials, "version") }.getOrNull()
        val persistedCredentials = CredentialPayload(apiToken = token(verifiedCredentials))
        Verification(
            suggestedName = text(host, "hostname") ?: profile.displayName,
            normalizedEndpoint = endpoint(profile).endpoint,
            productVersion = text(version, "version"),
            credentialsAfterVerification = if (exchangedCredentials != null || credentials.password.isNotBlank()) persistedCredentials else null,
        )
    }

    override suspend fun loadSummary(profile: ConnectionProfile, credentials: CredentialPayload): InfraResult<ProductSummary> = apiResult {
        val load = whm(profile, credentials, "systemloadavg")
        val disk = runCatching { whm(profile, credentials, "getdiskusage") }.getOrNull()
        val parts = objectRows(disk, "partition")
        val unique = parts.distinctBy { text(it, "disk", "mount") }
            .filterNot { text(it, "disk", "mount").orEmpty().startsWith("loop", ignoreCase = true) }
        val total = unique.sumOf { (number(it, "total") ?: 0.0) * 1024.0 }
        val used = unique.sumOf { (number(it, "used") ?: 0.0) * 1024.0 }
        val accounts = runCatching { whm(profile, credentials, "listaccts") }.getOrNull()
        ProductSummary.Machine(MachineSummary(
            cpuPercent = DataValue.Missing,
            cpuLabel = listOf("one", "five", "fifteen").mapNotNull { text(load, it) }.takeIf { it.isNotEmpty() }?.joinToString(" · ")?.let { DataValue.Available("Load $it") } ?: DataValue.Missing,
            diskUsedBytes = if (disk != null && unique.isNotEmpty()) DataValue.Available(used.toLong()) else DataValue.Missing,
            diskTotalBytes = if (disk != null && unique.isNotEmpty()) DataValue.Available(total.toLong()) else DataValue.Missing,
            loadAverage = listOf("one", "five", "fifteen").mapNotNull { text(load, it) }.takeIf { it.isNotEmpty() }?.joinToString(" · ")?.let { DataValue.Available(it) } ?: DataValue.Missing,
            counts = accounts?.let { listOf(ResourceCount("Accounts", DataValue.Available(objectRows(it, "acct").size))) } ?: emptyList(),
            attention = listOf("Instantaneous CPU and RAM byte totals are not provided by the WHM APIs."),
        ))
    }

    override suspend fun loadFeature(profile: ConnectionProfile, credentials: CredentialPayload, featureId: String): InfraResult<FeatureContent> = apiResult {
        when (featureId) {
            "overview" -> {
                val host = whm(profile, credentials, "gethostname")
                val version = runCatching { whm(profile, credentials, "version") }.getOrNull()
                val load = whm(profile, credentials, "systemloadavg")
                val diskResult = runCatching { whm(profile, credentials, "getdiskusage") }
                val diskPartitions = diskResult.getOrNull()?.let { payload ->
                    objectRows(payload, "partition").distinctBy { text(it, "disk", "mount") }
                        .filterNot { text(it, "disk", "mount").orEmpty().startsWith("loop", ignoreCase = true) }
                }.orEmpty()
                val memoryResult = runCatching { serverInformationRows(profile, credentials) }
                val memory = memoryResult.getOrNull()?.firstOrNull { text(it, "name")?.equals("Memory Used", ignoreCase = true) == true }
                    ?.let { text(it, "value")?.let { value -> "$value%" } }
                val swap = memoryResult.getOrNull()?.firstOrNull { text(it, "name")?.equals("Swap", ignoreCase = true) == true }
                    ?.let { text(it, "value")?.let { value -> "$value%" } }
                val cpuCount = memoryResult.getOrNull()?.firstOrNull { text(it, "name")?.equals("CPU Count", ignoreCase = true) == true }
                    ?.let { text(it, "value") }
                val diskTotalKb = diskPartitions.sumOf { number(it, "total") ?: 0.0 }
                val diskUsedKb = diskPartitions.sumOf { number(it, "used") ?: 0.0 }
                FeatureContent(
                    "Server overview",
                    fields = mapOfNotNull(
                        "Hostname" to text(host, "hostname"),
                        "cPanel" to text(version, "version"),
                        "Load average" to listOf("one", "five", "fifteen").mapNotNull { text(load, it) }.takeIf { it.isNotEmpty() }?.joinToString(" · "),
                        "CPU cores" to cpuCount,
                        "CPU usage" to "Unavailable from WHM API",
                        "Memory used" to memory,
                        "Swap used" to swap,
                        "Disk used" to if (diskResult.isSuccess && diskPartitions.isNotEmpty()) "${diskUsedKb.toLong()} / ${diskTotalKb.toLong()} KiB" else null,
                    ),
                    warning = buildList {
                        memoryResult.exceptionOrNull()?.let { add("Memory utilization unavailable: ${it.message ?: "ServerInformation could not be read"}") }
                        if (diskResult.isFailure) add("Disk usage unavailable: ${diskResult.exceptionOrNull()?.message ?: "WHM could not read disk usage"}")
                    }.takeIf { it.isNotEmpty() }?.joinToString(" "),
                )
            }
            "services" -> {
                val result = whm(profile, credentials, "servicestatus")
                FeatureContent("Services", objectRows(result, "service").mapNotNull { row ->
                    val id = text(row, "name") ?: return@mapNotNull null
                    if (id !in restartableServices) return@mapNotNull null
                    if (number(row, "installed") == 0.0 || (number(row, "enabled") == 0.0 && number(row, "running") != 1.0)) return@mapNotNull null
                    FeatureItem(id, text(row, "display_name") ?: id, status = if (number(row, "running") == 1.0) "running" else "stopped")
                }, warning = "WHM supports service restart and start via restartservice; it has no service stop operation.")
            }
            "domains" -> rowsToContent("Domains", whm(profile, credentials, "get_domain_info"), "domains")
            "users" -> rowsToContent("Accounts", whm(profile, credentials, "listaccts"), "acct")
            "email" -> {
                val rows = objectRows(whm(profile, credentials, "get_domain_info"), "domains")
                val users = rows.mapNotNull { text(it, "user") }.distinct()
                val warnings = mutableListOf<String>()
                val emails = users.flatMap { user ->
                    runCatching {
                        objectRows(uapi(profile, credentials, user, "Email", "list_pops_with_disk"), "pops").mapNotNull { row ->
                            val address = text(row, "email") ?: return@mapNotNull null
                            val status = if (flag(row, "suspended_login") == true || flag(row, "suspended_incoming") == true) "suspended" else "active"
                            val quotaMib = number(row, "diskquota", "quota")?.takeIf { it.isFinite() && it >= 0.0 }
                            val quotaBytes = quotaMib?.times(1_048_576.0)
                                ?.takeIf { it.isFinite() && it <= Long.MAX_VALUE.toDouble() }?.toLong()
                            val usedBytes = number(row, "_diskused", "diskused", "disk_used")
                                ?.takeIf { it.isFinite() && it >= 0.0 && it <= Long.MAX_VALUE.toDouble() }?.toLong()
                            FeatureItem(
                                address,
                                address,
                                text(row, "domain"),
                                status,
                                mapOfNotNull(
                                    "Email" to address,
                                    "Domain" to text(row, "domain"),
                                    "Account" to user,
                                    "Status" to status,
                                    "Quota" to quotaMib?.let { if (it == 0.0) "Unlimited" else "${it} MB" },
                                    "Disk used" to (usedBytes?.let { "$it bytes" } ?: text(row, "_diskused", "diskused", "disk_used")),
                                    "Quota bytes" to quotaBytes?.toString(),
                                    "Disk used bytes" to usedBytes?.toString(),
                                ),
                            )
                        }
                    }.onFailure { error ->
                        warnings += "$user mailbox listing unavailable: ${error.message ?: "cPanel API request failed"}"
                    }.getOrDefault(emptyList())
                }
                FeatureContent("Email accounts", emails, warning = warnings.takeIf { it.isNotEmpty() }?.take(5)?.joinToString(" "))
            }
            "files" -> {
                val rows = objectRows(whm(profile, credentials, "listaccts"), "acct")
                if (rows.none { text(it, "user") != null }) throw IllegalStateException("There are no cPanel accounts available for file browsing")
                FeatureContent("Account roots", rows.mapNotNull { row -> text(row, "user")?.let { FeatureItem("/$it", it, text(row, "domain") ?: "home", "account root") } },
                    warning = "Files are scoped to cPanel account home directories. cPanel archive extraction is supported; other archive formats may be rejected.")
            }
            "backups" -> {
                val accounts = objectRows(whm(profile, credentials, "listaccts"), "acct")
                val warnings = mutableListOf<String>()
                val backups = accounts.flatMap { row ->
                    val user = text(row, "user") ?: return@flatMap emptyList()
                    val result = runCatching {
                        objectRows(uapi(profile, credentials, user, "Backups", "listfullbackups"), "backups").mapNotNull { backup ->
                            val filename = text(backup, "file", "filename") ?: return@mapNotNull null
                            FeatureItem("full:$user/$filename", filename, user, "available")
                        }
                    }
                    if (result.isFailure) warnings += "$user backup artifacts unavailable"
                    result.getOrDefault(emptyList())
                }
                val archiveResult = runCatching { objectRows(whm(profile, credentials, "list_cparchive_files"), "quickrestore_files") }
                if (archiveResult.isFailure) warnings += "Server archive listing unavailable"
                val serverArchives = archiveResult.getOrDefault(emptyList())
                    .filter { text(it, "file")?.startsWith("cpmove-") == true }
                    .mapNotNull { archive ->
                        val file = text(archive, "file") ?: return@mapNotNull null
                        val user = text(archive, "user") ?: return@mapNotNull null
                        val path = text(archive, "path") ?: return@mapNotNull null
                        FeatureItem("srv:$user/$path/$file", file, user, "available")
                    }
                val scheduledResult = runCatching { objectRows(whm(profile, credentials, "backup_set_list"), "backup_set") }
                if (scheduledResult.isFailure) warnings += "Scheduled backup artifact listing unavailable"
                val scheduled = scheduledResult.getOrDefault(emptyList())
                    .flatMap { row ->
                        val user = text(row, "user") ?: return@flatMap emptyList()
                        val dates = (row["backup_date"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                        dates.map { date -> FeatureItem("date:$date:$user", "Scheduled backup · $date", user, "available") }
                    }
                val policyResult = runCatching { backupConfig(profile, credentials) }
                if (policyResult.isFailure) warnings += "Scheduled backup policy unavailable: ${policyResult.exceptionOrNull()?.message ?: "WHM could not read the configuration"}"
                FeatureContent(
                    "Backups",
                    backups + serverArchives + scheduled,
                    fields = policyResult.getOrNull()?.let(::backupPolicyFields).orEmpty(),
                    warning = (listOf("Account archives can be restored or deleted. Scheduled dated backups follow cPanel retention and cannot be deleted.") + warnings.take(5)).joinToString(" "),
                )
            }
            "terminal" -> FeatureContent("SSH terminal", warning = "WHM APIs do not create terminal sessions. Configure an SSH connection to use a terminal.")
            else -> if (featureId.startsWith("files:")) {
                val parts = featureId.removePrefix("files:").split(':', limit = 2)
                val account = requireListedAccount(profile, credentials, required(parts.firstOrNull(), "cPanel account"))
                val user = account.user
                val path = parts.getOrNull(1)?.takeIf { it.isNotBlank() }
                val directory = homePath(user, path ?: "", account.path)
                val entries = uapi(profile, credentials, user, "Fileman", "list_files", listOf("dir" to directory, "include_mime" to "0", "show_hidden" to "0", "check_leaf" to "0"))
                rowsToContent("Files · $user", entries, "files", "items", "data")
            } else throw IllegalArgumentException("Unknown cPanel feature: $featureId")
        }
    }

    override suspend fun performAction(profile: ConnectionProfile, credentials: CredentialPayload, action: PanelAction): InfraResult<ActionReceipt> = apiResult {
        confirmed(action)
        val target = action.targetId
        when (action.id) {
            "server.reboot" -> {
                whm(profile, credentials, "reboot")
                ActionReceipt(message = "WHM accepted the graceful reboot request", completed = false)
            }
            "service.start", "service.restart" -> {
                val service = required(target, "Service")
                require(service in restartableServices) { "This cPanel service is not offered for mobile restart" }
                whm(profile, credentials, "restartservice", listOf("service" to service))
                val refreshed = runCatching { objectRows(whm(profile, credentials, "servicestatus"), "service") }
                    .getOrNull().orEmpty()
                    .firstOrNull { text(it, "name") == service }
                val running = number(refreshed, "running")?.let { it == 1.0 }
                    ?: flag(refreshed, "running")
                ActionReceipt(
                    message = when (running) {
                        true -> "WHM accepted the ${action.id.substringAfter('.')} request; $service is running"
                        false -> "WHM accepted the ${action.id.substringAfter('.')} request; $service is currently stopped"
                        null -> "WHM accepted the ${action.id.substringAfter('.')} request; refreshed service state is unavailable"
                    },
                    completed = running == true,
                )
            }
            "service.stop" -> unsupported("The cPanel WHM API does not support stopping services")
            "domain.suspend", "domain.resume", "domain.delete" -> {
                val domains = objectRows(whm(profile, credentials, "get_domain_info"), "domains")
                val row = domains.firstOrNull { text(it, "domain") == target } ?: throw IllegalArgumentException("Domain not found")
                val user = required(text(row, "user"), "Account")
                when (action.id) {
                    "domain.suspend" -> whm(profile, credentials, "suspendacct", listOf("user" to user))
                    "domain.resume" -> whm(profile, credentials, "unsuspendacct", listOf("user" to user))
                    else -> when (text(row, "domain_type")) {
                        "main" -> whm(profile, credentials, "removeacct", listOf("user" to user))
                        "addon" -> api2(profile, credentials, user, "AddonDomain", "deladdondomain", listOf("domain" to required(target, "Domain")))
                        "sub" -> api2(profile, credentials, user, "SubDomain", "delsubdomain", listOf("domain" to required(target, "Domain")))
                        else -> throw IllegalStateException("cPanel did not identify this domain type; refusing to remove its account")
                    }
                }
                ActionReceipt(message = if (action.id == "domain.delete") "Domain removal completed" else "The owning cPanel account was ${if (action.id == "domain.suspend") "suspended" else "resumed"}.", completed = true)
            }
            "domain.create", "user.create" -> {
                val domain = required(param(action, "primary_domain", "domain", "domain_name"), "Primary domain")
                val username = safeCpanelUser(required(param(action, "username"), "cPanel username"))
                val password = required(param(action, "password"), "Password")
                whm(profile, credentials, "createacct", buildList {
                    add("username" to username); add("domain" to domain); add("password" to password)
                    param(action, "email")?.let { add("contactemail" to it) }; param(action, "plan", "plan_id")?.let { add("plan" to it) }
                })
                ActionReceipt(message = "cPanel account and primary domain created", completed = true)
            }
            "user.suspend", "user.resume", "user.delete" -> {
                val user = safeCpanelUser(required(target, "Account"))
                when (action.id) {
                    "user.suspend" -> whm(profile, credentials, "suspendacct", listOf("user" to user))
                    "user.resume" -> whm(profile, credentials, "unsuspendacct", listOf("user" to user))
                    else -> whm(profile, credentials, "removeacct", listOf("user" to user))
                }
                ActionReceipt(message = "cPanel account action completed", completed = true)
            }
            "email.create", "email.suspend", "email.resume", "email.delete", "email.password" -> {
                val address = required(target ?: param(action, "email"), "Email address")
                val parts = emailAddressParts(address)
                val domains = objectRows(whm(profile, credentials, "get_domain_info"), "domains")
                val domainRow = domains.firstOrNull { text(it, "domain")?.equals(parts.domain, ignoreCase = true) == true }
                    ?: throw IllegalArgumentException("Email domain is not hosted on this server")
                val owner = required(text(domainRow, "user"), "Account")
                val hostedDomain = required(text(domainRow, "domain"), "Hosted email domain")
                val quotaInput = param(action, "quota_mb", "quotaMb", "quota")
                val quota = quotaInput?.toIntOrNull()
                require(action.id != "email.create" || quotaInput.isNullOrBlank() || quota != null) {
                    "Mailbox quota must be a whole number of megabytes"
                }
                require(action.id != "email.create" || quota == null || quota >= 0) { "Mailbox quota cannot be negative" }
                when (action.id) {
                    "email.create" -> uapi(profile, credentials, owner, "Email", "add_pop", listOf("email" to parts.local, "domain" to hostedDomain, "password" to required(param(action, "password"), "Password"), "quota" to (quota ?: 0).toString()))
                    "email.suspend" -> {
                        uapi(profile, credentials, owner, "Email", "suspend_login", listOf("email" to parts.local, "domain" to hostedDomain))
                        uapi(profile, credentials, owner, "Email", "suspend_incoming", listOf("email" to parts.local, "domain" to hostedDomain))
                    }
                    "email.resume" -> {
                        uapi(profile, credentials, owner, "Email", "unsuspend_login", listOf("email" to parts.local, "domain" to hostedDomain))
                        uapi(profile, credentials, owner, "Email", "unsuspend_incoming", listOf("email" to parts.local, "domain" to hostedDomain))
                    }
                    "email.delete" -> uapi(profile, credentials, owner, "Email", "delete_pop", listOf("email" to parts.local, "domain" to hostedDomain))
                    else -> uapi(profile, credentials, owner, "Email", "passwd_pop", listOf("email" to parts.local, "domain" to hostedDomain, "password" to required(param(action, "password"), "Password")))
                }
                ActionReceipt(message = "Email account action completed", completed = true)
            }
            "file.create", "file.write", "file.upload", "file.read", "file.download", "file.delete", "file.rename", "file.copy", "file.move", "file.permissions", "file.archive", "file.extract" -> {
                val account = requireListedAccount(profile, credentials, required(param(action, "user_id", "account", "scope"), "cPanel account"))
                val user = account.user
                val path = param(action, "path") ?: target.orEmpty()
                when (action.id) {
                    "file.create" -> {
                        val parent = homePath(user, required(path, "Parent directory"), account.path)
                        if (param(action, "type") == "folder") {
                            val name = safeFileName(required(param(action, "name"), "Folder name"), "Folder name")
                            api2(profile, credentials, user, "Fileman", "mkdir", listOf("path" to parent, "name" to name))
                        } else {
                            val name = safeFileName(required(param(action, "name"), "File name"))
                            uapiPost(profile, credentials, user, "Fileman", "save_file_content", listOf("dir" to parent, "file" to name, "content" to (param(action, "content") ?: "")))
                        }
                    }
                    "file.write", "file.upload" -> {
                        val absolute = accountFilePath(account, required(path, "File path"))
                        val name = safeFileName(absolute.substringAfterLast('/'), "File name")
                        val dir = absolute.substringBeforeLast('/').ifBlank { "/home/$user" }
                        uapiPost(profile, credentials, user, "Fileman", "save_file_content", listOf("dir" to dir, "file" to name, "content" to (param(action, "content") ?: "")))
                    }
                    "file.read", "file.download" -> {
                        val absolute = accountFilePath(account, required(path, "File path"))
                        val name = safeFileName(absolute.substringAfterLast('/'), "File name")
                        val dir = absolute.substringBeforeLast('/').ifBlank { "/home/$user" }
                        val content = uapi(profile, credentials, user, "Fileman", "get_file_content", listOf("dir" to dir, "file" to name))
                        ActionReceipt(message = text(content, "content") ?: content.toString(), completed = true)
                    }
                    "file.delete" -> api2(profile, credentials, user, "Fileman", "fileop", listOf("op" to "unlink", "sourcefiles" to accountFilePath(account, required(path, "File path")), "doubledecode" to "0"))
                    "file.permissions" -> {
                        val mode = normalizedFileMode(required(param(action, "permissions"), "Permissions"))
                        api2(profile, credentials, user, "Fileman", "fileop", listOf("op" to "chmod", "sourcefiles" to accountFilePath(account, required(path, "File path")), "metadata" to mode, "doubledecode" to "0"))
                    }
                    "file.rename" -> {
                        val absolute = accountFilePath(account, required(path, "File path"))
                        val newName = safeFileName(required(param(action, "new_name", "newName"), "New name"), "New name")
                        val destination = "${absolute.substringBeforeLast('/')}/$newName"
                        api2(profile, credentials, user, "Fileman", "fileop", listOf("op" to "rename", "sourcefiles" to absolute, "destfiles" to destination, "doubledecode" to "0"))
                    }
                    "file.copy", "file.move" -> api2(profile, credentials, user, "Fileman", "fileop", listOf(
                        "op" to if (action.id == "file.copy") "copy" else "move",
                        "sourcefiles" to (stringList(action, "source_paths").takeIf { it.isNotEmpty() }?.joinToString(",") { accountFilePath(account, it) } ?: throw IllegalArgumentException("Select at least one file")),
                        "destfiles" to accountFilePath(account, required(param(action, "destination_path", "destination"), "Destination path"), allowHome = true),
                        "doubledecode" to "0",
                    ))
                    "file.archive" -> {
                        val sources = stringList(action, "source_paths")
                        if (sources.isEmpty()) throw IllegalArgumentException("Select at least one file to archive")
                        val result = api2(profile, credentials, user, "Fileman", "fileop", listOf(
                            "op" to "compress", "sourcefiles" to sources.joinToString(",") { accountFilePath(account, it) },
                            "destfiles" to accountFilePath(account, required(param(action, "archive_path", "destination"), "Archive path")),
                            "metadata" to (param(action, "format") ?: "zip"), "doubledecode" to "0",
                        ))
                        checkFileop(result, "Compress")
                    }
                    "file.extract" -> {
                        val archivePath = accountFilePath(account, required(param(action, "archive_path", "path"), "Archive path"))
                        val result = api2(profile, credentials, user, "Fileman", "fileop", listOf(
                            "op" to "extract", "sourcefiles" to archivePath,
                            "destfiles" to accountFilePath(account, required(param(action, "destination_path", "destination"), "Destination path"), allowHome = true), "doubledecode" to "0",
                        ))
                        checkFileop(result, "Extract")
                        if (paramBoolean(action, "remove_archive")) api2(profile, credentials, user, "Fileman", "fileop", listOf("op" to "unlink", "sourcefiles" to archivePath, "doubledecode" to "0"))
                    }
                }
                ActionReceipt(message = "File operation completed", completed = true)
            }
            "backup.policy.update" -> {
                requireExplicitConfirmation(action, "Confirm changing the server-wide backup policy")
                val type = required(param(action, "backuptype"), "Backup type")
                require(type in setOf("compressed", "uncompressed", "incremental")) { "Choose a supported backup type" }
                val directory = required(param(action, "backupdir"), "Backup directory").trim()
                require(directory.startsWith('/') && directory.split('/').none { it == "." || it == ".." }) {
                    "Backup directory must be an absolute path without dot segments"
                }
                fun nonNegativeInteger(name: String): String {
                    val value = required(param(action, name), name).toIntOrNull()
                        ?: throw IllegalArgumentException("$name must be a whole number")
                    require(value >= 0) { "$name cannot be negative" }
                    return value.toString()
                }
                fun dayList(name: String, allowed: IntRange): String {
                    val values = required(param(action, name), name).split(',').map { token ->
                        token.trim().toIntOrNull() ?: throw IllegalArgumentException("$name must contain comma-separated whole numbers")
                    }
                    require(values.isNotEmpty() && values.all { it in allowed }) { "$name contains a value outside ${allowed.first}..${allowed.last}" }
                    require(values.distinct().size == values.size) { "$name cannot contain duplicate values" }
                    return values.joinToString(",")
                }
                val weeklyDay = required(param(action, "backup_weekly_day"), "Weekly backup day").toIntOrNull()
                    ?: throw IllegalArgumentException("Weekly backup day must be a whole number")
                require(weeklyDay in 0..6) { "Weekly backup day must be between 0 and 6" }
                val params = listOf(
                    "backupenable" to if (paramBoolean(action, "backupenable")) "1" else "0",
                    "backuptype" to type,
                    "backupdir" to directory,
                    "backup_daily_enable" to if (paramBoolean(action, "backup_daily_enable")) "1" else "0",
                    "backupdays" to dayList("backupdays", 0..6),
                    "backup_daily_retention" to nonNegativeInteger("backup_daily_retention"),
                    "backup_weekly_enable" to if (paramBoolean(action, "backup_weekly_enable")) "1" else "0",
                    "backup_weekly_day" to weeklyDay.toString(),
                    "backup_weekly_retention" to nonNegativeInteger("backup_weekly_retention"),
                    "backup_monthly_enable" to if (paramBoolean(action, "backup_monthly_enable")) "1" else "0",
                    "backup_monthly_dates" to dayList("backup_monthly_dates", 1..31),
                    "backup_monthly_retention" to nonNegativeInteger("backup_monthly_retention"),
                )
                whm(profile, credentials, "backup_config_set", params)
                ActionReceipt(message = "Scheduled backup policy updated", completed = true)
            }
            "backup.create" -> {
                val account = param(action, "account_id", "user") ?: target
                val domainIds = stringList(action, "domain_ids")
                val operationIds = mutableListOf<String>()
                val operationMetadata = mutableMapOf<String, String>()
                val operationType: String
                if (account != null || domainIds.isNotEmpty()) {
                    val domainRows = objectRows(whm(profile, credentials, "get_domain_info"), "domains")
                    val users = if (account != null) listOf(account) else domainIds.mapNotNull { id ->
                        domainRows.firstOrNull { text(it, "domain") == id }?.let { text(it, "user") }
                    }.distinct()
                    if (users.isEmpty()) throw IllegalArgumentException("No selected cPanel account was found")
                    val startedAt = currentEpochMillis()
                    val knownFiles = mutableMapOf<String, String>()
                    users.forEach { user ->
                        val existing = objectRows(uapi(profile, credentials, user, "Backups", "listfullbackups"), "backups")
                            .mapNotNull { text(it, "file", "filename") }
                        knownFiles[user] = existing.joinToString(",")
                        uapi(profile, credentials, user, "Backup", "fullbackup_to_homedir")
                    }
                    operationType = OperationType.CPANEL_BACKUP_ACCOUNT
                    operationIds += "account-backup-$startedAt"
                    operationMetadata["users"] = users.joinToString(",")
                    operationMetadata["started_at_ms"] = startedAt.toString()
                    knownFiles.forEach { (user, files) -> operationMetadata["known_files.$user"] = files }
                } else {
                    val domainRows = objectRows(whm(profile, credentials, "get_domain_info"), "domains")
                    val users = domainRows.filter { text(it, "domain_type") == "main" }.mapNotNull { text(it, "user") }.distinct()
                    if (users.isEmpty()) throw IllegalStateException("There are no accounts to back up on this server")
                    users.forEach { user ->
                        val result = whm(profile, credentials, "start_background_pkgacct", listOf("user" to user))
                        val sessionId = text(result, "session_id", "pid", "task_id")
                            ?: throw IllegalStateException("WHM did not return a backup session for $user")
                        operationIds += sessionId
                    }
                    operationType = OperationType.CPANEL_BACKUP_SERVER
                    operationMetadata["users"] = users.joinToString(",")
                }
                ActionReceipt(
                    operationId = operationIds.takeIf { it.isNotEmpty() }?.joinToString(","),
                    message = "cPanel backup job started",
                    completed = false,
                    operationType = operationType,
                    operationMetadata = operationMetadata,
                )
            }
            "backup.delete" -> {
                requireExplicitConfirmation(action, "Confirm deleting this cPanel backup archive")
                val archive = required(target, "Account backup")
                when {
                    archive.startsWith("full:") || archive.startsWith("full-run:") -> {
                        val payload = archive.removePrefix("full-run:").removePrefix("full:")
                        val account = requireListedAccount(profile, credentials, required(param(action, "user") ?: payload.substringBefore('/').takeIf { '/' in payload }, "Backup account"))
                        val user = account.user
                        val filename = required(param(action, "filename") ?: payload.substringAfter('/', ""), "Backup filename")
                        val listed = objectRows(uapi(profile, credentials, user, "Backups", "listfullbackups"), "backups")
                            .mapNotNull { text(it, "file", "filename") }
                        val selected = listed.firstOrNull { it == filename || runCatching { homePath(user, it, account.path) == homePath(user, filename, account.path) }.getOrDefault(false) }
                            ?: throw IllegalArgumentException("The selected full backup is no longer available for this account")
                        val path = accountFilePath(account, selected)
                        api2(profile, credentials, user, "Fileman", "fileop", listOf(
                            "op" to "unlink", "sourcefiles" to path, "doubledecode" to "0",
                        ))
                    }
                    archive.startsWith("srv:") -> {
                        val payload = archive.removePrefix("srv:")
                        val user = safeCpanelUser(required(param(action, "user") ?: payload.substringBefore('/').takeIf { '/' in payload }, "Backup account"))
                        val archivePath = required(param(action, "path") ?: payload.substringAfter("$user/").substringBeforeLast('/'), "Archive path")
                        val filename = safeFileName(required(param(action, "filename") ?: payload.substringAfterLast('/'), "Backup filename"), "Backup filename")
                        require(archivePath.split('/').none { it == "." || it == ".." }) { "Archive path cannot contain dot segments" }
                        val archives = objectRows(whm(profile, credentials, "list_cparchive_files"), "quickrestore_files")
                        val selectedArchives = archives.filter {
                            text(it, "user") == user && text(it, "path") == archivePath &&
                                text(it, "file")?.startsWith("cpmove-$user") == true
                        }
                        require(selectedArchives.any { text(it, "file") == filename }) {
                            "The selected server archive is no longer available for this account"
                        }
                        require(selectedArchives.size == 1) {
                            "WHM deletes cPanel archives by directory, so deletion is unsafe while multiple archives share this directory"
                        }
                        whm(profile, credentials, "delete_account_archives", listOf("user" to user, "mountpoint" to archivePath))
                    }
                    else -> unsupported("Dated cPanel backups follow retention policy and cannot be deleted")
                }
                ActionReceipt(message = "Account archive deleted", completed = true)
            }
            "backup.restore" -> {
                requireExplicitConfirmation(action, "Confirm restoring this cPanel backup")
                val filename = required(target, "Backup")
                if (filename.startsWith("date:")) {
                    val datePayload = filename.removePrefix("date:")
                    val user = safeCpanelUser(required(param(action, "user", "account_id") ?: datePayload.substringAfter(':', "").takeIf { ':' in datePayload }, "cPanel account"))
                    val point = required(param(action, "restore_point") ?: datePayload.substringBefore(':'), "Restore point")
                    val listedPoints = objectRows(whm(profile, credentials, "backup_set_list"), "backup_set")
                    require(listedPoints.any { row ->
                        text(row, "user") == user && (row["backup_date"] as? JsonArray).orEmpty().any { (it as? JsonPrimitive)?.contentOrNull == point }
                    }) { "The selected dated backup is no longer available for this account" }
                    val task = whm(profile, credentials, "restore_queue_add_task", listOf("user" to user, "restore_point" to point, "give_ip" to "0", "mail_config" to "1", "mysql" to "1", "subdomains" to "1"))
                    whm(profile, credentials, "restore_queue_activate")
                    val taskId = text(task, "id", "task_id", "pid")
                    return@apiResult ActionReceipt(
                        operationId = taskId ?: "queue-${currentEpochMillis()}",
                        message = "Scheduled restore queued",
                        completed = false,
                        operationType = OperationType.CPANEL_RESTORE_QUEUE,
                        operationMetadata = mapOf("user" to user, "restore_point" to point),
                    )
                } else if (filename.startsWith("full:") || filename.startsWith("full-run:")) {
                    val payload = filename.removePrefix("full-run:").removePrefix("full:")
                    val account = requireListedAccount(profile, credentials, required(param(action, "user") ?: payload.substringBefore('/').takeIf { '/' in payload }, "Backup account"))
                    val user = account.user
                    val archive = required(param(action, "path", "archive_path") ?: payload.substringAfter('/', "").takeIf { '/' in payload }, "Full backup archive path")
                    val listedBackups = objectRows(uapi(profile, credentials, user, "Backups", "listfullbackups"), "backups")
                        .mapNotNull { text(it, "file", "filename") }
                    val selectedArchive = listedBackups.firstOrNull { it == archive || runCatching { homePath(user, it, account.path) == homePath(user, archive, account.path) }.getOrDefault(false) }
                        ?: throw IllegalArgumentException("The selected full backup is no longer available for this account")
                    val session = whm(profile, credentials, "start_local_cpmove_restore", listOf("cpmovepath" to homePath(user, selectedArchive, account.path), "overwrite" to "1"))
                    val sessionId = text(session, "transfer_session_id")
                    if (sessionId.isNullOrBlank()) throw IllegalStateException("WHM did not return a restore session")
                    return@apiResult ActionReceipt(
                        operationId = sessionId,
                        message = "Account restore queued",
                        completed = false,
                        operationType = OperationType.CPANEL_RESTORE_TRANSFER,
                    )
                } else if (filename.startsWith("srv:")) {
                    val payload = filename.removePrefix("srv:")
                    val user = safeCpanelUser(required(param(action, "user") ?: payload.substringBefore('/').takeIf { '/' in payload }, "Backup account"))
                    val path = required(param(action, "path") ?: payload.substringAfter("$user/").substringBeforeLast('/'), "Server archive path")
                    require(path.split('/').none { it == "." || it == ".." }) { "Server archive path cannot contain dot segments" }
                    val file = safeFileName(required(param(action, "filename") ?: payload.substringAfterLast('/'), "Backup filename"), "Backup filename")
                    val archives = objectRows(whm(profile, credentials, "list_cparchive_files"), "quickrestore_files")
                    val selected = archives.firstOrNull { text(it, "user") == user && text(it, "path") == path && text(it, "file") == file }
                        ?: throw IllegalArgumentException("The selected server archive is no longer available")
                    val listedPath = required(text(selected, "path"), "Server archive path")
                    val listedFile = safeFileName(required(text(selected, "file"), "Backup filename"), "Backup filename")
                    val session = whm(profile, credentials, "start_local_cpmove_restore", listOf("cpmovepath" to "${listedPath.trimEnd('/')}/$listedFile", "overwrite" to "1"))
                    val sessionId = text(session, "transfer_session_id")
                    if (sessionId.isNullOrBlank()) throw IllegalStateException("WHM did not return a restore session")
                    return@apiResult ActionReceipt(
                        operationId = sessionId,
                        message = "Server archive restore queued",
                        completed = false,
                        operationType = OperationType.CPANEL_RESTORE_TRANSFER,
                    )
                } else {
                    throw IllegalArgumentException("Select a full, dated, or server archive from the backup list")
                }
                ActionReceipt(message = "cPanel restore queued", completed = false)
            }
            "terminal.open" -> unsupported("WHM APIs do not expose terminal sessions")
            else -> unsupported("cPanel action is not supported: ${action.id}")
        }
    }

    override suspend fun pollOperation(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
        operationId: String,
        operationType: String?,
        metadata: Map<String, String>,
    ): InfraResult<OperationStatus> = apiResult {
        val id = required(operationId, "cPanel operation id")
        when (operationType) {
            OperationType.CPANEL_BACKUP_SERVER -> {
                val sessions = id.split(',').filter { it.isNotBlank() }
                val users = metadata["users"].orEmpty().split(',').filter { it.isNotBlank() }
                require(sessions.isNotEmpty() && sessions.size == users.size) {
                    "cPanel backup status is missing its session mapping"
                }
                val states = sessions.mapIndexed { index, sessionId ->
                    val data = whm(profile, credentials, "get_pkgacct_session_state", listOf("session_id" to sessionId))
                    users[index] to (text(data, "state")?.uppercase() ?: "UNKNOWN")
                }
                val failed = states.filter { (_, state) -> state in setOf("FAILED", "ABORTED", "ERROR") }
                val completed = states.count { (_, state) -> state in setOf("COMPLETED", "COMPLETE", "SUCCEEDED", "SUCCESS") }
                val allComplete = completed == states.size
                OperationStatus(
                    operationId = id,
                    state = when {
                        failed.isNotEmpty() -> OperationState.FAILED
                        allComplete -> OperationState.SUCCEEDED
                        states.any { (_, state) -> state in setOf("RUNNING", "PROCESSING", "IN_PROGRESS") } -> OperationState.RUNNING
                        else -> OperationState.PENDING
                    },
                    message = when {
                        failed.isNotEmpty() -> "Backup failed for ${failed.joinToString { it.first }}"
                        allComplete -> "cPanel server backup completed"
                        else -> "cPanel server backup is running ($completed/${states.size} accounts complete)"
                    },
                    progressPercent = completed * 100.0 / states.size,
                    details = states.associate { (user, state) -> user to state.lowercase() },
                )
            }
            OperationType.CPANEL_BACKUP_ACCOUNT -> {
                val users = required(metadata["users"], "cPanel backup account mapping")
                    .split(',').filter { it.isNotBlank() }
                require(users.isNotEmpty()) { "cPanel backup account mapping is empty" }
                val states = users.map { user ->
                    val known = metadata["known_files.$user"].orEmpty().split(',').filter { it.isNotBlank() }.toSet()
                    val rows = objectRows(uapi(profile, credentials, user, "Backups", "listfullbackups"), "backups")
                    val fresh = rows.firstOrNull { row ->
                        val file = text(row, "file", "filename")
                        file != null && file !in known
                    }
                    user to (fresh?.let { row ->
                        val fileStatus = text(row, "status", "state")?.lowercase()
                        when {
                            fileStatus in setOf("complete", "completed", "success", "succeeded") -> "COMPLETED"
                            fileStatus in setOf("failed", "failure", "error") -> "FAILED"
                            else -> "RUNNING"
                        }
                    } ?: "PENDING")
                }
                val failed = states.filter { (_, state) -> state == "FAILED" }
                val completed = states.count { (_, state) -> state == "COMPLETED" }
                val allComplete = completed == states.size
                val timedOut = states.any { (_, state) -> state != "COMPLETED" && state != "FAILED" } &&
                    metadata["started_at_ms"]?.toLongOrNull()?.let { currentEpochMillis() - it > 4 * 60 * 60 * 1000L } == true
                OperationStatus(
                    operationId = id,
                    state = when {
                        failed.isNotEmpty() -> OperationState.FAILED
                        allComplete -> OperationState.SUCCEEDED
                        timedOut -> OperationState.UNKNOWN
                        states.any { (_, state) -> state == "RUNNING" } -> OperationState.RUNNING
                        else -> OperationState.PENDING
                    },
                    message = when {
                        failed.isNotEmpty() -> "Account backup failed for ${failed.joinToString { it.first }}"
                        allComplete -> "cPanel account backup completed"
                        timedOut -> "cPanel did not report a completed account backup within four hours"
                        else -> "Waiting for cPanel account backup files ($completed/${states.size} accounts complete)"
                    },
                    progressPercent = completed * 100.0 / states.size,
                    details = states.associate { (user, state) -> user to state.lowercase() },
                )
            }
            OperationType.CPANEL_RESTORE_TRANSFER -> {
                val data = whm(profile, credentials, "get_transfer_session_state", listOf("transfer_session_id" to id))
                val state = text(data, "state_name", "state")?.uppercase()
                val operationState = when (state) {
                    "PENDING", "QUEUED", "WAITING" -> OperationState.PENDING
                    "RUNNING", "PROCESSING", "IN_PROGRESS" -> OperationState.RUNNING
                    "COMPLETED", "COMPLETE", "SUCCEEDED", "SUCCESS", "DONE" -> OperationState.SUCCEEDED
                    "FAILED", "ABORTED", "ERROR" -> OperationState.FAILED
                    else -> OperationState.UNKNOWN
                }
                OperationStatus(
                    operationId = id,
                    state = operationState,
                    message = state?.let { "cPanel restore ${it.lowercase().replace('_', ' ')}" }
                        ?: "cPanel did not return the restore session state",
                    details = mapOfNotNull("Session state" to state),
                )
            }
            OperationType.CPANEL_RESTORE_QUEUE -> {
                val user = required(metadata["user"], "Restore account")
                val point = metadata["restore_point"]
                val queueState = whm(profile, credentials, "restore_queue_state") as? JsonObject
                    ?: throw IllegalStateException("WHM returned no restore queue state")
                fun rows(name: String) = (queueState[name] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
                val active = rows("active").any { text(it, "user") == user }
                val pending = rows("pending").any { text(it, "user") == user }
                if (active || pending) {
                    OperationStatus(
                        operationId = id,
                        state = if (active) OperationState.RUNNING else OperationState.PENDING,
                        message = if (active) "Scheduled restore is running for $user" else "Scheduled restore is queued for $user",
                        details = mapOfNotNull("Account" to user, "Restore point" to point),
                    )
                } else {
                    val completed = whm(profile, credentials, "restore_queue_list_completed")
                    val jobs = objectRows(completed, "restore_job")
                    val match = jobs.firstOrNull { row ->
                        val job = row["restore_job"]
                        text(job, "user") == user && (point == null || text(job, "restore_point", "backup_date", "date")?.let { it == point } != false)
                    }
                    val job = match?.get("restore_job")
                    val statusInfo = match?.get("status_info")
                    val result = number(statusInfo, "result")
                    when {
                        match == null -> OperationStatus(
                            operationId = id,
                            state = OperationState.RUNNING,
                            message = "Waiting for WHM to report the completed restore for $user",
                            details = mapOfNotNull("Account" to user, "Restore point" to point),
                        )
                        result == 1.0 -> OperationStatus(
                            operationId = id,
                            state = OperationState.SUCCEEDED,
                            message = text(statusInfo, "statusmsg") ?: "Scheduled restore completed for $user",
                            details = mapOfNotNull("Account" to user, "Restore point" to point),
                        )
                        result != null -> OperationStatus(
                            operationId = id,
                            state = OperationState.FAILED,
                            message = text(statusInfo, "statusmsg") ?: "Scheduled restore failed for $user",
                            details = mapOfNotNull("Account" to user, "Restore point" to point),
                        )
                        else -> OperationStatus(
                            operationId = id,
                            state = OperationState.UNKNOWN,
                            message = "WHM returned a completed restore without a result status",
                            details = mapOfNotNull("Account" to user, "Restore point" to point, "Restore job" to text(job, "user")),
                        )
                    }
                }
            }
            else -> unsupported("cPanel does not support polling this operation")
        }
    }

    private suspend fun api2(profile: ConnectionProfile, credentials: CredentialPayload, user: String, module: String, function: String, params: List<Pair<String, String>>): JsonElement {
        val path = "/json-api/cpanel?" + query(listOf(
            "cpanel_jsonapi_user" to safeCpanelUser(user), "cpanel_jsonapi_apiversion" to "2", "cpanel_jsonapi_module" to module, "cpanel_jsonapi_func" to function,
        ) + params)
        val root = hostingJson.parseToJsonElement(client(profile, credentials).request("GET", path.removePrefix("/"))) as? JsonObject
            ?: throw IllegalStateException("cPanel returned an invalid API2 response")
        val result = root["cpanelresult"] as? JsonObject ?: throw IllegalStateException(text(root, "error") ?: "cPanel API2 call failed")
        text(result, "error")?.let { throw IllegalStateException(it) }
        objectRows(result, "data").firstNotNullOfOrNull { row ->
            text(row, "err", "error")?.takeIf { it.isNotBlank() && it != "0" && !it.equals("false", ignoreCase = true) }
        }?.let { throw IllegalStateException(it) }
        return result["data"] ?: JsonArray(emptyList())
    }

    private fun receipt(message: String) = ActionReceipt(message = message, completed = true)
}

private fun mapOfNotNull(vararg pairs: Pair<String, String?>): Map<String, String> = pairs.mapNotNull { (k, v) -> v?.let { k to it } }.toMap()

private fun xmlEscape(value: String): String = value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;")

private fun xmlUnescape(value: String): String = value.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")

private fun xmlSection(xml: String, vararg tags: String): String {
    var current = xml
    for (tag in tags) {
        val match = Regex("(?is)<${Regex.escape(tag)}(?:\\s[^>]*)?>(.*?)</${Regex.escape(tag)}>").find(current) ?: return ""
        current = match.groupValues[1]
    }
    return current
}

private fun xmlText(xml: String, vararg tags: String): String? {
    var current = xml
    for (tag in tags) {
        val match = Regex("(?is)<${Regex.escape(tag)}(?:\\s[^>]*)?>(.*?)</${Regex.escape(tag)}>").find(current) ?: return null
        current = match.groupValues[1]
    }
    return xmlUnescape(current.replace(Regex("(?is)<[^>]+>"), "").trim()).takeIf { it.isNotBlank() }
}

private fun xmlNumber(xml: String, vararg tags: String): Double? = xmlText(xml, *tags)?.replace(',', '.')?.toDoubleOrNull()

private fun xmlElements(xml: String, tag: String): List<String> =
    Regex("(?is)<${Regex.escape(tag)}(?:\\s[^>]*)?>(.*?)</${Regex.escape(tag)}>").findAll(xml).map { it.value }.toList()

private fun pleskRelativePath(domainId: String, rawPath: String): String {
    val normalized = rawPath.trim().replace('\\', '/').trimStart('/')
    val components = normalized.split('/').filter { it.isNotBlank() }
    require(components.none { it == "." || it == ".." }) { "File path cannot leave the selected domain root" }
    val domainPrefix = domainId.trim('/').substringAfterLast('/')
    require(!rawPath.trimStart().startsWith('/') || '.' !in components.firstOrNull().orEmpty() || components.firstOrNull() == domainPrefix) {
        "Absolute file paths must stay inside the selected Plesk domain"
    }
    val withoutDomain = if (components.firstOrNull() == domainPrefix) components.drop(1) else components
    return "../${withoutDomain.joinToString("/")}".trimEnd('/')
}

private data class PleskBackupLine(
    val date: String,
    val timestamp: String,
    val status: String?,
    val description: String?,
    val schedule: String?,
    val type: String,
    val size: String?,
)

private fun pleskBackupTimestamp(date: String): String? {
    val match = Regex("^(\\d{4})-(\\d{2})-(\\d{2})[ T](\\d{2}):(\\d{2})(?::\\d{2})?").find(date.trim()) ?: return null
    val groups = match.groupValues
    val year = groups[1]
    val month = groups[2]
    val day = groups[3]
    val hour = groups[4]
    val minute = groups[5]
    return "${year.takeLast(2)}$month$day$hour$minute"
}

private fun parsePleskBackupRows(output: String, prefix: String): List<FeatureItem> {
    val knownStatuses = setOf("SUCCESS", "RUNNING", "ERROR", "WARNING", "WARNINGS")
    val lines = output.lineSequence().mapNotNull { line ->
        val cols = line.trim().split(Regex("\\s{2,}")).filter { it.isNotBlank() }
        if (cols.size < 4 || cols.firstOrNull()?.equals("date", ignoreCase = true) == true) return@mapNotNull null
        val date = cols.first()
        val timestamp = pleskBackupTimestamp(date) ?: return@mapNotNull null
        val middle = cols.drop(1).dropLast(3)
        val status = middle.firstOrNull()?.takeIf { it.uppercase() in knownStatuses }
        PleskBackupLine(
            date = date,
            timestamp = timestamp,
            status = status,
            description = middle.drop(if (status == null) 0 else 1).joinToString(" ").takeIf { it.isNotBlank() },
            schedule = cols.getOrNull(cols.size - 3),
            type = cols.getOrNull(cols.size - 2)?.lowercase() ?: "full",
            size = cols.lastOrNull(),
        )
    }.sortedBy { it.timestamp }

    var latestFullTimestamp: String? = null
    return lines.map { row ->
        val incremental = row.type == "incremental"
        if (!incremental || latestFullTimestamp == null) latestFullTimestamp = row.timestamp
        val archiveName = if (incremental && latestFullTimestamp != row.timestamp) {
            "backup_info_${latestFullTimestamp}_${row.timestamp}.xml"
        } else {
            "backup_info_${row.timestamp}.xml"
        }
        FeatureItem(
            id = "backup:$prefix:$archiveName",
            title = row.description ?: "${if (incremental) "Incremental" else "Full"} backup · $prefix",
            subtitle = row.date,
            status = row.status ?: "available",
            fields = mapOfNotNull(
                "Scope" to prefix,
                "Date" to row.date,
                "Type" to if (incremental && archiveName.contains("_${row.timestamp}.xml")) "Incremental" else "Full",
                "Schedule" to row.schedule,
                "Status" to row.status,
                "Size" to row.size,
                "Description" to row.description,
                "Archive" to archiveName,
            ),
        )
    }.toList().asReversed()
}

private fun Int.rotateRight(bitCount: Int): Int = (this ushr bitCount) or (this shl (32 - bitCount))

/** Standard SHA-256/HMAC implementation kept in common code so Panelica auth works on Android and iOS. */
private fun hmacSha256Hex(secret: String, message: String): String {
    val blockSize = 64
    var key = secret.encodeToByteArray()
    if (key.size > blockSize) key = sha256(key)
    val padded = ByteArray(blockSize)
    key.copyInto(padded, endIndex = minOf(key.size, blockSize))
    val inner = ByteArray(blockSize + message.encodeToByteArray().size)
    val outer = ByteArray(blockSize + 32)
    for (i in 0 until blockSize) {
        inner[i] = (padded[i].toInt() xor 0x36).toByte()
        outer[i] = (padded[i].toInt() xor 0x5c).toByte()
    }
    message.encodeToByteArray().copyInto(inner, blockSize)
    return sha256(outer.apply { sha256(inner).copyInto(this, blockSize) }).joinToString("") { byte ->
        val v = byte.toInt() and 0xff
        "0123456789abcdef"[v ushr 4].toString() + "0123456789abcdef"[v and 15]
    }
}

private fun sha256(input: ByteArray): ByteArray {
    val constants = intArrayOf(
        0x428a2f98, 0x71374491, 0xb5c0fbcf.toInt(), 0xe9b5dba5.toInt(), 0x3956c25b, 0x59f111f1, 0x923f82a4.toInt(), 0xab1c5ed5.toInt(),
        0xd807aa98.toInt(), 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe.toInt(), 0x9bdc06a7.toInt(), 0xc19bf174.toInt(),
        0xe49b69c1.toInt(), 0xefbe4786.toInt(), 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
        0x983e5152.toInt(), 0xa831c66d.toInt(), 0xb00327c8.toInt(), 0xbf597fc7.toInt(), 0xc6e00bf3.toInt(), 0xd5a79147.toInt(), 0x06ca6351, 0x14292967,
        0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e.toInt(), 0x92722c85.toInt(), 0xa2bfe8a1.toInt(), 0xa81a664b.toInt(),
        0xc2b2ae3d.toInt(), 0xc76c51a3.toInt(), 0xd192e819.toInt(), 0xd6990624.toInt(), 0xf40e3585.toInt(), 0x106aa070, 0x19a4c116, 0x1e376c08, 0x2748774c,
        0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3, 0x748f82ee, 0x78a5636f, 0x84c87814.toInt(), 0x8cc70208.toInt(), 0x90befffa.toInt(),
        0xa4506ceb.toInt(), 0xbef9a3f7.toInt(), 0xc67178f2.toInt(),
    )
    val bitLength = input.size.toLong() * 8L
    val paddedLength = ((input.size + 9 + 63) / 64) * 64
    val data = ByteArray(paddedLength)
    input.copyInto(data)
    data[input.size] = 0x80.toByte()
    for (i in 0 until 8) data[paddedLength - 1 - i] = (bitLength ushr (8 * i)).toByte()

    val h = intArrayOf(0x6a09e667, 0xbb67ae85.toInt(), 0x3c6ef372, 0xa54ff53a.toInt(), 0x510e527f, 0x9b05688c.toInt(), 0x1f83d9ab, 0x5be0cd19)
    val w = IntArray(64)
    for (chunk in 0 until paddedLength / 64) {
        val offset = chunk * 64
        for (i in 0 until 16) {
            val j = offset + i * 4
            w[i] = ((data[j].toInt() and 0xff) shl 24) or ((data[j + 1].toInt() and 0xff) shl 16) or ((data[j + 2].toInt() and 0xff) shl 8) or (data[j + 3].toInt() and 0xff)
        }
        for (i in 16 until 64) {
            val s0 = w[i - 15].rotateRight(7) xor w[i - 15].rotateRight(18) xor (w[i - 15] ushr 3)
            val s1 = w[i - 2].rotateRight(17) xor w[i - 2].rotateRight(19) xor (w[i - 2] ushr 10)
            w[i] = w[i - 16] + s0 + w[i - 7] + s1
        }
        var a = h[0]; var b = h[1]; var c = h[2]; var d = h[3]; var e = h[4]; var f = h[5]; var g = h[6]; var hh = h[7]
        for (i in 0 until 64) {
            val s1 = e.rotateRight(6) xor e.rotateRight(11) xor e.rotateRight(25)
            val ch = (e and f) xor (e.inv() and g)
            val t1 = hh + s1 + ch + constants[i] + w[i]
            val s0 = a.rotateRight(2) xor a.rotateRight(13) xor a.rotateRight(22)
            val maj = (a and b) xor (a and c) xor (b and c)
            val t2 = s0 + maj
            hh = g; g = f; f = e; e = d + t1; d = c; c = b; b = a; a = t1 + t2
        }
        h[0] += a; h[1] += b; h[2] += c; h[3] += d; h[4] += e; h[5] += f; h[6] += g; h[7] += hh
    }
    val output = ByteArray(32)
    for (i in h.indices) for (j in 0 until 4) output[i * 4 + j] = (h[i] ushr (24 - 8 * j)).toByte()
    return output
}
