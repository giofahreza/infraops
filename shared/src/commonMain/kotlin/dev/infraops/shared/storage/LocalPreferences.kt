package dev.infraops.shared.storage

/** Stores non-secret app state only. Credentials belong in the secure credential vault. */
interface LocalPreferences {
    suspend fun get(key: String): String?
    suspend fun put(key: String, value: String)
    suspend fun remove(key: String)
}
