package dev.infraops.app

import android.app.Application
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.infraops.shared.platform.AndroidServices
import dev.infraops.shared.platform.PlatformLifecycle
import dev.infraops.ui.InfraOpsApp

class InfraOpsApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        AndroidServices.application = this
    }
}

class MainActivity : ComponentActivity() {
    private var immersiveTerminal = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            var backEnabled by remember { mutableStateOf(false) }
            var backAction by remember { mutableStateOf<(() -> Unit)?>(null) }
            BackHandler(enabled = backEnabled) { backAction?.invoke() }
            InfraOpsApp(onSystemBackHandlerChanged = { enabled, action ->
                backEnabled = enabled
                backAction = action
            }, onImmersiveTerminalChanged = ::setImmersiveTerminal, supportsAndroidFullscreenTerminal = true)
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && immersiveTerminal) applySystemBars(immersive = true)
    }

    private fun setImmersiveTerminal(immersive: Boolean) {
        if (immersiveTerminal == immersive) return
        immersiveTerminal = immersive
        applySystemBars(immersive)
    }

    private fun applySystemBars(immersive: Boolean) {
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        if (immersive) {
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onStart() {
        super.onStart()
        PlatformLifecycle.publishForeground(true)
    }

    override fun onStop() {
        PlatformLifecycle.publishForeground(false)
        super.onStop()
    }
}
