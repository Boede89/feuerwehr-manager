package de.feuerwehr.manager.einsatzapp;

import de.feuerwehr.manager.divera.DiveraAlarmDetailsMapper.DiveraAlarmDetails;
import de.feuerwehr.manager.security.AppUserDetails;
import de.feuerwehr.manager.security.UserPermissionService;
import de.feuerwehr.manager.settings.AppModule;
import de.feuerwehr.manager.settings.ModuleSettingsService;
import de.feuerwehr.manager.unit.UnitRepository;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Slf4j
public class EinsatzAppPushService {

    private static final long TEST_ALARM_ID = 999_001L;

    private final ModuleSettingsService moduleSettingsService;
    private final EinsatzAppSettingsService einsatzAppSettingsService;
    private final EinsatzappDeviceTokenRepository deviceTokenRepository;
    private final EinsatzappPushLogRepository pushLogRepository;
    private final FcmPushClient fcmPushClient;
    private final UserPermissionService userPermissionService;
    private final UnitRepository unitRepository;

    @Transactional
    public void dispatchManualAlarm(long unitId, DiveraAlarmDetails details) {
        tryDispatch(unitId, details, true, true);
    }

    @Transactional
    public void tryDispatchManualAlarm(long unitId, DiveraAlarmDetails details) {
        tryDispatch(unitId, details, false, true);
    }

    @Transactional(readOnly = true)
    public String describeLastPush(long unitId, long alarmId) {
        return pushLogRepository
                .findTopByUnitIdAndDiveraAlarmIdOrderByCreatedAtDesc(unitId, alarmId)
                .map(entry -> {
                    if (entry.getTokensSent() > 0) {
                        return "Push gesendet an " + entry.getTokensSent() + " Gerät(e).";
                    }
                    if (entry.getErrorMessage() != null && !entry.getErrorMessage().isBlank()) {
                        return "Push: " + entry.getErrorMessage();
                    }
                    return "Push protokolliert.";
                })
                .orElse("Push: Kein Protokolleintrag.");
    }

    @Transactional
    public void tryDispatchFromWebhook(long unitId, DiveraAlarmDetails details) {
        tryDispatch(unitId, details, false, false);
    }

    @Transactional
    public void sendTestPush(long unitId) {
        tryDispatch(unitId, testPushDetails(), true, false);
    }

    @Transactional
    public void dispatchVehicleTestAlarm(long unitId, DiveraAlarmDetails details, java.util.Set<Long> vehicleIds) {
        tryDispatch(unitId, details, true, true, vehicleIds);
    }

    @Transactional
    public void dispatchIncidentSync(long unitId, long alarmId) {
        if (alarmId <= 0 || !moduleSettingsService.isEnabled(AppModule.EINSATZAPP, unitId) || !fcmPushClient.isAvailable()) {
            return;
        }
        List<String> tokens = resolveTargetTokens(unitId, null, null);
        if (tokens.isEmpty()) {
            return;
        }
        FcmPushClient.FcmSendResult result =
                fcmPushClient.sendAlarmNotification(tokens, "Einsatz aktualisiert", "Einsatzdaten wurden geändert", alarmId, "incident_sync");
        if (!result.invalidTokens().isEmpty()) {
            deviceTokenRepository.deleteByFcmTokenIn(result.invalidTokens());
        }
    }

    @Transactional
    public void dispatchRueckmeldung(long unitId, long alarmId, Long senderUserId, String vehicleLabel, String text) {
        if (alarmId <= 0 || text == null || text.isBlank()) {
            return;
        }
        if (!moduleSettingsService.isEnabled(AppModule.EINSATZAPP, unitId) || !einsatzAppSettingsService.isPushEnabled(unitId)) {
            return;
        }
        if (!fcmPushClient.isAvailable()) {
            return;
        }
        List<String> tokens = resolveTargetTokens(unitId, null, senderUserId);
        if (tokens.isEmpty()) {
            return;
        }
        String title = "Neue Rückmeldung";
        String body = rueckmeldungBody(vehicleLabel, text);
        FcmPushClient.FcmSendResult result = fcmPushClient.sendRueckmeldungNotification(tokens, title, body, alarmId);
        if (!result.invalidTokens().isEmpty()) {
            deviceTokenRepository.deleteByFcmTokenIn(result.invalidTokens());
        }
        log.info(
                "[Einsatz-App] Rückmeldungs-Push unit={} alarm={} targets={} sent={} failed={}",
                unitId,
                alarmId,
                tokens.size(),
                result.successCount(),
                result.failureCount());
    }

    private void tryDispatch(long unitId, DiveraAlarmDetails details, boolean force, boolean manualAlarm) {
        tryDispatch(unitId, details, force, manualAlarm, null);
    }

    private void tryDispatch(
            long unitId,
            DiveraAlarmDetails details,
            boolean force,
            boolean manualAlarm,
            java.util.Set<Long> vehicleIds) {
        if (details == null || details.alarmId() <= 0) {
            recordSkipped(unitId, null, null, "Übersprungen: Ungültige Alarm-ID");
            return;
        }
        if (!force && alreadyHandled(unitId, details.alarmId())) {
            log.debug("[Einsatz-App] Push bereits behandelt unit={} alarm={}", unitId, details.alarmId());
            return;
        }
        if (details.closed()) {
            recordSkipped(unitId, details.alarmId(), details.title(), "Übersprungen: Einsatz geschlossen");
            return;
        }
        if (!moduleSettingsService.isEnabled(AppModule.EINSATZAPP, unitId)) {
            recordSkipped(unitId, details.alarmId(), details.title(), "Übersprungen: Modul Einsatz-App nicht aktiv");
            return;
        }
        if (!einsatzAppSettingsService.isPushEnabled(unitId)) {
            recordSkipped(
                    unitId, details.alarmId(), details.title(), "Übersprungen: Push für diese Einheit deaktiviert");
            return;
        }
        if (!fcmPushClient.isAvailable()) {
            recordSkipped(
                    unitId,
                    details.alarmId(),
                    details.title(),
                    "Übersprungen: FCM nicht konfiguriert (Dienstkonto-JSON fehlt)");
            return;
        }
        List<String> tokens = resolveTargetTokens(unitId, vehicleIds);
        if (tokens.isEmpty()) {
            logPush(unitId, details.alarmId(), details.title(), 0, 0, "Keine registrierten Geräte");
            return;
        }
        String title = details.title() != null && !details.title().isBlank() ? details.title().trim() : "Einsatz";
        String body = buildBody(details, manualAlarm);
        FcmPushClient.FcmSendResult result = manualAlarm
                ? fcmPushClient.sendManualAlarmNotification(tokens, title, body, details.alarmId())
                : fcmPushClient.sendAlarmNotification(tokens, title, body, details.alarmId());
        if (!result.invalidTokens().isEmpty()) {
            deviceTokenRepository.deleteByFcmTokenIn(result.invalidTokens());
        }
        String error = result.successCount() == 0 && result.failureCount() > 0 ? "FCM-Versand fehlgeschlagen" : null;
        logPush(unitId, details.alarmId(), details.title(), tokens.size(), result.successCount(), error);
        log.info(
                "[Einsatz-App] Push unit={} alarm={} targets={} sent={} failed={}",
                unitId,
                details.alarmId(),
                tokens.size(),
                result.successCount(),
                result.failureCount());
    }

    @Transactional
    public void recordSkipped(long unitId, String reason) {
        recordSkipped(unitId, null, null, reason);
    }

    @Transactional
    public void recordSkipped(long unitId, Long alarmId, String alarmTitle, String reason) {
        logPush(unitId, alarmId, alarmTitle, 0, 0, reason);
        log.info("[Einsatz-App] Push übersprungen unit={}: {}", unitId, reason);
    }

    private boolean alreadyHandled(long unitId, long alarmId) {
        Optional<EinsatzappPushLog> latest =
                pushLogRepository.findTopByUnitIdAndDiveraAlarmIdOrderByCreatedAtDesc(unitId, alarmId);
        if (latest.isEmpty()) {
            return false;
        }
        EinsatzappPushLog entry = latest.get();
        if (entry.getTokensSent() > 0) {
            return true;
        }
        String error = entry.getErrorMessage();
        if (error == null || error.isBlank()) {
            return false;
        }
        if (!error.startsWith("Übersprungen:")) {
            return false;
        }
        return error.contains("geschlossen")
                || error.contains("deaktiviert")
                || error.contains("nicht aktiv")
                || error.contains("FCM nicht konfiguriert")
                || error.contains("Ungültige Alarm-ID");
    }

    private List<String> resolveTargetTokens(long unitId) {
        return resolveTargetTokens(unitId, null, null);
    }

    private List<String> resolveTargetTokens(long unitId, java.util.Set<Long> vehicleIds) {
        return resolveTargetTokens(unitId, vehicleIds, null);
    }

    private List<String> resolveTargetTokens(long unitId, java.util.Set<Long> vehicleIds, Long excludeUserId) {
        List<String> tokens = new ArrayList<>();
        for (EinsatzappDeviceToken row : deviceTokenRepository.findByUnitIdWithUserAndVehicle(unitId)) {
            if (row.getUser() == null || row.getFcmToken() == null || row.getFcmToken().isBlank()) {
                continue;
            }
            if (excludeUserId != null && excludeUserId.equals(row.getUser().getId())) {
                continue;
            }
            if (vehicleIds != null && !vehicleIds.isEmpty()) {
                boolean testTablet = row.getUser().isTestAccount();
                boolean matchingVehicle = row.getUser().isVehicleAccount()
                        && row.getUser().getVehicle() != null
                        && vehicleIds.contains(row.getUser().getVehicle().getId());
                if (!testTablet && !matchingVehicle) {
                    continue;
                }
            }
            AppUserDetails actor = AppUserDetails.from(row.getUser());
            if (!userPermissionService.hasPermission(actor, unitId, "einsatzapp.read")) {
                continue;
            }
            tokens.add(row.getFcmToken().trim());
        }
        return tokens;
    }

    private static String buildBody(DiveraAlarmDetails details, boolean manualAlarm) {
        if (details.address() != null && !details.address().isBlank()) {
            return details.address().trim();
        }
        if (details.text() != null && !details.text().isBlank()) {
            String text = details.text().trim();
            return text.length() > 180 ? text.substring(0, 177) + "…" : text;
        }
        return manualAlarm ? "Neuer Einsatz" : "Neuer DIVERA-Einsatz";
    }

    private static String rueckmeldungBody(String vehicleLabel, String text) {
        String message = text.trim();
        if (message.length() > 180) {
            message = message.substring(0, 177) + "…";
        }
        if (vehicleLabel != null && !vehicleLabel.isBlank()) {
            return vehicleLabel.trim() + ": " + message;
        }
        return message;
    }

    private void logPush(
            long unitId, Long alarmId, String alarmTitle, int targeted, int sent, String errorMessage) {
        EinsatzappPushLog logEntry = new EinsatzappPushLog();
        logEntry.setUnit(unitRepository.getReferenceById(unitId));
        logEntry.setDiveraAlarmId(alarmId);
        logEntry.setAlarmTitle(alarmTitle);
        logEntry.setTokensTargeted(targeted);
        logEntry.setTokensSent(sent);
        logEntry.setErrorMessage(errorMessage);
        pushLogRepository.save(logEntry);
    }

    private static DiveraAlarmDetails testPushDetails() {
        long now = System.currentTimeMillis() / 1000;
        return new DiveraAlarmDetails(
                TEST_ALARM_ID,
                "einsatzapp-test",
                "Test-Push Einsatz-App",
                "Manueller Test vom Feuerwehr-Manager",
                null,
                now,
                now,
                0L,
                0L,
                0L,
                false,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                false,
                false,
                List.of(),
                List.of(),
                List.of(),
                List.of());
    }
}
