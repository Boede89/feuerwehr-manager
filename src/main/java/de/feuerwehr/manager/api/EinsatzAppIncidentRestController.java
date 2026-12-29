package de.feuerwehr.manager.api;

import de.feuerwehr.manager.einsatzapp.EinsatzAppIncidentService;
import de.feuerwehr.manager.einsatzapp.EinsatzAppIncidentService.IncidentView;
import de.feuerwehr.manager.einsatzapp.EinsatzAppVehicleTestAlarmService;
import de.feuerwehr.manager.einsatzapp.EinsatzAppIncidentService.PhotoRow;
import de.feuerwehr.manager.security.AccessControlService;
import de.feuerwehr.manager.security.AppUserDetails;
import de.feuerwehr.manager.security.UserPermissionService;
import de.feuerwehr.manager.settings.AppModule;
import de.feuerwehr.manager.settings.ModuleSettingsService;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/einsatzapp")
@RequiredArgsConstructor
public class EinsatzAppIncidentRestController {

    private final EinsatzAppIncidentService incidentService;
    private final EinsatzAppVehicleTestAlarmService vehicleTestAlarmService;
    private final AccessControlService accessControlService;
    private final UserPermissionService userPermissionService;
    private final ModuleSettingsService moduleSettingsService;

    public record AssignRequest(long personId, long vehicleId) {}

    public record PersonRequest(long personId) {}

    public record RoleRequest(long personId, String role) {}

    public record FlagRequest(long personId, boolean enabled) {}

    public record TextRequest(String text) {}

    public record PositionRequest(double lat, double lng) {}

    @GetMapping("/units/{unitId}/alarms/{alarmId}")
    public ResponseEntity<IncidentView> detail(
            @AuthenticationPrincipal AppUserDetails actor,
            @PathVariable long unitId,
            @PathVariable long alarmId) {
        ResponseEntity<IncidentView> denied = guard(actor, unitId);
        if (denied != null) {
            return denied;
        }
        vehicleTestAlarmService.ensureRandomResponses(unitId, alarmId);
        incidentService.pullDraftReportCrew(unitId, alarmId);
        return ResponseEntity.ok()
                .header("Cache-Control", "no-store, no-cache, must-revalidate")
                .body(incidentService.load(unitId, alarmId, actor));
    }

    @PostMapping("/units/{unitId}/alarms/{alarmId}/crew")
    public ResponseEntity<Map<String, Object>> assign(
            @AuthenticationPrincipal AppUserDetails actor,
            @PathVariable long unitId,
            @PathVariable long alarmId,
            @RequestBody AssignRequest body) {
        return mutate(actor, unitId, () -> incidentService.assign(unitId, alarmId, body.personId(), body.vehicleId()));
    }

    @PostMapping("/units/{unitId}/alarms/{alarmId}/crew/unassign")
    public ResponseEntity<Map<String, Object>> unassign(
            @AuthenticationPrincipal AppUserDetails actor,
            @PathVariable long unitId,
            @PathVariable long alarmId,
            @RequestBody PersonRequest body) {
        return mutate(actor, unitId, () -> incidentService.unassign(unitId, alarmId, body.personId()));
    }

    @PostMapping("/units/{unitId}/alarms/{alarmId}/crew/role")
    public ResponseEntity<Map<String, Object>> role(
            @AuthenticationPrincipal AppUserDetails actor,
            @PathVariable long unitId,
            @PathVariable long alarmId,
            @RequestBody RoleRequest body) {
        return mutate(actor, unitId, () -> incidentService.setVehicleRole(unitId, alarmId, body.personId(), body.role()));
    }

    @PostMapping("/units/{unitId}/alarms/{alarmId}/crew/pa")
    public ResponseEntity<Map<String, Object>> pa(
            @AuthenticationPrincipal AppUserDetails actor,
            @PathVariable long unitId,
            @PathVariable long alarmId,
            @RequestBody FlagRequest body) {
        return mutate(actor, unitId, () -> incidentService.setPa(unitId, alarmId, body.personId(), body.enabled()));
    }

    @PostMapping("/units/{unitId}/alarms/{alarmId}/crew/csa")
    public ResponseEntity<Map<String, Object>> csa(
            @AuthenticationPrincipal AppUserDetails actor,
            @PathVariable long unitId,
            @PathVariable long alarmId,
            @RequestBody FlagRequest body) {
        return mutate(actor, unitId, () -> incidentService.setCsa(unitId, alarmId, body.personId(), body.enabled()));
    }

    @PostMapping("/units/{unitId}/alarms/{alarmId}/crew/hide")
    public ResponseEntity<Map<String, Object>> hide(
            @AuthenticationPrincipal AppUserDetails actor,
            @PathVariable long unitId,
            @PathVariable long alarmId,
            @RequestBody PersonRequest body) {
        return mutate(actor, unitId, () -> incidentService.hidePerson(unitId, alarmId, body.personId()));
    }

    @PostMapping("/units/{unitId}/alarms/{alarmId}/crew/unhide")
    public ResponseEntity<Map<String, Object>> unhide(
            @AuthenticationPrincipal AppUserDetails actor,
            @PathVariable long unitId,
            @PathVariable long alarmId,
            @RequestBody PersonRequest body) {
        return mutate(actor, unitId, () -> incidentService.unhidePerson(unitId, alarmId, body.personId()));
    }

    @PostMapping("/units/{unitId}/alarms/{alarmId}/rueckmeldungen")
    public ResponseEntity<Map<String, Object>> rueckmeldung(
            @AuthenticationPrincipal AppUserDetails actor,
            @PathVariable long unitId,
            @PathVariable long alarmId,
            @RequestBody TextRequest body) {
        return mutate(actor, unitId, () -> incidentService.addRueckmeldung(unitId, alarmId, actor, body.text()));
    }

    @PutMapping("/units/{unitId}/alarms/{alarmId}/bericht")
    public ResponseEntity<Map<String, Object>> bericht(
            @AuthenticationPrincipal AppUserDetails actor,
            @PathVariable long unitId,
            @PathVariable long alarmId,
            @RequestBody TextRequest body) {
        return mutate(actor, unitId, () -> incidentService.saveKurzbericht(unitId, alarmId, body.text()));
    }

    @PostMapping("/units/{unitId}/alarms/{alarmId}/photos")
    public ResponseEntity<Map<String, Object>> photo(
            @AuthenticationPrincipal AppUserDetails actor,
            @PathVariable long unitId,
            @PathVariable long alarmId,
            @RequestParam("file") MultipartFile file) {
        ResponseEntity<Map<String, Object>> denied = guardMap(actor, unitId);
        if (denied != null) {
            return denied;
        }
        try {
            PhotoRow photo = incidentService.addPhoto(unitId, alarmId, file, actor.getUserId());
            return ResponseEntity.ok(Map.of("success", true, "id", photo.id(), "name", photo.name()));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("success", false, "message", e.getMessage()));
        }
    }

    @DeleteMapping("/units/{unitId}/alarms/{alarmId}/photos/{photoId}")
    public ResponseEntity<Map<String, Object>> deletePhoto(
            @AuthenticationPrincipal AppUserDetails actor,
            @PathVariable long unitId,
            @PathVariable long alarmId,
            @PathVariable long photoId) {
        return mutate(actor, unitId, () -> incidentService.deletePhoto(unitId, alarmId, photoId));
    }

    @PostMapping("/units/{unitId}/position")
    public ResponseEntity<Map<String, Object>> position(
            @AuthenticationPrincipal AppUserDetails actor,
            @PathVariable long unitId,
            @RequestBody PositionRequest body) {
        return mutate(actor, unitId, () -> incidentService.savePosition(unitId, actor, body.lat(), body.lng()));
    }

    private ResponseEntity<Map<String, Object>> mutate(AppUserDetails actor, long unitId, Runnable action) {
        ResponseEntity<Map<String, Object>> denied = guardMap(actor, unitId);
        if (denied != null) {
            return denied;
        }
        try {
            action.run();
            return ResponseEntity.ok(Map.of("success", true));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("success", false, "message", e.getMessage()));
        }
    }

    private ResponseEntity<IncidentView> guard(AppUserDetails actor, long unitId) {
        if (actor == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(IncidentView.fail("Nicht angemeldet"));
        }
        try {
            requireAccess(actor, unitId);
            return null;
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(IncidentView.fail(e.getMessage()));
        }
    }

    private ResponseEntity<Map<String, Object>> guardMap(AppUserDetails actor, long unitId) {
        if (actor == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("success", false, "message", "Nicht angemeldet"));
        }
        try {
            requireAccess(actor, unitId);
            return null;
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("success", false, "message", e.getMessage()));
        }
    }

    private void requireAccess(AppUserDetails actor, long unitId) {
        accessControlService.requireUnitAccess(actor, unitId);
        if (!moduleSettingsService.isEnabled(AppModule.EINSATZAPP, unitId)) {
            throw new IllegalArgumentException("Modul Einsatz-App ist nicht aktiv");
        }
        userPermissionService.requirePermission(actor, unitId, "einsatzapp.read");
    }
}
