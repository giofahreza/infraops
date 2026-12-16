package dev.infraops.shared.platform

import dev.infraops.shared.security.CredentialVault
import dev.infraops.shared.storage.LocalPreferences
import io.ktor.client.HttpClient

expect fun createCredentialVault(): CredentialVault
expect fun createLocalPreferences(): LocalPreferences
expect fun createPlatformHttpClient(allowedHost: String, allowSelfSignedCertificate: Boolean): HttpClient
expect fun currentEpochMillis(): Long
