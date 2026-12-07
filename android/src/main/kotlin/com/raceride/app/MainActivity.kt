package com.raceride.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import android.graphics.Color
import com.raceride.app.data.prefs.AppPrefs
import com.raceride.app.sync.SyncService
import com.raceride.app.ui.nav.RaceRideNavHost
import org.koin.android.ext.android.inject
import com.raceride.app.ui.theme.RaceRideTheme

class MainActivity : ComponentActivity() {
    private val prefs: AppPrefs by inject()

    override fun onStart() {
        super.onStart()
        // "Keep sync on": the service can only be started while the app is in the foreground.
        if (prefs.syncKeepOn) SyncService.start(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        setContent {
            RaceRideTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { RaceRideNavHost() }
            }
        }
    }
}
