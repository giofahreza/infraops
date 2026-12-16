package dev.infraops.shared.storage

import dev.infraops.shared.platform.createLocalPreferences

class AppSettingsRepository(private val preferences: LocalPreferences = createLocalPreferences()) {
    suspend fun isReadOnly(): Boolean = preferences.get(READ_ONLY_KEY) == "true"

    suspend fun setReadOnly(enabled: Boolean) {
        preferences.put(READ_ONLY_KEY, enabled.toString())
    }

    suspend fun showOperationNotifications(): Boolean = preferences.get(NOTIFICATIONS_ENABLED_KEY) != "false"

    suspend fun setShowOperationNotifications(enabled: Boolean) {
        preferences.put(NOTIFICATIONS_ENABLED_KEY, enabled.toString())
    }

    suspend fun notifySuccessfulOperations(): Boolean = preferences.get(NOTIFY_SUCCESS_KEY) == "true"

    suspend fun setNotifySuccessfulOperations(enabled: Boolean) {
        preferences.put(NOTIFY_SUCCESS_KEY, enabled.toString())
    }

    suspend fun notifyFailedOperations(): Boolean = preferences.get(NOTIFY_FAILURE_KEY) != "false"

    suspend fun setNotifyFailedOperations(enabled: Boolean) {
        preferences.put(NOTIFY_FAILURE_KEY, enabled.toString())
    }

    private companion object {
        const val READ_ONLY_KEY = "settings.read-only"
        const val NOTIFICATIONS_ENABLED_KEY = "settings.notifications.enabled"
        const val NOTIFY_SUCCESS_KEY = "settings.notifications.success"
        const val NOTIFY_FAILURE_KEY = "settings.notifications.failure"
    }
}
