package com.ttsaudiobook.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.ttsaudiobook.app.ui.navigation.AppNavGraph
import com.ttsaudiobook.app.ui.theme.TruyenAudioTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as TruyenAudioApp).container
        setContent {
            TruyenAudioTheme {
                AppNavGraph(container = container)
            }
        }
    }
}
