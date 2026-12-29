package de.feuerwehr.einsatzapp

import android.Manifest
import android.app.AlertDialog
import android.app.KeyguardManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import de.feuerwehr.einsatzapp.data.AlarmOpenBus
import de.feuerwehr.einsatzapp.data.AppReleaseResponse
import de.feuerwehr.einsatzapp.data.DiveraAlarmSummary
import de.feuerwehr.einsatzapp.data.IncomingAlarmNotice
import de.feuerwehr.einsatzapp.data.CredentialStore
import de.feuerwehr.einsatzapp.data.FeuerwehrApiClient
import de.feuerwehr.einsatzapp.data.ServerConfigStore
import de.feuerwehr.einsatzapp.data.SessionStore
import de.feuerwehr.einsatzapp.update.AppUpdateHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import de.feuerwehr.einsatzapp.fcm.AlarmLaunchHelper
import de.feuerwehr.einsatzapp.fcm.AlarmOpenStore
import de.feuerwehr.einsatzapp.fcm.CurrentIncidentStore
import de.feuerwehr.einsatzapp.fcm.DeviceRegistrar
import de.feuerwehr.einsatzapp.fcm.AlarmNotificationHelper
import de.feuerwehr.einsatzapp.fcm.PushMessagingService
import de.feuerwehr.einsatzapp.R
import de.feuerwehr.einsatzapp.location.LocationPermissionHelper
import de.feuerwehr.einsatzapp.location.LocationTrackingController
import de.feuerwehr.einsatzapp.ui.AlarmDetailScreen
import de.feuerwehr.einsatzapp.ui.AppBottomBar
import de.feuerwehr.einsatzapp.ui.AppDialog
import de.feuerwehr.einsatzapp.ui.AppDialogBodyText
import de.feuerwehr.einsatzapp.ui.AppDialogMutedText
import de.feuerwehr.einsatzapp.ui.HomeScreen
import de.feuerwehr.einsatzapp.ui.theme.FeuerwehrText
import de.feuerwehr.einsatzapp.ui.LoginScreen
import de.feuerwehr.einsatzapp.ui.MainTab
import de.feuerwehr.einsatzapp.ui.MainViewModel
import de.feuerwehr.einsatzapp.ui.SettingsScreen
import de.feuerwehr.einsatzapp.ui.theme.FeuerwehrTheme

class MainActivity : ComponentActivity() {

    private val serverConfigStore by lazy { ServerConfigStore(this) }
    private val sessionStore by lazy { SessionStore(this) }
    private val credentialStore by lazy { CredentialStore(this) }
    private val viewModel: MainViewModel by viewModels {
        MainViewModel.Factory(applicationContext, serverConfigStore, sessionStore, credentialStore)
    }
    private val pendingOpenAlarmId = MutableStateFlow(0L)
    private val currentDetailAlarmId = MutableStateFlow(0L)
    private val pendingNewIncident = MutableStateFlow<IncomingAlarmNotice?>(null)
    private val suppressUpdatePrompt = MutableStateFlow(false)

    private val notificationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { }

    private val locationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            requestBackgroundLocationIfNeeded()
        }
        LocationTrackingController.startIfPossible(this)
    }

    private val backgroundLocationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        LocationTrackingController.startIfPossible(this)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            CurrentIncidentStore.clear(this)
        }
        requestNotificationPermissionIfNeeded()
        requestLocationPermissionIfNeeded()
        prepareAlarmWindow()
        handleAlarmIntent(intent)
        restorePendingAlarm()
        if (isAlarmLaunch(intent) || pendingOpenAlarmId.value > 0L) {
            suppressUpdatePrompt.value = true
        }

        setContent {
            FeuerwehrTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    val serverUrl by viewModel.serverUrl.collectAsState()
                    val session by viewModel.session.collectAsState()
                    val alarms by viewModel.alarms.collectAsState()
                    val alarmsReady by viewModel.alarmsReady.collectAsState()
                    val status by viewModel.statusMessage.collectAsState()
                    val busy by viewModel.isBusy.collectAsState()
                    var detailAlarmId by rememberSaveable { mutableLongStateOf(0L) }
                    var selectedTabIndex by rememberSaveable { mutableIntStateOf(0) }
                    val selectedTab = MainTab.entries[selectedTabIndex.coerceIn(MainTab.entries.indices)]
                    val pendingOpen by pendingOpenAlarmId.collectAsState()
                    val busNotice by AlarmOpenBus.notice.collectAsState()
                    val incomingNotice by pendingNewIncident.collectAsState()
                    val skipUpdatePrompt by suppressUpdatePrompt.collectAsState()
                    var availableUpdate by remember { mutableStateOf<AppReleaseResponse?>(null) }
                    var updateChecked by rememberSaveable { mutableStateOf(false) }
                    var updateBusy by remember { mutableStateOf(false) }
                    var updateError by remember { mutableStateOf<String?>(null) }
                    var knownOpenAlarmIds by remember { mutableStateOf<Set<Long>?>(null) }
                    var confirmedOpenAlarmId by rememberSaveable { mutableLongStateOf(0L) }
                    val updateScope = rememberCoroutineScope()
                    fun leaveClosedIncident(closedAlarmId: Long, remaining: List<DiveraAlarmSummary>) {
                        if (detailAlarmId != closedAlarmId) {
                            return
                        }
                        pendingNewIncident.value = null
                        val next = remaining
                            .filter { it.id != closedAlarmId }
                            .maxByOrNull { alarm ->
                                alarm.dateEpochSeconds.takeIf { it > 0L } ?: alarm.tsCreate
                            }
                        if (next != null) {
                            confirmedOpenAlarmId = 0L
                            detailAlarmId = next.id
                            AlarmOpenStore.save(this@MainActivity, next.id)
                        } else {
                            confirmedOpenAlarmId = 0L
                            detailAlarmId = 0L
                            AlarmOpenStore.clear(this@MainActivity)
                            CurrentIncidentStore.clear(this@MainActivity)
                        }
                    }
                    SideEffect {
                        currentDetailAlarmId.value = detailAlarmId
                        CurrentIncidentStore.save(this@MainActivity, detailAlarmId)
                    }
                    LaunchedEffect(pendingOpen, busNotice, session, detailAlarmId, alarms) {
                        val notice = busNotice
                        val alarmId = listOf(pendingOpen, notice?.alarmId ?: 0L)
                            .firstOrNull { it > 0L && it != 999_001L }
                            ?: return@LaunchedEffect
                        if (session == null) {
                            return@LaunchedEffect
                        }
                        val resolved = resolveIncomingNotice(alarmId, notice, alarms)
                        if (detailAlarmId > 0L && detailAlarmId != alarmId) {
                            pendingNewIncident.value = resolved
                            pendingOpenAlarmId.value = 0L
                            AlarmOpenBus.consume()
                            AlarmOpenStore.save(this@MainActivity, detailAlarmId)
                            suppressUpdatePrompt.value = true
                            availableUpdate = null
                            return@LaunchedEffect
                        }
                        if (pendingOpen > 0L || notice?.openRequested == true) {
                            detailAlarmId = alarmId
                            pendingOpenAlarmId.value = 0L
                            AlarmOpenBus.consume()
                            suppressUpdatePrompt.value = true
                            availableUpdate = null
                        } else {
                            AlarmOpenBus.consume()
                        }
                    }
                    LaunchedEffect(alarms, detailAlarmId) {
                        if (detailAlarmId <= 0L) {
                            knownOpenAlarmIds = null
                            pendingNewIncident.value = null
                            return@LaunchedEffect
                        }
                        val ids = alarms.map { it.id }.toSet()
                        val known = knownOpenAlarmIds
                        if (known == null) {
                            if (alarms.isEmpty()) {
                                return@LaunchedEffect
                            }
                            knownOpenAlarmIds = ids + detailAlarmId
                            return@LaunchedEffect
                        }
                        val newcomers = alarms.filter { it.id !in known && it.id != detailAlarmId }
                        knownOpenAlarmIds = known + ids
                        val newest = newcomers.maxByOrNull { alarm ->
                            alarm.dateEpochSeconds.takeIf { it > 0L } ?: alarm.tsCreate
                        } ?: return@LaunchedEffect
                        pendingNewIncident.value = IncomingAlarmNotice(
                            alarmId = newest.id,
                            title = newest.title,
                            address = newest.address,
                        )
                    }
                    LaunchedEffect(alarms, incomingNotice?.alarmId) {
                        val currentNotice = incomingNotice ?: return@LaunchedEffect
                        if (alarms.isNotEmpty() && alarms.none { it.id == currentNotice.alarmId }) {
                            pendingNewIncident.value = null
                            return@LaunchedEffect
                        }
                        val match = alarms.firstOrNull { it.id == currentNotice.alarmId } ?: return@LaunchedEffect
                        pendingNewIncident.value = currentNotice.copy(
                            title = match.title ?: currentNotice.title,
                            address = match.address ?: currentNotice.address,
                        )
                    }
                    LaunchedEffect(session?.sessionCookie, session?.unitId) {
                        if (session == null) {
                            return@LaunchedEffect
                        }
                        while (true) {
                            viewModel.refreshAlarms(showBusy = false)
                            delay(5000)
                        }
                    }
                    LaunchedEffect(alarms, alarmsReady, detailAlarmId) {
                        if (detailAlarmId <= 0L) {
                            confirmedOpenAlarmId = 0L
                            return@LaunchedEffect
                        }
                        if (!alarmsReady) {
                            return@LaunchedEffect
                        }
                        if (alarms.any { it.id == detailAlarmId }) {
                            confirmedOpenAlarmId = detailAlarmId
                            return@LaunchedEffect
                        }
                        if (confirmedOpenAlarmId == detailAlarmId) {
                            leaveClosedIncident(detailAlarmId, alarms)
                        }
                    }
                    LaunchedEffect(session, skipUpdatePrompt, detailAlarmId) {
                        if (session == null || skipUpdatePrompt || detailAlarmId > 0L || updateChecked) {
                            return@LaunchedEffect
                        }
                        updateChecked = true
                        val release = withContext(Dispatchers.IO) {
                            FeuerwehrApiClient.instance
                                .fetchRelease(serverUrl, session!!.sessionCookie)
                                .getOrNull()
                        }
                        if (release != null && release.available && release.versionCode > BuildConfig.VERSION_CODE) {
                            availableUpdate = release
                        }
                    }

                    when {
                        detailAlarmId > 0L && session != null -> {
                            AlarmDetailScreen(
                                alarmId = detailAlarmId,
                                session = session!!,
                                openAlarms = alarms,
                                onSelectAlarm = { detailAlarmId = it },
                                onIncidentUnavailable = {
                                    val closedAlarmId = detailAlarmId
                                    updateScope.launch {
                                        val remaining = viewModel.refreshAlarmsNow()
                                        leaveClosedIncident(closedAlarmId, remaining)
                                    }
                                },
                                onBack = {
                                    detailAlarmId = 0L
                                    pendingNewIncident.value = null
                                    AlarmOpenStore.clear(this@MainActivity)
                                    CurrentIncidentStore.clear(this@MainActivity)
                                },
                            )
                        }
                        session == null -> {
                            LoginScreen(
                                initialServerUrl = serverUrl,
                                isBusy = busy,
                                statusMessage = status,
                                onTestConnection = viewModel::testServerConnection,
                                onLogin = viewModel::login,
                                onClearStatus = viewModel::clearStatus,
                            )
                        }
                        else -> {
                            Scaffold(
                                bottomBar = {
                                    AppBottomBar(
                                        selectedTab = selectedTab,
                                        onTabSelected = { selectedTabIndex = it.ordinal },
                                    )
                                },
                            ) { padding ->
                                when (selectedTab) {
                                    MainTab.ALARMS -> HomeScreen(
                                        session = session!!,
                                        alarms = alarms,
                                        statusMessage = status,
                                        isBusy = busy,
                                        onRefresh = viewModel::refreshAlarms,
                                        onOpenAlarm = { detailAlarmId = it },
                                        modifier = Modifier.padding(padding),
                                    )
                                    MainTab.SETTINGS -> SettingsScreen(
                                        session = session!!,
                                        serverUrl = serverUrl,
                                        onSaveServerUrl = viewModel::updateServerUrl,
                                        onLogout = viewModel::logout,
                                        modifier = Modifier.padding(padding),
                                    )
                                }
                            }
                        }
                    }

                    val notice = incomingNotice
                    if (notice != null && detailAlarmId > 0L && session != null) {
                        AppDialog(
                            title = "Neuer Einsatz",
                            onDismissRequest = { pendingNewIncident.value = null },
                            confirmLabel = "Zum neuen Einsatz",
                            onConfirm = {
                                detailAlarmId = notice.alarmId
                                pendingNewIncident.value = null
                                AlarmOpenStore.save(this@MainActivity, notice.alarmId)
                            },
                            dismissLabel = "Schließen",
                            onDismiss = { pendingNewIncident.value = null },
                        ) {
                            AppDialogBodyText("Ein neuer Einsatz ist eingegangen.")
                            Text(
                                notice.title?.ifBlank { null } ?: "Einsatz",
                                color = FeuerwehrText,
                                fontWeight = FontWeight.Bold,
                                fontSize = 22.sp,
                            )
                            val address = notice.address?.ifBlank { null }
                            if (address != null) {
                                AppDialogMutedText(address)
                            }
                        }
                    }

                    val update = availableUpdate
                    if (update != null && !skipUpdatePrompt && detailAlarmId <= 0L && session != null) {
                        AppDialog(
                            title = "Update verfügbar",
                            onDismissRequest = {
                                if (!updateBusy) {
                                    availableUpdate = null
                                }
                            },
                            confirmLabel = if (updateBusy) "Wird geladen…" else "Update",
                            confirmEnabled = !updateBusy,
                            dismissEnabled = !updateBusy,
                            dismissOnBackPress = !updateBusy,
                            onConfirm = {
                                val current = session ?: return@AppDialog
                                updateBusy = true
                                updateError = null
                                updateScope.launch {
                                    runCatching {
                                        if (!AppUpdateHelper.canInstallPackages(this@MainActivity)) {
                                            AppUpdateHelper.openInstallPermissionSettings(this@MainActivity)
                                            throw IllegalStateException(
                                                "Bitte Installation aus unbekannten Quellen erlauben und danach erneut auf Update tippen.",
                                            )
                                        }
                                        val apk = withContext(Dispatchers.IO) {
                                            AppUpdateHelper.download(
                                                this@MainActivity,
                                                serverUrl,
                                                current.sessionCookie,
                                            )
                                        }
                                        AppUpdateHelper.install(this@MainActivity, apk)
                                        availableUpdate = null
                                    }.onFailure { error ->
                                        updateError = error.message ?: "Update fehlgeschlagen"
                                    }
                                    updateBusy = false
                                }
                            },
                            dismissLabel = "Später",
                            onDismiss = { availableUpdate = null },
                        ) {
                            AppDialogBodyText(
                                "Auf dem Server liegt Version ${update.versionName ?: update.versionCode}. " +
                                    "Installiert ist Version ${BuildConfig.VERSION_NAME}.",
                            )
                            if (updateError != null) {
                                AppDialogMutedText(updateError ?: "")
                            }
                        }
                    }
                }
            }
        }

        lifecycleScope.launch {
            viewModel.restoreSession()
        }
        requestAlarmLaunchPermissionsIfNeeded()
    }

    override fun onResume() {
        super.onResume()
        AlarmNotificationHelper.dismissAlarmNotification(this)
        LocationTrackingController.startIfPossible(this)
        restorePendingAlarm()
        lifecycleScope.launch {
            viewModel.restoreSession()
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleAlarmIntent(intent)
    }

    private fun isAlarmLaunch(intent: android.content.Intent?): Boolean {
        if (intent?.action == "de.feuerwehr.einsatzapp.OPEN_ALARM") return true
        val alarmId = intent?.getLongExtra(PushMessagingService.EXTRA_ALARM_ID, 0L) ?: 0L
        return alarmId > 0L && alarmId != 999_001L
    }

    private fun handleAlarmIntent(intent: android.content.Intent?) {
        val alarmId = intent?.getLongExtra(PushMessagingService.EXTRA_ALARM_ID, 0L) ?: 0L
        if (alarmId > 0L && alarmId != 999_001L) {
            suppressUpdatePrompt.value = true
            prepareAlarmWindow()
            val current = viewedIncidentId()
            if (current > 0L && current != alarmId) {
                pendingNewIncident.value = IncomingAlarmNotice(
                    alarmId = alarmId,
                    title = intent?.getStringExtra(PushMessagingService.EXTRA_ALARM_TITLE),
                    address = intent?.getStringExtra(PushMessagingService.EXTRA_ALARM_ADDRESS),
                    openRequested = true,
                )
                AlarmOpenStore.save(this, current)
            } else {
                AlarmOpenStore.save(this, alarmId)
                pendingOpenAlarmId.value = alarmId
            }
            lifecycleScope.launch {
                viewModel.refreshAlarms()
            }
        }
    }

    private fun restorePendingAlarm() {
        val stored = AlarmOpenStore.peek(this)
        if (stored > 0L && stored != 999_001L) {
            val current = viewedIncidentId()
            if (current > 0L && current != stored) {
                AlarmOpenStore.save(this, current)
                return
            }
            pendingOpenAlarmId.value = stored
            suppressUpdatePrompt.value = true
        }
    }

    private fun viewedIncidentId(): Long {
        val live = currentDetailAlarmId.value
        if (live > 0L) return live
        return CurrentIncidentStore.peek(this)
    }

    private fun resolveIncomingNotice(
        alarmId: Long,
        notice: IncomingAlarmNotice?,
        alarms: List<DiveraAlarmSummary>,
    ): IncomingAlarmNotice {
        val match = alarms.firstOrNull { it.id == alarmId }
        return IncomingAlarmNotice(
            alarmId = alarmId,
            title = match?.title ?: notice?.title,
            address = match?.address ?: notice?.address,
            openRequested = notice?.openRequested == true,
        )
    }

    private fun prepareAlarmWindow() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD,
            )
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(KeyguardManager::class.java)?.requestDismissKeyguard(this, null)
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (!DeviceRegistrar.hasNotificationPermission(this)) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun requestLocationPermissionIfNeeded() {
        if (!LocationPermissionHelper.hasFineLocation(this)) {
            locationPermission.launch(Manifest.permission.ACCESS_FINE_LOCATION)
            return
        }
        requestBackgroundLocationIfNeeded()
        LocationTrackingController.startIfPossible(this)
    }

    private fun requestAlarmLaunchPermissionsIfNeeded() {
        if (AlarmLaunchHelper.canDrawOverlays(this) && AlarmLaunchHelper.canUseFullScreenIntent(this)) {
            return
        }
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.alarm_launch_title))
            .setMessage(getString(R.string.alarm_launch_message))
            .setPositiveButton(getString(R.string.alarm_launch_continue)) { _, _ ->
                if (!AlarmLaunchHelper.canUseFullScreenIntent(this)) {
                    AlarmLaunchHelper.openFullScreenIntentSettings(this)
                } else {
                    AlarmLaunchHelper.openOverlaySettings(this)
                }
            }
            .setNegativeButton(getString(R.string.location_background_later), null)
            .show()
    }

    private fun requestBackgroundLocationIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        if (LocationPermissionHelper.hasBackgroundLocation(this)) return
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.location_background_title))
            .setMessage(getString(R.string.location_background_message))
            .setPositiveButton(getString(R.string.location_background_continue)) { _, _ ->
                backgroundLocationPermission.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            }
            .setNegativeButton(getString(R.string.location_background_later), null)
            .show()
    }
}
