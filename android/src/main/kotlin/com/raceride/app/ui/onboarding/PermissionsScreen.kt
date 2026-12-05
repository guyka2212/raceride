package com.raceride.app.ui.onboarding

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.raceride.app.ui.theme.RaceColors

object Permissions {
    fun hasPreciseLocation(c: Context) = ContextCompat.checkSelfPermission(c, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    fun hasNotifications(c: Context) = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    fun ignoresBatteryOptimizations(c: Context) = c.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(c.packageName)
}

/**
 * Explains and requests what recording needs: precise location (required), notifications (to show the
 * recording notification) and an exemption from battery optimization (so the phone does not kill a
 * 2-hour session with the screen off).
 */
@SuppressLint("BatteryLife")
@Composable
fun PermissionsScreen(onDone: () -> Unit) {
    val context = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { refresh++; onPauseOrDispose { } }
    val location = remember(refresh) { Permissions.hasPreciseLocation(context) }
    val notifications = remember(refresh) { Permissions.hasNotifications(context) }
    val battery = remember(refresh) { Permissions.ignoresBatteryOptimizations(context) }
    var locationAsks by remember { mutableIntStateOf(0) }

    val locationLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh++; locationAsks++ }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh++ }

    Column(
        Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Before you ride", style = MaterialTheme.typography.headlineLarge)
        Text("RaceRide records from the phone's GPS and motion sensors. It needs a few permissions to do that reliably.",
            color = MaterialTheme.colorScheme.onSurfaceVariant)

        Step(
            title = "Precise location (required)",
            text = "GPS gives speed, distance, your driving line and lap times. Choose \"Precise\" and \"While using the app\": " +
                "recording runs as a visible foreground service, so background location is never needed.",
            done = location,
            action = if (locationAsks >= 2 && !location) "Open app settings" else "Allow location",
            onAction = {
                if (locationAsks >= 2) openAppSettings(context)
                else locationLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            },
        )
        if (Build.VERSION.SDK_INT >= 33) Step(
            title = "Notifications",
            text = "Shows the recording notification with elapsed time and speed, so you always know a session is running.",
            done = notifications,
            action = "Allow notifications",
            onAction = { notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
        )
        Step(
            title = "Battery optimization",
            text = "Some phones stop apps in the background to save battery, even while recording. Allowing RaceRide to " +
                "ignore battery optimization keeps long sessions (2 h+) running with the screen off. It only uses " +
                "power while you record.",
            done = battery,
            action = "Don't optimize RaceRide",
            onAction = {
                runCatching {
                    context.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}")))
                }.onFailure { context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
            },
        )
        Row(verticalAlignment = Alignment.Top) {
            Icon(Icons.Filled.Info, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp).padding(top = 2.dp))
            Text(
                "  Xiaomi, Huawei, Oppo, OnePlus and Samsung phones may have extra battery settings (\"auto-start\", " +
                    "\"sleeping apps\"). If a recording stops by itself, check those for RaceRide.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(8.dp))
        Button(onClick = onDone, enabled = location, modifier = Modifier.fillMaxWidth().height(56.dp)) {
            Text(if (location) "Continue" else "Location is required to record")
        }
    }
}

@Composable
private fun Step(title: String, text: String, done: Boolean, action: String, onAction: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                if (done) Icon(Icons.Filled.CheckCircle, "Done", tint = RaceColors.Green)
            }
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (!done) OutlinedButton(onClick = onAction) { Text(action) }
        }
    }
}

fun openAppSettings(context: Context) {
    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
}
