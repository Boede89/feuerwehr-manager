package de.feuerwehr.einsatzapp.data

import android.content.Context
import de.feuerwehr.einsatzapp.fcm.AlarmNotificationHelper
import de.feuerwehr.einsatzapp.fcm.TokenRefreshWorker
import de.feuerwehr.einsatzapp.location.LocationTrackingController

object ForceLogout {

    suspend fun run(context: Context) {
        AlarmNotificationHelper.dismissActiveAlarm(context)
        SessionStore(context).clear()
        CredentialStore(context).clear()
        TokenRefreshWorker.cancel(context)
        LocationTrackingController.stop(context)
    }
}
