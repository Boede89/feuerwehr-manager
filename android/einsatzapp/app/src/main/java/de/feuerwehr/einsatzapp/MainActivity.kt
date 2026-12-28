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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import de.feuerwehr.einsatzapp.data.AlarmOpenBus
import de.feuerwehr.einsatzapp.data.CredentialStore
import de.feuerwehr.einsatzapp.data.ServerConfigStore
import de.feuerwehr.einsatzapp.data.SessionStore
import kotlinx.coroutines.flow.MutableStateFlow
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
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val serverConfigStore by lazy { ServerConfigStore(this) }
    private val sessionStore by lazy { SessionStore(this) }
    private val credentialStore by lazy { CredentialStore(this) }
    private val viewModel: MainViewModel by viewModels {
        MainViewModel.Factory(applicationContext, serverConfigStore, sessionStore, credentialStore)
    }
    private val pendingOpenAlarmId = MutableStateFlow(0L)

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
                    LaunchedEffect(pendingOpen, busOpen, session) {
                        val alarmId = listOf(pendingOpen, busOpen).firstOrNull { it > 0L && it != 999_001L }
                            ?: return@LaunchedEffect
                        if (session != null) {
                            detailAlarmId = alarmId
                            pendingOpenAlarmId.value = 0L
                            AlarmOpenBus.consume()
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
                }
            }
        }

        lifecycleScope.launch {
            viewModel.restoreSession()
        }
        handleAlarmIntent(intent)
        restorePendingAlarm()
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

    private fun handleAlarmIntent(intent: android.content.Intent?) {
        val alarmId = intent?.getLongExtra(PushMessagingService.EXTRA_ALARM_ID, 0L) ?: 0L
        if (alarmId > 0L && alarmId != 999_001L) {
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
