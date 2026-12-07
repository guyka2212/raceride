package com.raceride.app.ui.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.raceride.app.data.prefs.AppPrefs
import com.raceride.app.domain.RecordingState
import com.raceride.app.recording.RecordingController
import com.raceride.app.ui.history.HistoryScreen
import com.raceride.app.ui.history.SessionDetailScreen
import com.raceride.app.ui.home.HomeScreen
import com.raceride.app.ui.onboarding.PermissionsScreen
import com.raceride.app.ui.record.RecordingScreen
import com.raceride.app.ui.sync.SyncScreen
import org.koin.compose.koinInject

object Routes {
    const val ONBOARDING = "onboarding"
    const val HOME = "home"
    const val RECORDING = "recording"
    const val HISTORY = "history"
    const val SESSION = "session/{id}"
    const val SYNC = "sync"
    fun session(id: String) = "session/$id"
}

@Composable
fun RaceRideNavHost(nav: NavHostController = rememberNavController(), prefs: AppPrefs = koinInject(), controller: RecordingController = koinInject()) {
    val state by controller.state.collectAsState()
    // Coming back to the app while recording (e.g. from the notification): show the live screen.
    LaunchedEffect(state is RecordingState.Recording || state is RecordingState.Calibrating) {
        if (state.isActive && nav.currentDestination?.route != Routes.RECORDING) nav.navigate(Routes.RECORDING) { launchSingleTop = true }
    }

    NavHost(nav, startDestination = if (prefs.onboardingDone) Routes.HOME else Routes.ONBOARDING) {
        composable(Routes.ONBOARDING) {
            PermissionsScreen(onDone = {
                prefs.onboardingDone = true
                nav.navigate(Routes.HOME) { popUpTo(Routes.ONBOARDING) { inclusive = true } }
            })
        }
        composable(Routes.HOME) {
            HomeScreen(
                onNeedPermissions = { nav.navigate(Routes.ONBOARDING) },
                onOpenRecording = { nav.navigate(Routes.RECORDING) { launchSingleTop = true } },
                onOpenHistory = { nav.navigate(Routes.HISTORY) },
                onOpenSession = { nav.navigate(Routes.session(it)) },
                onOpenSync = { nav.navigate(Routes.SYNC) { launchSingleTop = true } },
            )
        }
        composable(Routes.SYNC) { SyncScreen(onBack = { nav.popBackStack() }) }
        composable(Routes.RECORDING) {
            RecordingScreen(
                onClose = { nav.popBackStack(Routes.HOME, inclusive = false) },
                onOpenSession = { id -> nav.navigate(Routes.session(id)) { popUpTo(Routes.HOME) } },
            )
        }
        composable(Routes.HISTORY) {
            HistoryScreen(onBack = { nav.popBackStack() }, onOpenSession = { nav.navigate(Routes.session(it)) })
        }
        composable(Routes.SESSION) { entry ->
            SessionDetailScreen(id = entry.arguments?.getString("id") ?: "", onBack = { nav.popBackStack() })
        }
    }
}
