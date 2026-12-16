package dev.infraops.shared.platform

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import dev.infraops.shared.security.CredentialVault
import dev.infraops.shared.storage.LocalPreferences
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.plugins.websocket.WebSockets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

object AndroidServices {
    lateinit var application: Application
}

private fun appContext(): Context = AndroidServices.application.applicationContext

private class AndroidCredentialVault : CredentialVault {
    private val preferences: SharedPreferences by lazy {
        val context = appContext()
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            "infraops-secure-store",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    override suspend fun read(key: String): String? = withContext(Dispatchers.IO) {
        preferences.getString(key, null)
    }

    override suspend fun write(key: String, value: String) = withContext(Dispatchers.IO) {
        preferences.edit().putString(key, value).apply()
    }

    override suspend fun delete(key: String) = withContext(Dispatchers.IO) {
        preferences.edit().remove(key).apply()
    }
}

private class AndroidLocalPreferences : LocalPreferences {
    private val preferences: SharedPreferences by lazy {
        appContext().getSharedPreferences("infraops-local", Context.MODE_PRIVATE)
    }

    override suspend fun get(key: String): String? = withContext(Dispatchers.IO) {
        preferences.getString(key, null)
    }

    override suspend fun put(key: String, value: String) = withContext(Dispatchers.IO) {
        preferences.edit().putString(key, value).apply()
    }

    override suspend fun remove(key: String) = withContext(Dispatchers.IO) {
        preferences.edit().remove(key).apply()
    }
}

actual fun createCredentialVault(): CredentialVault = AndroidCredentialVault()
actual fun createLocalPreferences(): LocalPreferences = AndroidLocalPreferences()
actual fun currentEpochMillis(): Long = System.currentTimeMillis()

actual fun createPlatformHttpClient(
    allowedHost: String,
    allowSelfSignedCertificate: Boolean,
): HttpClient = HttpClient(OkHttp) {
    expectSuccess = false
    followRedirects = false
    install(WebSockets)
    engine {
        if (allowSelfSignedCertificate) {
            val trustManager = object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
                override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
            val context = SSLContext.getInstance("TLS")
            context.init(null, arrayOf(trustManager), SecureRandom())
            config {
                sslSocketFactory(context.socketFactory, trustManager)
                hostnameVerifier { host, _ -> host.equals(allowedHost, ignoreCase = true) }
            }
        }
    }
}
