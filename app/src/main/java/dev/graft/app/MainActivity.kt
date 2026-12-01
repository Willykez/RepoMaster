package dev.graft.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import dev.graft.app.data.AppearancePrefs
import dev.graft.app.ui.navigation.GraftApp
import dev.graft.app.ui.screens.onboarding.OnboardingScreen
import dev.graft.app.ui.screens.onboarding.SplashScreen
import dev.graft.app.ui.screens.onboarding.Tutorial
import dev.graft.app.ui.components.CrashDialogHost
import dev.graft.app.ui.components.CrashReporter
import dev.graft.app.ui.components.LiquidPrefs
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import dev.graft.app.ui.theme.AccentPalettes
import dev.graft.app.ui.theme.GraftTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        CrashReporter.install(this)
        LiquidPrefs.load(this)
        val lastCrash = CrashReporter.take(this)
        // If the last crash came from the new drawing code, switch it off until the user turns it back on.
        if (lastCrash != null && Regex("Liquid|RuntimeShader|AGSL|GraphicsLayer|RenderEffect").containsMatchIn(lastCrash)) {
            LiquidPrefs.set(this, false)
        }
        Tutorial.init(this)

        setContent {
            val themeMode by AppearancePrefs.themeMode.collectAsState()
            val dynamicColor by AppearancePrefs.dynamicColor.collectAsState()
            val accent by AppearancePrefs.accent.collectAsState()

            val darkTheme = when (themeMode) {
                AppearancePrefs.ThemeMode.SYSTEM -> isSystemInDarkTheme()
                AppearancePrefs.ThemeMode.LIGHT -> false
                AppearancePrefs.ThemeMode.DARK -> true
            }
            val palette = remember(accent) { AccentPalettes.resolve(accent.presetId, accent.customHex) }

            GraftTheme(darkTheme = darkTheme, palette = palette, dynamicColor = dynamicColor) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    CrashDialogHost(lastCrash)
                    var splash by rememberSaveable { mutableStateOf(true) }
                    val tutorial by Tutorial.visible.collectAsState()
                    if (splash) {
                        SplashScreen(onDone = { splash = false })
                    } else {
                        GraftApp()
                        if (tutorial) OnboardingScreen() // overlay keeps navigation state underneath
                    }
                }
            }
        }
    }
}
