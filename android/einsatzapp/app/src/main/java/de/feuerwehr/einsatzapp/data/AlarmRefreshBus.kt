package de.feuerwehr.einsatzapp.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class IncidentSyncNotice(
    val alarmId: Long,
    val generation: Long,
)

/** Andere Tablets oder die Weboberfläche haben Einsatzdaten geändert. */
object IncidentSyncBus {
    private val _notice = MutableStateFlow(IncidentSyncNotice(0L, 0L))
    val notice: StateFlow<IncidentSyncNotice> = _notice.asStateFlow()

    fun publish(alarmId: Long) {
        if (alarmId > 0L) {
            _notice.value = IncidentSyncNotice(alarmId, _notice.value.generation + 1)
        }
    }
}

/** Vom FCM-Service befüllt; MainViewModel übernimmt die Liste bei Push. */
object AlarmRefreshBus {
    private val _alarms = MutableStateFlow<List<DiveraAlarmSummary>?>(null)
    val alarms: StateFlow<List<DiveraAlarmSummary>?> = _alarms.asStateFlow()

    fun publish(alarms: List<DiveraAlarmSummary>) {
        _alarms.value = alarms
    }
}

data class IncomingAlarmNotice(
    val alarmId: Long,
    val title: String? = null,
    val address: String? = null,
    val openRequested: Boolean = false,
)

/** Neuer Einsatz ist eingegangen — Öffnen oder Hinweis, je nach aktuellem Bildschirm. */
object AlarmOpenBus {
    private val _notice = MutableStateFlow<IncomingAlarmNotice?>(null)
    val notice: StateFlow<IncomingAlarmNotice?> = _notice.asStateFlow()

    fun publish(
        alarmId: Long,
        title: String? = null,
        address: String? = null,
        openRequested: Boolean = false,
    ) {
        if (alarmId > 0L) {
            _notice.value = IncomingAlarmNotice(
                alarmId = alarmId,
                title = title,
                address = address,
                openRequested = openRequested,
            )
        }
    }

    fun consume() {
        _notice.value = null
    }
}
