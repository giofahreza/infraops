package dev.infraops.shared.model

import kotlinx.serialization.Serializable

@Serializable
data class ConnectionProfile(
    val id: String,
    val displayName: String,
    val product: ProductId,
    val endpoint: String,
    /** Reference into the platform credential vault; empty for credential-free demo profiles. */
    val credentialKey: String,
    val allowSelfSignedCertificate: Boolean = false,
    val isDemo: Boolean = false,
    val createdAtEpochMillis: Long,
)

@Serializable
data class CredentialPayload(
    val apiToken: String = "",
    val apiSecret: String = "",
    val username: String = "",
    val password: String = "",
    /** Proxmox credential mode. Missing values in existing credential records default to API tokens. */
    val proxmoxAuthType: String = PROXMOX_AUTH_API_TOKEN,
    /** Proxmox authentication realm used to build the user ID for password login. */
    val proxmoxAuthRealm: String = "pam",
    val cloudflareAccessClientId: String = "",
    val cloudflareAccessClientSecret: String = "",
) {
    companion object {
        const val PROXMOX_AUTH_API_TOKEN = "api-token"
        const val PROXMOX_AUTH_PASSWORD = "password"
    }
}

enum class ConnectionHealth {
    UNKNOWN,
    CHECKING,
    HEALTHY,
    DEGRADED,
    UNREACHABLE,
    AUTHENTICATION_REJECTED,
}

/** Distinguishes a real zero from data that is missing or could not be loaded. */
sealed interface DataValue<out T> {
    data class Available<T>(val value: T, val sampledAtEpochMillis: Long? = null) : DataValue<T>
    data class Stale<T>(val value: T, val sampledAtEpochMillis: Long) : DataValue<T>
    data class Unavailable(val reason: String) : DataValue<Nothing>
    data object Missing : DataValue<Nothing>
}

data class ResourceCount(val label: String, val value: DataValue<Int>)

/** A surfaced problem with an optional route to the relevant product detail. */
data class SummaryNotice(val message: String, val featureId: String? = null)

data class MachineSummary(
    val cpuPercent: DataValue<Double> = DataValue.Missing,
    val cpuLabel: DataValue<String> = DataValue.Missing,
    val memoryUsedBytes: DataValue<Long> = DataValue.Missing,
    val memoryTotalBytes: DataValue<Long> = DataValue.Missing,
    val diskUsedBytes: DataValue<Long> = DataValue.Missing,
    val diskTotalBytes: DataValue<Long> = DataValue.Missing,
    val loadAverage: DataValue<String> = DataValue.Missing,
    val networkReceivedBytes: DataValue<Long> = DataValue.Missing,
    val networkSentBytes: DataValue<Long> = DataValue.Missing,
    val counts: List<ResourceCount> = emptyList(),
    val attention: List<String> = emptyList(),
    val attentionLinks: List<SummaryNotice> = emptyList(),
)

data class AccountSummary(
    val accounts: DataValue<Int> = DataValue.Missing,
    val zones: DataValue<Int> = DataValue.Missing,
    val attention: List<String> = emptyList(),
    val attentionLinks: List<SummaryNotice> = emptyList(),
)

sealed interface ProductSummary {
    data class Machine(val summary: MachineSummary) : ProductSummary
    data class Account(val summary: AccountSummary) : ProductSummary
}

data class SummarySnapshot(
    val value: ProductSummary?,
    val health: ConnectionHealth,
    val error: String? = null,
    val refreshedAtEpochMillis: Long? = null,
)
