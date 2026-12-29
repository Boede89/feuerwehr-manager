package de.feuerwehr.einsatzapp.ui

import android.content.Context
import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import de.feuerwehr.einsatzapp.data.AlarmRefreshBus
import de.feuerwehr.einsatzapp.data.CredentialStore
import de.feuerwehr.einsatzapp.data.DiveraAlarmSummary
import de.feuerwehr.einsatzapp.data.FeuerwehrApiClient
import de.feuerwehr.einsatzapp.data.ServerConfigStore
import de.feuerwehr.einsatzapp.data.ForceLogout
import de.feuerwehr.einsatzapp.data.SessionExpiredException
import de.feuerwehr.einsatzapp.data.SessionRevokedException
import de.feuerwehr.einsatzapp.data.SessionRefreshHelper
import de.feuerwehr.einsatzapp.data.SessionStore
import de.feuerwehr.einsatzapp.fcm.AlarmNotificationHelper
import de.feuerwehr.einsatzapp.fcm.DeviceRegistrar
import de.feuerwehr.einsatzapp.fcm.TokenRefreshWorker
import de.feuerwehr.einsatzapp.location.LocationTrackingController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainViewModel(
    private val appContext: Context,
    private val serverConfigStore: ServerConfigStore,
    private val sessionStore: SessionStore,
    private val credentialStore: CredentialStore,
) : ViewModel() {

    init {
        viewModelScope.launch {
            AlarmRefreshBus.alarms.collect { pushed ->
                if (pushed != null) {
                    _alarms.value = pushed
                    _alarmsReady.value = true
                }
            }
        }
    }

    val serverUrl: StateFlow<String> = serverConfigStore.serverBaseUrl.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        "",
    )

    val session = sessionStore.session.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private val _alarms = MutableStateFlow<List<DiveraAlarmSummary>>(emptyList())
    val alarms: StateFlow<List<DiveraAlarmSummary>> = _alarms.asStateFlow()

    private val _alarmsReady = MutableStateFlow(false)
    val alarmsReady: StateFlow<Boolean> = _alarmsReady.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()
    private val sessionGate = Mutex()

    fun clearStatus() {
        _statusMessage.value = null
    }

    fun restoreSession() {
        viewModelScope.launch {
            sessionGate.withLock {
                if (sessionStore.session.first() == null) return@withLock
                _isBusy.value = true
                ensureSessionOrReLogin()
                registerDeviceIfPossible()
                refreshAlarmsLocked(retryOnExpired = true)
                _isBusy.value = false
            }
        }
    }

    fun testServerConnection(serverUrlInput: String) {
        viewModelScope.launch {
            _isBusy.value = true
            _statusMessage.value = runCatching {
                val normalized = ServerConfigStore.normalizeServerUrl(serverUrlInput)
                serverConfigStore.saveServerBaseUrl(normalized)
                withContext(Dispatchers.IO) {
                    FeuerwehrApiClient.instance.testServerConnection(normalized).getOrThrow()
                }
            }.fold(
                onSuccess = { "Verbindung zum Server OK" },
                onFailure = { it.message ?: "Verbindung fehlgeschlagen" },
            )
            _isBusy.value = false
        }
    }

    fun login(serverUrlInput: String, username: String, password: String, deviceName: String) {
        viewModelScope.launch {
            _isBusy.value = true
            val result = runCatching {
                val baseUrl = ServerConfigStore.normalizeServerUrl(serverUrlInput)
                serverConfigStore.saveServerBaseUrl(baseUrl)
                val (loginResponse, cookie) = withContext(Dispatchers.IO) {
                    FeuerwehrApiClient.instance.login(baseUrl, username, password).getOrThrow()
                }
                if (loginResponse.totpRequired) {
                    throw IllegalStateException(
                        "Zweiter Faktor (2FA) ist aktiv — bitte zuerst in der Web-Oberfläche anmelden oder 2FA deaktivieren.",
                    )
                }
                val userId = loginResponse.userId ?: throw IllegalStateException("Benutzer-ID fehlt")
                val unitId = loginResponse.unitId ?: 0L
                val displayName = loginResponse.displayName ?: username
                sessionStore.save(
                    SessionStore.UserSession(
                        sessionCookie = cookie,
                        userId = userId,
                        displayName = displayName,
                        unitId = unitId,
                    ),
                )
                credentialStore.save(username, password, deviceName)
                withContext(Dispatchers.IO) {
                    DeviceRegistrar.registerIfPossible(sessionStore, serverConfigStore, deviceName).getOrThrow()
                }
                TokenRefreshWorker.schedule(appContext)
                LocationTrackingController.startIfPossible(appContext)
                sessionGate.withLock {
                    refreshAlarmsLocked(retryOnExpired = false)
                }
            }
            _statusMessage.value = result.fold(
                onSuccess = { "Angemeldet — Gerät registriert" },
                onFailure = { it.message ?: "Anmeldung fehlgeschlagen" },
            )
            _isBusy.value = false
        }
    }

    fun logout() {
        viewModelScope.launch {
            val current = session.value
            val baseUrl = serverConfigStore.currentServerBaseUrl()
            withContext(Dispatchers.IO) {
                DeviceRegistrar.unregisterIfPossible(sessionStore, serverConfigStore)
                if (current != null) {
                    FeuerwehrApiClient.instance.logout(baseUrl, current.sessionCookie)
                }
            }
            AlarmNotificationHelper.dismissActiveAlarm(appContext)
            sessionStore.clear()
            credentialStore.clear()
            TokenRefreshWorker.cancel(appContext)
            LocationTrackingController.stop(appContext)
            _alarms.value = emptyList()
            _alarmsReady.value = false
            _statusMessage.value = "Abgemeldet"
        }
    }

    fun updateServerUrl(serverUrlInput: String) {
        viewModelScope.launch {
            runCatching {
                serverConfigStore.saveServerBaseUrl(serverUrlInput)
            }.onFailure {
                _statusMessage.value = it.message
            }.onSuccess {
                _statusMessage.value = "Server-Adresse gespeichert — bitte neu anmelden"
            }
        }
    }

    fun refreshAlarms(showBusy: Boolean = true) {
        viewModelScope.launch {
            sessionGate.withLock {
                refreshAlarmsLocked(retryOnExpired = true, showBusy = showBusy)
            }
        }
    }

    suspend fun refreshAlarmsNow(): List<DiveraAlarmSummary> {
        sessionGate.withLock {
            refreshAlarmsLocked(retryOnExpired = true, showBusy = false)
        }
        return _alarms.value
    }

    private suspend fun refreshAlarmsLocked(retryOnExpired: Boolean, showBusy: Boolean = true) {
        val current = sessionStore.session.first() ?: return
        if (current.unitId <= 0) {
            _statusMessage.value = "Keine Einheit am Benutzer — Admin muss Einheit zuweisen"
            return
        }
        if (showBusy) {
            _isBusy.value = true
        }
        val baseUrl = serverConfigStore.currentServerBaseUrl()
        val result = withContext(Dispatchers.IO) {
            FeuerwehrApiClient.instance.fetchAlarms(baseUrl, current.sessionCookie, current.unitId)
        }
        result.onSuccess { response ->
            if (response.success) {
                _alarms.value = response.alarms
                _alarmsReady.value = true
                de.feuerwehr.einsatzapp.data.OfflineSyncManager.get(appContext).rememberAlarms(response.alarms)
            } else if (showBusy) {
                _statusMessage.value = response.message ?: "Einsätze nicht verfügbar"
            }
        }.onFailure { error ->
            if (error is SessionRevokedException) {
                forceLogoutLocally(error.message)
                if (showBusy) {
                    _isBusy.value = false
                }
                return
            }
            if (error is SessionExpiredException && retryOnExpired && trySilentReLogin()) {
                refreshAlarmsLocked(retryOnExpired = false, showBusy = showBusy)
                return
            }
            if (error is SessionExpiredException) {
                if (credentialStore.load() == null) {
                    sessionStore.clear()
                    _statusMessage.value = "Sitzung abgelaufen — bitte erneut anmelden"
                }
            } else {
                val cached = de.feuerwehr.einsatzapp.data.OfflineSyncManager.get(appContext).cachedAlarms()
                if (cached.isNotEmpty()) {
                    _alarms.value = cached
                    _alarmsReady.value = true
                } else if (showBusy) {
                    _statusMessage.value = error.message
                }
            }
        }
        if (showBusy) {
            _isBusy.value = false
        }
    }

    private suspend fun ensureSessionOrReLogin() {
        val current = sessionStore.session.first() ?: return
        val baseUrl = serverConfigStore.currentServerBaseUrl()
        val check = withContext(Dispatchers.IO) {
            FeuerwehrApiClient.instance.fetchSession(baseUrl, current.sessionCookie)
        }
        if (check.exceptionOrNull() is SessionRevokedException) {
            forceLogoutLocally(check.exceptionOrNull()?.message)
            return
        }
        if (check.exceptionOrNull() is SessionExpiredException) {
            trySilentReLogin()
        }
    }

    private suspend fun forceLogoutLocally(message: String?) {
        ForceLogout.run(appContext)
        _alarms.value = emptyList()
        _alarmsReady.value = false
        _statusMessage.value = message ?: "Dieses Gerät wurde abgemeldet."
    }

    private suspend fun registerDeviceIfPossible() {
        val credentials = credentialStore.load() ?: return
        if (sessionStore.session.first() == null) return
        withContext(Dispatchers.IO) {
            DeviceRegistrar.registerIfPossible(sessionStore, serverConfigStore, credentials.deviceName)
        }
    }

    private suspend fun trySilentReLogin(): Boolean {
        val ok = withContext(Dispatchers.IO) {
            SessionRefreshHelper.silentReLogin(appContext)
        }
        if (ok) {
            _statusMessage.value = null
        }
        return ok
    }

    fun alarmById(alarmId: Long): DiveraAlarmSummary? =
        _alarms.value.firstOrNull { it.id == alarmId }

    class Factory(
        private val appContext: Context,
        private val serverConfigStore: ServerConfigStore,
        private val sessionStore: SessionStore,
        private val credentialStore: CredentialStore,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            MainViewModel(appContext, serverConfigStore, sessionStore, credentialStore) as T
    }
}
