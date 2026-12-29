package de.feuerwehr.einsatzapp.fcm

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import de.feuerwehr.einsatzapp.data.PushPreferencesStore
import de.feuerwehr.einsatzapp.data.ServerConfigStore
import de.feuerwehr.einsatzapp.data.SessionRefreshHelper
import de.feuerwehr.einsatzapp.data.SessionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

class PushMessagingService : FirebaseMessagingService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onMessageReceived(message: RemoteMessage) {
        val type = message.data["type"] ?: "divera_alarm"
        if (type == "force_logout") {
            runBlocking {
                de.feuerwehr.einsatzapp.data.ForceLogout.run(this@PushMessagingService)
            }
            return
        }
        if (type == "incident_sync") {
            val syncAlarmId = message.data["alarmId"]?.toLongOrNull() ?: 0L
            de.feuerwehr.einsatzapp.data.IncidentSyncBus.publish(syncAlarmId)
            return
        }
        val sessionActive = runBlocking {
            val sessionStore = SessionStore(this@PushMessagingService)
            if (sessionStore.session.first() != null) {
                true
            } else if (de.feuerwehr.einsatzapp.data.CredentialStore(this@PushMessagingService).load() != null) {
                SessionRefreshHelper.silentReLogin(this@PushMessagingService)
            } else {
                false
            }
        }
        if (!sessionActive) {
            return
        }
        val alarmId = message.data["alarmId"]?.toLongOrNull() ?: 0L
        if (alarmId <= 0L) {
            return
        }
        val prefs = runBlocking { PushPreferencesStore(this@PushMessagingService).current() }
        if (type == "rueckmeldung") {
            if (!prefs.rueckmeldungPushEnabled) {
                return
            }
            val title = message.data["title"] ?: "Neue Rückmeldung"
            val body = message.data["body"] ?: "Neue Rückmeldung"
            AlarmNotificationHelper.showRueckmeldung(
                context = this,
                alarmId = alarmId,
                title = title,
                body = body,
            )
            return
        }
        if (type != "divera_alarm" && type != "manual_alarm") {
            return
        }
        val defaultBody = if (type == "manual_alarm") "Neuer Einsatz" else "Neuer DIVERA-Einsatz"
        val title = message.data["title"] ?: message.notification?.title ?: "Einsatz"
        val body = message.data["body"] ?: message.notification?.body ?: defaultBody
        if (prefs.alarmPushEnabled || prefs.autoOpenOnAlarm) {
            AlarmNotificationHelper.showAlarm(
                context = this,
                alarmId = alarmId,
                title = title,
                body = body,
                playSound = prefs.alarmPushEnabled,
                scheduleRepeats = prefs.alarmPushEnabled,
            )
        }
        if (alarmId != 999_001L) {
            de.feuerwehr.einsatzapp.data.AlarmOpenBus.publish(
                alarmId = alarmId,
                title = title,
                address = body,
                openRequested = prefs.autoOpenOnAlarm,
            )
            if (prefs.autoOpenOnAlarm) {
                AlarmLaunchHelper.launchIncident(this, alarmId, title, body)
            }
        }
        serviceScope.launch {
            refreshAlarmsIfLoggedIn()
        }
    }

    override fun onNewToken(token: String) {
        serviceScope.launch {
            val sessionStore = SessionStore(this@PushMessagingService)
            if (sessionStore.session.first() == null) {
                return@launch
            }
            sessionStore.saveFcmToken(token)
            DeviceRegistrationHelper.ensureRegistered(this@PushMessagingService)
        }
    }

    private suspend fun refreshAlarmsIfLoggedIn() {
        val sessionStore = SessionStore(this)
        val session = sessionStore.session.first() ?: return
        if (session.unitId <= 0) return
        val baseUrl = ServerConfigStore(this).currentServerBaseUrl()
        if (baseUrl.isBlank()) return
        runCatching {
            de.feuerwehr.einsatzapp.data.FeuerwehrApiClient.instance.fetchAlarms(
                baseUrl = baseUrl,
                sessionCookie = session.sessionCookie,
                unitId = session.unitId,
            ).getOrNull()?.takeIf { it.success }?.alarms?.let { alarms ->
                de.feuerwehr.einsatzapp.data.AlarmRefreshBus.publish(alarms)
            }
        }
    }

    companion object {
        const val EXTRA_ALARM_ID = "alarm_id"
        const val EXTRA_ALARM_TITLE = "alarm_title"
        const val EXTRA_ALARM_ADDRESS = "alarm_address"
    }
}
