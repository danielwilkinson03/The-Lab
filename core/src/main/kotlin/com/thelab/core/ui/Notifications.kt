package com.thelab.core.ui

import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect

/** Whether Android shows this app's notifications, and the way to [ask] the owner for it. */
class NotificationPermission(val allowed: Boolean, val ask: () -> Unit)

/** The feature that uses this also lists `POST_NOTIFICATIONS` in its manifest. */
@Composable
fun rememberNotificationPermission(): NotificationPermission {
    val context = LocalContext.current
    val notifications = context.getSystemService(NotificationManager::class.java)
    var allowed by remember { mutableStateOf(notifications.areNotificationsEnabled()) }
    LifecycleResumeEffect(Unit) {
        allowed = notifications.areNotificationsEnabled()
        onPauseOrDispose {}
    }
    var askedAt by remember { mutableLongStateOf(0) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        allowed = notifications.areNotificationsEnabled()
        // After two times no, Android stops asking, and only its settings help. An answer this quick isn't a person's.
        if (!allowed && SystemClock.elapsedRealtime() - askedAt < 500) {
            context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
        }
    }
    return NotificationPermission(allowed) {
        askedAt = SystemClock.elapsedRealtime()
        launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}
