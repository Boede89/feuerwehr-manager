package de.feuerwehr.einsatzapp.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VolumeDown
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import de.feuerwehr.einsatzapp.R
import de.feuerwehr.einsatzapp.data.PushPreferencesStore
import de.feuerwehr.einsatzapp.BuildConfig
import de.feuerwehr.einsatzapp.data.SessionStore
import de.feuerwehr.einsatzapp.fcm.AlarmLaunchHelper
import de.feuerwehr.einsatzapp.fcm.AlarmNotificationHelper
import de.feuerwehr.einsatzapp.location.LocationPermissionHelper
import de.feuerwehr.einsatzapp.settings.AlarmToneCatalog
import de.feuerwehr.einsatzapp.settings.NotificationChannelHelper
import de.feuerwehr.einsatzapp.settings.SystemSettingsHelper
import de.feuerwehr.einsatzapp.ui.theme.FeuerwehrRot
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

private enum class SettingsTab(val label: String) {
    GENERAL("Allgemein"),
    PUSH("Push"),
    DEVICE("Gerät"),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    session: SessionStore.UserSession,
    serverUrl: String,
    onSaveServerUrl: (String) -> Unit,
    onLogout: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    val tabs = SettingsTab.entries

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text("Einstellungen", fontWeight = FontWeight.SemiBold) },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = FeuerwehrRot,
                    titleContentColor = MaterialTheme.colorScheme.onPrimary,
                ),
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            TabRow(
                selectedTabIndex = selectedTab,
                containerColor = MaterialTheme.colorScheme.surface,
                contentColor = FeuerwehrRot,
                indicator = { tabPositions ->
                    if (selectedTab < tabPositions.size) {
                        TabRowDefaults.SecondaryIndicator(
                            modifier = Modifier.tabIndicatorOffset(tabPositions[selectedTab]),
                            color = FeuerwehrRot,
                        )
                    }
                },
            ) {
                tabs.forEachIndexed { index, tab ->
                    Tab(
                        selected = selectedTab == index,
                        onClick = { selectedTab = index },
                        text = { Text(tab.label) },
                    )
                }
            }

            when (tabs[selectedTab]) {
                SettingsTab.GENERAL -> GeneralSettingsTab(
                    session = session,
                    serverUrl = serverUrl,
                    onSaveServerUrl = onSaveServerUrl,
                    onLogout = onLogout,
                )
                SettingsTab.PUSH -> PushSettingsTab()
                SettingsTab.DEVICE -> DeviceSettingsTab()
            }
        }
    }
}

@Composable
private fun GeneralSettingsTab(
    session: SessionStore.UserSession,
    serverUrl: String,
    onSaveServerUrl: (String) -> Unit,
    onLogout: () -> Unit,
) {
    var editingServer by rememberSaveable { mutableStateOf(false) }
    var serverDraft by rememberSaveable(serverUrl) { mutableStateOf(serverUrl) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SettingsSectionHeader(
            icon = { Icon(Icons.Default.Settings, contentDescription = null, tint = FeuerwehrRot) },
            title = "Konto & Server",
        )

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(session.displayName, style = MaterialTheme.typography.titleMedium)
                Text(
                    "Version ${BuildConfig.VERSION_NAME}",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    "Benutzer-ID: ${session.userId} · Einheit: ${session.unitId}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Server-Adresse", style = MaterialTheme.typography.titleMedium)
                if (editingServer) {
                    OutlinedTextField(
                        value = serverDraft,
                        onValueChange = { serverDraft = it },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Server-URL") },
                        singleLine = true,
                    )
                    Button(onClick = {
                        onSaveServerUrl(serverDraft)
                        editingServer = false
                    }) {
                        Text("Speichern")
                    }
                } else {
                    Text(serverUrl, style = MaterialTheme.typography.bodyMedium)
                    OutlinedButton(onClick = { editingServer = true }) {
                        Text("Adresse ändern")
                    }
                }
            }
        }

        OutlinedButton(onClick = onLogout, modifier = Modifier.fillMaxWidth()) {
            Text("Abmelden")
        }
    }
}

@Composable
private fun PushSettingsTab() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pushStore = remember { PushPreferencesStore(context) }
    val prefs by pushStore.preferences.collectAsState(
        initial = PushPreferencesStore.PushPreferences(
            alarmPushEnabled = true,
            rueckmeldungPushEnabled = true,
            autoOpenOnAlarm = true,
            overrideAndroidTones = true,
            alarmToneUri = PushPreferencesStore.defaultAlarmToneUri(),
            alarmRepeatCount = PushPreferencesStore.DEFAULT_REPEAT_COUNT,
            alarmInSilentMode = true,
            alarmVolumePercent = PushPreferencesStore.DEFAULT_ALARM_VOLUME_PERCENT,
        ),
    )
    val toneCatalog = remember { AlarmToneCatalog.load(context) }
    val repeatOptions = listOf(0, 1, 3, 5, 10)
    var volumeDraft by remember(prefs.alarmVolumePercent) {
        mutableFloatStateOf(prefs.alarmVolumePercent.toFloat())
    }

    DisposableEffect(Unit) {
        onDispose { AlarmNotificationHelper.stopPreviewSound() }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SettingsSectionHeader(
            icon = { Icon(Icons.Default.Notifications, contentDescription = null, tint = FeuerwehrRot) },
            title = "Push & Alarmton",
        )

        Text(
            "Wie bei DIVERA 24/7 können Sie den Alarmton in der App wählen und Android-Systemtöne überschreiben.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        PushToggleCard(
            title = "Alarmierung",
            description = "Bei einem neuen Einsatz Alarmton und Push-Meldung. Aus: kein Alarmton. Das Öffnen der App wird getrennt eingestellt.",
            checked = prefs.alarmPushEnabled,
            onCheckedChange = { enabled ->
                scope.launch { pushStore.setAlarmPushEnabled(enabled) }
            },
        )

        PushToggleCard(
            title = "Rückmeldung",
            description = "Push, wenn ein anderes Tablet eine Rückmeldung einträgt.",
            checked = prefs.rueckmeldungPushEnabled,
            onCheckedChange = { enabled ->
                scope.launch { pushStore.setRueckmeldungPushEnabled(enabled) }
            },
        )

        PushToggleCard(
            title = "App bei Alarm automatisch öffnen",
            description = "Wechselt bei einem Alarm direkt in den Einsatzbildschirm, auch wenn der Alarmton aus ist. Ist bereits ein Einsatz geöffnet, bleibt dieser sichtbar und es erscheint ein Hinweis. Aus: die App bleibt, wo sie ist.",
            checked = prefs.autoOpenOnAlarm,
            onCheckedChange = { enabled ->
                scope.launch { pushStore.setAutoOpenOnAlarm(enabled) }
            },
        )

        Card(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        scope.launch {
                            val newValue = !prefs.overrideAndroidTones
                            pushStore.setOverrideAndroidTones(newValue)
                            NotificationChannelHelper.syncChannels(context, pushStore.current())
                        }
                    }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(
                    checked = prefs.overrideAndroidTones,
                    onCheckedChange = { enabled ->
                        scope.launch {
                            pushStore.setOverrideAndroidTones(enabled)
                            NotificationChannelHelper.syncChannels(context, pushStore.current())
                        }
                    },
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text("Android-Toneinstellungen überschreiben", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "Eigener Alarmton aus der Liste unten — unabhängig vom System-Kanal.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (prefs.overrideAndroidTones) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(vertical = 8.dp)) {
                    Text(
                        "Alarmton wählen",
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    if (toneCatalog.bundled.isNotEmpty()) {
                        Text(
                            stringResource(R.string.alarm_tones_bundled_header),
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        toneCatalog.bundled.forEach { tone ->
                            AlarmToneOptionRow(
                                tone = tone,
                                selected = prefs.alarmToneUri == tone.id,
                                onSelect = {
                                    scope.launch {
                                        pushStore.setAlarmToneUri(tone.id)
                                        NotificationChannelHelper.syncChannels(context, pushStore.current())
                                        AlarmNotificationHelper.playPreviewSound(
                                            context,
                                            tone.uri,
                                            prefs.alarmVolumePercent,
                                        )
                                    }
                                },
                            )
                        }
                        Text(
                            stringResource(R.string.alarm_tones_system_header),
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    toneCatalog.system.forEach { tone ->
                        AlarmToneOptionRow(
                            tone = tone,
                            selected = prefs.alarmToneUri == tone.id,
                            onSelect = {
                                scope.launch {
                                    pushStore.setAlarmToneUri(tone.id)
                                    NotificationChannelHelper.syncChannels(context, pushStore.current())
                                    AlarmNotificationHelper.playPreviewSound(
                                        context,
                                        tone.uri,
                                        prefs.alarmVolumePercent,
                                    )
                                }
                            },
                        )
                    }
                }
            }

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Lautstärke", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "${volumeDraft.roundToInt()} %",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = FeuerwehrRot,
                        )
                    }
                    Text(
                        "Gilt für Alarmton und Probe-Alarm, wenn Android-Töne überschrieben werden.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            Icons.Default.VolumeDown,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Slider(
                            value = volumeDraft,
                            onValueChange = { volumeDraft = it },
                            onValueChangeFinished = {
                                scope.launch {
                                    val percent = volumeDraft.roundToInt()
                                    pushStore.setAlarmVolumePercent(percent)
                                }
                            },
                            valueRange = 0f..100f,
                            modifier = Modifier.weight(1f),
                        )
                        Icon(
                            Icons.Default.VolumeUp,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            AlarmNotificationHelper.playPreviewSound(
                                context,
                                prefs.alarmToneUriParsed(),
                                volumeDraft.roundToInt(),
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("Lautstärke testen")
                    }
                }
            }

            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text("Wiederholungen", style = MaterialTheme.typography.titleMedium)
                    Text(
                        repeatSelectionSummary(prefs.alarmRepeatCount),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = FeuerwehrRot,
                    )
                    Text(
                        "Alarm erneut alle 20 Sekunden (wie DIVERA)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        repeatOptions.forEachIndexed { index, count ->
                            SegmentedButton(
                                shape = SegmentedButtonDefaults.itemShape(
                                    index = index,
                                    count = repeatOptions.size,
                                ),
                                onClick = {
                                    scope.launch { pushStore.setAlarmRepeatCount(count) }
                                },
                                selected = prefs.alarmRepeatCount == count,
                                colors = SegmentedButtonDefaults.colors(
                                    activeContainerColor = FeuerwehrRot,
                                    activeContentColor = MaterialTheme.colorScheme.onPrimary,
                                ),
                                label = {
                                    Text(
                                        if (count == 0) "Aus" else count.toString(),
                                        fontWeight = if (prefs.alarmRepeatCount == count) {
                                            FontWeight.Bold
                                        } else {
                                            FontWeight.Normal
                                        },
                                    )
                                },
                            )
                        }
                    }
                }
            }

            Card(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            scope.launch {
                                pushStore.setAlarmInSilentMode(!prefs.alarmInSilentMode)
                                NotificationChannelHelper.syncChannels(context, pushStore.current())
                            }
                        }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(
                        checked = prefs.alarmInSilentMode,
                        onCheckedChange = { enabled ->
                            scope.launch {
                                pushStore.setAlarmInSilentMode(enabled)
                                NotificationChannelHelper.syncChannels(context, pushStore.current())
                            }
                        },
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Alarm auch im Lautlosmodus", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Benachrichtigung kann „Nicht stören“ umgehen (wenn erlaubt).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        Button(
            onClick = { AlarmNotificationHelper.showTestAlarm(context) },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Probe-Alarm")
        }

        OutlinedButton(
            onClick = { SystemSettingsHelper.openNotificationSettings(context) },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Android-Benachrichtigungseinstellungen")
        }
    }
}

private fun repeatSelectionSummary(count: Int): String = when (count) {
    0 -> "Aktuell: keine Wiederholung"
    1 -> "Aktuell: 1 Wiederholung"
    else -> "Aktuell: $count Wiederholungen"
}

@Composable
private fun DeviceSettingsTab() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var refreshKey by remember { mutableIntStateOf(0) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshKey++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val notificationsOk = remember(refreshKey) { SystemSettingsHelper.hasNotificationPermission(context) }
    val batteryOk = remember(refreshKey) { SystemSettingsHelper.isBatteryOptimizationDisabled(context) }
    val locationOk = remember(refreshKey) { LocationPermissionHelper.hasBackgroundLocation(context) }
    val overlayOk = remember(refreshKey) { AlarmLaunchHelper.canDrawOverlays(context) }
    val fullScreenOk = remember(refreshKey) { AlarmLaunchHelper.canUseFullScreenIntent(context) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SettingsSectionHeader(
            icon = { Icon(Icons.Default.PhoneAndroid, contentDescription = null, tint = FeuerwehrRot) },
            title = "Gerät optimieren",
        )

        Text(
            "Damit Einsatz-Push zuverlässig ankommt, sollten diese Punkte erledigt sein.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        DeviceSettingsItem(
            title = "Benachrichtigungen",
            description = "Push-Meldungen erlauben. Kanal „Einsätze“ aktiv und „Auf Sperrbildschirm“ auf „Inhalt anzeigen“ stellen.",
            statusOk = notificationsOk,
            onClick = { SystemSettingsHelper.openNotificationSettings(context) },
        )

        DeviceSettingsItem(
            title = "Akku-Optimierung",
            description = "App von der Akku-Optimierung ausnehmen.",
            statusOk = batteryOk,
            onClick = { SystemSettingsHelper.openBatteryOptimizationSettings(context) },
        )

        DeviceSettingsItem(
            title = "Vollbild-Alarm",
            description = "Erlaubt, die Einsatzansicht bei einem Alarm direkt zu öffnen.",
            statusOk = fullScreenOk,
            onClick = { AlarmLaunchHelper.openFullScreenIntentSettings(context) },
        )

        DeviceSettingsItem(
            title = "Über anderen Apps anzeigen",
            description = "Nötig, damit sich die App auch öffnet, wenn sie komplett geschlossen ist.",
            statusOk = overlayOk,
            onClick = { AlarmLaunchHelper.openOverlaySettings(context) },
        )

        DeviceSettingsItem(
            title = "Standort immer zulassen",
            description = "Für den Fahrzeugstandort Standort auf „Immer zulassen“ stellen. Android zeigt zuerst nur „Bei Nutzung der App“.",
            statusOk = locationOk,
            onClick = { SystemSettingsHelper.openLocationPermissionSettings(context) },
        )

        DeviceSettingsItem(
            title = "App-Info & Berechtigungen",
            description = "Alle Berechtigungen der Einsatz-App prüfen.",
            statusOk = notificationsOk && batteryOk && locationOk && overlayOk && fullScreenOk,
            onClick = { SystemSettingsHelper.openAppDetails(context) },
        )

        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Hersteller-Hinweise", style = MaterialTheme.typography.titleMedium)
                Text("• Autostart für diese App erlauben", style = MaterialTheme.typography.bodyMedium)
                Text("• App im Hintergrund nicht einschränken", style = MaterialTheme.typography.bodyMedium)
                Text("• Energiesparmodus für die App deaktivieren", style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun SettingsSectionHeader(
    icon: @Composable () -> Unit,
    title: String,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        icon()
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
}

@Composable
private fun DeviceSettingsItem(
    title: String,
    description: String,
    statusOk: Boolean,
    onClick: () -> Unit,
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = if (statusOk) "OK" else "Prüfen",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (statusOk) FeuerwehrRot else MaterialTheme.colorScheme.error,
                    )
                }
                Text(
                    description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun PushToggleCard(
    title: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onCheckedChange(!checked) }
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(
                checked = checked,
                onCheckedChange = onCheckedChange,
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(
                    description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun AlarmToneOptionRow(
    tone: AlarmToneCatalog.AlarmTone,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onSelect)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = onSelect)
        Text(tone.title, style = MaterialTheme.typography.bodyLarge)
    }
}
