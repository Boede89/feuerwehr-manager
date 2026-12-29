package de.feuerwehr.einsatzapp.data

import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import java.io.File
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.util.concurrent.TimeUnit

class FeuerwehrApiClient {

    private val moshi = Moshi.Builder().add(KotlinJsonAdapterFactory()).build()
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(false)
        .build()
    private val downloadHttp = http.newBuilder()
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        .build()

    suspend fun testServerConnection(baseUrl: String): Result<String> = runCatching {
        val request = Request.Builder()
            .url("${normalize(baseUrl)}/actuator/health")
            .get()
            .build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IllegalStateException("Server antwortet mit HTTP ${response.code}")
            }
            "Verbindung OK"
        }
    }

    suspend fun login(baseUrl: String, username: String, password: String): Result<Pair<LoginResponse, String>> =
        runCatching {
            val body = moshi.adapter(LoginRequest::class.java)
                .toJson(LoginRequest(username.trim(), password))
                .toRequestBody(jsonMedia)
            val request = Request.Builder()
                .url("${normalize(baseUrl)}/api/v1/auth/login")
                .header("Accept", "application/json")
                .post(body)
                .build()
            http.newCall(request).execute().use { response ->
                val parsed = parseJson(response, LoginResponse::class.java)
                if (!response.isSuccessful && !parsed.success) {
                    throw IllegalStateException(parsed.message ?: "Anmeldung fehlgeschlagen")
                }
                if (!parsed.success) {
                    throw IllegalStateException(parsed.message ?: "Anmeldung fehlgeschlagen")
                }
                val cookie = extractSessionCookie(response.headers("Set-Cookie"))
                    ?: throw IllegalStateException("Keine Session vom Server erhalten")
                parsed to cookie
            }
        }

    suspend fun fetchSession(baseUrl: String, sessionCookie: String): Result<SessionResponse> = runCatching {
        val request = authorizedGet("${normalize(baseUrl)}/api/v1/auth/session", sessionCookie)
        http.newCall(request).execute().use { response ->
            val parsed = parseJson(response, SessionResponse::class.java)
            if (!response.isSuccessful || !parsed.success) {
                throw SessionExpiredException(parsed.message ?: "Session ungültig")
            }
            parsed
        }
    }

    suspend fun logout(baseUrl: String, sessionCookie: String): Result<Unit> = runCatching {
        val request = Request.Builder()
            .url("${normalize(baseUrl)}/api/v1/auth/logout")
            .header("Cookie", sessionCookie)
            .header("Accept", "application/json")
            .post("".toRequestBody(jsonMedia))
            .build()
        http.newCall(request).execute().use { /* ignore */ }
    }

    suspend fun unregisterDevice(
        baseUrl: String,
        sessionCookie: String,
        fcmToken: String,
    ): Result<Unit> = runCatching {
        val payload = moshi.adapter(UnregisterDeviceRequest::class.java)
            .toJson(UnregisterDeviceRequest(fcmToken))
            .toRequestBody(jsonMedia)
        val request = Request.Builder()
            .url("${normalize(baseUrl)}/api/v1/einsatzapp/devices")
            .header("Cookie", sessionCookie)
            .header("Accept", "application/json")
            .delete(payload)
            .build()
        http.newCall(request).execute().use { response ->
            val parsed = parseJson(response, ApiMessageResponse::class.java)
            if (!response.isSuccessful || !parsed.success) {
                throw IllegalStateException(parsed.message ?: "Gerät konnte nicht abgemeldet werden")
            }
        }
    }

    suspend fun registerDevice(
        baseUrl: String,
        sessionCookie: String,
        unitId: Long,
        fcmToken: String,
        deviceLabel: String,
    ): Result<Unit> = runCatching {
        val payload = moshi.adapter(RegisterDeviceRequest::class.java)
            .toJson(RegisterDeviceRequest(unitId, fcmToken, deviceLabel))
            .toRequestBody(jsonMedia)
        val request = Request.Builder()
            .url("${normalize(baseUrl)}/api/v1/einsatzapp/devices")
            .header("Cookie", sessionCookie)
            .header("Accept", "application/json")
            .post(payload)
            .build()
        http.newCall(request).execute().use { response ->
            val parsed = parseJson(response, ApiMessageResponse::class.java)
            if (!response.isSuccessful || !parsed.success) {
                throw IllegalStateException(parsed.message ?: "Geräteregistrierung fehlgeschlagen")
            }
        }
    }

    suspend fun fetchIncident(
        baseUrl: String,
        sessionCookie: String,
        unitId: Long,
        alarmId: Long,
    ): Result<IncidentDetailResponse> = runCatching {
        val request = authorizedGet(
            "${normalize(baseUrl)}/api/v1/einsatzapp/units/$unitId/alarms/$alarmId?_ts=${System.currentTimeMillis()}",
            sessionCookie,
        )
        http.newCall(request).execute().use { response ->
            val parsed = parseJson(response, IncidentDetailResponse::class.java)
            if (!response.isSuccessful || !parsed.success) {
                throw IllegalStateException(parsed.message ?: "Einsatzdetails nicht abrufbar")
            }
            parsed
        }
    }

    suspend fun assignCrew(
        baseUrl: String,
        sessionCookie: String,
        unitId: Long,
        alarmId: Long,
        personId: Long,
        vehicleId: Long,
    ): Result<Unit> = postJson(
        baseUrl,
        sessionCookie,
        "/api/v1/einsatzapp/units/$unitId/alarms/$alarmId/crew",
        """{"personId":$personId,"vehicleId":$vehicleId}""",
    )

    suspend fun unassignCrew(
        baseUrl: String,
        sessionCookie: String,
        unitId: Long,
        alarmId: Long,
        personId: Long,
    ): Result<Unit> = postJson(
        baseUrl,
        sessionCookie,
        "/api/v1/einsatzapp/units/$unitId/alarms/$alarmId/crew/unassign",
        """{"personId":$personId}""",
    )

    suspend fun setCrewRole(
        baseUrl: String,
        sessionCookie: String,
        unitId: Long,
        alarmId: Long,
        personId: Long,
        role: String?,
    ): Result<Unit> = postJson(
        baseUrl,
        sessionCookie,
        "/api/v1/einsatzapp/units/$unitId/alarms/$alarmId/crew/role",
        """{"personId":$personId,"role":${if (role == null) "null" else "\"$role\""}}""",
    )

    suspend fun setCrewPa(
        baseUrl: String,
        sessionCookie: String,
        unitId: Long,
        alarmId: Long,
        personId: Long,
        enabled: Boolean,
    ): Result<Unit> = postJson(
        baseUrl,
        sessionCookie,
        "/api/v1/einsatzapp/units/$unitId/alarms/$alarmId/crew/pa",
        """{"personId":$personId,"enabled":$enabled}""",
    )

    suspend fun setCrewCsa(
        baseUrl: String,
        sessionCookie: String,
        unitId: Long,
        alarmId: Long,
        personId: Long,
        enabled: Boolean,
    ): Result<Unit> = postJson(
        baseUrl,
        sessionCookie,
        "/api/v1/einsatzapp/units/$unitId/alarms/$alarmId/crew/csa",
        """{"personId":$personId,"enabled":$enabled}""",
    )

    suspend fun hidePerson(
        baseUrl: String,
        sessionCookie: String,
        unitId: Long,
        alarmId: Long,
        personId: Long,
    ): Result<Unit> = postJson(
        baseUrl,
        sessionCookie,
        "/api/v1/einsatzapp/units/$unitId/alarms/$alarmId/crew/hide",
        """{"personId":$personId}""",
    )

    suspend fun unhidePerson(
        baseUrl: String,
        sessionCookie: String,
        unitId: Long,
        alarmId: Long,
        personId: Long,
    ): Result<Unit> = postJson(
        baseUrl,
        sessionCookie,
        "/api/v1/einsatzapp/units/$unitId/alarms/$alarmId/crew/unhide",
        """{"personId":$personId}""",
    )

    suspend fun sendRueckmeldung(
        baseUrl: String,
        sessionCookie: String,
        unitId: Long,
        alarmId: Long,
        text: String,
    ): Result<Unit> = postJson(
        baseUrl,
        sessionCookie,
        "/api/v1/einsatzapp/units/$unitId/alarms/$alarmId/rueckmeldungen",
        moshi.adapter(TextBody::class.java).toJson(TextBody(text)),
    )

    suspend fun saveBericht(
        baseUrl: String,
        sessionCookie: String,
        unitId: Long,
        alarmId: Long,
        text: String,
    ): Result<Unit> = runCatching {
        val body = moshi.adapter(TextBody::class.java).toJson(TextBody(text)).toRequestBody(jsonMedia)
        val request = Request.Builder()
            .url("${normalize(baseUrl)}/api/v1/einsatzapp/units/$unitId/alarms/$alarmId/bericht")
            .header("Cookie", sessionCookie)
            .header("Accept", "application/json")
            .put(body)
            .build()
        http.newCall(request).execute().use { response ->
            val parsed = parseJson(response, ApiMessageResponse::class.java)
            if (!response.isSuccessful || !parsed.success) {
                throw IllegalStateException(parsed.message ?: "Bericht konnte nicht gespeichert werden")
            }
        }
    }

    suspend fun uploadPhoto(
        baseUrl: String,
        sessionCookie: String,
        unitId: Long,
        alarmId: Long,
        fileName: String,
        mime: String,
        bytes: ByteArray,
    ): Result<Unit> = runCatching {
        val fileBody = bytes.toRequestBody(mime.toMediaType())
        val multipart = okhttp3.MultipartBody.Builder()
            .setType(okhttp3.MultipartBody.FORM)
            .addFormDataPart("file", fileName, fileBody)
            .build()
        val request = Request.Builder()
            .url("${normalize(baseUrl)}/api/v1/einsatzapp/units/$unitId/alarms/$alarmId/photos")
            .header("Cookie", sessionCookie)
            .header("Accept", "application/json")
            .post(multipart)
            .build()
        http.newCall(request).execute().use { response ->
            val parsed = parseJson(response, ApiMessageResponse::class.java)
            if (!response.isSuccessful || !parsed.success) {
                throw IllegalStateException(parsed.message ?: "Bild konnte nicht hochgeladen werden")
            }
        }
    }

    suspend fun deletePhoto(
        baseUrl: String,
        sessionCookie: String,
        unitId: Long,
        alarmId: Long,
        photoId: Long,
    ): Result<Unit> = runCatching {
        val request = Request.Builder()
            .url("${normalize(baseUrl)}/api/v1/einsatzapp/units/$unitId/alarms/$alarmId/photos/$photoId")
            .header("Cookie", sessionCookie)
            .header("Accept", "application/json")
            .delete()
            .build()
        http.newCall(request).execute().use { response ->
            val parsed = parseJson(response, ApiMessageResponse::class.java)
            if (!response.isSuccessful || !parsed.success) {
                throw IllegalStateException(parsed.message ?: "Bild konnte nicht entfernt werden")
            }
        }
    }

    suspend fun sendPosition(
        baseUrl: String,
        sessionCookie: String,
        unitId: Long,
        lat: Double,
        lng: Double,
    ): Result<Unit> = postJson(
        baseUrl,
        sessionCookie,
        "/api/v1/einsatzapp/units/$unitId/position",
        """{"lat":$lat,"lng":$lng}""",
    )

    private suspend fun postJson(
        baseUrl: String,
        sessionCookie: String,
        path: String,
        json: String,
    ): Result<Unit> = runCatching {
        val request = Request.Builder()
            .url("${normalize(baseUrl)}$path")
            .header("Cookie", sessionCookie)
            .header("Accept", "application/json")
            .post(json.toRequestBody(jsonMedia))
            .build()
        http.newCall(request).execute().use { response ->
            val parsed = parseJson(response, ApiMessageResponse::class.java)
            if (!response.isSuccessful || !parsed.success) {
                throw IllegalStateException(parsed.message ?: "Speichern fehlgeschlagen")
            }
        }
    }

    private data class TextBody(val text: String)

    suspend fun fetchRelease(baseUrl: String, sessionCookie: String): Result<AppReleaseResponse> =
        runCatching {
            val request = authorizedGet("${normalize(baseUrl)}/api/v1/einsatzapp/release", sessionCookie)
            http.newCall(request).execute().use { response ->
                val parsed = parseJson(response, AppReleaseResponse::class.java)
                if (!response.isSuccessful || !parsed.success) {
                    throw IllegalStateException(parsed.message ?: "Version nicht abrufbar")
                }
                parsed
            }
        }

    suspend fun downloadReleaseApk(baseUrl: String, sessionCookie: String, target: File): Result<File> =
        runCatching {
            val request = Request.Builder()
                .url("${normalize(baseUrl)}/api/v1/einsatzapp/release/apk")
                .header("Cookie", sessionCookie)
                .header("Accept", "application/vnd.android.package-archive")
                .get()
                .build()
            downloadHttp.newCall(request).execute().use { response ->
                if (response.code == 401 || response.code == 403) {
                    val raw = response.body?.string().orEmpty()
                    if (isRevokedResponse(raw)) {
                        throw SessionRevokedException(revokedMessage(raw))
                    }
                    throw SessionExpiredException()
                }
                if (!response.isSuccessful) {
                    throw IllegalStateException("APK konnte nicht geladen werden")
                }
                val body = response.body ?: throw IllegalStateException("APK-Antwort leer")
                target.parentFile?.mkdirs()
                body.byteStream().use { input ->
                    target.outputStream().use { output -> input.copyTo(output) }
                }
                if (target.length() < 4L) {
                    throw IllegalStateException("APK-Datei ist ungültig")
                }
                target
            }
        }

    suspend fun fetchAlarms(baseUrl: String, sessionCookie: String, unitId: Long): Result<DiveraAlarmsResponse> =
        runCatching {
            val request = authorizedGet("${normalize(baseUrl)}/api/v1/units/$unitId/divera/alarms", sessionCookie)
            http.newCall(request).execute().use { response ->
                val parsed = parseJson(response, DiveraAlarmsResponse::class.java)
                if (!response.isSuccessful) {
                    throw IllegalStateException(parsed.message ?: "Einsätze nicht abrufbar")
                }
                parsed
            }
        }

    private fun authorizedGet(url: String, sessionCookie: String): Request =
        Request.Builder()
            .url(url)
            .header("Cookie", sessionCookie)
            .header("Accept", "application/json")
            .header("Cache-Control", "no-cache")
            .get()
            .build()

    private fun <T> parseJson(response: Response, type: Class<T>): T {
        val raw = response.body?.string().orEmpty().trim()
        if (response.code == 401 || response.code == 403) {
            if (isRevokedResponse(raw)) {
                throw SessionRevokedException(revokedMessage(raw))
            }
            throw SessionExpiredException()
        }
        if (response.code in 300..399) {
            throw SessionExpiredException("Sitzung abgelaufen — bitte erneut anmelden")
        }
        if (raw.isEmpty() || (!raw.startsWith("{") && !raw.startsWith("["))) {
            if (raw.contains("<html", ignoreCase = true) || raw.contains("<!DOCTYPE", ignoreCase = true)) {
                throw SessionExpiredException("Sitzung abgelaufen — bitte erneut anmelden")
            }
            throw IllegalStateException("Ungültige Server-Antwort (kein JSON)")
        }
        return moshi.adapter(type).fromJson(raw)
            ?: throw IllegalStateException("Ungültige Server-Antwort")
    }

    private fun isRevokedResponse(raw: String): Boolean {
        return raw.contains("\"revoked\":true") || raw.contains("\"revoked\": true")
    }

    private fun revokedMessage(raw: String): String {
        val marker = "\"message\":\""
        val start = raw.indexOf(marker)
        if (start < 0) {
            return "Dieses Gerät wurde abgemeldet."
        }
        val from = start + marker.length
        val end = raw.indexOf('"', from)
        return if (end > from) raw.substring(from, end) else "Dieses Gerät wurde abgemeldet."
    }

    private fun extractSessionCookie(setCookies: List<String>): String? {
        for (header in setCookies) {
            val part = header.substringBefore(';').trim()
            if (part.startsWith("JSESSIONID=")) {
                return part
            }
        }
        return null
    }

    private fun normalize(baseUrl: String): String = ServerConfigStore.normalizeServerUrl(baseUrl)

    companion object {
        val instance = FeuerwehrApiClient()
    }
}
