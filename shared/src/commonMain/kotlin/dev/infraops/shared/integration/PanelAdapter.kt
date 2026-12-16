package dev.infraops.shared.integration

import dev.infraops.shared.model.ConnectionProfile
import dev.infraops.shared.model.CredentialPayload
import dev.infraops.shared.model.ProductId
import dev.infraops.shared.model.ProductSummary
import kotlinx.serialization.json.JsonObject

enum class ErrorKind {
    AUTHENTICATION,
    PERMISSION,
    VALIDATION,
    TLS,
    NETWORK,
    SERVER,
    UNSUPPORTED,
    UNKNOWN,
}

data class InfraError(
    val kind: ErrorKind,
    val message: String,
    val retryable: Boolean = false,
    val statusCode: Int? = null,
)

sealed interface InfraResult<out T> {
    data class Success<T>(val value: T) : InfraResult<T>
    data class Failure(val error: InfraError) : InfraResult<Nothing>
}

data class FeatureDefinition(
    val id: String,
    val title: String,
    val description: String? = null,
)

data class FeatureItem(
    val id: String,
    val title: String,
    val subtitle: String? = null,
    val status: String? = null,
    val fields: Map<String, String?> = emptyMap(),
    val progressPercent: Double? = null,
)

data class FeatureContent(
    val title: String,
    val items: List<FeatureItem> = emptyList(),
    val fields: Map<String, String?> = emptyMap(),
    val warning: String? = null,
)

data class Verification(
    val suggestedName: String,
    val normalizedEndpoint: String,
    val productVersion: String? = null,
    /** Used by Plesk/WHM handshakes that exchange administrator credentials for API tokens. */
    val credentialsAfterVerification: CredentialPayload? = null,
)

data class PanelAction(
    val id: String,
    val targetId: String? = null,
    val parameters: JsonObject = JsonObject(emptyMap()),
    val requiresConfirmation: Boolean = false,
    val destructive: Boolean = false,
)

data class ActionReceipt(
    val operationId: String? = null,
    val message: String,
    val completed: Boolean,
    val simulated: Boolean = false,
    /** Provider-specific discriminator passed back to [ProductAdapter.pollOperation]. */
    val operationType: String? = null,
    /** Small, non-secret values needed to correlate a later provider status query. */
    val operationMetadata: Map<String, String> = emptyMap(),
    /** A credential returned only once by a provider. The UI must keep it transient and out of notifications. */
    val oneTimeSecret: String? = null,
)

enum class OperationState {
    PENDING,
    RUNNING,
    SUCCEEDED,
    FAILED,
    UNKNOWN,
}

data class OperationStatus(
    val operationId: String,
    val state: OperationState,
    val message: String? = null,
    val progressPercent: Double? = null,
    val details: Map<String, String> = emptyMap(),
)

/** Stable operation type strings stored with an [ActionReceipt] for future polling. */
object OperationType {
    const val PANELICA_ANTIVIRUS_SCAN = "panelica.antivirus.scan"
    const val PLESK_RESTORE = "plesk.restore"
    const val CPANEL_BACKUP_SERVER = "cpanel.backup.server"
    const val CPANEL_BACKUP_ACCOUNT = "cpanel.backup.account"
    const val CPANEL_RESTORE_TRANSFER = "cpanel.restore.transfer"
    const val CPANEL_RESTORE_QUEUE = "cpanel.restore.queue"
}

interface ProductAdapter {
    val product: ProductId
    val features: List<FeatureDefinition>

    suspend fun verify(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
    ): InfraResult<Verification>

    suspend fun loadSummary(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
    ): InfraResult<ProductSummary>

    suspend fun loadFeature(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
        featureId: String,
    ): InfraResult<FeatureContent>

    suspend fun performAction(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
        action: PanelAction,
    ): InfraResult<ActionReceipt>

    /**
     * Read the current state of a long-running provider operation. The default
     * keeps adapters that do not expose status endpoints explicitly unsupported.
     * An UNKNOWN status means the provider could not correlate a definitive state;
     * transient request failures should be returned as retryable InfraErrors.
     */
    suspend fun pollOperation(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
        operationId: String,
        operationType: String? = null,
        metadata: Map<String, String> = emptyMap(),
    ): InfraResult<OperationStatus> = InfraResult.Failure(
        InfraError(ErrorKind.UNSUPPORTED, "This provider does not expose status polling for this operation"),
    )

    /** Revoke the saved remote credential when the provider supports revocation. */
    suspend fun revokeSavedCredential(
        profile: ConnectionProfile,
        credentials: CredentialPayload,
    ): InfraResult<String> = InfraResult.Failure(
        InfraError(ErrorKind.UNSUPPORTED, "This provider does not expose credential revocation through InfraOps"),
    )
}
