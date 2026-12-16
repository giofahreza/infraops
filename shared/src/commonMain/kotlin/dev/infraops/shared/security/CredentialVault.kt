package dev.infraops.shared.security

/** Implementations must use Android Keystore-backed storage or the iOS Keychain. */
interface CredentialVault {
    suspend fun read(key: String): String?
    suspend fun write(key: String, value: String)
    suspend fun delete(key: String)
}
