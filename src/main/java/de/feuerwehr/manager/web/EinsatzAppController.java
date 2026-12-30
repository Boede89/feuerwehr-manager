package de.feuerwehr.manager.web;

import de.feuerwehr.manager.einsatzapp.EinsatzAppReleaseService;
import de.feuerwehr.manager.einsatzapp.EinsatzAppRevocationService;
import de.feuerwehr.manager.einsatzapp.EinsatzAppSettingsService;
import de.feuerwehr.manager.einsatzapp.EinsatzAppVehicleAdminService;
import de.feuerwehr.manager.einsatzapp.EinsatzAppVehicleTestAlarmService;
import de.feuerwehr.manager.einsatzapp.EinsatzAppVehicleTestAlarmService.StartRequest;
import de.feuerwehr.manager.einsatzapp.EinsatzAppVehicleTestAlarmService.StartedAlarm;
import de.feuerwehr.manager.einsatzapp.EinsatzappPushLog;
import de.feuerwehr.manager.security.AccessControlService;
import de.feuerwehr.manager.security.AppUserDetails;
import de.feuerwehr.manager.security.UserPermissionService;
import de.feuerwehr.manager.settings.AppModule;
import de.feuerwehr.manager.settings.ModuleSettingsService;
import de.feuerwehr.manager.unit.Unit;
import de.feuerwehr.manager.unit.UnitService;
import de.feuerwehr.manager.user.VehicleAccountService;
import de.feuerwehr.manager.user.VehicleAccountService.CreatedVehicleAccount;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.file.Path;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
@RequestMapping("/einsatzapp")
@RequiredArgsConstructor
public class EinsatzAppController {

    private final UnitService unitService;
    private final ModuleSettingsService moduleSettingsService;
    private final AccessControlService accessControlService;
    private final UserPermissionService userPermissionService;
    private final EinsatzAppSettingsService einsatzAppSettingsService;
    private final EinsatzAppVehicleTestAlarmService vehicleTestAlarmService;
    private final EinsatzAppReleaseService releaseService;
    private final EinsatzAppRevocationService revocationService;
    private final EinsatzAppVehicleAdminService vehicleAdminService;
    private final VehicleAccountService vehicleAccountService;

    @GetMapping
    public String index(
            @AuthenticationPrincipal AppUserDetails actor,
            @RequestParam(name = "unit", required = false) Long unitId,
            @RequestParam(name = "tab", required = false) String tab,
            Model model,
            RedirectAttributes redirectAttributes) {
        try {
            accessControlService.requireSuperAdmin(actor);
            Unit unit = resolveUnit(unitId, actor, model);
            requireModuleEnabled(unit.getId());
            requireEinsatzAppRead(actor, unit.getId());
            model.addAttribute("pageTitle", "Einsatz-App");
            model.addAttribute("pageSubtitle", "Push-Alarmierung bei DIVERA-Einsätzen");
            model.addAttribute("pushEnabled", einsatzAppSettingsService.isPushEnabled(unit.getId()));
            model.addAttribute("fcmConfigured", einsatzAppSettingsService.isFcmConfigured());
            model.addAttribute("deviceCount", einsatzAppSettingsService.countDevices(unit.getId()));
            model.addAttribute("registeredUsers", einsatzAppSettingsService.listRegisteredUsers(unit.getId()));
            model.addAttribute("revokedUsers", einsatzAppSettingsService.listRevokedUsers(unit.getId()));
            List<EinsatzappPushLog> recentPushLog = einsatzAppSettingsService.recentPushLog(unit.getId());
            model.addAttribute("recentPushLog", recentPushLog);
            model.addAttribute("vehicleTestTargets", vehicleTestAlarmService.listTargetVehicles(unit.getId()));
            model.addAttribute("openVehicleTestAlarms", vehicleTestAlarmService.listOpen(unit.getId()));
            model.addAttribute("unitCity", unit.getPostalCity());
            model.addAttribute("testAlarmPhone", einsatzAppSettingsService.testAlarmPhone(unit.getId()));
            model.addAttribute("appRelease", releaseService.current());
            model.addAttribute("appVehicles", vehicleAdminService.listVehicles(unit.getId()));
            model.addAttribute("vehicleAccountVehicles", vehicleAccountService.listVehiclesWithoutAccount(unit.getId()));
            model.addAttribute("testAccounts", vehicleAccountService.listTestAccounts(unit.getId()));
            model.addAttribute("tab", normalizeTab(tab));
            return "einsatzapp/index";
        } catch (IllegalArgumentException e) {
            redirectAttributes.addFlashAttribute("error", e.getMessage());
            return redirectHome(unitId);
        }
    }

    @PostMapping("/apk")
    public String uploadApk(
            @AuthenticationPrincipal AppUserDetails actor,
            @RequestParam(name = "unit") long unitId,
            @RequestParam("apkFile") MultipartFile apkFile,
            @RequestParam String versionName,
            @RequestParam int versionCode,
            RedirectAttributes redirectAttributes) {
        try {
            accessControlService.requireSuperAdmin(actor);
            accessControlService.requireUnitAccess(actor, unitId);
            requireModuleEnabled(unitId);
            EinsatzAppReleaseService.ReleaseInfo info = releaseService.store(apkFile, versionName, versionCode);
            redirectAttributes.addFlashAttribute("saved", true);
            redirectAttributes.addFlashAttribute(
                    "message", "Einsatz-App " + info.versionName() + " wurde auf dem Server gespeichert.");
        } catch (IllegalArgumentException e) {
            redirectAttributes.addFlashAttribute("error", e.getMessage());
        }
        return redirectTab(unitId, "download");
    }

    @GetMapping("/apk")
    public ResponseEntity<FileSystemResource> downloadApk(
            @AuthenticationPrincipal AppUserDetails actor,
            @RequestParam(name = "unit", required = false) Long unitId) {
        accessControlService.requireSuperAdmin(actor);
        if (unitId != null) {
            accessControlService.requireUnitAccess(actor, unitId);
            requireModuleEnabled(unitId);
        }
        try {
            Path apk = releaseService.requireApk();
            EinsatzAppReleaseService.ReleaseInfo info = releaseService.current();
            String fileName = info.fileName() != null ? info.fileName() : "Einsatz-App.apk";
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + fileName + "\"")
                    .contentType(MediaType.parseMediaType("application/vnd.android.package-archive"))
                    .contentLength(apk.toFile().length())
                    .body(new FileSystemResource(apk));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.notFound().build();
        }
    }

    @PostMapping("/users/{userId}/revoke")
    public String revokeUser(
            @AuthenticationPrincipal AppUserDetails actor,
            @PathVariable long userId,
            @RequestParam(name = "unit") long unitId,
            RedirectAttributes redirectAttributes) {
        try {
            accessControlService.requireSuperAdmin(actor);
            accessControlService.requireUnitAccess(actor, unitId);
            requireModuleEnabled(unitId);
            revocationService.revoke(unitId, userId);
            redirectAttributes.addFlashAttribute("saved", true);
            redirectAttributes.addFlashAttribute(
                    "message", "Der App-Benutzer wurde abgemeldet. Das Tablet erhält keine Einsatzdaten mehr.");
        } catch (IllegalArgumentException e) {
            redirectAttributes.addFlashAttribute("error", e.getMessage());
        }
        return redirectTab(unitId, "benutzer");
    }

    @PostMapping("/users/{userId}/allow")
    public String allowUser(
            @AuthenticationPrincipal AppUserDetails actor,
            @PathVariable long userId,
            @RequestParam(name = "unit") long unitId,
            RedirectAttributes redirectAttributes) {
        try {
            accessControlService.requireSuperAdmin(actor);
            accessControlService.requireUnitAccess(actor, unitId);
            requireModuleEnabled(unitId);
            revocationService.allowAgain(unitId, userId);
            redirectAttributes.addFlashAttribute("saved", true);
            redirectAttributes.addFlashAttribute(
                    "message", "Der App-Benutzer darf sich wieder anmelden.");
        } catch (IllegalArgumentException e) {
            redirectAttributes.addFlashAttribute("error", e.getMessage());
        }
        return redirectTab(unitId, "benutzer");
    }

    @PostMapping("/vehicle-users")
    public String createVehicleUser(
            @AuthenticationPrincipal AppUserDetails actor,
            @RequestParam(name = "unit") long unitId,
            @RequestParam long vehicleId,
            HttpServletRequest request,
            RedirectAttributes redirectAttributes) {
        try {
            accessControlService.requireSuperAdmin(actor);
            CreatedVehicleAccount created = vehicleAccountService.create(unitId, vehicleId, actor, request);
            redirectAttributes.addFlashAttribute("saved", true);
            redirectAttributes.addFlashAttribute(
                    "message",
                    "Fahrzeugbenutzer für „" + created.vehicleName() + "“ wurde angelegt.");
            redirectAttributes.addFlashAttribute("vehicleAccountVehicleName", created.vehicleName());
            redirectAttributes.addFlashAttribute("vehicleAccountUsername", created.username());
            redirectAttributes.addFlashAttribute("vehicleAccountPassword", created.password());
        } catch (IllegalArgumentException e) {
            redirectAttributes.addFlashAttribute("error", e.getMessage());
        }
        return redirectTab(unitId, "benutzer");
    }

    @PostMapping("/test-users")
    public String createTestUser(
            @AuthenticationPrincipal AppUserDetails actor,
            @RequestParam(name = "unit") long unitId,
            HttpServletRequest request,
            RedirectAttributes redirectAttributes) {
        try {
            accessControlService.requireSuperAdmin(actor);
            CreatedVehicleAccount created = vehicleAccountService.createTestAccount(unitId, actor, request);
            redirectAttributes.addFlashAttribute("saved", true);
            redirectAttributes.addFlashAttribute("message", "Testbenutzer für das Test-Tablet wurde angelegt.");
            redirectAttributes.addFlashAttribute("vehicleAccountVehicleName", created.vehicleName());
            redirectAttributes.addFlashAttribute("vehicleAccountUsername", created.username());
            redirectAttributes.addFlashAttribute("vehicleAccountPassword", created.password());
        } catch (IllegalArgumentException e) {
            redirectAttributes.addFlashAttribute("error", e.getMessage());
        }
        return redirectTab(unitId, "benutzer");
    }

    @PostMapping("/vehicles/visibility")
    public String saveVehicleVisibility(
            @AuthenticationPrincipal AppUserDetails actor,
            @RequestParam(name = "unit") long unitId,
            @RequestParam(name = "visibleVehicleIds", required = false) List<Long> visibleVehicleIds,
            RedirectAttributes redirectAttributes) {
        try {
            accessControlService.requireSuperAdmin(actor);
            accessControlService.requireUnitAccess(actor, unitId);
            requireModuleEnabled(unitId);
            vehicleAdminService.saveVisibility(unitId, visibleVehicleIds);
            redirectAttributes.addFlashAttribute("saved", true);
            redirectAttributes.addFlashAttribute("message", "Sichtbarkeit der Fahrzeuge in der Einsatz-App gespeichert.");
        } catch (IllegalArgumentException e) {
            redirectAttributes.addFlashAttribute("error", e.getMessage());
        }
        return redirectTab(unitId, "fahrzeuge");
    }

    @PostMapping("/test-alarm-phone")
    public String saveTestAlarmPhone(
            @AuthenticationPrincipal AppUserDetails actor,
            @RequestParam(name = "unit") long unitId,
            @RequestParam(required = false) String reporterPhone,
            RedirectAttributes redirectAttributes) {
        try {
            accessControlService.requireSuperAdmin(actor);
            accessControlService.requireUnitAccess(actor, unitId);
            einsatzAppSettingsService.saveTestAlarmPhone(unitId, reporterPhone);
            redirectAttributes.addFlashAttribute("saved", true);
            redirectAttributes.addFlashAttribute("message", "Telefonnummer für Testalarme gespeichert.");
        } catch (IllegalArgumentException e) {
            redirectAttributes.addFlashAttribute("error", e.getMessage());
        }
        return redirectTab(unitId, "testalarm");
    }

    @PostMapping("/test-alarm")
    public String startTestAlarm(
            @AuthenticationPrincipal AppUserDetails actor,
            @RequestParam(name = "unit") long unitId,
            @RequestParam(name = "dataMode", defaultValue = "random") String dataMode,
            @RequestParam(required = false) String title,
            @RequestParam(required = false) String text,
            @RequestParam(required = false) String street,
            @RequestParam(required = false) String houseNumber,
            @RequestParam(required = false) String reporterName,
            @RequestParam(required = false) String reporterPhone,
            @RequestParam(name = "vehicleIds", required = false) List<Long> vehicleIds,
            RedirectAttributes redirectAttributes) {
        try {
            accessControlService.requireSuperAdmin(actor);
            StartedAlarm started = vehicleTestAlarmService.start(
                    unitId,
                    new StartRequest(
                            !"manual".equals(dataMode),
                            title,
                            text,
                            street,
                            houseNumber,
                            reporterName,
                            reporterPhone,
                            vehicleIds),
                    actor);
            String message = "Testalarm wurde an die ausgewählten Fahrzeuge gesendet.";
            if (started.reportId() != null) {
                message += " Einsatzbericht "
                        + (started.reportNumber() != null ? started.reportNumber() : "#" + started.reportId())
                        + " wurde angelegt.";
            }
            redirectAttributes.addFlashAttribute("saved", true);
            redirectAttributes.addFlashAttribute("message", message);
            if (started.reportId() != null) {
                redirectAttributes.addFlashAttribute("vehicleTestReportId", started.reportId());
            }
        } catch (IllegalArgumentException e) {
            redirectAttributes.addFlashAttribute("error", e.getMessage());
        }
        return redirectTab(unitId, "testalarm");
    }

    @PostMapping("/test-alarm/{id}/close")
    public String closeTestAlarm(
            @AuthenticationPrincipal AppUserDetails actor,
            @PathVariable long id,
            @RequestParam(name = "unit") long unitId,
            RedirectAttributes redirectAttributes) {
        try {
            accessControlService.requireSuperAdmin(actor);
            vehicleTestAlarmService.close(unitId, id, actor);
            redirectAttributes.addFlashAttribute("saved", true);
            redirectAttributes.addFlashAttribute(
                    "message", "Testalarm wurde beendet. Der zugehörige Einsatzbericht wurde gelöscht.");
        } catch (IllegalArgumentException e) {
            redirectAttributes.addFlashAttribute("error", e.getMessage());
        }
        return redirectTab(unitId, "testalarm");
    }

    private Unit resolveUnit(Long unitId, AppUserDetails actor, Model model) {
        Unit unit = unitService
                .resolveActiveUnit(unitId, actor)
                .orElseThrow(() -> new IllegalArgumentException("Keine gültige Einheit."));
        accessControlService.requireUnitAccess(actor, unit.getId());
        model.addAttribute("unitId", unit.getId());
        model.addAttribute("currentUnitName", unit.getName());
        return unit;
    }

    private void requireModuleEnabled(long unitId) {
        if (!moduleSettingsService.isEnabled(AppModule.EINSATZAPP, unitId)) {
            throw new IllegalArgumentException("Das Modul Einsatz-App ist für diese Einheit nicht aktiviert.");
        }
    }

    private void requireEinsatzAppRead(AppUserDetails actor, long unitId) {
        if (actor != null && actor.getRole().isAdminLevel()) {
            return;
        }
        userPermissionService.requirePermission(actor, unitId, "einsatzapp.read");
    }

    private static String redirectHome(Long unitId) {
        return unitId != null ? "redirect:/?unit=" + unitId : "redirect:/";
    }

    private static String redirectTab(long unitId, String tab) {
        return "redirect:/einsatzapp?unit=" + unitId + "&tab=" + normalizeTab(tab);
    }

    private static String normalizeTab(String tab) {
        if (tab == null) {
            return "download";
        }
        return switch (tab) {
            case "testalarm", "benutzer", "fahrzeuge", "download" -> tab;
            default -> "download";
        };
    }
}
