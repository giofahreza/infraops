package dev.infraops.shared.integration

import dev.infraops.shared.model.ConnectionHealth
import dev.infraops.shared.model.ConnectionProfile
import dev.infraops.shared.model.CredentialPayload
import dev.infraops.shared.model.ProductId
import dev.infraops.shared.model.SummarySnapshot
import dev.infraops.shared.network.parseEndpoint
import dev.infraops.shared.network.normalizeEndpoint
import dev.infraops.shared.network.apiResult
import dev.infraops.shared.storage.AppSettingsRepository
import dev.infraops.shared.storage.ConnectionDraft
import dev.infraops.shared.storage.ConnectionRepository
import dev.infraops.shared.platform.currentEpochMillis
import io.ktor.http.Url
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.JsonPrimitive

class ConnectionUseCases(
    private val connections: ConnectionRepository,
    private val settings: AppSettingsRepository,
    private val integrations: IntegrationRegistry,
) {
    suspend fun addVerified(draft: ConnectionDraft, credentials: CredentialPayload): InfraResult<ConnectionProfile> {
        val normalized = try {
            normalizeFor(draft.product, draft.endpoint, credentials)
        } catch (error: IllegalArgumentException) {
            return InfraResult.Failure(InfraError(ErrorKind.VALIDATION, error.message ?: "Invalid server address"))
        }
        val candidate = ConnectionProfile(
            id = "verification-candidate",
            displayName = draft.displayName.trim().ifBlank { draft.product.label },
            product = draft.product,
            endpoint = normalized,
            credentialKey = "",
            allowSelfSignedCertificate = draft.allowSelfSignedCertificate,
            createdAtEpochMillis = currentEpochMillis(),
        )
        return when (val verified = integrations.adapter(draft.product).verify(candidate, credentials)) {
            is InfraResult.Failure -> verified
            is InfraResult.Success -> InfraResult.Success(
                connections.add(
                    draft.copy(
                        displayName = draft.displayName.ifBlank { verified.value.suggestedName },
                        endpoint = verified.value.normalizedEndpoint,
                    ),
                    verified.value.credentialsAfterVerification ?: credentials,
                ),
            )
        }
    }

    /** Verify edited connection details before replacing either the profile or its credentials. */
    suspend fun updateVerified(
        existing: ConnectionProfile,
        draft: ConnectionDraft,
        credentials: CredentialPayload,
    ): InfraResult<ConnectionProfile> {
        if (existing.isDemo) {
            return InfraResult.Failure(InfraError(ErrorKind.UNSUPPORTED, "Demo connections cannot be edited"))
        }
        val normalized = try {
            normalizeFor(draft.product, draft.endpoint, credentials)
        } catch (error: IllegalArgumentException) {
            return InfraResult.Failure(InfraError(ErrorKind.VALIDATION, error.message ?: "Invalid server address"))
        }
        if (existing.product != draft.product) {
            return InfraResult.Failure(InfraError(ErrorKind.VALIDATION, "A saved connection cannot change product type"))
        }
        val candidate = existing.copy(
            displayName = draft.displayName.trim().ifBlank { existing.product.label },
            endpoint = normalized,
            allowSelfSignedCertificate = draft.allowSelfSignedCertificate,
        )
        return when (val verified = integrations.adapter(existing.product).verify(candidate, credentials)) {
            is InfraResult.Failure -> verified
            is InfraResult.Success -> {
                val updated = candidate.copy(
                    displayName = draft.displayName.trim().ifBlank { verified.value.suggestedName },
                    endpoint = verified.value.normalizedEndpoint,
                )
                try {
                    connections.update(updated, verified.value.credentialsAfterVerification ?: credentials)
                    InfraResult.Success(updated)
                } catch (error: Throwable) {
                    InfraResult.Failure(InfraError(ErrorKind.UNKNOWN, error.message ?: "Could not save connection changes"))
                }
            }
        }
    }

    suspend fun addDemo(product: ProductId): ConnectionProfile = connections.addDemo(product)

    /** Revoke a provider token, then forget the profile and its local secret. */
    suspend fun revokeSavedCredential(profile: ConnectionProfile): InfraResult<String> {
        if (profile.isDemo) {
            return InfraResult.Failure(InfraError(ErrorKind.UNSUPPORTED, "Demo profiles have no remote credentials to revoke"))
        }
        if (profile.product !in setOf(ProductId.PROXMOX, ProductId.CLOUDFLARE)) {
            return InfraResult.Failure(InfraError(ErrorKind.UNSUPPORTED, "Remote token revocation is not available for this provider"))
        }
        if (settings.isReadOnly()) {
            return InfraResult.Failure(InfraError(ErrorKind.PERMISSION, "Read-only lock is enabled"))
        }
        val saved = connections.profiles().firstOrNull { it.id == profile.id }
            ?: return InfraResult.Failure(InfraError(ErrorKind.VALIDATION, "This connection no longer exists"))
        if (saved != profile) {
            return InfraResult.Failure(InfraError(ErrorKind.VALIDATION, "The connection changed. Reopen it before revoking its token."))
        }
        val credentials = connections.credentials(saved)
            ?: return InfraResult.Failure(InfraError(ErrorKind.AUTHENTICATION, "Saved credentials are unavailable"))
        return when (val revoked = integrations.adapter(saved).revokeSavedCredential(saved, credentials)) {
            is InfraResult.Failure -> revoked
            is InfraResult.Success -> try {
                connections.remove(saved.id)
                InfraResult.Success("${revoked.value}. The saved connection and local secret were removed.")
            } catch (error: Throwable) {
                InfraResult.Failure(
                    InfraError(
                        ErrorKind.UNKNOWN,
                        "${revoked.value}, but InfraOps could not remove the saved connection and local secret: ${error.message ?: "storage error"}",
                    ),
                )
            }
        }
    }

    suspend fun loadSummary(profile: ConnectionProfile): SummarySnapshot {
        val credentials = connections.credentials(profile)
            ?: return SummarySnapshot(null, ConnectionHealth.AUTHENTICATION_REJECTED, "Credentials are unavailable")
        return when (val result = integrations.adapter(profile).loadSummary(profile, credentials)) {
            is InfraResult.Success -> SummarySnapshot(result.value, ConnectionHealth.HEALTHY, refreshedAtEpochMillis = currentEpochMillis())
            is InfraResult.Failure -> SummarySnapshot(null, healthFor(result.error), result.error.message)
        }
    }

    suspend fun performAction(
        activeProfile: ConnectionProfile,
        formProfileId: String,
        action: PanelAction,
        confirmed: Boolean,
    ): InfraResult<ActionReceipt> {
        if (formProfileId != activeProfile.id) {
            return InfraResult.Failure(InfraError(ErrorKind.VALIDATION, "The active connection changed. Review this action again."))
        }
        if (settings.isReadOnly()) {
            return InfraResult.Failure(InfraError(ErrorKind.PERMISSION, "Read-only lock is enabled"))
        }
        if ((action.requiresConfirmation || action.destructive) && !confirmed) {
            return InfraResult.Failure(InfraError(ErrorKind.VALIDATION, "Confirm the action before continuing"))
        }
        val credentials = connections.credentials(activeProfile)
            ?: return InfraResult.Failure(InfraError(ErrorKind.AUTHENTICATION, "Credentials are unavailable"))
        return integrations.adapter(activeProfile).performAction(
            activeProfile,
            credentials,
            action.copy(parameters = buildJsonObject {
                action.parameters.forEach { (key, value) -> put(key, value) }
                put("confirmed", JsonPrimitive(confirmed))
            }),
        )
    }

    /** Poll an operation using the same product adapter and saved connection credentials that started it. */
    suspend fun pollOperation(
        profile: ConnectionProfile,
        operationId: String,
        operationType: String? = null,
        metadata: Map<String, String> = emptyMap(),
    ): InfraResult<OperationStatus> {
        if (profile.isDemo) {
            return InfraResult.Failure(InfraError(ErrorKind.UNSUPPORTED, "Demo actions do not run remote operations"))
        }
        val credentials = connections.credentials(profile)
            ?: return InfraResult.Failure(InfraError(ErrorKind.AUTHENTICATION, "Credentials are unavailable"))
        return integrations.adapter(profile).pollOperation(profile, credentials, operationId, operationType, metadata)
    }

    suspend fun loadFeature(profile: ConnectionProfile, featureId: String): InfraResult<FeatureContent> {
        val credentials = connections.credentials(profile)
            ?: return InfraResult.Failure(InfraError(ErrorKind.AUTHENTICATION, "Credentials are unavailable"))
        return integrations.adapter(profile).loadFeature(profile, credentials, featureId)
    }

    suspend fun openKubernetesPodLogStream(
        profile: ConnectionProfile,
        namespace: String,
        podName: String,
        container: String? = null,
    ): InfraResult<KubernetesPodLogStreamSession> {
        if (profile.product != ProductId.KUBERNETES) {
            return InfraResult.Failure(InfraError(ErrorKind.UNSUPPORTED, "This connection does not provide Kubernetes pod logs"))
        }
        if (profile.isDemo) {
            return InfraResult.Failure(InfraError(ErrorKind.UNSUPPORTED, "Live Kubernetes streams are disabled in demo mode"))
        }
        val credentials = connections.credentials(profile)
            ?: return InfraResult.Failure(InfraError(ErrorKind.AUTHENTICATION, "Credentials are unavailable"))
        return try {
            InfraResult.Success(KubernetesPodLogStreamService().open(profile, credentials, namespace, podName, container))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: KubernetesPodLogStreamException) {
            val kind = when (error.statusCode) {
                401 -> ErrorKind.AUTHENTICATION
                403 -> ErrorKind.PERMISSION
                in 400..499 -> ErrorKind.VALIDATION
                in 500..599 -> ErrorKind.SERVER
                else -> ErrorKind.UNKNOWN
            }
            InfraResult.Failure(
                InfraError(
                    kind = kind,
                    message = error.message ?: "Kubernetes pod log request failed",
                    retryable = error.statusCode >= 500,
                    statusCode = error.statusCode,
                ),
            )
        } catch (error: IllegalArgumentException) {
            InfraResult.Failure(InfraError(ErrorKind.VALIDATION, error.message ?: "Invalid Kubernetes pod log request"))
        } catch (error: Throwable) {
            InfraResult.Failure(InfraError(ErrorKind.NETWORK, error.message ?: "Could not open the Kubernetes pod log stream", retryable = true))
        }
    }

    suspend fun openKubernetesPodExecStream(
        profile: ConnectionProfile,
        namespace: String,
        podName: String,
        container: String? = null,
    ): InfraResult<KubernetesPodExecStreamSession> {
        if (profile.product != ProductId.KUBERNETES) {
            return InfraResult.Failure(InfraError(ErrorKind.UNSUPPORTED, "This connection does not provide Kubernetes pod terminals"))
        }
        if (profile.isDemo) {
            return InfraResult.Failure(InfraError(ErrorKind.UNSUPPORTED, "Live Kubernetes terminals are disabled in demo mode"))
        }
        if (settings.isReadOnly()) {
            return InfraResult.Failure(InfraError(ErrorKind.PERMISSION, "Read-only lock is enabled"))
        }
        val credentials = connections.credentials(profile)
            ?: return InfraResult.Failure(InfraError(ErrorKind.AUTHENTICATION, "Credentials are unavailable"))
        return try {
            val options = KubernetesPodExecOptions(
                namespace = namespace,
                podName = podName,
                container = container,
                command = listOf("sh"),
            )
            InfraResult.Success(KubernetesPodExecStreamService().open(profile, credentials, options))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: KubernetesPodExecStreamException) {
            val statusCode = error.statusCode
            val kind = when {
                statusCode == 401 -> ErrorKind.AUTHENTICATION
                statusCode == 403 -> ErrorKind.PERMISSION
                statusCode != null && statusCode in 400..499 -> ErrorKind.VALIDATION
                statusCode != null && statusCode in 500..599 -> ErrorKind.SERVER
                error.possibleUnsupportedTransport -> ErrorKind.UNSUPPORTED
                else -> ErrorKind.NETWORK
            }
            InfraResult.Failure(
                InfraError(
                    kind = kind,
                    message = error.message ?: "Could not open the Kubernetes pod terminal",
                    retryable = statusCode == null || statusCode >= 500,
                    statusCode = statusCode,
                ),
            )
        } catch (error: IllegalArgumentException) {
            InfraResult.Failure(InfraError(ErrorKind.VALIDATION, error.message ?: "Invalid Kubernetes pod terminal request"))
        } catch (error: Throwable) {
            InfraResult.Failure(InfraError(ErrorKind.NETWORK, error.message ?: "Could not open the Kubernetes pod terminal", retryable = true))
        }
    }

    suspend fun openKubernetesPortForward(
        profile: ConnectionProfile,
        namespace: String,
        podName: String,
        remotePort: Int,
        localPort: Int = 0,
    ): InfraResult<KubernetesPortForwardSession> {
        if (profile.product != ProductId.KUBERNETES) {
            return InfraResult.Failure(InfraError(ErrorKind.UNSUPPORTED, "This connection does not provide Kubernetes port forwarding"))
        }
        if (profile.isDemo) {
            return InfraResult.Failure(InfraError(ErrorKind.UNSUPPORTED, "Live Kubernetes port forwarding is disabled in demo mode"))
        }
        if (settings.isReadOnly()) {
            return InfraResult.Failure(InfraError(ErrorKind.PERMISSION, "Read-only lock is enabled"))
        }
        val credentials = connections.credentials(profile)
            ?: return InfraResult.Failure(InfraError(ErrorKind.AUTHENTICATION, "Credentials are unavailable"))
        return try {
            val options = KubernetesPortForwardOptions(
                namespace = namespace,
                podName = podName,
                remotePort = remotePort,
                localPort = localPort,
            )
            InfraResult.Success(KubernetesPortForwardService().open(profile, credentials, options))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: KubernetesPortForwardException) {
            val statusCode = error.statusCode
            val kind = when {
                statusCode == 401 -> ErrorKind.AUTHENTICATION
                statusCode == 403 -> ErrorKind.PERMISSION
                statusCode != null && statusCode in 400..499 -> ErrorKind.VALIDATION
                statusCode != null && statusCode in 500..599 -> ErrorKind.SERVER
                error.possibleUnsupportedTransport -> ErrorKind.UNSUPPORTED
                else -> ErrorKind.NETWORK
            }
            InfraResult.Failure(
                InfraError(
                    kind = kind,
                    message = error.message ?: "Could not open Kubernetes port forwarding",
                    retryable = statusCode == null || statusCode >= 500,
                    statusCode = statusCode,
                ),
            )
        } catch (error: IllegalArgumentException) {
            InfraResult.Failure(InfraError(ErrorKind.VALIDATION, error.message ?: "Invalid Kubernetes port-forward request"))
        } catch (error: Throwable) {
            InfraResult.Failure(InfraError(ErrorKind.NETWORK, error.message ?: "Could not open Kubernetes port forwarding", retryable = true))
        }
    }

    suspend fun openProxmoxTerminal(
        profile: ConnectionProfile,
        featureId: String,
    ): InfraResult<ProxmoxTerminalSession> {
        if (profile.product != ProductId.PROXMOX) {
            return InfraResult.Failure(InfraError(ErrorKind.UNSUPPORTED, "This connection does not provide a Proxmox terminal"))
        }
        if (profile.isDemo) {
            return InfraResult.Failure(InfraError(ErrorKind.UNSUPPORTED, "Interactive terminals are disabled in demo mode"))
        }
        if (settings.isReadOnly()) {
            return InfraResult.Failure(InfraError(ErrorKind.PERMISSION, "Read-only lock is enabled"))
        }
        val credentials = connections.credentials(profile)
            ?: return InfraResult.Failure(InfraError(ErrorKind.AUTHENTICATION, "Credentials are unavailable"))
        return apiResult { ProxmoxTerminalService().open(profile, credentials, featureId) }
    }

    suspend fun openProxmoxVnc(
        profile: ConnectionProfile,
        featureId: String,
    ): InfraResult<ProxmoxVncSession> {
        if (profile.product != ProductId.PROXMOX) {
            return InfraResult.Failure(InfraError(ErrorKind.UNSUPPORTED, "This connection does not provide Proxmox VM consoles"))
        }
        if (profile.isDemo) {
            return InfraResult.Failure(InfraError(ErrorKind.UNSUPPORTED, "Live VM consoles are disabled in demo mode"))
        }
        if (settings.isReadOnly()) {
            return InfraResult.Failure(InfraError(ErrorKind.PERMISSION, "Read-only lock is enabled"))
        }
        val credentials = connections.credentials(profile)
            ?: return InfraResult.Failure(InfraError(ErrorKind.AUTHENTICATION, "Credentials are unavailable"))
        return apiResult { ProxmoxVncService().open(profile, credentials, featureId) }
    }

    private fun normalizeFor(product: ProductId, raw: String, credentials: CredentialPayload): String = when (product) {
        ProductId.CLOUDFLARE -> "https://api.cloudflare.com/client/v4"
        ProductId.PROXMOX -> normalizeEndpoint(raw, 8006)
        ProductId.KUBERNETES -> normalizeEndpoint(raw, 6443)
        ProductId.PANELICA -> normalizeEndpoint(raw.ifBlank { panelicaServerFromQr(credentials.apiToken).orEmpty() }, 8443)
        ProductId.PLESK -> normalizeEndpoint(raw, 8443)
        ProductId.CPANEL -> normalizeEndpoint(raw, 2087)
    }

    private fun panelicaServerFromQr(value: String): String? {
        val url = runCatching { Url(value.trim()) }.getOrNull() ?: return null
        val token = url.parameters["token"]?.takeIf { it.isNotBlank() } ?: return null
        return when (url.protocol.name.lowercase()) {
            "panelica" -> url.parameters["server"]?.takeIf { it.isNotBlank() }
            "https" -> buildString {
                append("https://")
                append(url.host)
                if (url.port != 0 && url.port != 443) append(":${url.port}")
            }
            else -> null
        }
    }

    private fun healthFor(error: InfraError): ConnectionHealth = when (error.kind) {
        ErrorKind.AUTHENTICATION -> ConnectionHealth.AUTHENTICATION_REJECTED
        ErrorKind.NETWORK -> ConnectionHealth.UNREACHABLE
        else -> ConnectionHealth.DEGRADED
    }
}
