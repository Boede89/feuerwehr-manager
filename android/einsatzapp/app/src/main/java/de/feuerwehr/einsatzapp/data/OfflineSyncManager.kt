package de.feuerwehr.einsatzapp.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

object OfflineSyncBus {
    private val _generation = MutableStateFlow(0L)
    val generation: StateFlow<Long> = _generation.asStateFlow()

    fun publish() {
        _generation.value = _generation.value + 1
    }
}

class OfflineSyncManager(context: Context) {
    private val appContext = context.applicationContext
    private val store = OfflineIncidentStore(appContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val flushLock = Mutex()
    private val _pendingCount = MutableStateFlow(store.pendingCount())
    val pendingCount: StateFlow<Int> = _pendingCount.asStateFlow()
    private val _online = MutableStateFlow(isOnline())
    val online: StateFlow<Boolean> = _online.asStateFlow()

    fun start() {
        val connectivity = appContext.getSystemService(ConnectivityManager::class.java) ?: return
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        connectivity.registerNetworkCallback(
            request,
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    _online.value = true
                    scope.launch { flush() }
                }

                override fun onLost(network: Network) {
                    _online.value = isOnline()
                }

                override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                    val onlineNow = networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    _online.value = onlineNow
                    if (onlineNow) {
                        scope.launch { flush() }
                    }
                }
            },
        )
        scope.launch { flush() }
    }

    fun isOnline(): Boolean {
        val connectivity = appContext.getSystemService(ConnectivityManager::class.java) ?: return false
        val network = connectivity.activeNetwork ?: return false
        val caps = connectivity.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    suspend fun rememberServerDetail(alarmId: Long, detail: IncidentDetailResponse) {
        withContext(Dispatchers.IO) {
            val merged = IncidentMutationApplier.applyAll(detail, store.pendingFor(alarmId))
            store.saveDetail(alarmId, merged)
        }
    }

    suspend fun cachedDetail(alarmId: Long): IncidentDetailResponse? = withContext(Dispatchers.IO) {
        store.loadDetail(alarmId)
    }

    suspend fun rememberAlarms(alarms: List<DiveraAlarmSummary>) {
        withContext(Dispatchers.IO) { store.saveAlarms(alarms) }
    }

    suspend fun cachedAlarms(): List<DiveraAlarmSummary> = withContext(Dispatchers.IO) { store.loadAlarms() }

    suspend fun applyLocal(
        alarmId: Long,
        current: IncidentDetailResponse?,
        mutation: OfflineMutation,
        photoBytes: ByteArray? = null,
    ): IncidentDetailResponse? = withContext(Dispatchers.IO) {
        var storedMutation = mutation
        if (mutation.type == IncidentMutationApplier.TYPE_PHOTO_ADD && photoBytes != null) {
            val fileName = store.savePhotoBytes(photoBytes)
            storedMutation = mutation.copy(
                photoFile = fileName,
                photoId = mutation.photoId ?: -mutation.createdAt,
            )
        }
        if (mutation.type == IncidentMutationApplier.TYPE_PHOTO_DELETE && (mutation.photoId ?: 0L) < 0L) {
            val queued = store.pendingFor(alarmId).firstOrNull {
                it.type == IncidentMutationApplier.TYPE_PHOTO_ADD && it.photoId == mutation.photoId
            }
            if (queued != null) {
                store.deletePhotoFile(queued.photoFile)
                store.replaceQueue(store.loadQueue().filterNot { it.id == queued.id })
                val base = current ?: store.loadDetail(alarmId)
                val updated = base?.let { IncidentMutationApplier.apply(it, mutation) }
                if (updated != null) {
                    store.saveDetail(alarmId, updated)
                }
                refreshPending()
                OfflineSyncBus.publish()
                return@withContext updated
            }
        }
        store.enqueue(storedMutation)
        val base = current ?: store.loadDetail(alarmId)
        val updated = base?.let { IncidentMutationApplier.apply(it, storedMutation) }
        if (updated != null) {
            store.saveDetail(alarmId, updated)
        }
        refreshPending()
        OfflineSyncBus.publish()
        updated
    }

    suspend fun flush(): Boolean = flushLock.withLock {
        withContext(Dispatchers.IO) {
            if (!isOnline()) {
                _online.value = false
                return@withContext false
            }
            _online.value = true
            val sessionStore = SessionStore(appContext)
            var session = sessionStore.session.first()
            if (session == null && CredentialStore(appContext).load() != null) {
                SessionRefreshHelper.silentReLogin(appContext)
                session = sessionStore.session.first()
            }
            val active = session ?: return@withContext false
            val baseUrl = ServerConfigStore(appContext).currentServerBaseUrl()
            if (baseUrl.isBlank()) {
                return@withContext false
            }
            val remaining = mutableListOf<OfflineMutation>()
            var failedNetwork = false
            for (mutation in store.loadQueue()) {
                if (failedNetwork) {
                    remaining += mutation
                    continue
                }
                val result = runCatching { send(baseUrl, active.sessionCookie, mutation) }
                val error = result.exceptionOrNull()
                if (error is SessionRevokedException) {
                    ForceLogout.run(appContext)
                    remaining += mutation
                    failedNetwork = true
                    continue
                }
                if (error is SessionExpiredException) {
                    val relogged = SessionRefreshHelper.silentReLogin(appContext)
                    val fresh = sessionStore.session.first()
                    if (relogged && fresh != null) {
                        val retry = runCatching { send(baseUrl, fresh.sessionCookie, mutation) }
                        if (retry.isSuccess) {
                            store.deletePhotoFile(mutation.photoFile)
                            continue
                        }
                    }
                    remaining += mutation
                    failedNetwork = true
                    continue
                }
                if (result.isSuccess) {
                    store.deletePhotoFile(mutation.photoFile)
                    continue
                }
                if (isNetworkFailure(error)) {
                    remaining += mutation
                    failedNetwork = true
                    _online.value = false
                } else {
                    remaining += mutation
                }
            }
            store.replaceQueue(remaining)
            refreshPending()
            OfflineSyncBus.publish()
            remaining.isEmpty()
        }
    }

    fun pendingFor(alarmId: Long): List<OfflineMutation> = store.pendingFor(alarmId)

    private suspend fun send(baseUrl: String, cookie: String, mutation: OfflineMutation) {
        val api = FeuerwehrApiClient.instance
        when (mutation.type) {
            IncidentMutationApplier.TYPE_ASSIGN -> api.assignCrew(
                baseUrl, cookie, mutation.unitId, mutation.alarmId, mutation.personId!!, mutation.vehicleId!!,
            ).getOrThrow()
            IncidentMutationApplier.TYPE_UNASSIGN -> api.unassignCrew(
                baseUrl, cookie, mutation.unitId, mutation.alarmId, mutation.personId!!,
            ).getOrThrow()
            IncidentMutationApplier.TYPE_ROLE -> api.setCrewRole(
                baseUrl, cookie, mutation.unitId, mutation.alarmId, mutation.personId!!, mutation.role,
            ).getOrThrow()
            IncidentMutationApplier.TYPE_PA -> api.setCrewPa(
                baseUrl, cookie, mutation.unitId, mutation.alarmId, mutation.personId!!, mutation.enabled == true,
            ).getOrThrow()
            IncidentMutationApplier.TYPE_CSA -> api.setCrewCsa(
                baseUrl, cookie, mutation.unitId, mutation.alarmId, mutation.personId!!, mutation.enabled == true,
            ).getOrThrow()
            IncidentMutationApplier.TYPE_HIDE -> api.hidePerson(
                baseUrl, cookie, mutation.unitId, mutation.alarmId, mutation.personId!!,
            ).getOrThrow()
            IncidentMutationApplier.TYPE_UNHIDE -> api.unhidePerson(
                baseUrl, cookie, mutation.unitId, mutation.alarmId, mutation.personId!!,
            ).getOrThrow()
            IncidentMutationApplier.TYPE_RUECKMELDUNG -> api.sendRueckmeldung(
                baseUrl, cookie, mutation.unitId, mutation.alarmId, mutation.text.orEmpty(),
            ).getOrThrow()
            IncidentMutationApplier.TYPE_KURZBERICHT -> api.saveBericht(
                baseUrl, cookie, mutation.unitId, mutation.alarmId, mutation.text.orEmpty(),
            ).getOrThrow()
            IncidentMutationApplier.TYPE_PHOTO_ADD -> {
                val bytes = store.loadPhotoBytes(mutation.photoFile ?: error("Bild fehlt"))
                    ?: error("Bild fehlt")
                api.uploadPhoto(
                    baseUrl,
                    cookie,
                    mutation.unitId,
                    mutation.alarmId,
                    mutation.photoName ?: "foto.jpg",
                    mutation.photoMime ?: "image/jpeg",
                    bytes,
                ).getOrThrow()
            }
            IncidentMutationApplier.TYPE_PHOTO_DELETE -> {
                val photoId = mutation.photoId ?: return
                if (photoId > 0L) {
                    api.deletePhoto(baseUrl, cookie, mutation.unitId, mutation.alarmId, photoId).getOrThrow()
                }
            }
        }
    }

    private fun refreshPending() {
        _pendingCount.value = store.pendingCount()
    }

    private fun isNetworkFailure(error: Throwable?): Boolean {
        if (error == null) {
            return false
        }
        val message = error.message.orEmpty()
        return error is java.io.IOException
            || message.contains("Unable to resolve host", ignoreCase = true)
            || message.contains("failed to connect", ignoreCase = true)
            || message.contains("timeout", ignoreCase = true)
            || message.contains("ECONN", ignoreCase = true)
            || message.contains("Network is unreachable", ignoreCase = true)
    }

    companion object {
        @Volatile
        private var instance: OfflineSyncManager? = null

        fun get(context: Context): OfflineSyncManager {
            return instance ?: synchronized(this) {
                instance ?: OfflineSyncManager(context.applicationContext).also { instance = it }
            }
        }
    }
}
