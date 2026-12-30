package de.feuerwehr.einsatzapp.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.location.Location
import android.media.ExifInterface
import android.location.LocationManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.compose.runtime.collectAsState
import de.feuerwehr.einsatzapp.data.FeuerwehrApiClient
import de.feuerwehr.einsatzapp.data.HydrantCatalog
import de.feuerwehr.einsatzapp.data.IncidentDetailResponse
import de.feuerwehr.einsatzapp.data.NearestHydrantDto
import de.feuerwehr.einsatzapp.data.IncidentMutationApplier
import de.feuerwehr.einsatzapp.data.IncidentSyncBus
import de.feuerwehr.einsatzapp.data.OfflineMutation
import de.feuerwehr.einsatzapp.data.OfflineSyncBus
import de.feuerwehr.einsatzapp.data.OfflineSyncManager
import de.feuerwehr.einsatzapp.data.RosterPersonDto
import de.feuerwehr.einsatzapp.data.ServerConfigStore
import de.feuerwehr.einsatzapp.data.ForceLogout
import de.feuerwehr.einsatzapp.data.SessionExpiredException
import de.feuerwehr.einsatzapp.data.SessionRevokedException
import de.feuerwehr.einsatzapp.data.SessionRefreshHelper
import de.feuerwehr.einsatzapp.data.SessionStore
import kotlinx.coroutines.flow.first
import de.feuerwehr.einsatzapp.data.RueckmeldungSeenStore
import de.feuerwehr.einsatzapp.data.VehicleStatusDto
import de.feuerwehr.einsatzapp.ui.theme.FeuerwehrBg
import de.feuerwehr.einsatzapp.ui.theme.FeuerwehrBorder
import de.feuerwehr.einsatzapp.ui.theme.FeuerwehrGelb
import de.feuerwehr.einsatzapp.ui.theme.FeuerwehrGruen
import de.feuerwehr.einsatzapp.ui.theme.FeuerwehrRot
import de.feuerwehr.einsatzapp.ui.theme.FeuerwehrRotDunkel
import de.feuerwehr.einsatzapp.ui.theme.FeuerwehrText
import de.feuerwehr.einsatzapp.ui.theme.FeuerwehrTextMuted
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.osmdroid.config.Configuration
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker

private enum class IncidentTab(val label: String) {
    EINSATZ("Einsatz"),
    PERSONAL("Personal"),
    FAHRZEUGE("Fahrzeuge"),
    RUECKMELDUNGEN("Rückmeldungen"),
    BERICHT("Bericht"),
}

@Composable
fun AlarmDetailScreen(
    alarmId: Long,
    session: SessionStore.UserSession,
    openAlarms: List<de.feuerwehr.einsatzapp.data.DiveraAlarmSummary>,
    onSelectAlarm: (Long) -> Unit,
    onBack: () -> Unit,
    onIncidentUnavailable: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var detail by remember { mutableStateOf<IncidentDetailResponse?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var tab by remember(alarmId) { mutableStateOf(IncidentTab.EINSATZ) }
    var selectedVehicleId by remember { mutableLongStateOf(0L) }
    var searchOpen by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var bericht by remember { mutableStateOf("") }
    var berichtDirty by remember { mutableStateOf(false) }
    var berichtMessage by remember { mutableStateOf<String?>(null) }
    var photoMenu by remember { mutableStateOf(false) }
    var cameraPhotoFile by remember { mutableStateOf<File?>(null) }
    var incidentPicker by remember { mutableStateOf(false) }
    var unseenRueckmeldungen by remember(alarmId) { mutableIntStateOf(0) }
    val incidentSync by IncidentSyncBus.notice.collectAsState()
    val offlineSync = remember { OfflineSyncManager.get(context) }
    val pendingCount by offlineSync.pendingCount.collectAsState()
    val online by offlineSync.online.collectAsState()
    val offlineTick by OfflineSyncBus.generation.collectAsState()

    suspend fun currentSession(): SessionStore.UserSession {
        return SessionStore(context).session.first() ?: session
    }

    suspend fun fetchIncidentWithSession(): Result<IncidentDetailResponse> {
        val base = ServerConfigStore(context).currentServerBaseUrl()
        val active = currentSession()
        val first = withContext(Dispatchers.IO) {
            FeuerwehrApiClient.instance.fetchIncident(base, active.sessionCookie, active.unitId, alarmId)
        }
        if (first.exceptionOrNull() is SessionRevokedException) {
            ForceLogout.run(context)
            return first
        }
        if (first.exceptionOrNull() !is SessionExpiredException) {
            return first
        }
        val relogged = withContext(Dispatchers.IO) {
            SessionRefreshHelper.silentReLogin(context)
        }
        if (!relogged) {
            return first
        }
        val fresh = currentSession()
        return withContext(Dispatchers.IO) {
            FeuerwehrApiClient.instance.fetchIncident(base, fresh.sessionCookie, fresh.unitId, alarmId)
        }
    }

    suspend fun reload() {
        offlineSync.flush()
        val result = fetchIncidentWithSession()
        result.onSuccess {
            offlineSync.rememberServerDetail(alarmId, it)
            val merged = offlineSync.cachedDetail(alarmId) ?: it
            detail = merged
            error = null
            if (merged.closed) {
                onIncidentUnavailable()
            }
            if (selectedVehicleId == 0L) {
                selectedVehicleId = merged.defaultVehicleId ?: merged.vehicles.firstOrNull()?.vehicleId ?: 0L
            }
            if (!berichtDirty) {
                bericht = merged.kurzbericht.orEmpty()
            }
            if (tab == IncidentTab.RUECKMELDUNGEN) {
                RueckmeldungSeenStore.markSeen(context, alarmId, RueckmeldungSeenStore.latestId(merged.rueckmeldungen))
                unseenRueckmeldungen = 0
            } else {
                unseenRueckmeldungen = RueckmeldungSeenStore.unseenCount(
                    context,
                    alarmId,
                    merged.rueckmeldungen,
                    session.userId,
                )
            }
        }.onFailure { failure ->
            val cached = offlineSync.cachedDetail(alarmId)
            if (cached != null) {
                detail = cached
                if (selectedVehicleId == 0L) {
                    selectedVehicleId = cached.defaultVehicleId ?: cached.vehicles.firstOrNull()?.vehicleId ?: 0L
                }
                if (!berichtDirty) {
                    bericht = cached.kurzbericht.orEmpty()
                }
                error = if (offlineSync.pendingFor(alarmId).isNotEmpty() || !offlineSync.isOnline()) {
                    null
                } else if (failure !is SessionExpiredException) {
                    failure.message
                } else {
                    error
                }
            } else if (failure !is SessionExpiredException) {
                error = failure.message
            }
            if (failure.message?.contains("nicht gefunden", ignoreCase = true) == true && cached == null) {
                onIncidentUnavailable()
            }
        }
    }

    fun runAction(onSuccess: (() -> Unit)? = null, block: suspend () -> Unit) {
        scope.launch {
            val result = runCatching { block() }
            result.onFailure { failure ->
                if (failure is SessionRevokedException) {
                    ForceLogout.run(context)
                } else {
                    error = failure.message
                }
            }
            if (result.isSuccess) {
                error = null
                onSuccess?.invoke()
            }
            reload()
        }
    }

    fun queueMutation(
        type: String,
        personId: Long? = null,
        vehicleId: Long? = null,
        role: String? = null,
        enabled: Boolean? = null,
        text: String? = null,
        photoId: Long? = null,
        photoName: String? = null,
        photoMime: String? = null,
        photoBytes: ByteArray? = null,
        onSuccess: (() -> Unit)? = null,
    ) {
        scope.launch {
            val mutation = OfflineMutation(
                alarmId = alarmId,
                unitId = session.unitId,
                type = type,
                personId = personId,
                vehicleId = vehicleId,
                role = role,
                enabled = enabled,
                text = text,
                photoId = photoId,
                photoName = photoName,
                photoMime = photoMime,
            )
            val updated = offlineSync.applyLocal(alarmId, detail, mutation, photoBytes)
            if (updated != null) {
                detail = updated
                if (!berichtDirty || type == IncidentMutationApplier.TYPE_KURZBERICHT) {
                    bericht = updated.kurzbericht.orEmpty()
                }
            }
            val flushed = offlineSync.flush()
            if (flushed) {
                error = null
                onSuccess?.invoke()
                reload()
            } else {
                error = null
                onSuccess?.invoke()
            }
        }
    }

    LaunchedEffect(alarmId, session.sessionCookie) {
        detail = offlineSync.cachedDetail(alarmId)
        berichtDirty = false
        berichtMessage = null
        incidentPicker = false
        if (detail != null && !berichtDirty) {
            bericht = detail?.kurzbericht.orEmpty()
        }
        while (true) {
            reload()
            sendLocationIfPossible(context, session)
            delay(3000)
        }
    }

    LaunchedEffect(incidentSync.generation, alarmId) {
        if (incidentSync.alarmId == alarmId && alarmId > 0L) {
            reload()
        }
    }

    LaunchedEffect(offlineTick, alarmId) {
        val cached = offlineSync.cachedDetail(alarmId)
        if (cached != null && offlineSync.pendingFor(alarmId).isNotEmpty()) {
            detail = cached
        }
    }

    val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val file = cameraPhotoFile
        cameraPhotoFile = null
        if (success && file != null && file.exists()) {
            val bytes = runCatching { cameraPhotoBytes(file) }.getOrNull()
            file.delete()
            if (bytes == null || bytes.isEmpty()) {
                error = "Kamerabild konnte nicht gelesen werden"
            } else {
                queueMutation(
                    type = IncidentMutationApplier.TYPE_PHOTO_ADD,
                    photoName = timestampedPhotoName("jpg"),
                    photoMime = "image/jpeg",
                    photoBytes = bytes,
                )
            }
        } else {
            file?.delete()
        }
    }
    fun startCameraCapture() {
        val dir = File(context.cacheDir, "camera").apply { mkdirs() }
        val file = File(dir, "kamera-${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        cameraPhotoFile = file
        cameraLauncher.launch(uri)
    }
    val cameraPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            startCameraCapture()
        } else {
            error = "Kamera-Berechtigung fehlt"
        }
    }
    val galleryLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            if (bytes == null) {
                error = "Bild konnte nicht gelesen werden"
            } else {
                val mime = context.contentResolver.getType(uri) ?: "image/jpeg"
                queueMutation(
                    type = IncidentMutationApplier.TYPE_PHOTO_ADD,
                    photoName = galleryPhotoName(bytes, mime),
                    photoMime = mime,
                    photoBytes = bytes,
                )
            }
        }
    }

    val current = detail
    Column(Modifier.fillMaxSize().background(FeuerwehrBg)) {
        Column(Modifier.fillMaxWidth().background(Color(0xFF1E293B))) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Live", color = FeuerwehrGruen, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onBack) {
                    Text("Zurück", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            Row(Modifier.fillMaxWidth().height(72.dp)) {
                IncidentTab.entries.forEach { item ->
                    val selected = tab == item
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .background(if (selected) FeuerwehrRot else FeuerwehrRotDunkel)
                            .clickable {
                                tab = item
                                searchOpen = false
                                incidentPicker = item == IncidentTab.EINSATZ && openAlarms.size > 1
                                if (item == IncidentTab.RUECKMELDUNGEN) {
                                    val messages = detail?.rueckmeldungen.orEmpty()
                                    RueckmeldungSeenStore.markSeen(
                                        context,
                                        alarmId,
                                        RueckmeldungSeenStore.latestId(messages),
                                    )
                                    unseenRueckmeldungen = 0
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                item.label,
                                color = Color.White,
                                fontSize = 20.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                            )
                            val badgeCount = when (item) {
                                IncidentTab.EINSATZ -> if (openAlarms.size > 1) openAlarms.size else 0
                                IncidentTab.RUECKMELDUNGEN -> unseenRueckmeldungen
                                else -> 0
                            }
                            TabCountBadge(badgeCount)
                        }
                        if (item == IncidentTab.EINSATZ) {
                            DropdownMenu(
                                expanded = incidentPicker && openAlarms.size > 1,
                                onDismissRequest = { incidentPicker = false },
                            ) {
                                openAlarms.forEach { alarm ->
                                    val selectedAlarm = alarm.id == alarmId
                                    DropdownMenuItem(
                                        text = {
                                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                Text(
                                                    alarm.title ?: "Einsatz",
                                                    fontSize = 22.sp,
                                                    fontWeight = if (selectedAlarm) FontWeight.Bold else FontWeight.SemiBold,
                                                )
                                                if (!alarm.address.isNullOrBlank()) {
                                                    Text(alarm.address, color = FeuerwehrTextMuted, fontSize = 18.sp)
                                                }
                                            }
                                        },
                                        onClick = {
                                            incidentPicker = false
                                            if (alarm.id != alarmId) {
                                                onSelectAlarm(alarm.id)
                                            }
                                        },
                                        modifier = Modifier.background(
                                            if (selectedAlarm) Color(0xFFFEE2E2) else Color.Transparent,
                                        ),
                                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        if (!online || pendingCount > 0) {
            Text(
                if (!online) {
                    "Keine Verbindung. Änderungen bleiben gespeichert und werden später synchronisiert."
                } else {
                    "$pendingCount Änderung(en) werden synchronisiert."
                },
                color = FeuerwehrRot,
                modifier = Modifier.padding(12.dp),
                fontSize = 16.sp,
            )
        }
        if (error != null) {
            Text(error ?: "", color = FeuerwehrRot, modifier = Modifier.padding(12.dp))
        }
        if (current == null) {
            Text("Einsatz wird geladen …", modifier = Modifier.padding(16.dp))
            return
        }
        when (tab) {
            IncidentTab.EINSATZ -> EinsatzPane(current)
            IncidentTab.PERSONAL -> PersonalPane(
                detail = current,
                selectedVehicleId = selectedVehicleId,
                onSelectVehicle = { selectedVehicleId = it },
                searchOpen = searchOpen,
                search = search,
                onSearchChange = { search = it },
                onOpenSearch = { searchOpen = true },
                onCloseSearch = { searchOpen = false; search = "" },
                onAssign = { personId ->
                    if (selectedVehicleId != 0L) {
                        queueMutation(
                            type = IncidentMutationApplier.TYPE_ASSIGN,
                            personId = personId,
                            vehicleId = selectedVehicleId,
                        )
                    }
                },
                onUnassign = { personId ->
                    queueMutation(type = IncidentMutationApplier.TYPE_UNASSIGN, personId = personId)
                },
                onSetRole = { personId, role ->
                    queueMutation(type = IncidentMutationApplier.TYPE_ROLE, personId = personId, role = role)
                },
                onSetPa = { personId, enabled ->
                    queueMutation(type = IncidentMutationApplier.TYPE_PA, personId = personId, enabled = enabled)
                },
                onSetCsa = { personId, enabled ->
                    queueMutation(type = IncidentMutationApplier.TYPE_CSA, personId = personId, enabled = enabled)
                },
                onHide = { personId ->
                    queueMutation(type = IncidentMutationApplier.TYPE_HIDE, personId = personId)
                },
                onUnhide = { personId ->
                    queueMutation(type = IncidentMutationApplier.TYPE_UNHIDE, personId = personId)
                },
            )
            IncidentTab.FAHRZEUGE -> FahrzeugePane(current)
            IncidentTab.RUECKMELDUNGEN -> RueckmeldungenPane(
                detail = current,
                note = note,
                onNoteChange = { note = it },
                onSend = {
                    val text = note.trim()
                    if (text.isNotEmpty()) {
                        note = ""
                        queueMutation(type = IncidentMutationApplier.TYPE_RUECKMELDUNG, text = text)
                    }
                },
                onSendSuggestion = { suggestion ->
                    val text = suggestion.trim()
                    if (text.isNotEmpty()) {
                        queueMutation(type = IncidentMutationApplier.TYPE_RUECKMELDUNG, text = text)
                    }
                },
            )
            IncidentTab.BERICHT -> BerichtPane(
                detail = current,
                text = bericht,
                onTextChange = {
                    bericht = it
                    berichtDirty = true
                    berichtMessage = null
                },
                saveMessage = berichtMessage,
                photoMenu = photoMenu,
                onTogglePhotoMenu = { photoMenu = !photoMenu },
                onCamera = {
                    photoMenu = false
                    val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                        PackageManager.PERMISSION_GRANTED
                    if (granted) {
                        startCameraCapture()
                    } else {
                        cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                    }
                },
                onGallery = {
                    photoMenu = false
                    galleryLauncher.launch("image/*")
                },
                onSave = {
                    queueMutation(
                        type = IncidentMutationApplier.TYPE_KURZBERICHT,
                        text = bericht,
                        onSuccess = {
                            berichtDirty = false
                            berichtMessage = if (offlineSync.isOnline()) {
                                "Kurzbericht wurde gespeichert."
                            } else {
                                "Kurzbericht lokal gespeichert und wird später synchronisiert."
                            }
                        },
                    )
                },
                onDeletePhoto = { photoId ->
                    queueMutation(type = IncidentMutationApplier.TYPE_PHOTO_DELETE, photoId = photoId)
                },
            )
        }
    }
}

@Composable
private fun EinsatzPane(detail: IncidentDetailResponse) {
    val context = LocalContext.current
    val address = detail.address?.ifBlank { null } ?: "Keine Adresse"
    var hydrants by remember(detail.alarmId) { mutableStateOf(detail.nearestHydrants) }
    var hydrantsVisible by remember(detail.alarmId) { mutableStateOf(false) }
    LaunchedEffect(detail.alarmId, detail.lat, detail.lng) {
        hydrants = withContext(Dispatchers.IO) {
            HydrantCatalog.nearest(context, detail.lat, detail.lng).ifEmpty { detail.nearestHydrants }
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().padding(12.dp)) {
        val dataWidth = when {
            maxWidth >= 1100.dp -> 400.dp
            maxWidth >= 800.dp -> 340.dp
            else -> maxWidth * 0.42f
        }
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f).fillMaxHeight()) {
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clipToBounds(),
                ) {
                    IncidentMap(detail, if (hydrantsVisible) hydrants else emptyList(), Modifier.fillMaxSize())
                }
                Spacer(Modifier.height(8.dp))
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(Color.White, RoundedCornerShape(12.dp))
                        .border(1.dp, FeuerwehrBorder, RoundedCornerShape(12.dp))
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    Text("Einsatzort", color = FeuerwehrTextMuted, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                    Text(address, color = FeuerwehrText, fontWeight = FontWeight.Bold, fontSize = 22.sp)
                }
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = { openNavigation(context, detail) },
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = FeuerwehrRot),
                ) { Text("Navigation starten", fontSize = 18.sp) }
            }
            Column(
                Modifier.width(dataWidth).fillMaxHeight().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                RedBanner(detail)
                InfoCard("Einsatz") {
                    InfoRow("Stichwort", detail.title ?: "—")
                    InfoRow("Ortsteil", detail.district?.ifBlank { null } ?: "—")
                    Spacer(Modifier.height(8.dp))
                    Text("Adresse", color = FeuerwehrTextMuted, fontSize = 14.sp)
                    Text(address, color = FeuerwehrText, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                }
                InfoCard("Meldung") {
                    Text(detail.text?.ifBlank { null } ?: "Keine Meldung")
                }
                InfoCard("Meldender") {
                    Text(detail.reporterName?.ifBlank { null } ?: "Kein Name", fontWeight = FontWeight.Medium)
                    Text(detail.reporterPhone?.ifBlank { null } ?: "Keine Telefonnummer", color = FeuerwehrTextMuted)
                    val phone = detail.reporterPhone
                    if (!phone.isNullOrBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Button(
                            onClick = {
                                context.startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$phone")))
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = FeuerwehrRot),
                        ) { Text("Anrufen") }
                    }
                }
                HydrantListCard(
                    hydrants = hydrants,
                    hasScene = detail.lat != null && detail.lng != null,
                    selected = hydrantsVisible,
                    onToggle = {
                        if (hydrants.isNotEmpty()) {
                            hydrantsVisible = !hydrantsVisible
                        }
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PersonalPane(
    detail: IncidentDetailResponse,
    selectedVehicleId: Long,
    onSelectVehicle: (Long) -> Unit,
    searchOpen: Boolean,
    search: String,
    onSearchChange: (String) -> Unit,
    onOpenSearch: () -> Unit,
    onCloseSearch: () -> Unit,
    onAssign: (Long) -> Unit,
    onUnassign: (Long) -> Unit,
    onSetRole: (Long, String?) -> Unit,
    onSetPa: (Long, Boolean) -> Unit,
    onSetCsa: (Long, Boolean) -> Unit,
    onHide: (Long) -> Unit,
    onUnhide: (Long) -> Unit,
) {
    var menuPerson by remember { mutableStateOf<de.feuerwehr.einsatzapp.data.PersonHitDto?>(null) }
    var hidePerson by remember { mutableStateOf<Pair<Long, String>?>(null) }
    val selectedName = detail.vehicles.firstOrNull { it.vehicleId == selectedVehicleId }?.name
        ?: detail.defaultVehicleName
        ?: "kein Fahrzeug"
    Column(Modifier.fillMaxSize()) {
        Text(
            "Angemeldet als ${detail.defaultVehicleName ?: "kein Fahrzeugkonto"}",
            modifier = Modifier.fillMaxWidth().background(FeuerwehrRot).padding(horizontal = 16.dp, vertical = 8.dp),
            color = Color.White,
        )
        Row(Modifier.fillMaxSize().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                detail.vehicles.forEach { vehicle ->
                    val selected = vehicle.vehicleId == selectedVehicleId
                    val tileColor = vehicleTileColor(detail.vehicles, vehicle.vehicleId) ?: Color.White
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .border(if (selected) 3.dp else 1.dp, if (selected) FeuerwehrRot else tileColor, RoundedCornerShape(12.dp))
                            .background(tileColor, RoundedCornerShape(12.dp))
                            .clickable { onSelectVehicle(vehicle.vehicleId) }
                            .padding(14.dp),
                    ) {
                        Text(vehicle.name, fontWeight = FontWeight.SemiBold, fontSize = 20.sp)
                        Text("Stärke ${vehicle.strength}", color = FeuerwehrTextMuted)
                    }
                }
                Column(
                    Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(12.dp)).padding(14.dp),
                ) {
                    Text("Gesamtstärke ${detail.totalStrength ?: "0/0/0/0"}", fontWeight = FontWeight.SemiBold)
                    Text("ZF / GF / M / Gesamt · alle Fahrzeuge", color = FeuerwehrTextMuted, fontSize = 12.sp)
                }
            }
            Column(
                Modifier.weight(1f).fillMaxHeight().background(Color.White, RoundedCornerShape(12.dp)).padding(12.dp),
            ) {
                if (searchOpen) {
                    Text("Person hinzufügen", fontWeight = FontWeight.SemiBold)
                    OutlinedTextField(
                        value = search,
                        onValueChange = onSearchChange,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Name suchen") },
                        singleLine = true,
                    )
                    Text("Suche im gesamten Personal, auch nicht verfügbar", color = FeuerwehrTextMuted, fontSize = 12.sp)
                    val hits = detail.roster.filter { it.name.contains(search, ignoreCase = true) }
                    val assignedById = detail.responses.associateBy { it.personId }
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                        hits.forEach { person ->
                            val assigned = assignedById[person.personId]
                            PersonSearchRow(
                                person = person,
                                vehicleName = selectedName,
                                assignedVehicleId = assigned?.vehicleId,
                                assignedVehicleName = assigned?.vehicleName,
                                assignedColor = vehicleTileColor(detail.vehicles, assigned?.vehicleId),
                                onLongPress = { hidePerson = person.personId to person.name },
                            ) {
                                if (assigned != null && assigned.vehicleId == selectedVehicleId) {
                                    menuPerson = assigned
                                } else {
                                    onAssign(person.personId)
                                }
                            }
                        }
                    }
                    OutlinedButton(onClick = onCloseSearch, modifier = Modifier.fillMaxWidth()) { Text("Schließen") }
                } else {
                    Text("Rückmeldung", fontWeight = FontWeight.SemiBold)
                    Text(
                        "Tippen weist $selectedName zu. Erneut tippen öffnet das Menü. Lange drücken entfernt die Person.",
                        color = FeuerwehrTextMuted,
                        fontSize = 12.sp,
                    )
                    val sortedResponses = detail.responses.sortedWith(
                        compareBy<de.feuerwehr.einsatzapp.data.PersonHitDto> { person ->
                            when (person.vehicleId) {
                                selectedVehicleId -> 0
                                null, 0L -> 2
                                else -> 1
                            }
                        }.thenBy { it.name },
                    )
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                        sortedResponses.forEach { person ->
                            val assignedColor = vehicleTileColor(detail.vehicles, person.vehicleId)
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp)
                                    .background(assignedColor ?: Color.Transparent, RoundedCornerShape(10.dp))
                                    .combinedClickable(
                                        onClick = {
                                            if (person.vehicleId == selectedVehicleId) {
                                                menuPerson = person
                                            } else {
                                                onAssign(person.personId)
                                            }
                                        },
                                        onLongClick = { hidePerson = person.personId to person.name },
                                    )
                                    .padding(horizontal = 10.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(person.name, fontWeight = FontWeight.Medium)
                                    CrewBadgeRow(person)
                                }
                                Text(person.statusLabel ?: "", color = FeuerwehrTextMuted)
                                Spacer(Modifier.width(8.dp))
                                Text(person.vehicleName ?: "", color = FeuerwehrRot, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        if (detail.hiddenPersons.isNotEmpty()) {
                            Spacer(Modifier.height(12.dp))
                            Text("Nicht erschienen", fontWeight = FontWeight.SemiBold)
                            detail.hiddenPersons.sortedBy { it.name }.forEach { hidden ->
                                Row(
                                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(hidden.name, modifier = Modifier.weight(1f), color = FeuerwehrTextMuted)
                                    TextButton(onClick = { onUnhide(hidden.personId) }) {
                                        Text("Wieder anzeigen", color = FeuerwehrRot)
                                    }
                                }
                            }
                        }
                    }
                    OutlinedButton(onClick = onOpenSearch, modifier = Modifier.fillMaxWidth()) {
                        Text("Person hinzufügen")
                    }
                }
            }
        }
    }
    val selectedMenuPerson = menuPerson
    if (selectedMenuPerson != null) {
        CrewRoleDialog(
            person = selectedMenuPerson,
            selectedVehicleId = selectedVehicleId,
            vehicleHasOtherEf = detail.responses.any {
                it.vehicleId == selectedMenuPerson.vehicleId &&
                    it.vehicleRole == "EINHEITSFUEHRER" &&
                    it.personId != selectedMenuPerson.personId
            },
            vehicleHasOtherMa = detail.responses.any {
                it.vehicleId == selectedMenuPerson.vehicleId &&
                    it.vehicleRole == "MASCHINIST" &&
                    it.personId != selectedMenuPerson.personId
            },
            onDismiss = { menuPerson = null },
            onSetRole = { role ->
                menuPerson = null
                onSetRole(selectedMenuPerson.personId, role)
            },
            onSetPa = { enabled ->
                menuPerson = null
                onSetPa(selectedMenuPerson.personId, enabled)
            },
            onSetCsa = { enabled ->
                menuPerson = null
                onSetCsa(selectedMenuPerson.personId, enabled)
            },
            onUnassign = {
                menuPerson = null
                onUnassign(selectedMenuPerson.personId)
            },
        )
    }
    val pendingHide = hidePerson
    if (pendingHide != null) {
        AppDialog(
            title = pendingHide.second,
            onDismissRequest = { hidePerson = null },
            confirmLabel = "Entfernen",
            onConfirm = {
                hidePerson = null
                onHide(pendingHide.first)
            },
            dismissLabel = "Abbrechen",
            onDismiss = { hidePerson = null },
        ) {
            AppDialogBodyText("Person aus der Personalliste entfernen?")
        }
    }
}

@Composable
private fun CrewBadgeRow(person: de.feuerwehr.einsatzapp.data.PersonHitDto) {
    val badges = buildList {
        when (person.vehicleRole) {
            "EINHEITSFUEHRER" -> add("EF")
            "MASCHINIST" -> add("MA")
        }
        if (person.usesPa) add("PA")
        if (person.usesCsa) add("CSA")
    }
    if (badges.isEmpty()) return
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        badges.forEach { badge ->
            Text(
                badge,
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
                modifier = Modifier
                    .background(crewBadgeColor(badge), RoundedCornerShape(6.dp))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            )
        }
    }
}

private fun crewBadgeColor(badge: String): Color {
    return when (badge) {
        "PA" -> Color(0xFF2563EB)
        "CSA" -> FeuerwehrGelb
        else -> FeuerwehrRot
    }
}

@Composable
private fun CrewRoleDialog(
    person: de.feuerwehr.einsatzapp.data.PersonHitDto,
    selectedVehicleId: Long,
    vehicleHasOtherEf: Boolean,
    vehicleHasOtherMa: Boolean,
    onDismiss: () -> Unit,
    onSetRole: (String?) -> Unit,
    onSetPa: (Boolean) -> Unit,
    onSetCsa: (Boolean) -> Unit,
    onUnassign: () -> Unit,
) {
    val onVehicle = selectedVehicleId > 0
    val currentRole = person.vehicleRole
    AppDialog(
        title = person.name,
        onDismissRequest = onDismiss,
        confirmLabel = "Schließen",
        onConfirm = onDismiss,
    ) {
        if (onVehicle && currentRole == "EINHEITSFUEHRER") {
            Button(
                onClick = { onSetRole(null) },
                modifier = Modifier.fillMaxWidth().height(52.dp),
                colors = ButtonDefaults.buttonColors(containerColor = FeuerwehrRot),
            ) {
                Text("Einheitsführer entfernen", fontSize = 18.sp)
            }
        } else if (onVehicle && currentRole.isNullOrBlank() && !vehicleHasOtherEf) {
            Button(
                onClick = { onSetRole("EINHEITSFUEHRER") },
                modifier = Modifier.fillMaxWidth().height(52.dp),
                colors = ButtonDefaults.buttonColors(containerColor = FeuerwehrRot),
            ) {
                Text("Einheitsführer", fontSize = 18.sp)
            }
        }
        if (onVehicle && currentRole == "MASCHINIST") {
            Button(
                onClick = { onSetRole(null) },
                modifier = Modifier.fillMaxWidth().height(52.dp),
                colors = ButtonDefaults.buttonColors(containerColor = FeuerwehrRot),
            ) {
                Text("Maschinist entfernen", fontSize = 18.sp)
            }
        } else if (onVehicle && currentRole.isNullOrBlank() && !vehicleHasOtherMa) {
            Button(
                onClick = { onSetRole("MASCHINIST") },
                modifier = Modifier.fillMaxWidth().height(52.dp),
                colors = ButtonDefaults.buttonColors(containerColor = FeuerwehrRot),
            ) {
                Text("Maschinist", fontSize = 18.sp)
            }
        }
        Button(
            onClick = { onSetPa(!person.usesPa) },
            modifier = Modifier.fillMaxWidth().height(52.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2563EB)),
        ) {
            Text(if (person.usesPa) "PA entfernen" else "PA", fontSize = 18.sp)
        }
        Button(
            onClick = { onSetCsa(!person.usesCsa) },
            modifier = Modifier.fillMaxWidth().height(52.dp),
            colors = ButtonDefaults.buttonColors(containerColor = FeuerwehrGelb),
        ) {
            Text(if (person.usesCsa) "CSA entfernen" else "CSA", fontSize = 18.sp)
        }
        OutlinedButton(
            onClick = onUnassign,
            modifier = Modifier.fillMaxWidth().height(52.dp),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = FeuerwehrText),
        ) {
            Text("Zuordnung entfernen", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PersonSearchRow(
    person: RosterPersonDto,
    vehicleName: String,
    assignedVehicleId: Long?,
    assignedVehicleName: String?,
    assignedColor: Color?,
    onLongPress: () -> Unit,
    onAdd: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .background(assignedColor ?: Color.Transparent, RoundedCornerShape(10.dp))
            .combinedClickable(onClick = onAdd, onLongClick = onLongPress)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(person.name, fontWeight = FontWeight.Medium)
            Text(
                assignedVehicleName?.let { "Bereits auf $it" } ?: (person.hint ?: ""),
                color = FeuerwehrTextMuted,
                fontSize = 12.sp,
            )
        }
        Text("+ $vehicleName", color = FeuerwehrRot)
    }
}

@Composable
private fun TabCountBadge(count: Int) {
    if (count <= 0) return
    Box(
        modifier = Modifier
            .size(24.dp)
            .background(Color(0xFF2563EB), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            if (count > 99) "99+" else count.toString(),
            color = Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun FahrzeugePane(detail: IncidentDetailResponse) {
    Row(Modifier.fillMaxSize().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f).fillMaxHeight()) {
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clipToBounds(),
            ) {
                IncidentMap(detail, emptyList(), Modifier.fillMaxSize())
            }
            Text("Karte zeigt die Einsatzstelle und die aktuellen Fahrzeugpositionen.", color = FeuerwehrTextMuted, fontSize = 12.sp)
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Fahrzeuge", fontWeight = FontWeight.SemiBold, fontSize = 22.sp)
            detail.vehicleStatuses.forEach { vehicle ->
                Column(Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(12.dp)).padding(14.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(vehicle.name, fontWeight = FontWeight.SemiBold)
                        Text(vehicle.status ?: "", fontWeight = FontWeight.Medium)
                    }
                    Text(vehicle.detail ?: "", color = FeuerwehrTextMuted, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun RueckmeldungenPane(
    detail: IncidentDetailResponse,
    note: String,
    onNoteChange: (String) -> Unit,
    onSend: () -> Unit,
    onSendSuggestion: (String) -> Unit,
) {
    val suggestions = listOf(
        "Keine weiteren Kräfte erforderlich",
        "Ohne Alarm EST anfahren",
        "Weitere Kräfte erforderlich",
    )
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = note,
                onValueChange = onNoteChange,
                modifier = Modifier.weight(1f).height(72.dp),
                label = { Text("Rückmeldung eintragen", fontSize = 18.sp) },
                textStyle = androidx.compose.ui.text.TextStyle(fontSize = 20.sp),
            )
            Button(
                onClick = onSend,
                modifier = Modifier.height(72.dp),
                colors = ButtonDefaults.buttonColors(containerColor = FeuerwehrRot),
            ) {
                Text("Senden", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        Row(
            Modifier.fillMaxWidth().weight(1f),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(
                Modifier.weight(1f).fillMaxHeight(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Bisherige Rückmeldungen", fontWeight = FontWeight.SemiBold, fontSize = 20.sp)
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (detail.rueckmeldungen.isEmpty()) {
                        Text("Noch keine Rückmeldungen", color = FeuerwehrTextMuted, fontSize = 18.sp)
                    }
                    detail.rueckmeldungen.forEach { row ->
                        val vehicleId = detail.vehicles.firstOrNull { vehicle ->
                            vehicle.name.equals(row.vehicleLabel, ignoreCase = true)
                        }?.vehicleId
                        val rowColor = vehicleTileColor(detail.vehicles, vehicleId) ?: Color.White
                        Column(
                            Modifier.fillMaxWidth().background(rowColor, RoundedCornerShape(10.dp)).padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(formatTime(row.time), fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                                Text(row.vehicleLabel ?: "", color = FeuerwehrText, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            }
                            Text(row.text ?: "", fontSize = 18.sp)
                        }
                    }
                }
            }
            Column(
                Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Vorschläge", fontWeight = FontWeight.SemiBold, fontSize = 20.sp)
                suggestions.forEach { suggestion ->
                    Button(
                        onClick = { onSendSuggestion(suggestion) },
                        modifier = Modifier.fillMaxWidth().height(72.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = FeuerwehrRot),
                    ) {
                        Text(suggestion, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun BerichtPane(
    detail: IncidentDetailResponse,
    text: String,
    onTextChange: (String) -> Unit,
    saveMessage: String?,
    photoMenu: Boolean,
    onTogglePhotoMenu: () -> Unit,
    onCamera: () -> Unit,
    onGallery: () -> Unit,
    onSave: () -> Unit,
    onDeletePhoto: (Long) -> Unit,
) {
    Column(
        Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        val speech = rememberKurzberichtSpeech(text = text, onTextChange = onTextChange)
        Text("Einsatzkurzbericht", fontWeight = FontWeight.SemiBold, fontSize = 20.sp)
        Box(Modifier.fillMaxWidth().height(180.dp)) {
            OutlinedTextField(
                value = text,
                onValueChange = onTextChange,
                modifier = Modifier.fillMaxSize(),
            )
            IconButton(
                onClick = speech.onToggle,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(6.dp)
                    .size(48.dp)
                    .background(
                        if (speech.listening) FeuerwehrRotDunkel else FeuerwehrRot,
                        CircleShape,
                    ),
            ) {
                Icon(
                    imageVector = if (speech.listening) Icons.Default.Stop else Icons.Default.Mic,
                    contentDescription = if (speech.listening) "Aufnahme stoppen" else "Spracheingabe",
                    tint = Color.White,
                )
            }
        }
        if (!speech.message.isNullOrBlank()) {
            Text(
                speech.message ?: "",
                color = if (speech.listening) FeuerwehrRot else FeuerwehrTextMuted,
                fontSize = 16.sp,
            )
        }
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedButton(
                onClick = onTogglePhotoMenu,
                modifier = Modifier.height(52.dp),
            ) {
                Text("Bild anhängen", fontSize = 18.sp)
            }
            Spacer(Modifier.weight(1f))
            Button(
                onClick = onSave,
                modifier = Modifier.height(52.dp),
                colors = ButtonDefaults.buttonColors(containerColor = FeuerwehrRot),
            ) {
                Text("Speichern", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        if (!saveMessage.isNullOrBlank()) {
            Text(saveMessage, color = FeuerwehrGruen, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
        }
        if (photoMenu) {
            AppDialog(
                title = "Bild anhängen",
                onDismissRequest = onTogglePhotoMenu,
                confirmLabel = "Schließen",
                onConfirm = onTogglePhotoMenu,
                confirmColor = FeuerwehrGelb,
            ) {
                Button(
                    onClick = onCamera,
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = FeuerwehrRot),
                ) {
                    Text("Mit Kamera aufnehmen", fontSize = 18.sp)
                }
                Button(
                    onClick = onGallery,
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2563EB)),
                ) {
                    Text("Vorhandenes Bild wählen", fontSize = 18.sp)
                }
            }
        }
        detail.photos.forEach { photo ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(photo.name ?: "Bild", modifier = Modifier.weight(1f))
                Text("Entfernen", color = FeuerwehrRot, modifier = Modifier.clickable { onDeletePhoto(photo.id) })
            }
        }
    }
}

private data class KurzberichtSpeechUi(
    val listening: Boolean,
    val message: String?,
    val onToggle: () -> Unit,
)

@Composable
private fun rememberKurzberichtSpeech(
    text: String,
    onTextChange: (String) -> Unit,
): KurzberichtSpeechUi {
    val context = LocalContext.current
    var listening by remember { mutableStateOf(false) }
    var speechMessage by remember { mutableStateOf<String?>(null) }
    var baseText by remember { mutableStateOf(text) }
    val latestText by rememberUpdatedState(text)
    val latestOnTextChange by rememberUpdatedState(onTextChange)
    val dictation = remember {
        SpeechDictation(
            context = context,
            onPartial = { spoken ->
                latestOnTextChange(appendSpokenText(baseText, spoken))
            },
            onFinal = { spoken ->
                val next = appendSpokenText(baseText, spoken)
                baseText = next
                latestOnTextChange(next)
                speechMessage = "Spracheingabe übernommen. Bitte Kurzbericht speichern."
            },
            onError = { message ->
                latestOnTextChange(baseText)
                speechMessage = message
            },
            onListening = { active -> listening = active },
        )
    }
    DisposableEffect(Unit) {
        onDispose { dictation.destroy() }
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            baseText = latestText
            speechMessage = "Bitte jetzt sprechen."
            dictation.start()
        } else {
            speechMessage = "Ohne Mikrofonzugriff ist keine Spracheingabe möglich."
        }
    }
    return KurzberichtSpeechUi(
        listening = listening,
        message = speechMessage,
        onToggle = {
            if (listening) {
                dictation.stop()
            } else {
                val granted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.RECORD_AUDIO,
                ) == PackageManager.PERMISSION_GRANTED
                if (granted) {
                    baseText = latestText
                    speechMessage = "Bitte jetzt sprechen."
                    dictation.start()
                } else {
                    permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }
            }
        },
    )
}

@Composable
private fun HydrantListCard(
    hydrants: List<NearestHydrantDto>,
    hasScene: Boolean,
    selected: Boolean,
    onToggle: () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .background(if (selected) Color(0xFFE0F2FE) else Color.White, shape)
            .border(2.dp, if (selected) Color(0xFF0369A1) else Color.Transparent, shape)
            .clickable(enabled = hydrants.isNotEmpty(), onClick = onToggle)
            .padding(14.dp),
    ) {
        Text("Nächste Hydranten", fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        when {
            !hasScene -> Text("Einsatzort ohne Position", color = FeuerwehrTextMuted)
            hydrants.isEmpty() -> Text("Hydranten werden ermittelt …", color = FeuerwehrTextMuted)
            else -> hydrants.forEachIndexed { index, hydrant ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 3.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "${index + 1}. ${hydrant.label?.ifBlank { null } ?: "Hydrant"}",
                        color = FeuerwehrText,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                    )
                    Text("${hydrant.distanceMeters} m", color = FeuerwehrText, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun IncidentMap(detail: IncidentDetailResponse, hydrants: List<NearestHydrantDto>, modifier: Modifier) {
    val context = LocalContext.current
    val lat = detail.lat
    val lng = detail.lng
    if (lat == null || lng == null) {
        Box(modifier.background(Color.White), contentAlignment = Alignment.Center) {
            Text("Karte: Adresse konnte nicht gefunden werden", color = FeuerwehrTextMuted)
        }
        return
    }
    DisposableEffect(Unit) {
        Configuration.getInstance().userAgentValue = context.packageName
        onDispose { }
    }
    AndroidView(
        modifier = modifier.clipToBounds(),
        factory = { ctx ->
            MapView(ctx).apply {
                setTileSource(TileSourceFactory.MAPNIK)
                setMultiTouchControls(true)
                clipToOutline = true
                clipChildren = true
                clipToPadding = true
                outlineProvider = android.view.ViewOutlineProvider.BOUNDS
                controller.setZoom(16.5)
                controller.setCenter(GeoPoint(lat, lng))
            }
        },
        update = { map ->
            map.clipToOutline = true
            map.clipChildren = true
            val sceneKey = "$lat,$lng," + hydrants.joinToString(",") { "${it.id}:${it.lat}:${it.lng}" }
            if (map.tag != sceneKey) {
                map.tag = sceneKey
                val points = ArrayList<GeoPoint>()
                points.add(GeoPoint(lat, lng))
                hydrants.forEach { hydrant -> points.add(GeoPoint(hydrant.lat, hydrant.lng)) }
                map.post {
                    if (points.size > 1) {
                        map.zoomToBoundingBox(BoundingBox.fromGeoPoints(points).increaseByScale(1.35f), false)
                        if (map.zoomLevelDouble > 17.0) {
                            map.controller.setZoom(17.0)
                        }
                    } else {
                        map.controller.setZoom(16.5)
                        map.controller.setCenter(GeoPoint(lat, lng))
                    }
                }
            }
            map.overlays.removeAll { it is Marker }
            val scene = Marker(map)
            scene.position = GeoPoint(lat, lng)
            scene.title = detail.address ?: "Einsatzstelle"
            scene.icon = flameMarkerIcon(map.context)
            scene.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
            map.overlays.add(scene)
            hydrants.forEachIndexed { index, hydrant ->
                val marker = Marker(map)
                marker.position = GeoPoint(hydrant.lat, hydrant.lng)
                marker.title = hydrant.label ?: "Hydrant"
                marker.snippet = "${hydrant.distanceMeters} m"
                marker.icon = hydrantMarkerIcon(map.context, index + 1)
                marker.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                map.overlays.add(marker)
            }
            detail.vehicleStatuses.forEach { vehicle ->
                val vLat = vehicle.lat ?: return@forEach
                val vLng = vehicle.lng ?: return@forEach
                val marker = Marker(map)
                marker.position = GeoPoint(vLat, vLng)
                marker.title = vehicle.name
                marker.icon = vehicleNameMarkerIcon(map.context, vehicle.name)
                marker.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                map.overlays.add(marker)
            }
            map.invalidate()
        },
    )
}

private val vehicleTilePalette = listOf(
    Color(0xFFBFDBFE),
    Color(0xFFBBF7D0),
    Color(0xFFFDE68A),
    Color(0xFFFBCFE8),
    Color(0xFFC7D2FE),
    Color(0xFFFED7AA),
    Color(0xFFA5F3FC),
    Color(0xFFDDD6FE),
)

private fun vehicleTileColor(
    vehicles: List<de.feuerwehr.einsatzapp.data.VehicleTileDto>,
    vehicleId: Long?,
): Color? {
    if (vehicleId == null || vehicleId == 0L) return null
    val index = vehicles.indexOfFirst { it.vehicleId == vehicleId }
    val paletteIndex = if (index >= 0) index else ((vehicleId - 1) % vehicleTilePalette.size).toInt()
    return vehicleTilePalette[paletteIndex % vehicleTilePalette.size]
}

@Composable
private fun RedBanner(detail: IncidentDetailResponse) {
    Column(Modifier.fillMaxWidth().background(FeuerwehrRot, RoundedCornerShape(10.dp)).padding(14.dp)) {
        Text(detail.title ?: "Einsatz", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 22.sp)
        val state = if (detail.closed) "geschlossen" else "offen"
        Text("Alarm ${formatAlarmTime(detail.dateEpochSeconds)} · $state", color = Color.White)
    }
}

@Composable
private fun InfoCard(title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().background(Color.White, RoundedCornerShape(12.dp)).padding(14.dp)) {
        Text(title, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(6.dp))
        content()
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = FeuerwehrTextMuted)
        Text(value, color = FeuerwehrText, fontWeight = FontWeight.Medium)
    }
}

private fun openNavigation(context: android.content.Context, detail: IncidentDetailResponse) {
    val uri = if (detail.lat != null && detail.lng != null) {
        Uri.parse("google.navigation:q=${detail.lat},${detail.lng}")
    } else {
        Uri.parse("geo:0,0?q=${Uri.encode(detail.address ?: "")}")
    }
    context.startActivity(Intent(Intent.ACTION_VIEW, uri))
}

private fun formatAlarmTime(epochSeconds: Long): String {
    if (epochSeconds <= 0) return "—"
    return DateTimeFormatter.ofPattern("HH:mm").format(
        Instant.ofEpochSecond(epochSeconds).atZone(ZoneId.of("Europe/Berlin")),
    )
}

private fun timestampedPhotoName(extension: String, capturedAt: Instant = Instant.now()): String {
    val stamp = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")
        .format(capturedAt.atZone(ZoneId.of("Europe/Berlin")))
    val ext = extension.trim().trimStart('.').ifBlank { "jpg" }.lowercase()
    return "$stamp.$ext"
}

private fun galleryPhotoName(bytes: ByteArray, mime: String): String {
    val capturedAt = galleryCapturedAt(bytes) ?: Instant.now()
    return timestampedPhotoName(extensionForMime(mime), capturedAt)
}

private fun galleryCapturedAt(bytes: ByteArray): Instant? {
    val raw = runCatching {
        val exif = ExifInterface(ByteArrayInputStream(bytes))
        exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
            ?: exif.getAttribute(ExifInterface.TAG_DATETIME)
    }.getOrNull() ?: return null
    return runCatching {
        LocalDateTime.parse(raw, DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss"))
            .atZone(ZoneId.of("Europe/Berlin"))
            .toInstant()
    }.getOrNull()
}

private fun extensionForMime(mime: String): String {
    return when (mime.lowercase()) {
        "image/png" -> "png"
        "image/webp" -> "webp"
        "image/gif" -> "gif"
        else -> "jpg"
    }
}

private fun formatTime(raw: String?): String {
    if (raw.isNullOrBlank()) return ""
    return runCatching {
        DateTimeFormatter.ofPattern("HH:mm").format(Instant.parse(raw).atZone(ZoneId.of("Europe/Berlin")))
    }.getOrDefault(raw.take(16))
}

private fun Bitmap.toJpeg(quality: Int = 88): ByteArray {
    val out = ByteArrayOutputStream()
    compress(Bitmap.CompressFormat.JPEG, quality, out)
    return out.toByteArray()
}

private fun cameraPhotoBytes(file: File): ByteArray {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    var sample = 1
    val maxSide = 2560
    while (bounds.outWidth / sample > maxSide || bounds.outHeight / sample > maxSide) {
        sample *= 2
    }
    val decoded = BitmapFactory.decodeFile(
        file.absolutePath,
        BitmapFactory.Options().apply { inSampleSize = sample },
    ) ?: error("Kamerabild fehlt")
    val rotated = rotateCameraBitmap(file, decoded)
    val scaled = scaleCameraBitmap(rotated, maxSide)
    var quality = 88
    var bytes = scaled.toJpeg(quality)
    while (bytes.size > 11 * 1024 * 1024 && quality > 60) {
        quality -= 8
        bytes = scaled.toJpeg(quality)
    }
    if (scaled !== rotated) scaled.recycle()
    if (rotated !== decoded) rotated.recycle()
    decoded.recycle()
    return bytes
}

private fun rotateCameraBitmap(file: File, bitmap: Bitmap): Bitmap {
    val orientation = runCatching {
        ExifInterface(file.absolutePath).getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL,
        )
    }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    val degrees = when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90 -> 90f
        ExifInterface.ORIENTATION_ROTATE_180 -> 180f
        ExifInterface.ORIENTATION_ROTATE_270 -> 270f
        else -> 0f
    }
    if (degrees == 0f) return bitmap
    val matrix = Matrix().apply { postRotate(degrees) }
    return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
}

private fun scaleCameraBitmap(bitmap: Bitmap, maxSide: Int): Bitmap {
    val longest = maxOf(bitmap.width, bitmap.height)
    if (longest <= maxSide) return bitmap
    val scale = maxSide.toFloat() / longest.toFloat()
    val width = (bitmap.width * scale).toInt().coerceAtLeast(1)
    val height = (bitmap.height * scale).toInt().coerceAtLeast(1)
    return Bitmap.createScaledBitmap(bitmap, width, height, true)
}

private suspend fun sendLocationIfPossible(context: android.content.Context, session: SessionStore.UserSession) {
    val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION)
    if (fine != PackageManager.PERMISSION_GRANTED) return
    val manager = context.getSystemService(LocationManager::class.java) ?: return
    val location: Location = manager.getLastKnownLocation(LocationManager.GPS_PROVIDER)
        ?: manager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
        ?: return
    val base = ServerConfigStore(context).currentServerBaseUrl()
    val active = SessionStore(context).session.first() ?: session
    withContext(Dispatchers.IO) {
        val sent = FeuerwehrApiClient.instance.sendPosition(
            base, active.sessionCookie, active.unitId, location.latitude, location.longitude,
        )
        if (sent.exceptionOrNull() is SessionRevokedException) {
            ForceLogout.run(context)
        }
    }
}
