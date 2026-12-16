package dev.infraops.app

import androidx.compose.ui.window.ComposeUIViewController
import dev.infraops.shared.platform.PlatformLifecycle
import dev.infraops.ui.InfraOpsApp
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationDidBecomeActiveNotification
import platform.UIKit.UIApplicationDidEnterBackgroundNotification
import platform.UIKit.UIApplicationStateActive

private var lifecycleObserversInstalled = false
private val lifecycleObserverTokens = mutableListOf<Any>()

private fun installLifecycleObservers() {
    if (lifecycleObserversInstalled) return
    lifecycleObserversInstalled = true

    val center = NSNotificationCenter.defaultCenter
    val mainQueue = NSOperationQueue.mainQueue
    lifecycleObserverTokens += center.addObserverForName(
        name = UIApplicationDidBecomeActiveNotification,
        `object` = null,
        queue = mainQueue,
        usingBlock = { PlatformLifecycle.publishForeground(true) },
    )
    lifecycleObserverTokens += center.addObserverForName(
        name = UIApplicationDidEnterBackgroundNotification,
        `object` = null,
        queue = mainQueue,
        usingBlock = { PlatformLifecycle.publishForeground(false) },
    )
    PlatformLifecycle.publishForeground(UIApplication.sharedApplication.applicationState == UIApplicationStateActive)
}

fun MainViewController() = ComposeUIViewController {
    installLifecycleObservers()
    InfraOpsApp()
}
