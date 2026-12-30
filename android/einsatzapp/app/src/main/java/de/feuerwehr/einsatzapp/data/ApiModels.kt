package de.feuerwehr.einsatzapp.data

import com.squareup.moshi.Json

data class LoginRequest(
    val username: String,
    val password: String,
)

data class LoginResponse(
    val success: Boolean,
    val message: String? = null,
    @Json(name = "totpRequired") val totpRequired: Boolean = false,
    @Json(name = "userId") val userId: Long? = null,
    @Json(name = "displayName") val displayName: String? = null,
    @Json(name = "unitId") val unitId: Long? = null,
)

data class SessionResponse(
    val success: Boolean,
    val message: String? = null,
    @Json(name = "userId") val userId: Long? = null,
    @Json(name = "displayName") val displayName: String? = null,
    @Json(name = "unitId") val unitId: Long? = null,
)

data class RegisterDeviceRequest(
    @Json(name = "unitId") val unitId: Long,
    @Json(name = "fcmToken") val fcmToken: String,
    @Json(name = "deviceLabel") val deviceLabel: String,
    val platform: String = "android",
)

data class UnregisterDeviceRequest(
    @Json(name = "fcmToken") val fcmToken: String,
)

data class ApiMessageResponse(
    val success: Boolean,
    val message: String? = null,
)

data class DiveraAlarmsResponse(
    val success: Boolean,
    val message: String? = null,
    val alarms: List<DiveraAlarmSummary> = emptyList(),
)

data class IncidentDetailResponse(
    val success: Boolean = false,
    val message: String? = null,
    val alarmId: Long = 0,
    val title: String? = null,
    val text: String? = null,
    val address: String? = null,
    val district: String? = null,
    val reporterName: String? = null,
    val reporterPhone: String? = null,
    val dateEpochSeconds: Long = 0,
    val closed: Boolean = false,
    val lat: Double? = null,
    val lng: Double? = null,
    val defaultVehicleId: Long? = null,
    val defaultVehicleName: String? = null,
    val totalStrength: String? = null,
    val vehicles: List<VehicleTileDto> = emptyList(),
    val responses: List<PersonHitDto> = emptyList(),
    val roster: List<RosterPersonDto> = emptyList(),
    val vehicleStatuses: List<VehicleStatusDto> = emptyList(),
    val rueckmeldungen: List<RueckmeldungDto> = emptyList(),
    val kurzbericht: String? = null,
    val photos: List<PhotoDto> = emptyList(),
    val hiddenPersons: List<HiddenPersonDto> = emptyList(),
    val nearestHydrants: List<NearestHydrantDto> = emptyList(),
)

data class NearestHydrantDto(
    val id: String? = null,
    val label: String? = null,
    val street: String? = null,
    val houseNumber: String? = null,
    val lat: Double = 0.0,
    val lng: Double = 0.0,
    val distanceMeters: Int = 0,
)

data class VehicleTileDto(
    val vehicleId: Long,
    val name: String,
    val strength: String,
)

data class PersonHitDto(
    val personId: Long,
    val name: String,
    val statusLabel: String? = null,
    val unavailable: Boolean = false,
    val vehicleId: Long? = null,
    val vehicleName: String? = null,
    val vehicleRole: String? = null,
    val usesPa: Boolean = false,
    val usesCsa: Boolean = false,
    val paEligible: Boolean = false,
    val csaEligible: Boolean = false,
)

data class RosterPersonDto(
    val personId: Long,
    val name: String,
    val hint: String? = null,
    val paEligible: Boolean = false,
    val csaEligible: Boolean = false,
)

data class HiddenPersonDto(
    val personId: Long,
    val name: String,
)

data class VehicleStatusDto(
    val vehicleId: Long,
    val name: String,
    val status: String? = null,
    val detail: String? = null,
    val lat: Double? = null,
    val lng: Double? = null,
    val ageSeconds: Long? = null,
)

data class RueckmeldungDto(
    val id: Long,
    val time: String? = null,
    val text: String? = null,
    val vehicleLabel: String? = null,
    val userId: Long? = null,
)

data class PhotoDto(
    val id: Long,
    val name: String? = null,
)

data class AppReleaseResponse(
    val success: Boolean = false,
    val message: String? = null,
    val available: Boolean = false,
    val versionName: String? = null,
    val versionCode: Int = 0,
    val fileName: String? = null,
    val sizeBytes: Long = 0,
)

data class DiveraAlarmSummary(
    val id: Long,
    val title: String? = null,
    val text: String? = null,
    val address: String? = null,
    @Json(name = "dateEpochSeconds") val dateEpochSeconds: Long = 0,
    @Json(name = "tsCreate") val tsCreate: Long = 0,
    val closed: Boolean = false,
)
