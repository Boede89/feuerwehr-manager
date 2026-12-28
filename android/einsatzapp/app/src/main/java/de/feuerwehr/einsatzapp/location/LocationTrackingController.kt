package de.feuerwehr.einsatzapp.location

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import de.feuerwehr.einsatzapp.data.CredentialStore

object LocationTrackingController {

    fun startIfPossible(context: Context) {
        val appContext = context.applicationContext
        if (!LocationPermissionHelper.hasFineLocation(appContext)) {
            return
        }
        if (CredentialStore(appContext).load() == null) {
            return
        }
        val intent = Intent(appContext, LocationTrackingService::class.java)
        runCatching {
            ContextCompat.startForegroundService(appContext, intent)
        }
    }

    fun stop(context: Context) {
        val appContext = context.applicationContext
        appContext.stopService(Intent(appContext, LocationTrackingService::class.java))
    }
}
