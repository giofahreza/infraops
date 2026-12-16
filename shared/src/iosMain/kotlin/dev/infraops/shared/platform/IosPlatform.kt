package dev.infraops.shared.platform

import dev.infraops.shared.security.CredentialVault
import dev.infraops.shared.storage.LocalPreferences
import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.plugins.websocket.WebSockets
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import platform.CoreFoundation.CFDictionaryRef
import platform.CoreFoundation.CFTypeRefVar
import platform.Foundation.NSData
import platform.Foundation.NSDate
import platform.Foundation.NSMutableDictionary
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUserDefaults
import platform.Foundation.create
import platform.Security.SecItemAdd
import platform.Security.SecItemCopyMatching
import platform.Security.SecItemDelete
import platform.Security.SecItemUpdate
import platform.Security.errSecSuccess
import platform.Security.kSecAttrAccount
import platform.Security.kSecAttrService
import platform.Security.kSecClass
import platform.Security.kSecClassGenericPassword
import platform.Security.kSecMatchLimit
import platform.Security.kSecMatchLimitOne
import platform.Security.kSecReturnData
import platform.Security.kSecValueData

private const val KEYCHAIN_SERVICE = "dev.infraops.credentials"

@OptIn(ExperimentalForeignApi::class)
private class IosCredentialVault : CredentialVault {
    override suspend fun read(key: String): String? = memScoped {
        val query = baseQuery(key).apply {
            setObject(true, forKey = kSecReturnData)
            setObject(kSecMatchLimitOne, forKey = kSecMatchLimit)
        }
        val result = alloc<CFTypeRefVar>()
        val status = SecItemCopyMatching(query as CFDictionaryRef, result.ptr)
        if (status != errSecSuccess) return@memScoped null
        val data = result.value as? NSData ?: return@memScoped null
        NSString.create(data = data, encoding = NSUTF8StringEncoding)?.toString()
    }

    override suspend fun write(key: String, value: String) {
        val data = value.encodeToByteArray().usePinned { bytes ->
                NSData.create(bytes = bytes.addressOf(0), length = value.encodeToByteArray().size.toULong())
        }
        val query = baseQuery(key)
        val attributes = NSMutableDictionary().apply { setObject(data, forKey = kSecValueData) }
        val status = SecItemUpdate(query as CFDictionaryRef, attributes as CFDictionaryRef)
        if (status != errSecSuccess) {
            query.setObject(data, forKey = kSecValueData)
            SecItemAdd(query as CFDictionaryRef, null)
        }
    }

    override suspend fun delete(key: String) {
        SecItemDelete(baseQuery(key) as CFDictionaryRef)
    }

    private fun baseQuery(key: String) = NSMutableDictionary().apply {
        setObject(kSecClassGenericPassword, forKey = kSecClass)
        setObject(KEYCHAIN_SERVICE, forKey = kSecAttrService)
        setObject(key, forKey = kSecAttrAccount)
    }
}

private class IosLocalPreferences : LocalPreferences {
    private val defaults get() = NSUserDefaults.standardUserDefaults
    override suspend fun get(key: String): String? = defaults.stringForKey(key)
    override suspend fun put(key: String, value: String) { defaults.setObject(value, forKey = key) }
    override suspend fun remove(key: String) { defaults.removeObjectForKey(key) }
}

actual fun createCredentialVault(): CredentialVault = IosCredentialVault()
actual fun createLocalPreferences(): LocalPreferences = IosLocalPreferences()
actual fun currentEpochMillis(): Long = (NSDate().timeIntervalSince1970 * 1000).toLong()

actual fun createPlatformHttpClient(
    allowedHost: String,
    allowSelfSignedCertificate: Boolean,
): HttpClient = HttpClient(Darwin) {
    expectSuccess = false
    followRedirects = false
    install(WebSockets)
    if (allowSelfSignedCertificate) {
        engine {
            handleChallenge { _, _, challenge, completionHandler ->
                val host = challenge.protectionSpace.host
                val trust = challenge.protectionSpace.serverTrust
                if (host.equals(allowedHost, ignoreCase = true) && trust != null) {
                    completionHandler(
                        platform.Foundation.NSURLSessionAuthChallengeUseCredential,
                        platform.Foundation.NSURLCredential.credentialForTrust(trust),
                    )
                } else {
                    completionHandler(
                        platform.Foundation.NSURLSessionAuthChallengePerformDefaultHandling,
                        null,
                    )
                }
            }
        }
    }
}
