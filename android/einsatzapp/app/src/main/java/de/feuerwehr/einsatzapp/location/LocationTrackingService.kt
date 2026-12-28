package de.feuerwehr.einsatzapp.location

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import de.feuerwehr.einsatzapp.MainActivity
import de.feuerwehr.einsatzapp.R
import de.feuerwehr.einsatzapp.data.CredentialStore
import de.feuerwehr.einsatzapp.data.FeuerwehrApiClient
import de.feuerwehr.einsatzapp.data.ServerConfigStore
import de.feuerwehr.einsatzapp.data.SessionRefreshHelper
import de.feuerwehr.einsatzapp.data.SessionStore
import de.feuerwehr.einsatzapp.settings.NotificationChannelHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Hält den Fahrzeugstandort auch bei geschlossener App aktuell. */
class LocationTrackingService : Service(), LocationListener {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var lastSentAt = 0L
    private var lastSentLat = 0.0
    private var lastSentLng = 0.0
    private var updatesStarted = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        NotificationChannelHelper.ensureLocationChannel(this)
        startAsForeground()
        startLocationUpdates()
        sendLastKnown()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (CredentialStore(this).load() == null || !LocationPermissionHelper.hasFineLocation(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        startAsForeground()
        startLocationUpdates()
        return START_STICKY
    }

    override fun onDestroy() {
        runCatching {
            getSystemService(LocationManager::class.java)?.removeUpdates(this)
        }
        updatesStarted = false
        scope.cancel()
        super.onDestroy()
    }

    override fun onLocationChanged(location: Location) {
        maybeSend(location)
    }

    private fun startAsForeground() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun startLocationUpdates() {
        if (!LocationPermissionHelper.hasFineLocation(this)) {
            stopSelf()
            return
        }
        if (updatesStarted) {
            return
        }
        val manager = getSystemService(LocationManager::class.java) ?: return
        val looper = Looper.getMainLooper()
        if (manager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
            manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, UPDATE_INTERVAL_MS, 5f, this, looper)
        }
        if (manager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
            manager.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, UPDATE_INTERVAL_MS, 10f, this, looper)
        }
        updatesStarted = true
    }

    private fun sendLastKnown() {
        if (!LocationPermissionHelper.hasFineLocation(this)) return
        val manager = getSystemService(LocationManager::class.java) ?: return
        val location = manager.getLastKnownLocation(LocationManager.GPS_PROVIDER)
            ?: manager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
            ?: return
        maybeSend(location)
    }

    private fun maybeSend(location: Location) {
        val now = System.currentTimeMillis()
        val moved = distanceMeters(lastSentLat, lastSentLng, location.latitude, location.longitude) >= 8.0
        if (lastSentAt > 0L && now - lastSentAt < MIN_SEND_INTERVAL_MS && !moved) {
            return
        }
        lastSentAt = now
        lastSentLat = location.latitude
        lastSentLng = location.longitude
        scope.launch {
            sendPosition(location.latitude, location.longitude)
        }
    }

    private suspend fun sendPosition(lat: Double, lng: Double) {
        if (CredentialStore(this).load() == null) {
            stopSelf()
            return
        }
        val sessionStore = SessionStore(this)
        var session = sessionStore.session.first()
        if (session == null) {
            if (!SessionRefreshHelper.silentReLogin(this)) {
                return
            }
            session = sessionStore.session.first() ?: return
        }
        if (session.unitId <= 0L) {
            return
        }
        val baseUrl = ServerConfigStore(this).currentServerBaseUrl()
        val first = FeuerwehrApiClient.instance.sendPosition(
            baseUrl,
            session.sessionCookie,
            session.unitId,
            lat,
            lng,
        )
        if (first.isSuccess) {
            return
        }
        if (SessionRefreshHelper.silentReLogin(this)) {
            val refreshed = sessionStore.session.first() ?: return
            FeuerwehrApiClient.instance.sendPosition(
                baseUrl,
                refreshed.sessionCookie,
                refreshed.unitId,
                lat,
                lng,
            )
        }
    }

    private fun buildNotification(): Notification {
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, NotificationChannelHelper.CHANNEL_LOCATION)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.location_tracking_title))
            .setContentText(getString(R.string.location_tracking_text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openApp)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    companion object {
        private const val NOTIFICATION_ID = 7101
        private const val UPDATE_INTERVAL_MS = 15_000L
        private const val MIN_SEND_INTERVAL_MS = 10_000L

        private fun distanceMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
            if (lat1 == 0.0 && lng1 == 0.0) return Double.MAX_VALUE
            val earth = 6371000.0
            val dLat = Math.toRadians(lat2 - lat1)
            val dLng = Math.toRadians(lng2 - lng1)
            val a = Math.sin(dLat / 2) * Math.sin(dLat / 2) +
                Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2)) *
                Math.sin(dLng / 2) * Math.sin(dLng / 2)
            return 2 * earth * Math.asin(Math.min(1.0, Math.sqrt(a)))
        }
    }
}
