package dev.infraops.shared.integration

import dev.infraops.shared.model.ConnectionProfile
import dev.infraops.shared.model.CredentialPayload
import dev.infraops.shared.network.JsonApiClient
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/** Authentication headers are short lived and must never be persisted with a connection. */
internal data class ProxmoxAuthentication(
    val headers: Map<String, String>,
    val secretValues: List<String>,
    val csrfPreventionToken: String? = null,
)

/** Returns scoped API-token headers or exchanges a password for a short-lived Proxmox ticket. */
internal suspend fun authenticateProxmox(
    profile: ConnectionProfile,
    credentials: CredentialPayload,
): ProxmoxAuthentication {
    require(!profile.isDemo) { "Demo profiles cannot make Proxmox API requests" }
    val accessId = credentials.cloudflareAccessClientId.trim()
    val accessSecret = credentials.cloudflareAccessClientSecret.trim()
    require(accessId.isEmpty() == accessSecret.isEmpty()) {
        "Cloudflare Access client ID and secret must be configured together"
    }
    val accessHeaders = buildMap {
        if (accessId.isNotBlank()) {
            put("CF-Access-Client-Id", accessId)
            put("CF-Access-Client-Secret", accessSecret)
        }
    }

    return when (credentials.proxmoxAuthType) {
        CredentialPayload.PROXMOX_AUTH_API_TOKEN -> {
            val token = credentials.apiToken.trim()
            require(TOKEN_PATTERN.matches(token)) {
                "Use a Proxmox API token in user@realm!token-name=secret format"
            }
            ProxmoxAuthentication(
                headers = accessHeaders + ("Authorization" to "PVEAPIToken=$token"),
                secretValues = listOf(token, accessId, accessSecret),
            )
        }

        CredentialPayload.PROXMOX_AUTH_PASSWORD -> authenticateWithPassword(
            profile = profile,
            credentials = credentials,
            accessHeaders = accessHeaders,
            accessId = accessId,
            accessSecret = accessSecret,
        )

        else -> throw IllegalArgumentException("Choose a supported Proxmox authentication method")
    }
}

private suspend fun authenticateWithPassword(
    profile: ConnectionProfile,
    credentials: CredentialPayload,
    accessHeaders: Map<String, String>,
    accessId: String,
    accessSecret: String,
): ProxmoxAuthentication {
    val username = credentials.username.trim()
    val password = credentials.password
    val realm = credentials.proxmoxAuthRealm.trim()
    require(username.isNotBlank()) { "Enter the Proxmox username" }
    require('@' !in username && username.none { it <= '\u001f' || it == '\u007f' }) {
        "Enter the username without a realm; choose the realm separately"
    }
    require(password.isNotEmpty()) { "Enter the Proxmox password" }
    require(REALM_PATTERN.matches(realm)) { "Enter a valid Proxmox authentication realm" }

    val loginClient = JsonApiClient(
        profile = profile,
        basePath = "api2/json",
        defaultHeaders = accessHeaders,
        secretValues = listOf(username, password, accessId, accessSecret),
    )
    val ticketData = try {
        val response = loginClient.postForm<JsonElement>(
            "access/ticket",
            mapOf("username" to "$username@$realm", "password" to password),
        )
        val root = response as? JsonObject
            ?: throw IllegalStateException("Proxmox returned an invalid authentication response")
        (root["data"] as? JsonObject) ?: root
    } catch (cancelled: CancellationException) {
        throw cancelled
    } finally {
        loginClient.close()
    }

    val ticket = ticketData.string("ticket")?.takeIf(String::isNotBlank)
        ?: throw IllegalStateException("Proxmox did not return an authentication ticket")
    val csrf = ticketData.string("CSRFPreventionToken")?.takeIf(String::isNotBlank)
        ?: throw IllegalStateException("Proxmox did not return a CSRF prevention token")
    require(ticket.none { it == '\r' || it == '\n' || it == ';' }) {
        "Proxmox returned an invalid authentication ticket"
    }
    require(csrf.none { it == '\r' || it == '\n' }) {
        "Proxmox returned an invalid CSRF prevention token"
    }

    return ProxmoxAuthentication(
        headers = accessHeaders + mapOf(
            "Cookie" to "PVEAuthCookie=$ticket",
        ),
        secretValues = listOf(username, password, ticket, csrf, accessId, accessSecret),
        csrfPreventionToken = csrf,
    )
}

private fun JsonObject.string(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull

private val TOKEN_PATTERN = Regex("^[^@\\s]+@[^!\\s]+![^=\\s]+=[^\\s]+$")
private val REALM_PATTERN = Regex("^[A-Za-z0-9][A-Za-z0-9_.-]{0,63}$")
