package com.ttsaudiobook.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ttsaudiobook.app.data.UserPreferences
import com.ttsaudiobook.app.ui.i18n.withAppLanguage
import com.ttsaudiobook.app.ui.navigation.AppNavGraph
import com.ttsaudiobook.app.ui.theme.TruyenAudioTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as TruyenAudioApp).container
        setContent {
            val prefs by container.prefsRepository.preferencesFlow
                .collectAsStateWithLifecycle(initialValue = UserPreferences())
            val localizedContext = remember(prefs.appLanguage, resources.configuration) {
                this@MainActivity.withAppLanguage(prefs.appLanguage)
            }
            CompositionLocalProvider(
                LocalContext provides localizedContext,
                LocalConfiguration provides localizedContext.resources.configuration
            ) {
                TruyenAudioTheme {
                    AppNavGraph(container = container)
                }
            }
        }
    }
}
