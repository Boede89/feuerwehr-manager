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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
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
import androidx.lifecycle.lifecycleScope
import de.feuerwehr.einsatzapp.data.AlarmOpenBus
import de.feuerwehr.einsatzapp.data.AppReleaseResponse
import de.feuerwehr.einsatzapp.data.CredentialStore
import de.feuerwehr.einsatzapp.data.FeuerwehrApiClient
import de.feuerwehr.einsatzapp.data.ServerConfigStore
import de.feuerwehr.einsatzapp.data.SessionStore
import de.feuerwehr.einsatzapp.update.AppUpdateHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import de.feuerwehr.einsatzapp.fcm.AlarmLaunchHelper
import de.feuerwehr.einsatzapp.fcm.AlarmOpenStore
import de.feuerwehr.einsatzapp.fcm.DeviceRegistrar
import de.feuerwehr.einsatzapp.fcm.AlarmNotificationHelper
import de.feuerwehr.einsatzapp.fcm.PushMessagingService
import de.feuerwehr.einsatzapp.R
import de.feuerwehr.einsatzapp.location.LocationPermissionHelper
import de.feuerwehr.einsatzapp.location.LocationTrackingController
import de.feuerwehr.einsatzapp.ui.AlarmDetailScreen
import de.feuerwehr.einsatzapp.ui.AppBottomBar
import de.feuerwehr.einsatzapp.ui.HomeScreen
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
                    val status by viewModel.statusMessage.collectAsState()
                    val busy by viewModel.isBusy.collectAsState()
                    var detailAlarmId by rememberSaveable { mutableLongStateOf(0L) }
                    var selectedTabIndex by rememberSaveable { mutableIntStateOf(0) }
                    val selectedTab = MainTab.entries[selectedTabIndex.coerceIn(MainTab.entries.indices)]
                    val pendingOpen by pendingOpenAlarmId.collectAsState()
                    val busOpen by AlarmOpenBus.alarmId.collectAsState()
                    val skipUpdatePrompt by suppressUpdatePrompt.collectAsState()
                    var availableUpdate by remember { mutableStateOf<AppReleaseResponse?>(null) }
                    var updateChecked by rememberSaveable { mutableStateOf(false) }
                    var updateBusy by remember { mutableStateOf(false) }
                    var updateError by remember { mutableStateOf<String?>(null) }
                    val updateScope = rememberCoroutineScope()
                    LaunchedEffect(pendingOpen, busOpen, session) {
                        val alarmId = listOf(pendingOpen, busOpen).firstOrNull { it > 0L && it != 999_001L }
                            ?: return@LaunchedEffect
                        if (session != null) {
                            detailAlarmId = alarmId
                            pendingOpenAlarmId.value = 0L
                            AlarmOpenBus.consume()
                            suppressUpdatePrompt.value = true
                            availableUpdate = null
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
                                onBack = {
                                    detailAlarmId = 0L
                                    AlarmOpenStore.clear(this@MainActivity)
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

                    val update = availableUpdate
                    if (update != null && !skipUpdatePrompt && detailAlarmId <= 0L && session != null) {
                        AlertDialog(
                            onDismissRequest = {
                                if (!updateBusy) {
                                    availableUpdate = null
                                }
                            },
                            title = { Text("Update verfügbar") },
                            text = {
                                Text(
                                    buildString {
                                        append("Auf dem Server liegt Version ")
                                        append(update.versionName ?: update.versionCode)
                                        append(". Installiert ist Version ")
                                        append(BuildConfig.VERSION_NAME)
                                        append(".")
                                        if (updateError != null) {
                                            append("\n\n")
                                            append(updateError)
                                        }
                                    },
                                )
                            },
                            confirmButton = {
                                TextButton(
                                    enabled = !updateBusy,
                                    onClick = {
                                        val current = session ?: return@TextButton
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
                                ) {
                                    Text(if (updateBusy) "Wird geladen…" else "Update")
                                }
                            },
                            dismissButton = {
                                TextButton(
                                    enabled = !updateBusy,
                                    onClick = { availableUpdate = null },
                                ) {
                                    Text("Später")
                                }
                            },
                        )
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
            AlarmOpenStore.save(this, alarmId)
            pendingOpenAlarmId.value = alarmId
            prepareAlarmWindow()
            lifecycleScope.launch {
                viewModel.refreshAlarms()
            }
        }
    }

    private fun restorePendingAlarm() {
        val stored = AlarmOpenStore.peek(this)
        if (stored > 0L && stored != 999_001L) {
            pendingOpenAlarmId.value = stored
            suppressUpdatePrompt.value = true
        }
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
