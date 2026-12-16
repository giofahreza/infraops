package dev.infraops.shared.storage

import dev.infraops.shared.model.ConnectionProfile
import dev.infraops.shared.model.CredentialPayload
import dev.infraops.shared.model.ProductId
import dev.infraops.shared.platform.createCredentialVault
import dev.infraops.shared.platform.currentEpochMillis
import dev.infraops.shared.platform.createLocalPreferences
import dev.infraops.shared.security.CredentialVault
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlin.random.Random

data class ConnectionDraft(
    val displayName: String,
    val product: ProductId,
    val endpoint: String,
    val allowSelfSignedCertificate: Boolean = false,
)

class ConnectionRepository(
    private val preferences: LocalPreferences = createLocalPreferences(),
    private val credentialVault: CredentialVault = createCredentialVault(),
    private val json: Json = Json { ignoreUnknownKeys = true },
) {
    private val mutationLock = Mutex()

    suspend fun profiles(): List<ConnectionProfile> = readProfiles()

    suspend fun activeProfile(): ConnectionProfile? {
        val activeId = preferences.get(ACTIVE_PROFILE_KEY) ?: return null
        return readProfiles().firstOrNull { it.id == activeId }
    }

    suspend fun credentials(profile: ConnectionProfile): CredentialPayload? {
        // Demo adapters never authenticate. Returning an empty payload also
        // prevents demo profiles from retaining or reusing live credentials.
        if (profile.isDemo) return CredentialPayload()
        val serialized = credentialVault.read(profile.credentialKey) ?: return null
        return runCatching { json.decodeFromString<CredentialPayload>(serialized) }.getOrNull()
    }

    suspend fun add(draft: ConnectionDraft, payload: CredentialPayload): ConnectionProfile = mutationLock.withLock {
        val profiles = readProfiles()
        val id = newId()
        val credentialKey = "connection:$id"
        val profile = ConnectionProfile(
            id = id,
            displayName = draft.displayName.trim().ifBlank { draft.product.label },
            product = draft.product,
            endpoint = draft.endpoint.trim().trimEnd('/'),
            credentialKey = credentialKey,
            allowSelfSignedCertificate = draft.allowSelfSignedCertificate,
            createdAtEpochMillis = currentEpochMillis(),
        )
        credentialVault.write(credentialKey, json.encodeToString(payload))
        try {
            saveProfiles(profiles + profile)
            if (preferences.get(ACTIVE_PROFILE_KEY) == null) preferences.put(ACTIVE_PROFILE_KEY, id)
        } catch (error: Throwable) {
            credentialVault.delete(credentialKey)
            throw error
        }
        profile
    }

    suspend fun addDemo(product: ProductId): ConnectionProfile = mutationLock.withLock {
        val seed = DemoProfiles.seed(product)
        val profiles = readProfiles()
        profiles.firstOrNull { it.product == product && it.isDemo }?.let { existing ->
            preferences.put(ACTIVE_PROFILE_KEY, existing.id)
            return@withLock existing
        }
        val id = newId()
        val profile = ConnectionProfile(
            id = id,
            displayName = seed.name,
            product = product,
            endpoint = seed.endpoint,
            credentialKey = "",
            allowSelfSignedCertificate = false,
            isDemo = true,
            createdAtEpochMillis = currentEpochMillis(),
        )
        saveProfiles(profiles + profile)
        preferences.put(ACTIVE_PROFILE_KEY, id)
        profile
    }

    suspend fun setActive(profileId: String) = mutationLock.withLock {
        require(readProfiles().any { it.id == profileId }) { "Connection no longer exists" }
        preferences.put(ACTIVE_PROFILE_KEY, profileId)
    }

    suspend fun remove(profileId: String) = mutationLock.withLock {
        val profiles = readProfiles()
        val removed = profiles.firstOrNull { it.id == profileId } ?: return@withLock
        saveProfiles(profiles.filterNot { it.id == profileId })
        removed.credentialKey.takeIf { it.isNotBlank() }?.let { credentialVault.delete(it) }
        if (preferences.get(ACTIVE_PROFILE_KEY) == profileId) {
            val next = profiles.firstOrNull { it.id != profileId }
            if (next == null) preferences.remove(ACTIVE_PROFILE_KEY)
            else preferences.put(ACTIVE_PROFILE_KEY, next.id)
        }
    }

    suspend fun update(
        profile: ConnectionProfile,
        payload: CredentialPayload? = null,
    ) = mutationLock.withLock {
        val profiles = readProfiles()
        val existing = profiles.firstOrNull { it.id == profile.id } ?: error("Connection no longer exists")
        check(!existing.isDemo && !profile.isDemo) { "Demo connections cannot be edited" }
        val previousCredential = if (payload != null) credentialVault.read(existing.credentialKey) else null
        payload?.let { credentialVault.write(existing.credentialKey, json.encodeToString(it)) }
        try {
            saveProfiles(profiles.map { if (it.id == profile.id) profile else it })
        } catch (error: Throwable) {
            if (payload != null) {
                if (previousCredential == null) credentialVault.delete(existing.credentialKey)
                else credentialVault.write(existing.credentialKey, previousCredential)
            }
            throw error
        }
    }

    private suspend fun readProfiles(): List<ConnectionProfile> {
        val source = preferences.get(PROFILES_KEY) ?: return emptyList()
        return runCatching { json.decodeFromString(ListSerializer(ConnectionProfile.serializer()), source) }
            .getOrElse { emptyList() }
    }

    private suspend fun saveProfiles(profiles: List<ConnectionProfile>) {
        preferences.put(PROFILES_KEY, json.encodeToString(ListSerializer(ConnectionProfile.serializer()), profiles))
    }

    private fun newId(): String = "conn-${currentEpochMillis().toString(36)}-${Random.nextLong().toULong().toString(16)}"

    private companion object {
        const val PROFILES_KEY = "connections.v1"
        const val ACTIVE_PROFILE_KEY = "active-connection"
    }
}

private data class DemoSeed(
    val name: String,
    val endpoint: String,
)

private object DemoProfiles {
    fun seed(product: ProductId): DemoSeed = when (product) {
        ProductId.PANELICA -> DemoSeed("Demo Panelica", "https://panelica.demo.invalid:8443")
        ProductId.PLESK -> DemoSeed("Demo Plesk", "https://plesk.demo.invalid:8443")
        ProductId.CPANEL -> DemoSeed("Demo cPanel", "https://cpanel.demo.invalid:2087")
        ProductId.PROXMOX -> DemoSeed("Demo Proxmox", "https://proxmox.demo.invalid:8006")
        ProductId.KUBERNETES -> DemoSeed("Demo Kubernetes", "https://kubernetes.demo.invalid:6443")
        ProductId.CLOUDFLARE -> DemoSeed("Demo Cloudflare", "https://cloudflare.demo.invalid")
    }
}
