package dev.infraops.shared.platform

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Process-level foreground state published by the Android and iOS app entry points. */
object PlatformLifecycle {
    private val mutableIsForeground = MutableStateFlow(true)

    /** True while the application is visible and active in the foreground. */
    val isForeground: StateFlow<Boolean> = mutableIsForeground.asStateFlow()

    /** Called by platform lifecycle callbacks; consumers should observe [isForeground]. */
    fun publishForeground(isForeground: Boolean) {
        mutableIsForeground.value = isForeground
    }
}
