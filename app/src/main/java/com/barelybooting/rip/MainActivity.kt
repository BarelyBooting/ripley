package com.barelybooting.rip

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.barelybooting.rip.session.SessionViewModel
import com.barelybooting.rip.session.SettingsViewModel
import com.barelybooting.rip.ui.LocalAppSettings
import com.barelybooting.rip.ui.RipleyApp
import com.barelybooting.rip.ui.theme.RipleyTheme

class MainActivity : ComponentActivity() {
    private val vm: SessionViewModel by viewModels()
    private val settings: SettingsViewModel by viewModels()

    // Bell and music are silent while RIPley is off screen.
    override fun onStart() {
        super.onStart()
        vm.onVisible(true)
    }

    override fun onStop() {
        vm.onVisible(false)
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Android 15+ draws edge to edge whatever the app asks for (targetSdk 37 here). Asking explicitly also sets the
        // status and navigation bar icon colours from the light or dark theme, which the platform default does not.
        // Keeping the screen on is scoped to the terminal screen (TerminalScreen), not the whole app.
        enableEdgeToEdge()
        setContent {
            val choices by settings.settings.collectAsStateWithLifecycle()
            CompositionLocalProvider(LocalAppSettings provides choices) {
                RipleyTheme(choices.theme) { RipleyApp(vm) }
            }
        }
    }
}
