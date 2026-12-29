package de.feuerwehr.einsatzapp.fcm

import android.app.ActivityOptions
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import de.feuerwehr.einsatzapp.MainActivity

object AlarmLaunchHelper {

    private val retryHandler = Handler(Looper.getMainLooper())

    fun launchIncident(
        context: Context,
        alarmId: Long,
        title: String? = null,
        address: String? = null,
    ) {
        if (alarmId <= 0L || alarmId == 999_001L) return
        AlarmOpenStore.save(context, alarmId)
        wakeScreen(context)
        val intent = Intent(context, MainActivity::class.java).apply {
            action = "de.feuerwehr.einsatzapp.OPEN_ALARM"
            putExtra(PushMessagingService.EXTRA_ALARM_ID, alarmId)
            if (!title.isNullOrBlank()) {
                putExtra(PushMessagingService.EXTRA_ALARM_TITLE, title)
            }
            if (!address.isNullOrBlank()) {
                putExtra(PushMessagingService.EXTRA_ALARM_ADDRESS, address)
            }
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_SINGLE_TOP or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
        }
        tryLaunch(context, intent, alarmId)
        retryHandler.postDelayed({ tryLaunch(context, intent, alarmId) }, 700L)
        retryHandler.postDelayed({ tryLaunch(context, intent, alarmId) }, 2_000L)
    }

    private fun tryLaunch(context: Context, intent: Intent, alarmId: Long) {
        val options = backgroundLaunchOptions()
        runCatching { context.startActivity(intent, options) }
        runCatching {
            PendingIntent.getActivity(
                context,
                AlarmNotificationHelper.notificationIdFor(alarmId),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            ).send(context, 0, null, null, null, null, options)
        }
    }

    private fun backgroundLaunchOptions(): Bundle? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            return null
        }
        return ActivityOptions.makeBasic().apply {
            setPendingIntentBackgroundActivityStartMode(
                ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED,
            )
        }.toBundle()
    }

    fun canDrawOverlays(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)

    fun canUseFullScreenIntent(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return true
        val manager = context.getSystemService(NotificationManager::class.java) ?: return true
        return manager.canUseFullScreenIntent()
    }

    fun openOverlaySettings(context: Context) {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    fun openFullScreenIntentSettings(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            openOverlaySettings(context)
            return
        }
        val intent = Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { context.startActivity(intent) }
    }

    private fun wakeScreen(context: Context) {
        val power = context.getSystemService(PowerManager::class.java) ?: return
        @Suppress("DEPRECATION")
        val lock = power.newWakeLock(
            PowerManager.SCREEN_BRIGHT_WAKE_LOCK or
                PowerManager.ACQUIRE_CAUSES_WAKEUP or
                PowerManager.ON_AFTER_RELEASE,
            "einsatzapp:alarm",
        )
        runCatching { lock.acquire(8_000L) }
    }
}
