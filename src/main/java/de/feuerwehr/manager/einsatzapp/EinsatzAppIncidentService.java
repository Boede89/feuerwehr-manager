package de.feuerwehr.manager.einsatzapp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import de.feuerwehr.manager.atemschutz.AtemschutzService;
import de.feuerwehr.manager.berichte.AttachmentFileNames;
import de.feuerwehr.manager.berichte.Besatzungsstaerke;
import de.feuerwehr.manager.berichte.EinsatzberichtAttachmentService;
import de.feuerwehr.manager.berichte.IncidentAttachmentDto;
import de.feuerwehr.manager.berichte.IncidentCrewSupport;
import de.feuerwehr.manager.berichte.IncidentVehicleCrewRole;
import de.feuerwehr.manager.berichte.IncidentPersonnelSource;
import de.feuerwehr.manager.berichte.IncidentReport;
import de.feuerwehr.manager.berichte.IncidentReportPersonnel;
import de.feuerwehr.manager.berichte.IncidentReportPersonnelRepository;
import de.feuerwehr.manager.berichte.IncidentReportRepository;
import de.feuerwehr.manager.berichte.IncidentReportStatus;
import de.feuerwehr.manager.berichte.IncidentReportVehicle;
import de.feuerwehr.manager.berichte.IncidentReportVehicleRepository;
import de.feuerwehr.manager.config.StorageProperties;
import de.feuerwehr.manager.divera.DiveraAlarmDetailsMapper.DiveraAlarmDetails;
import de.feuerwehr.manager.divera.DiveraAlarmDetailsMapper.DiveraPersonnelHit;
import de.feuerwehr.manager.divera.DiveraAlarmSummary;
import de.feuerwehr.manager.divera.DiveraAlarmsResponse;
import de.feuerwehr.manager.divera.DiveraMappingService;
import de.feuerwehr.manager.divera.DiveraService;
import de.feuerwehr.manager.divera.UnitDiveraStatusId;
import de.feuerwehr.manager.personal.Person;
import de.feuerwehr.manager.personal.PersonRepository;
import de.feuerwehr.manager.security.AppUserDetails;
import de.feuerwehr.manager.settings.TestModeDataMerge;
import de.feuerwehr.manager.settings.TestModeService;
import de.feuerwehr.manager.technik.Vehicle;
import de.feuerwehr.manager.technik.VehicleRepository;
import de.feuerwehr.manager.unit.Unit;
import de.feuerwehr.manager.unit.UnitRepository;
import de.feuerwehr.manager.user.User;
import de.feuerwehr.manager.user.UserRepository;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

@Service
@RequiredArgsConstructor
public class EinsatzAppIncidentService {

    private static final double STATION_RADIUS_M = 180;
    private static final double SCENE_RADIUS_M = 120;
    private static final Duration POSITION_STALE = Duration.ofSeconds(120);

    private final DiveraService diveraService;
    private final DiveraMappingService diveraMappingService;
    private final PersonRepository personRepository;
    private final VehicleRepository vehicleRepository;
    private final UnitRepository unitRepository;
    private final UserRepository userRepository;
    private final TestModeService testModeService;
    private final EinsatzappAlarmCrewRepository crewRepository;
    private final EinsatzappAlarmHiddenPersonRepository hiddenPersonRepository;
    private final AtemschutzService atemschutzService;
    private final EinsatzappRueckmeldungRepository rueckmeldungRepository;
    private final EinsatzappBerichtRepository berichtRepository;
    private final EinsatzappBerichtPhotoRepository photoRepository;
    private final EinsatzappVehiclePositionRepository positionRepository;
    private final EinsatzAppPushService pushService;
    private final IncidentReportRepository incidentReportRepository;
    private final IncidentReportVehicleRepository incidentReportVehicleRepository;
    private final IncidentReportPersonnelRepository incidentReportPersonnelRepository;
    private final EinsatzberichtAttachmentService attachmentService;
    private final StorageProperties storageProperties;
    private final ObjectMapper objectMapper;
    private final HydrantCatalogService hydrantCatalogService;

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();
    private final Map<String, GeoPoint> geocodeCache = new ConcurrentHashMap<>();

    public record GeoPoint(double lat, double lng) {}

    public record PersonHit(
            long personId,
            String name,
            String statusLabel,
            boolean unavailable,
            Long vehicleId,
            String vehicleName,
            String vehicleRole,
            boolean usesPa,
            boolean usesCsa,
            boolean paEligible,
            boolean csaEligible) {}

    public record RosterPerson(
            long personId, String name, String hint, boolean paEligible, boolean csaEligible) {}

    public record HiddenPerson(long personId, String name) {}

    public record VehicleTile(long vehicleId, String name, String strength) {}

    public record VehicleStatus(
            long vehicleId,
            String name,
            String status,
            String detail,
            Double lat,
            Double lng,
            Long ageSeconds) {}

    public record RueckmeldungRow(long id, String time, String text, String vehicleLabel, Long userId) {}

    public record PhotoRow(long id, String name) {}

    public record IncidentView(
            boolean success,
            String message,
            long alarmId,
            String title,
            String text,
            String address,
            String district,
            String reporterName,
            String reporterPhone,
            long dateEpochSeconds,
            boolean closed,
            Double lat,
            Double lng,
            Long defaultVehicleId,
            String defaultVehicleName,
            String totalStrength,
            List<VehicleTile> vehicles,
            List<PersonHit> responses,
            List<RosterPerson> roster,
            List<VehicleStatus> vehicleStatuses,
            List<RueckmeldungRow> rueckmeldungen,
            String kurzbericht,
            List<PhotoRow> photos,
            List<HiddenPerson> hiddenPersons,
            List<HydrantCatalogService.NearestHydrant> nearestHydrants) {

        public static IncidentView fail(String message) {
            return new IncidentView(
                    false, message, 0, null, null, null, null, null, null, 0, false, null, null, null, null, "0/0/0/0",
                    List.of(), List.of(), List.of(), List.of(), List.of(), null, List.of(), List.of(), List.of());
        }
    }

    @Transactional(readOnly = true)
    public IncidentView load(long unitId, long alarmId, AppUserDetails actor) {
        DiveraAlarmSummary summary = findAlarm(unitId, alarmId);
        if (summary == null) {
            return IncidentView.fail("Einsatz nicht gefunden");
        }
        DiveraAlarmDetails details = diveraService.findAlarmDetailsById(unitId, alarmId).orElse(null);
        boolean testData = testModeService.isEnabled();
        List<Person> persons = activePersons(unitId, testData);
        Map<Long, Person> personById = new HashMap<>();
        Map<Long, Person> personByProductionSource = new HashMap<>();
        Map<String, Person> personByUcr = new HashMap<>();
        for (Person person : persons) {
            personById.put(person.getId(), person);
            if (person.getProductionSourceId() != null) {
                personByProductionSource.put(person.getProductionSourceId(), person);
            }
            if (person.getDiveraUcrId() != null && !person.getDiveraUcrId().isBlank()) {
                personByUcr.put(person.getDiveraUcrId().trim(), person);
            }
        }
        Map<String, String> statusLabels = new HashMap<>();
        for (UnitDiveraStatusId status : diveraMappingService.listStatusIds(unitId)) {
            statusLabels.put(status.getStatusId(), status.getLabel());
        }
        List<Vehicle> vehicles = activeVehicles(unitId, testData);
        Map<Long, Vehicle> vehicleById = new HashMap<>();
        for (Vehicle vehicle : vehicles) {
            vehicleById.put(vehicle.getId(), vehicle);
        }
        java.util.Set<Long> hiddenIds = new java.util.HashSet<>();
        List<HiddenPerson> hiddenPersons = new ArrayList<>();
        for (EinsatzappAlarmHiddenPerson hidden : hiddenPersonRepository.findByUnitIdAndAlarmId(unitId, alarmId)) {
            long visibleHiddenId = visiblePersonId(hidden.getPersonId(), personById, personByProductionSource);
            hiddenIds.add(hidden.getPersonId());
            hiddenIds.add(visibleHiddenId);
            Person hiddenPerson = personById.get(visibleHiddenId);
            if (hiddenPerson != null) {
                hiddenPersons.add(new HiddenPerson(hiddenPerson.getId(), tabletName(hiddenPerson)));
            }
        }
        java.util.Set<Long> paEligible = expandEligiblePersonIds(persons, atemschutzService.listPaEligiblePersonIds(unitId));
        java.util.Set<Long> csaEligible = expandEligiblePersonIds(persons, atemschutzService.listCsaEligiblePersonIds(unitId));

        Map<Long, Long> vehicleByPerson = new HashMap<>();
        Map<Long, EinsatzappAlarmCrew> crewByPerson = new HashMap<>();
        for (EinsatzappAlarmCrew crew : crewRepository.findByUnitIdAndAlarmId(unitId, alarmId)) {
            long visiblePersonId = visiblePersonId(crew.getPersonId(), personById, personByProductionSource);
            if (hiddenIds.contains(crew.getPersonId()) || hiddenIds.contains(visiblePersonId)) {
                continue;
            }
            long visibleId = visibleVehicleId(crew.getVehicleId(), vehicles);
            vehicleByPerson.put(visiblePersonId, visibleId);
            crewByPerson.put(visiblePersonId, crew);
        }

        List<PersonHit> responses = new ArrayList<>();
        if (details != null && details.answeredHits() != null) {
            for (DiveraPersonnelHit hit : details.answeredHits()) {
                Person person = resolveHitPerson(hit, personByUcr, personById, personByProductionSource);
                if (person == null || hiddenIds.contains(person.getId())) {
                    continue;
                }
                String label = statusLabel(hit.statusId(), statusLabels);
                boolean unavailable = isUnavailable(label);
                responses.add(personHit(
                        person,
                        label,
                        unavailable,
                        vehicleByPerson.get(person.getId()),
                        crewByPerson.get(person.getId()),
                        vehicleById,
                        paEligible,
                        csaEligible));
            }
        }
        java.util.Set<Long> listed = new java.util.HashSet<>();
        for (PersonHit hit : responses) {
            listed.add(hit.personId());
        }
        for (Map.Entry<Long, Long> entry : vehicleByPerson.entrySet()) {
            if (!listed.add(entry.getKey())) {
                continue;
            }
            Person person = personById.get(entry.getKey());
            if (person == null) {
                continue;
            }
            responses.add(personHit(
                    person,
                    "manuell",
                    false,
                    entry.getValue(),
                    crewByPerson.get(person.getId()),
                    vehicleById,
                    paEligible,
                    csaEligible));
        }

        List<RosterPerson> roster = new ArrayList<>();
        Map<Long, String> responseLabel = new HashMap<>();
        for (PersonHit hit : responses) {
            responseLabel.put(hit.personId(), hit.unavailable() ? "nicht verfügbar" : hit.statusLabel());
        }
        for (Person person : persons) {
            if (hiddenIds.contains(person.getId())) {
                continue;
            }
            String hint = responseLabel.getOrDefault(person.getId(), "ohne Rückmeldung");
            roster.add(new RosterPerson(
                    person.getId(),
                    tabletName(person),
                    hint,
                    isEligible(person, paEligible),
                    isEligible(person, csaEligible)));
        }

        List<VehicleTile> tiles = new ArrayList<>();
        List<Person> allAssigned = new ArrayList<>();
        for (Vehicle vehicle : vehicles) {
            List<Person> crew = crewForSlot(vehicle.getId(), vehicleByPerson, personById);
            allAssigned.addAll(crew);
            tiles.add(new VehicleTile(vehicle.getId(), vehicle.getName(), Besatzungsstaerke.format(crew)));
        }
        for (long slotId : new long[] {
            IncidentCrewSupport.EINSATZSTELLE_VEHICLE_ID, IncidentCrewSupport.WACHE_VEHICLE_ID
        }) {
            List<Person> crew = crewForSlot(slotId, vehicleByPerson, personById);
            allAssigned.addAll(crew);
            tiles.add(new VehicleTile(slotId, IncidentCrewSupport.virtualSlotName(slotId), Besatzungsstaerke.format(crew)));
        }

        Vehicle defaultVehicle = matchVehicle(actor, vehicles);
        GeoPoint scene = geocode(summary.address());
        GeoPoint station = stationPoint(unitId);
        List<VehicleStatus> statuses = vehicleStatuses(unitId, vehicles, scene, station);

        List<RueckmeldungRow> notes = new ArrayList<>();
        for (EinsatzappRueckmeldung row : rueckmeldungRepository.findByUnitIdAndAlarmIdOrderByCreatedAtDesc(unitId, alarmId)) {
            notes.add(new RueckmeldungRow(
                    row.getId(),
                    row.getCreatedAt() != null ? row.getCreatedAt().toString() : "",
                    row.getBody(),
                    row.getVehicleLabel(),
                    row.getUserId()));
        }
        String kurzbericht = berichtRepository
                .findById(new EinsatzappBericht.Key(unitId, alarmId))
                .map(EinsatzappBericht::getKurzbericht)
                .orElse("");
        List<PhotoRow> photos = photoRepository.findByUnitIdAndAlarmIdOrderByCreatedAtAsc(unitId, alarmId).stream()
                .map(photo -> new PhotoRow(photo.getId(), photo.getOriginalName()))
                .toList();

        String district = details != null ? details.district() : null;
        String reporterName = details != null ? details.reporterName() : null;
        String reporterPhone = details != null ? details.reporterPhone() : null;
        return new IncidentView(
                true,
                "OK",
                summary.id(),
                summary.title(),
                summary.text(),
                summary.address(),
                district,
                reporterName,
                reporterPhone,
                summary.dateEpochSeconds() > 0 ? summary.dateEpochSeconds() : summary.tsCreate(),
                summary.closed(),
                scene != null ? scene.lat() : null,
                scene != null ? scene.lng() : null,
                defaultVehicle != null ? defaultVehicle.getId() : null,
                defaultVehicle != null ? defaultVehicle.getName() : null,
                Besatzungsstaerke.format(allAssigned),
                tiles,
                responses.stream().filter(hit -> !hit.unavailable()).toList(),
                roster,
                statuses,
                notes,
                kurzbericht,
                photos,
                hiddenPersons,
                hydrantCatalogService.nearest(
                        scene != null ? scene.lat() : null,
                        scene != null ? scene.lng() : null,
                        3));
    }

    @Transactional
    public void assign(long unitId, long alarmId, long personId, long vehicleId) {
        requireAlarm(unitId, alarmId);
        Person person = personRepository
                .findById(personId)
                .filter(p -> p.getUnit() != null && p.getUnit().getId() == unitId)
                .orElseThrow(() -> new IllegalArgumentException("Person nicht gefunden"));
        if (!IncidentCrewSupport.isVirtualSlot(vehicleId) || vehicleId == IncidentCrewSupport.BETEILIGT_VEHICLE_ID) {
            vehicleRepository
                    .findById(vehicleId)
                    .filter(v -> v.getUnit() != null && v.getUnit().getId() == unitId && v.isActive())
                    .orElseThrow(() -> new IllegalArgumentException("Fahrzeug nicht gefunden"));
        }
        hiddenPersonRepository.deleteByUnitIdAndAlarmIdAndPersonId(unitId, alarmId, person.getId());
        EinsatzappAlarmCrew row = crewRepository
                .findByUnitIdAndAlarmIdAndPersonId(unitId, alarmId, person.getId())
                .orElseGet(EinsatzappAlarmCrew::new);
        boolean moved = row.getId() != null && row.getVehicleId() != vehicleId;
        row.setUnitId(unitId);
        row.setAlarmId(alarmId);
        row.setPersonId(person.getId());
        row.setVehicleId(vehicleId);
        if (moved || vehicleId <= 0) {
            row.setVehicleRole(null);
        }
        crewRepository.save(row);
        syncCrewToDraftReport(unitId, alarmId);
        notifyIncidentChanged(unitId, alarmId);
    }

    @Transactional
    public void unassign(long unitId, long alarmId, long personId) {
        requireAlarm(unitId, alarmId);
        crewRepository.deleteByUnitIdAndAlarmIdAndPersonId(unitId, alarmId, personId);
        syncCrewToDraftReport(unitId, alarmId);
        clearReportAssignment(unitId, alarmId, personId);
        notifyIncidentChanged(unitId, alarmId);
    }

    @Transactional
    public void setVehicleRole(long unitId, long alarmId, long personId, String role) {
        requireAlarm(unitId, alarmId);
        EinsatzappAlarmCrew row = requireAssignedCrew(unitId, alarmId, personId);
        if (row.getVehicleId() <= 0) {
            throw new IllegalArgumentException("Einheitsführer und Maschinist gibt es nur auf einem Fahrzeug");
        }
        if (role == null || role.isBlank()) {
            row.setVehicleRole(null);
            crewRepository.save(row);
            syncCrewToDraftReport(unitId, alarmId);
            notifyIncidentChanged(unitId, alarmId);
            return;
        }
        IncidentVehicleCrewRole parsed;
        try {
            parsed = IncidentVehicleCrewRole.valueOf(role.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Unbekannte Fahrzeugrolle");
        }
        if (row.getVehicleRole() != null
                && !row.getVehicleRole().isBlank()
                && !parsed.name().equals(row.getVehicleRole())) {
            throw new IllegalArgumentException("Diese Person hat bereits eine Fahrzeugrolle");
        }
        for (EinsatzappAlarmCrew other : crewRepository.findByUnitIdAndAlarmIdAndVehicleId(
                unitId, alarmId, row.getVehicleId())) {
            if (parsed.name().equals(other.getVehicleRole()) && other.getPersonId() != personId) {
                throw new IllegalArgumentException(
                        parsed == IncidentVehicleCrewRole.EINHEITSFUEHRER
                                ? "Auf diesem Fahrzeug gibt es bereits einen Einheitsführer"
                                : "Auf diesem Fahrzeug gibt es bereits einen Maschinisten");
            }
        }
        row.setVehicleRole(parsed.name());
        crewRepository.save(row);
        syncCrewToDraftReport(unitId, alarmId);
        notifyIncidentChanged(unitId, alarmId);
    }

    @Transactional
    public void setPa(long unitId, long alarmId, long personId, boolean enabled) {
        requireAlarm(unitId, alarmId);
        EinsatzappAlarmCrew row = requireAssignedCrew(unitId, alarmId, personId);
        Person person = personRepository.findById(personId).orElse(null);
        if (enabled && !isPaOrCsaEligible(person, atemschutzService.listPaEligiblePersonIds(unitId))) {
            throw new IllegalArgumentException("Diese Person ist nicht PA-berechtigt");
        }
        row.setUsesPa(enabled);
        crewRepository.save(row);
        syncCrewToDraftReport(unitId, alarmId);
        notifyIncidentChanged(unitId, alarmId);
    }

    @Transactional
    public void setCsa(long unitId, long alarmId, long personId, boolean enabled) {
        requireAlarm(unitId, alarmId);
        EinsatzappAlarmCrew row = requireAssignedCrew(unitId, alarmId, personId);
        Person person = personRepository.findById(personId).orElse(null);
        if (enabled && !isPaOrCsaEligible(person, atemschutzService.listCsaEligiblePersonIds(unitId))) {
            throw new IllegalArgumentException("Diese Person ist nicht CSA-berechtigt");
        }
        row.setUsesCsa(enabled);
        crewRepository.save(row);
        syncCrewToDraftReport(unitId, alarmId);
        notifyIncidentChanged(unitId, alarmId);
    }

    @Transactional
    public void hidePerson(long unitId, long alarmId, long personId) {
        requireAlarm(unitId, alarmId);
        personRepository
                .findById(personId)
                .filter(p -> p.getUnit() != null && p.getUnit().getId() == unitId)
                .orElseThrow(() -> new IllegalArgumentException("Person nicht gefunden"));
        crewRepository.deleteByUnitIdAndAlarmIdAndPersonId(unitId, alarmId, personId);
        if (hiddenPersonRepository.findByUnitIdAndAlarmIdAndPersonId(unitId, alarmId, personId).isEmpty()) {
            EinsatzappAlarmHiddenPerson hidden = new EinsatzappAlarmHiddenPerson();
            hidden.setUnitId(unitId);
            hidden.setAlarmId(alarmId);
            hidden.setPersonId(personId);
            hiddenPersonRepository.save(hidden);
        }
        syncCrewToDraftReport(unitId, alarmId);
        clearReportAssignment(unitId, alarmId, personId);
        notifyIncidentChanged(unitId, alarmId);
    }

    @Transactional
    public void unhidePerson(long unitId, long alarmId, long personId) {
        requireAlarm(unitId, alarmId);
        hiddenPersonRepository.deleteByUnitIdAndAlarmIdAndPersonId(unitId, alarmId, personId);
        notifyIncidentChanged(unitId, alarmId);
    }

    @Transactional
    public void addRueckmeldung(long unitId, long alarmId, AppUserDetails actor, String text) {
        requireAlarm(unitId, alarmId);
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("Rückmeldung fehlt");
        }
        String body = text.trim();
        if (body.length() > 2000) {
            throw new IllegalArgumentException("Rückmeldung ist zu lang");
        }
        EinsatzappRueckmeldung row = new EinsatzappRueckmeldung();
        row.setUnitId(unitId);
        row.setAlarmId(alarmId);
        row.setUserId(actor.getUserId());
        String vehicleLabel = vehicleLabelFor(actor, unitId);
        row.setVehicleLabel(vehicleLabel);
        row.setBody(body);
        rueckmeldungRepository.save(row);
        try {
            pushService.dispatchRueckmeldung(unitId, alarmId, actor.getUserId(), vehicleLabel, body);
        } catch (RuntimeException ignored) {
            // Die Rückmeldung bleibt gespeichert, auch wenn der Push fehlschlägt.
        }
        notifyIncidentChanged(unitId, alarmId);
    }

    @Transactional
    public void saveKurzbericht(long unitId, long alarmId, String text) {
        requireAlarm(unitId, alarmId);
        String value = text == null ? "" : text.trim();
        if (value.length() > 20000) {
            throw new IllegalArgumentException("Einsatzkurzbericht ist zu lang");
        }
        EinsatzappBericht row = berichtRepository
                .findById(new EinsatzappBericht.Key(unitId, alarmId))
                .orElseGet(EinsatzappBericht::new);
        row.setUnitId(unitId);
        row.setAlarmId(alarmId);
        row.setKurzbericht(value);
        berichtRepository.save(row);
        draftReport(unitId, alarmId).ifPresent(report -> {
            report.setNotes(value.isBlank() ? null : value);
            incidentReportRepository.save(report);
        });
        notifyIncidentChanged(unitId, alarmId);
    }

    @Transactional
    public PhotoRow addPhoto(long unitId, long alarmId, MultipartFile file, Long userId) {
        requireAlarm(unitId, alarmId);
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("Bild fehlt");
        }
        String contentType = file.getContentType() != null ? file.getContentType() : "";
        if (!contentType.equals("image/jpeg") && !contentType.equals("image/png") && !contentType.equals("image/webp")) {
            throw new IllegalArgumentException("Nur JPEG, PNG oder WebP");
        }
        if (file.getSize() > 12L * 1024L * 1024L) {
            throw new IllegalArgumentException("Bild ist größer als 12 MB");
        }
        String original = file.getOriginalFilename() != null ? file.getOriginalFilename() : "foto.jpg";
        original = AttachmentFileNames.withBerlinTimestampIfGeneric(original, contentType);
        original = AttachmentFileNames.uniqueName(
                original,
                photoRepository.findByUnitIdAndAlarmIdOrderByCreatedAtAsc(unitId, alarmId).stream()
                        .map(EinsatzappBerichtPhoto::getOriginalName)
                        .toList());
        String stored = UUID.randomUUID() + extension(original, contentType);
        Path dir = photoDir(unitId, alarmId);
        byte[] bytes;
        try {
            bytes = file.getBytes();
            Files.createDirectories(dir);
            Files.write(dir.resolve(stored), bytes);
        } catch (IOException e) {
            throw new IllegalArgumentException("Bild konnte nicht gespeichert werden");
        }
        MultipartFile storedFile = new BytesMultipartFile(original, contentType, bytes);
        EinsatzappBerichtPhoto photo = new EinsatzappBerichtPhoto();
        photo.setUnitId(unitId);
        photo.setAlarmId(alarmId);
        photo.setOriginalName(original.length() > 255 ? original.substring(0, 255) : original);
        photo.setStoredName(stored);
        photo.setContentType(contentType);
        photo = photoRepository.save(photo);
        draftReport(unitId, alarmId).ifPresent(report -> {
            try {
                attachmentService.upload(unitId, report.getId(), storedFile, userId);
            } catch (RuntimeException ignored) {
                // Foto bleibt in der App, auch wenn der Bericht den Anhang ablehnt.
            }
        });
        notifyIncidentChanged(unitId, alarmId);
        return new PhotoRow(photo.getId(), photo.getOriginalName());
    }

    @Transactional
    public void deletePhoto(long unitId, long alarmId, long photoId) {
        EinsatzappBerichtPhoto photo = photoRepository
                .findByIdAndUnitIdAndAlarmId(photoId, unitId, alarmId)
                .orElseThrow(() -> new IllegalArgumentException("Bild nicht gefunden"));
        Path storedFile = photoDir(unitId, alarmId).resolve(photo.getStoredName());
        long fileSize = 0L;
        try {
            if (Files.isRegularFile(storedFile)) {
                fileSize = Files.size(storedFile);
            }
            Files.deleteIfExists(storedFile);
        } catch (IOException ignored) {
            // Datenbankeintrag trotzdem entfernen.
        }
        photoRepository.delete(photo);
        deleteMatchingReportAttachments(unitId, alarmId, photo.getOriginalName(), fileSize, photo.getCreatedAt());
        notifyIncidentChanged(unitId, alarmId);
    }

    /** Entfernt App-Fotos, die zum gelöschten Berichtsbild gehören. */
    @Transactional
    public void deletePhotosMatchingAttachment(
            long unitId, long alarmId, String filename, long fileSize, Instant createdAt) {
        List<EinsatzappBerichtPhoto> photos = photoRepository.findByUnitIdAndAlarmIdOrderByCreatedAtAsc(unitId, alarmId);
        EinsatzappBerichtPhoto match = bestPhotoMatch(photos, filename, fileSize, createdAt, unitId, alarmId);
        if (match == null) {
            return;
        }
        try {
            Files.deleteIfExists(photoDir(unitId, alarmId).resolve(match.getStoredName()));
        } catch (IOException ignored) {
            // Datenbankeintrag trotzdem entfernen.
        }
        photoRepository.delete(match);
        notifyIncidentChanged(unitId, alarmId);
    }

    @Transactional
    public void savePosition(long unitId, AppUserDetails actor, double lat, double lng) {
        if (lat < -90 || lat > 90 || lng < -180 || lng > 180) {
            throw new IllegalArgumentException("Standort ungültig");
        }
        Vehicle vehicle = matchVehicle(actor, activeVehicles(unitId, testModeService.isEnabled()));
        if (vehicle == null) {
            vehicle = linkedVehicle(actor, unitId);
        }
        if (vehicle == null) {
            return;
        }
        EinsatzappVehiclePosition row = positionRepository
                .findById(new EinsatzappVehiclePosition.Key(unitId, vehicle.getId()))
                .orElseGet(EinsatzappVehiclePosition::new);
        row.setUnitId(unitId);
        row.setVehicleId(vehicle.getId());
        row.setLatitude(lat);
        row.setLongitude(lng);
        row.setUpdatedAt(Instant.now());
        positionRepository.save(row);
    }

    @Transactional
    public void deleteAlarmData(long unitId, long alarmId) {
        for (EinsatzappBerichtPhoto photo : photoRepository.findByUnitIdAndAlarmIdOrderByCreatedAtAsc(unitId, alarmId)) {
            try {
                Files.deleteIfExists(photoDir(unitId, alarmId).resolve(photo.getStoredName()));
            } catch (IOException ignored) {
                // Datenbankeintrag trotzdem entfernen.
            }
            photoRepository.delete(photo);
        }
        try {
            Path dir = photoDir(unitId, alarmId);
            if (Files.isDirectory(dir)) {
                try (var stream = Files.list(dir)) {
                    stream.forEach(path -> {
                        try {
                            Files.deleteIfExists(path);
                        } catch (IOException ignored) {
                            // Restverzeichnis darf stehen bleiben.
                        }
                    });
                }
                Files.deleteIfExists(dir);
            }
        } catch (IOException ignored) {
            // Alarmdaten in der Datenbank trotzdem entfernen.
        }
        crewRepository.deleteByUnitIdAndAlarmId(unitId, alarmId);
        hiddenPersonRepository.deleteByUnitIdAndAlarmId(unitId, alarmId);
        rueckmeldungRepository.deleteByUnitIdAndAlarmId(unitId, alarmId);
        berichtRepository.findById(new EinsatzappBericht.Key(unitId, alarmId)).ifPresent(berichtRepository::delete);
    }

    /** Übernimmt die im Einsatzbericht gespeicherte Besatzung in die Einsatz-App. */
    @Transactional
    public void syncReportCrewToApp(long unitId, IncidentReport report) {
        syncReportCrewToApp(unitId, report, false);
    }

    @Transactional
    public void syncReportCrewToApp(long unitId, IncidentReport report, boolean notifyTablets) {
        if (report == null || report.getId() == null || report.getDiveraAlarmId() == null || report.getDiveraAlarmId() <= 0) {
            return;
        }
        long alarmId = report.getDiveraAlarmId();
        List<IncidentReportPersonnel> personnel = incidentReportPersonnelRepository.findByIncidentReportId(report.getId());
        repairPersonnelRows(unitId, personnel);
        java.util.Set<Long> assignedPersonIds = new java.util.HashSet<>();
        boolean unresolvedAssigned = false;
        for (IncidentReportPersonnel row : personnel) {
            if (row.getIncidentReportVehicle() == null) {
                continue;
            }
            Long vehicleId = appVehicleId(row.getIncidentReportVehicle());
            if (vehicleId == null) {
                continue;
            }
            Person person = row.getPerson();
            if (person == null && row.getDiveraUcrId() != null && !row.getDiveraUcrId().isBlank()) {
                person = resolvePersonByUcr(unitId, row.getDiveraUcrId().trim());
            }
            person = preferFormPerson(person);
            if (person == null || person.getId() == null) {
                unresolvedAssigned = true;
                continue;
            }
            long personId = person.getId();
            rememberPersonIds(assignedPersonIds, person);
            unhidePersonIds(unitId, alarmId, row.getPerson(), person);
            EinsatzappAlarmCrew crew = findCrewRow(unitId, alarmId, person);
            crew.setUnitId(unitId);
            crew.setAlarmId(alarmId);
            crew.setPersonId(personId);
            crew.setVehicleId(vehicleId);
            crew.setVehicleRole(row.getVehicleRole() != null ? row.getVehicleRole().name() : null);
            crew.setUsesPa(row.isUsesPa());
            crew.setUsesCsa(row.isUsesCsa());
            crewRepository.save(crew);
        }
        if (!unresolvedAssigned) {
            for (EinsatzappAlarmCrew crew : crewRepository.findByUnitIdAndAlarmId(unitId, alarmId)) {
                if (!assignedPersonIds.contains(crew.getPersonId())) {
                    crewRepository.delete(crew);
                }
            }
        }
        if (notifyTablets) {
            notifyIncidentChanged(unitId, alarmId);
        }
    }

    /** Übernimmt eine gespeicherte Web-Zuordnung, bevor die Tablets den Einsatz laden. */
    @Transactional
    public void pullDraftReportCrew(long unitId, long alarmId) {
        draftReport(unitId, alarmId).ifPresent(report -> syncReportCrewToApp(unitId, report, false));
    }

    public void notifyIncidentChanged(long unitId, long alarmId) {
        try {
            pushService.dispatchIncidentSync(unitId, alarmId);
        } catch (RuntimeException ignored) {
            // Die Einsatzdaten bleiben gespeichert, auch wenn der Sync-Push fehlschlägt.
        }
    }

    private void unhidePersonIds(long unitId, long alarmId, Person reportPerson, Person appPerson) {
        if (appPerson != null && appPerson.getId() != null) {
            hiddenPersonRepository.deleteByUnitIdAndAlarmIdAndPersonId(unitId, alarmId, appPerson.getId());
        }
        if (reportPerson != null && reportPerson.getId() != null) {
            hiddenPersonRepository.deleteByUnitIdAndAlarmIdAndPersonId(unitId, alarmId, reportPerson.getId());
        }
        if (reportPerson != null && reportPerson.getProductionSourceId() != null) {
            hiddenPersonRepository.deleteByUnitIdAndAlarmIdAndPersonId(
                    unitId, alarmId, reportPerson.getProductionSourceId());
        }
    }

    private Long appVehicleId(IncidentReportVehicle reportVehicle) {
        if (reportVehicle.getVehicle() != null) {
            Vehicle vehicle = preferFormVehicle(reportVehicle.getVehicle());
            return vehicle != null ? vehicle.getId() : reportVehicle.getVehicle().getId();
        }
        String slotName = reportVehicle.getVehicleName();
        if (IncidentCrewSupport.WACHE_VEHICLE_NAME.equals(slotName)) {
            return IncidentCrewSupport.WACHE_VEHICLE_ID;
        }
        if (IncidentCrewSupport.EINSATZSTELLE_VEHICLE_NAME.equals(slotName)) {
            return IncidentCrewSupport.EINSATZSTELLE_VEHICLE_ID;
        }
        return null;
    }

    private Vehicle preferFormVehicle(Vehicle vehicle) {
        if (vehicle == null) {
            return null;
        }
        boolean testData = testModeService.isEnabled();
        if (vehicle.isTestData() == testData) {
            return vehicle;
        }
        if (testData && vehicle.getId() != null) {
            return vehicleRepository.findShadowByProductionSourceId(vehicle.getId()).orElse(vehicle);
        }
        if (!testData && vehicle.getProductionSourceId() != null) {
            return vehicleRepository.findById(vehicle.getProductionSourceId()).orElse(vehicle);
        }
        return vehicle;
    }

    /** Übernimmt App-Besatzung und Kurzbericht, sobald der Einsatzbericht-Entwurf existiert. */
    public void applyStoredIncidentData(long unitId, long alarmId) {
        repairDraftPersonnel(unitId, alarmId);
        syncCrewToDraftReport(unitId, alarmId);
        berichtRepository.findById(new EinsatzappBericht.Key(unitId, alarmId)).ifPresent(bericht -> {
            if (bericht.getKurzbericht() == null || bericht.getKurzbericht().isBlank()) {
                return;
            }
            draftReport(unitId, alarmId).ifPresent(report -> {
                if (report.getNotes() == null || report.getNotes().isBlank()) {
                    report.setNotes(bericht.getKurzbericht());
                    incidentReportRepository.save(report);
                }
            });
        });
    }

    private void syncCrewToDraftReport(long unitId, long alarmId) {
        Optional<IncidentReport> draft = draftReport(unitId, alarmId);
        if (draft.isEmpty()) {
            return;
        }
        IncidentReport report = draft.get();
        List<EinsatzappAlarmCrew> crew = crewRepository.findByUnitIdAndAlarmId(unitId, alarmId);
        List<IncidentReportPersonnel> personnel = incidentReportPersonnelRepository.findByIncidentReportId(report.getId());
        repairPersonnelRows(unitId, personnel);
        if (crew.isEmpty()) {
            return;
        }
        Map<Long, IncidentReportVehicle> reportVehicleByUnitVehicle = new HashMap<>();
        Map<String, IncidentReportVehicle> reportVehicleByName = new HashMap<>();
        for (IncidentReportVehicle row : incidentReportVehicleRepository.findByIncidentReportId(report.getId())) {
            if (row.getVehicle() != null) {
                reportVehicleByUnitVehicle.put(row.getVehicle().getId(), row);
                if (row.getVehicle().getProductionSourceId() != null) {
                    reportVehicleByUnitVehicle.putIfAbsent(row.getVehicle().getProductionSourceId(), row);
                }
            } else if (row.getVehicleName() != null) {
                reportVehicleByName.put(row.getVehicleName(), row);
            }
        }
        java.util.Set<Long> hiddenIds = new java.util.HashSet<>();
        for (EinsatzappAlarmHiddenPerson hidden : hiddenPersonRepository.findByUnitIdAndAlarmId(unitId, alarmId)) {
            hiddenIds.add(hidden.getPersonId());
        }
        for (EinsatzappAlarmCrew assignment : crew) {
            if (hiddenIds.contains(assignment.getPersonId())) {
                continue;
            }
            Person person = personRepository.findById(assignment.getPersonId()).orElse(null);
            if (person == null) {
                continue;
            }
            IncidentReportVehicle reportVehicle;
            if (IncidentCrewSupport.isVirtualSlot(assignment.getVehicleId())) {
                String slotName = IncidentCrewSupport.virtualSlotName(assignment.getVehicleId());
                reportVehicle = reportVehicleByName.get(slotName);
                if (reportVehicle == null) {
                    reportVehicle = new IncidentReportVehicle();
                    reportVehicle.setIncidentReport(report);
                    reportVehicle.setVehicle(null);
                    reportVehicle.setVehicleName(slotName);
                    reportVehicle.setInvolved(true);
                    reportVehicle = incidentReportVehicleRepository.save(reportVehicle);
                    reportVehicleByName.put(slotName, reportVehicle);
                }
            } else {
                Vehicle vehicle = vehicleRepository.findById(assignment.getVehicleId()).orElse(null);
                if (vehicle == null) {
                    continue;
                }
                reportVehicle = findReportVehicle(reportVehicleByUnitVehicle, vehicle);
                if (reportVehicle == null) {
                    reportVehicle = new IncidentReportVehicle();
                    reportVehicle.setIncidentReport(report);
                    reportVehicle.setVehicle(vehicle);
                    reportVehicle.setVehicleName(vehicle.getName());
                    reportVehicle.setInvolved(true);
                    reportVehicle = incidentReportVehicleRepository.save(reportVehicle);
                    reportVehicleByUnitVehicle.put(vehicle.getId(), reportVehicle);
                    if (vehicle.getProductionSourceId() != null) {
                        reportVehicleByUnitVehicle.putIfAbsent(vehicle.getProductionSourceId(), reportVehicle);
                    }
                } else if (!reportVehicle.isInvolved()) {
                    reportVehicle.setInvolved(true);
                    incidentReportVehicleRepository.save(reportVehicle);
                }
            }
            IncidentReportPersonnel row = findPersonnelRow(personnel, person);
            if (row == null) {
                row = new IncidentReportPersonnel();
                row.setIncidentReport(report);
                row.setSource(IncidentPersonnelSource.MANUAL);
                personnel.add(row);
            }
            row.setPerson(person);
            row.setDisplayName(person.anwesenheitDisplayName());
            String linkedUcr = VehicleTestPersonnelIds.ucrFor(person);
            if (linkedUcr != null) {
                row.setDiveraUcrId(linkedUcr);
            } else if (person.getDiveraUcrId() != null && !person.getDiveraUcrId().isBlank()) {
                row.setDiveraUcrId(person.getDiveraUcrId().trim());
            }
            row.setIncidentReportVehicle(reportVehicle);
            if (assignment.getVehicleRole() != null && !assignment.getVehicleRole().isBlank()) {
                try {
                    row.setVehicleRole(IncidentVehicleCrewRole.valueOf(assignment.getVehicleRole()));
                } catch (IllegalArgumentException ignored) {
                    row.setVehicleRole(null);
                }
            } else {
                row.setVehicleRole(null);
            }
            row.setUsesPa(assignment.isUsesPa());
            row.setUsesCsa(assignment.isUsesCsa());
            incidentReportPersonnelRepository.save(row);
        }
    }

    private Optional<IncidentReport> draftReport(long unitId, long alarmId) {
        Optional<IncidentReport> draft = incidentReportRepository
                .findByUnitIdAndDiveraAlarmId(unitId, alarmId, testModeService.isEnabled())
                .filter(report -> report.getStatus() == IncidentReportStatus.ENTWURF);
        if (draft.isPresent()) {
            return draft;
        }
        return incidentReportRepository
                .findByUnitIdAndDiveraAlarmId(unitId, alarmId, true)
                .filter(report -> report.getStatus() == IncidentReportStatus.ENTWURF);
    }

    private static IncidentReportVehicle findReportVehicle(
            Map<Long, IncidentReportVehicle> reportVehicleByUnitVehicle, Vehicle vehicle) {
        IncidentReportVehicle row = reportVehicleByUnitVehicle.get(vehicle.getId());
        if (row != null) {
            return row;
        }
        if (vehicle.getProductionSourceId() != null) {
            return reportVehicleByUnitVehicle.get(vehicle.getProductionSourceId());
        }
        return null;
    }

    private void repairDraftPersonnel(long unitId, long alarmId) {
        draftReport(unitId, alarmId).ifPresent(report ->
                repairPersonnelRows(unitId, incidentReportPersonnelRepository.findByIncidentReportId(report.getId())));
    }

    private void repairPersonnelRows(long unitId, List<IncidentReportPersonnel> personnel) {
        for (IncidentReportPersonnel row : personnel) {
            Person person = row.getPerson();
            if (person == null && row.getDiveraUcrId() != null && !row.getDiveraUcrId().isBlank()) {
                person = resolvePersonByUcr(unitId, row.getDiveraUcrId().trim());
            }
            if (person == null) {
                continue;
            }
            boolean changed = false;
            if (row.getPerson() == null || !samePerson(row.getPerson(), person)) {
                row.setPerson(person);
                changed = true;
            }
            String displayName = person.anwesenheitDisplayName();
            if (displayName != null
                    && !displayName.isBlank()
                    && (row.getDisplayName() == null
                            || row.getDisplayName().isBlank()
                            || row.getDisplayName().startsWith("DIVERA UCR "))) {
                row.setDisplayName(displayName);
                changed = true;
            }
            if (changed) {
                incidentReportPersonnelRepository.save(row);
            }
        }
    }

    private Person resolvePersonByUcr(long unitId, String ucr) {
        try {
            long ucrId = Long.parseLong(ucr);
            Long syntheticId = VehicleTestPersonnelIds.personIdFromSyntheticUcr(ucrId);
            if (syntheticId != null) {
                Person synthetic = personRepository.findById(syntheticId).orElse(null);
                if (synthetic != null
                        && synthetic.getAnonymizedAt() == null
                        && synthetic.getUnit() != null
                        && synthetic.getUnit().getId() == unitId) {
                    return preferFormPerson(synthetic);
                }
            }
        } catch (NumberFormatException ignored) {
            // weiter mit der gespeicherten UCR suchen
        }
        boolean testData = testModeService.isEnabled();
        Person match = personRepository.findByUnitIdAndDiveraUcrId(unitId, ucr, testData).orElse(null);
        if (match == null) {
            match = personRepository.findByUnitIdAndDiveraUcrId(unitId, ucr, !testData).orElse(null);
        }
        return match != null ? preferFormPerson(match) : null;
    }

    private EinsatzappAlarmCrew findCrewRow(long unitId, long alarmId, Person person) {
        Optional<EinsatzappAlarmCrew> direct =
                crewRepository.findByUnitIdAndAlarmIdAndPersonId(unitId, alarmId, person.getId());
        if (direct.isPresent()) {
            return direct.get();
        }
        if (person.getProductionSourceId() != null) {
            Optional<EinsatzappAlarmCrew> production = crewRepository.findByUnitIdAndAlarmIdAndPersonId(
                    unitId, alarmId, person.getProductionSourceId());
            if (production.isPresent()) {
                return production.get();
            }
        }
        Person shadow = personRepository.findShadowByProductionSourceId(person.getId()).orElse(null);
        if (shadow != null && shadow.getId() != null) {
            Optional<EinsatzappAlarmCrew> shadowCrew =
                    crewRepository.findByUnitIdAndAlarmIdAndPersonId(unitId, alarmId, shadow.getId());
            if (shadowCrew.isPresent()) {
                return shadowCrew.get();
            }
        }
        return new EinsatzappAlarmCrew();
    }

    private void rememberPersonIds(java.util.Set<Long> assignedPersonIds, Person person) {
        if (person == null || person.getId() == null) {
            return;
        }
        assignedPersonIds.add(person.getId());
        if (person.getProductionSourceId() != null) {
            assignedPersonIds.add(person.getProductionSourceId());
        }
        personRepository.findShadowByProductionSourceId(person.getId()).ifPresent(shadow -> {
            if (shadow.getId() != null) {
                assignedPersonIds.add(shadow.getId());
            }
        });
    }

    private Person preferFormPerson(Person person) {
        if (person == null) {
            return null;
        }
        boolean testData = testModeService.isEnabled();
        if (person.isTestData() == testData) {
            return person;
        }
        if (testData && person.getId() != null) {
            return personRepository.findShadowByProductionSourceId(person.getId()).orElse(person);
        }
        if (!testData && person.getProductionSourceId() != null) {
            return personRepository.findById(person.getProductionSourceId()).orElse(person);
        }
        return person;
    }

    private static IncidentReportPersonnel findPersonnelRow(List<IncidentReportPersonnel> personnel, Person person) {
        for (IncidentReportPersonnel row : personnel) {
            if (samePerson(row.getPerson(), person)) {
                return row;
            }
        }
        if (person.getDiveraUcrId() != null && !person.getDiveraUcrId().isBlank()) {
            String ucr = person.getDiveraUcrId().trim();
            for (IncidentReportPersonnel row : personnel) {
                if (row.getDiveraUcrId() != null && ucr.equals(row.getDiveraUcrId().trim())) {
                    return row;
                }
            }
        }
        String syntheticUcr = VehicleTestPersonnelIds.ucrFor(person);
        if (syntheticUcr != null) {
            for (IncidentReportPersonnel row : personnel) {
                if (row.getDiveraUcrId() != null && syntheticUcr.equals(row.getDiveraUcrId().trim())) {
                    return row;
                }
            }
        }
        return null;
    }

    private static boolean samePersonId(Person person, long personId) {
        if (person == null || person.getId() == null) {
            return false;
        }
        if (person.getId() == personId) {
            return true;
        }
        return person.getProductionSourceId() != null && person.getProductionSourceId() == personId;
    }

    private static boolean samePerson(Person left, Person right) {
        if (left == null || right == null || left.getId() == null || right.getId() == null) {
            return false;
        }
        if (left.getId().equals(right.getId())) {
            return true;
        }
        if (left.getProductionSourceId() != null && left.getProductionSourceId().equals(right.getId())) {
            return true;
        }
        return right.getProductionSourceId() != null && right.getProductionSourceId().equals(left.getId());
    }

    private List<VehicleStatus> vehicleStatuses(long unitId, List<Vehicle> vehicles, GeoPoint scene, GeoPoint station) {
        Map<Long, EinsatzappVehiclePosition> positions = new HashMap<>();
        for (EinsatzappVehiclePosition position : positionRepository.findByUnitId(unitId)) {
            positions.put(position.getVehicleId(), position);
        }
        Instant now = Instant.now();
        List<VehicleStatus> rows = new ArrayList<>();
        for (Vehicle vehicle : vehicles) {
            EinsatzappVehiclePosition position = positionFor(positions, vehicle);
            if (position == null || position.getUpdatedAt() == null) {
                rows.add(new VehicleStatus(vehicle.getId(), vehicle.getName(), "kein Standort", "noch keine Position", null, null, null));
                continue;
            }
            long age = Math.max(0, Duration.between(position.getUpdatedAt(), now).getSeconds());
            if (Duration.ofSeconds(age).compareTo(POSITION_STALE) > 0) {
                rows.add(new VehicleStatus(
                        vehicle.getId(), vehicle.getName(), "kein Standort", "Position zu alt", null, null, age));
                continue;
            }
            GeoPoint point = new GeoPoint(position.getLatitude(), position.getLongitude());
            String status;
            if (station != null && distanceMeters(point, station) <= STATION_RADIUS_M) {
                status = "an der Wache";
            } else if (scene != null && distanceMeters(point, scene) <= SCENE_RADIUS_M) {
                status = "am Einsatzort";
            } else {
                status = "unterwegs";
            }
            rows.add(new VehicleStatus(
                    vehicle.getId(),
                    vehicle.getName(),
                    status,
                    age < 15 ? "gerade eben" : "vor " + age + " Sekunden",
                    position.getLatitude(),
                    position.getLongitude(),
                    age));
        }
        return rows;
    }

    private DiveraAlarmSummary findAlarm(long unitId, long alarmId) {
        DiveraAlarmsResponse response = diveraService.getAlarmsForUnit(unitId);
        if (response.alarms() == null) {
            return null;
        }
        return response.alarms().stream().filter(alarm -> alarm.id() == alarmId).findFirst().orElse(null);
    }

    private void requireAlarm(long unitId, long alarmId) {
        if (findAlarm(unitId, alarmId) == null) {
            throw new IllegalArgumentException("Einsatz nicht gefunden");
        }
    }

    private List<Person> activePersons(long unitId, boolean testData) {
        if (!testData) {
            return personRepository.findActiveByUnitId(unitId, false);
        }
        return TestModeDataMerge.mergeByProductionSource(
                personRepository.findActiveByUnitId(unitId, false),
                personRepository.findActiveByUnitId(unitId, true),
                Person::getProductionSourceId,
                Person::getId,
                Comparator.comparing(Person::getLastName).thenComparing(Person::getFirstName));
    }

    private List<Vehicle> activeVehicles(long unitId, boolean testData) {
        List<Vehicle> vehicles;
        if (!testData) {
            vehicles = vehicleRepository.findByUnitIdAndTestDataOrderBySortOrderAscNameAsc(unitId, false);
        } else {
            vehicles = TestModeDataMerge.mergeByProductionSource(
                    vehicleRepository.findByUnitIdAndTestDataOrderBySortOrderAscNameAsc(unitId, false),
                    vehicleRepository.findByUnitIdAndTestDataOrderBySortOrderAscNameAsc(unitId, true),
                    Vehicle::getProductionSourceId,
                    Vehicle::getId,
                    Comparator.comparing(Vehicle::getSortOrder).thenComparing(Vehicle::getName));
        }
        return vehicles.stream().filter(Vehicle::isActive).filter(Vehicle::isEinsatzappVisible).toList();
    }

    private Vehicle matchVehicle(AppUserDetails actor, List<Vehicle> vehicles) {
        if (actor == null) {
            return null;
        }
        if (actor.getUserId() != null) {
            User account = userRepository.findByIdWithUnitAndVehicle(actor.getUserId()).orElse(null);
            if (account != null && account.getVehicle() != null) {
                long linkedId = account.getVehicle().getId();
                for (Vehicle vehicle : vehicles) {
                    if (vehicle.getId() != null && vehicle.getId() == linkedId) {
                        return vehicle;
                    }
                    if (vehicle.getProductionSourceId() != null && vehicle.getProductionSourceId() == linkedId) {
                        return vehicle;
                    }
                }
            }
        }
        String display = normalize(actor.getDisplayName());
        String username = normalize(actor.getUsername());
        for (Vehicle vehicle : vehicles) {
            String name = normalize(vehicle.getName());
            if (!name.isEmpty() && (name.equals(display) || name.equals(username))) {
                return vehicle;
            }
        }
        return null;
    }

    private Vehicle linkedVehicle(AppUserDetails actor, long unitId) {
        if (actor == null || actor.getUserId() == null) {
            return null;
        }
        User account = userRepository.findByIdWithUnitAndVehicle(actor.getUserId()).orElse(null);
        if (account == null || account.getVehicle() == null || !account.getVehicle().isActive()) {
            return null;
        }
        if (account.getVehicle().getUnit() == null || account.getVehicle().getUnit().getId() != unitId) {
            return null;
        }
        return account.getVehicle();
    }

    private EinsatzappVehiclePosition positionFor(
            Map<Long, EinsatzappVehiclePosition> positions, Vehicle vehicle) {
        EinsatzappVehiclePosition position = positions.get(vehicle.getId());
        if (position == null && vehicle.getProductionSourceId() != null) {
            position = positions.get(vehicle.getProductionSourceId());
        }
        return position;
    }

    private long visiblePersonId(
            long storedId, Map<Long, Person> personById, Map<Long, Person> personByProductionSource) {
        if (personById.containsKey(storedId)) {
            return storedId;
        }
        Person shadow = personByProductionSource.get(storedId);
        if (shadow != null && shadow.getId() != null) {
            return shadow.getId();
        }
        return personRepository
                .findById(storedId)
                .map(Person::getProductionSourceId)
                .filter(personById::containsKey)
                .orElse(storedId);
    }

    private long visibleVehicleId(long storedId, List<Vehicle> vehicles) {
        for (Vehicle vehicle : vehicles) {
            if (vehicle.getId() != null && vehicle.getId() == storedId) {
                return storedId;
            }
            if (vehicle.getProductionSourceId() != null && vehicle.getProductionSourceId() == storedId) {
                return vehicle.getId();
            }
        }
        return storedId;
    }

    private String vehicleLabelFor(AppUserDetails actor, long unitId) {
        Vehicle vehicle = matchVehicle(actor, activeVehicles(unitId, testModeService.isEnabled()));
        if (vehicle != null) {
            return vehicle.getName();
        }
        return actor != null ? actor.getDisplayName() : null;
    }

    private GeoPoint stationPoint(long unitId) {
        Unit unit = unitRepository.findById(unitId).orElse(null);
        if (unit == null) {
            return null;
        }
        String address = ((unit.getStreet() != null ? unit.getStreet() : "") + " "
                        + (unit.getPostalCity() != null ? unit.getPostalCity() : ""))
                .trim();
        return geocode(address);
    }

    private GeoPoint geocode(String address) {
        if (address == null || address.isBlank()) {
            return null;
        }
        String key = address.trim().toLowerCase(Locale.ROOT);
        GeoPoint cached = geocodeCache.get(key);
        if (cached != null) {
            return cached;
        }
        try {
            String url = "https://nominatim.openstreetmap.org/search?format=json&limit=1&q="
                    + URLEncoder.encode(address.trim(), StandardCharsets.UTF_8);
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(5))
                    .header("User-Agent", "FeuerwehrManager-EinsatzApp/1.0")
                    .GET()
                    .build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                return null;
            }
            JsonNode root = objectMapper.readTree(response.body());
            if (!root.isArray() || root.isEmpty()) {
                return null;
            }
            GeoPoint point = new GeoPoint(root.get(0).path("lat").asDouble(), root.get(0).path("lon").asDouble());
            geocodeCache.put(key, point);
            return point;
        } catch (Exception e) {
            return null;
        }
    }

    private void deleteMatchingReportAttachments(
            long unitId, long alarmId, String filename, long fileSize, Instant createdAt) {
        Optional<IncidentReport> report = linkedReport(unitId, alarmId);
        if (report.isEmpty() || report.get().getStatus() == IncidentReportStatus.ARCHIVIERT) {
            return;
        }
        long reportId = report.get().getId();
        List<IncidentAttachmentDto> attachments;
        try {
            attachments = attachmentService.list(unitId, reportId);
        } catch (RuntimeException ignored) {
            return;
        }
        IncidentAttachmentDto match = bestAttachmentMatch(attachments, filename, fileSize, createdAt);
        if (match == null) {
            return;
        }
        try {
            attachmentService.delete(unitId, reportId, match.id());
        } catch (RuntimeException ignored) {
            // App-Foto ist bereits entfernt; Bericht bleibt ggf. unverändert.
        }
    }

    private Optional<IncidentReport> linkedReport(long unitId, long alarmId) {
        Optional<IncidentReport> report = incidentReportRepository
                .findByUnitIdAndDiveraAlarmId(unitId, alarmId, testModeService.isEnabled());
        if (report.isPresent()) {
            return report;
        }
        return incidentReportRepository.findByUnitIdAndDiveraAlarmId(unitId, alarmId, true);
    }

    private EinsatzappBerichtPhoto bestPhotoMatch(
            List<EinsatzappBerichtPhoto> photos,
            String filename,
            long fileSize,
            Instant createdAt,
            long unitId,
            long alarmId) {
        List<EinsatzappBerichtPhoto> named = photos.stream()
                .filter(photo -> filename != null && filename.equalsIgnoreCase(photo.getOriginalName()))
                .toList();
        List<EinsatzappBerichtPhoto> candidates = named.isEmpty() ? photos : named;
        EinsatzappBerichtPhoto best = null;
        long bestScore = Long.MAX_VALUE;
        for (EinsatzappBerichtPhoto photo : candidates) {
            long size = photoFileSize(unitId, alarmId, photo);
            if (named.isEmpty() && fileSize > 0 && size != fileSize) {
                continue;
            }
            long score = matchScore(size, fileSize, photo.getCreatedAt(), createdAt);
            if (best == null || score < bestScore) {
                best = photo;
                bestScore = score;
            }
        }
        if (best == null) {
            return null;
        }
        if (named.isEmpty() && fileSize > 0 && photoFileSize(unitId, alarmId, best) != fileSize) {
            return null;
        }
        return best;
    }

    private static IncidentAttachmentDto bestAttachmentMatch(
            List<IncidentAttachmentDto> attachments, String filename, long fileSize, Instant createdAt) {
        List<IncidentAttachmentDto> named = attachments.stream()
                .filter(item -> filename != null && filename.equalsIgnoreCase(item.filename()))
                .toList();
        List<IncidentAttachmentDto> candidates = named.isEmpty() ? attachments : named;
        IncidentAttachmentDto best = null;
        long bestScore = Long.MAX_VALUE;
        for (IncidentAttachmentDto item : candidates) {
            if (named.isEmpty() && fileSize > 0 && item.fileSize() != fileSize) {
                continue;
            }
            if (item.mimeType() == null || !item.mimeType().startsWith("image/")) {
                continue;
            }
            long score = matchScore(item.fileSize(), fileSize, item.createdAt(), createdAt);
            if (best == null || score < bestScore) {
                best = item;
                bestScore = score;
            }
        }
        return best;
    }

    private long photoFileSize(long unitId, long alarmId, EinsatzappBerichtPhoto photo) {
        try {
            Path path = photoDir(unitId, alarmId).resolve(photo.getStoredName());
            return Files.isRegularFile(path) ? Files.size(path) : -1L;
        } catch (IOException e) {
            return -1L;
        }
    }

    private static long matchScore(long size, long expectedSize, Instant createdAt, Instant expectedCreatedAt) {
        long sizePenalty = expectedSize > 0 && size >= 0 && size != expectedSize ? 1_000_000_000L : 0L;
        long timePenalty = 0L;
        if (createdAt != null && expectedCreatedAt != null) {
            timePenalty = Math.abs(createdAt.toEpochMilli() - expectedCreatedAt.toEpochMilli());
        }
        return sizePenalty + timePenalty;
    }

    private Path photoDir(long unitId, long alarmId) {
        return Path.of(storageProperties.getDataDir(), "einsatzapp", "alarms", String.valueOf(unitId), String.valueOf(alarmId));
    }

    private static String statusLabel(String statusId, Map<String, String> labels) {
        if (statusId == null || statusId.isBlank()) {
            return "Rückmeldung";
        }
        String label = labels.get(statusId);
        return label != null && !label.isBlank() ? label : "Rückmeldung";
    }

    private static boolean isUnavailable(String label) {
        if (label == null) {
            return false;
        }
        String normalized = label.toLowerCase(Locale.GERMAN).replace("ü", "ue");
        return normalized.contains("nicht") && normalized.contains("verfugbar")
                || normalized.contains("nicht verfuegbar")
                || normalized.contains("nicht verfügbar");
    }

    private static Person resolveHitPerson(
            DiveraPersonnelHit hit,
            Map<String, Person> personByUcr,
            Map<Long, Person> personById,
            Map<Long, Person> personByProductionSource) {
        if (hit == null || hit.ucrId() == null) {
            return null;
        }
        Person person = personByUcr.get(hit.ucrId());
        if (person != null) {
            return person;
        }
        Long syntheticId = VehicleTestPersonnelIds.personIdFromSyntheticUcr(hit.ucrId());
        if (syntheticId == null) {
            return null;
        }
        person = personById.get(syntheticId);
        if (person != null) {
            return person;
        }
        return personByProductionSource.get(syntheticId);
    }

    private static String tabletName(Person person) {
        String name = person.anwesenheitDisplayName();
        return name == null || name.isBlank() ? person.displayName() : name;
    }

    private PersonHit personHit(
            Person person,
            String statusLabel,
            boolean unavailable,
            Long vehicleId,
            EinsatzappAlarmCrew crew,
            Map<Long, Vehicle> vehicleById,
            java.util.Set<Long> paEligible,
            java.util.Set<Long> csaEligible) {
        String vehicleName = null;
        if (vehicleId != null) {
            if (IncidentCrewSupport.isVirtualSlot(vehicleId)) {
                vehicleName = IncidentCrewSupport.virtualSlotName(vehicleId);
            } else {
                Vehicle vehicle = vehicleById.get(vehicleId);
                vehicleName = vehicle != null ? vehicle.getName() : null;
            }
        }
        return new PersonHit(
                person.getId(),
                tabletName(person),
                statusLabel,
                unavailable,
                vehicleId,
                vehicleName,
                crew != null ? crew.getVehicleRole() : null,
                crew != null && crew.isUsesPa(),
                crew != null && crew.isUsesCsa(),
                isEligible(person, paEligible),
                isEligible(person, csaEligible));
    }

    private static java.util.Set<Long> expandEligiblePersonIds(List<Person> persons, java.util.Set<Long> eligibleIds) {
        java.util.Set<Long> expanded = new java.util.HashSet<>();
        if (eligibleIds != null) {
            expanded.addAll(eligibleIds);
        }
        if (persons == null) {
            return expanded;
        }
        for (Person person : persons) {
            if (person.getId() == null) {
                continue;
            }
            if (expanded.contains(person.getId())
                    || (person.getProductionSourceId() != null && expanded.contains(person.getProductionSourceId()))) {
                expanded.add(person.getId());
                if (person.getProductionSourceId() != null) {
                    expanded.add(person.getProductionSourceId());
                }
            }
        }
        return expanded;
    }

    private boolean isPaOrCsaEligible(Person person, java.util.Set<Long> eligibleIds) {
        if (isEligible(person, eligibleIds)) {
            return true;
        }
        if (person == null || person.getId() == null || eligibleIds == null) {
            return false;
        }
        Person shadow = personRepository.findShadowByProductionSourceId(person.getId()).orElse(null);
        if (isEligible(shadow, eligibleIds)) {
            return true;
        }
        if (person.getProductionSourceId() != null) {
            Person production = personRepository.findById(person.getProductionSourceId()).orElse(null);
            return isEligible(production, eligibleIds);
        }
        return false;
    }

    private static boolean isEligible(Person person, java.util.Set<Long> eligibleIds) {
        if (person == null || eligibleIds == null) {
            return false;
        }
        if (eligibleIds.contains(person.getId())) {
            return true;
        }
        return person.getProductionSourceId() != null && eligibleIds.contains(person.getProductionSourceId());
    }

    private static List<Person> crewForSlot(
            long slotId, Map<Long, Long> vehicleByPerson, Map<Long, Person> personById) {
        List<Person> crew = new ArrayList<>();
        for (Map.Entry<Long, Long> entry : vehicleByPerson.entrySet()) {
            if (entry.getValue() != null && entry.getValue() == slotId) {
                Person person = personById.get(entry.getKey());
                if (person != null) {
                    crew.add(person);
                }
            }
        }
        return crew;
    }

    private EinsatzappAlarmCrew requireAssignedCrew(long unitId, long alarmId, long personId) {
        return crewRepository
                .findByUnitIdAndAlarmIdAndPersonId(unitId, alarmId, personId)
                .orElseThrow(() -> new IllegalArgumentException("Person ist noch keinem Fahrzeug zugeordnet"));
    }

    private void clearReportAssignment(long unitId, long alarmId, long personId) {
        draftReport(unitId, alarmId).ifPresent(report -> {
            for (IncidentReportPersonnel row : incidentReportPersonnelRepository.findByIncidentReportId(report.getId())) {
                if (row.getPerson() != null && samePersonId(row.getPerson(), personId)) {
                    row.setIncidentReportVehicle(null);
                    row.setVehicleRole(null);
                    row.setUsesPa(false);
                    row.setUsesCsa(false);
                    incidentReportPersonnelRepository.save(row);
                }
            }
        });
    }

    private static String normalize(String value) {
        if (value == null) {
            return "";
        }
        return value.toLowerCase(Locale.ROOT).replaceAll("\\s+", "");
    }

    private static String extension(String original, String contentType) {
        String lower = original.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".png") || contentType.equals("image/png")) {
            return ".png";
        }
        if (lower.endsWith(".webp") || contentType.equals("image/webp")) {
            return ".webp";
        }
        return ".jpg";
    }

    private static double distanceMeters(GeoPoint a, GeoPoint b) {
        double earth = 6371000;
        double dLat = Math.toRadians(b.lat() - a.lat());
        double dLng = Math.toRadians(b.lng() - a.lng());
        double sinLat = Math.sin(dLat / 2);
        double sinLng = Math.sin(dLng / 2);
        double h = sinLat * sinLat
                + Math.cos(Math.toRadians(a.lat())) * Math.cos(Math.toRadians(b.lat())) * sinLng * sinLng;
        return 2 * earth * Math.asin(Math.min(1, Math.sqrt(h)));
    }
}
