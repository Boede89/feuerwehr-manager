package de.feuerwehr.manager.einsatzapp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import de.feuerwehr.manager.berichte.Besatzungsstaerke;
import de.feuerwehr.manager.berichte.EinsatzberichtAttachmentService;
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

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(4)).build();
    private final Map<String, GeoPoint> geocodeCache = new ConcurrentHashMap<>();

    public record GeoPoint(double lat, double lng) {}

    public record PersonHit(
            long personId, String name, String statusLabel, boolean unavailable, Long vehicleId, String vehicleName) {}

    public record RosterPerson(long personId, String name, String hint) {}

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
            List<PhotoRow> photos) {

        public static IncidentView fail(String message) {
            return new IncidentView(
                    false, message, 0, null, null, null, null, null, null, 0, false, null, null, null, null, "0/0/0/0",
                    List.of(), List.of(), List.of(), List.of(), List.of(), null, List.of());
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
        Map<Long, Long> vehicleByPerson = new HashMap<>();
        for (EinsatzappAlarmCrew crew : crewRepository.findByUnitIdAndAlarmId(unitId, alarmId)) {
            vehicleByPerson.put(crew.getPersonId(), visibleVehicleId(crew.getVehicleId(), vehicles));
        }

        List<PersonHit> responses = new ArrayList<>();
        if (details != null && details.answeredHits() != null) {
            for (DiveraPersonnelHit hit : details.answeredHits()) {
                Person person = resolveHitPerson(hit, personByUcr, personById, personByProductionSource);
                if (person == null) {
                    continue;
                }
                String label = statusLabel(hit.statusId(), statusLabels);
                boolean unavailable = isUnavailable(label);
                Long vehicleId = vehicleByPerson.get(person.getId());
                Vehicle vehicle = vehicleId != null ? vehicleById.get(vehicleId) : null;
                responses.add(new PersonHit(
                        person.getId(),
                        tabletName(person),
                        label,
                        unavailable,
                        vehicleId,
                        vehicle != null ? vehicle.getName() : null));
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
            Vehicle vehicle = vehicleById.get(entry.getValue());
            responses.add(new PersonHit(
                    person.getId(),
                    tabletName(person),
                    "manuell",
                    false,
                    entry.getValue(),
                    vehicle != null ? vehicle.getName() : null));
        }

        List<RosterPerson> roster = new ArrayList<>();
        Map<Long, String> responseLabel = new HashMap<>();
        for (PersonHit hit : responses) {
            responseLabel.put(hit.personId(), hit.unavailable() ? "nicht verfügbar" : hit.statusLabel());
        }
        for (Person person : persons) {
            String hint = responseLabel.getOrDefault(person.getId(), "ohne Rückmeldung");
            roster.add(new RosterPerson(person.getId(), tabletName(person), hint));
        }

        List<VehicleTile> tiles = new ArrayList<>();
        List<Person> allAssigned = new ArrayList<>();
        for (Vehicle vehicle : vehicles) {
            List<Person> crew = new ArrayList<>();
            for (Map.Entry<Long, Long> entry : vehicleByPerson.entrySet()) {
                if (entry.getValue().equals(vehicle.getId())) {
                    Person person = personById.get(entry.getKey());
                    if (person != null) {
                        crew.add(person);
                    }
                }
            }
            allAssigned.addAll(crew);
            tiles.add(new VehicleTile(vehicle.getId(), vehicle.getName(), Besatzungsstaerke.format(crew)));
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
                photos);
    }

    @Transactional
    public void assign(long unitId, long alarmId, long personId, long vehicleId) {
        requireAlarm(unitId, alarmId);
        Person person = personRepository
                .findById(personId)
                .filter(p -> p.getUnit() != null && p.getUnit().getId() == unitId)
                .orElseThrow(() -> new IllegalArgumentException("Person nicht gefunden"));
        Vehicle vehicle = vehicleRepository
                .findById(vehicleId)
                .filter(v -> v.getUnit() != null && v.getUnit().getId() == unitId && v.isActive())
                .orElseThrow(() -> new IllegalArgumentException("Fahrzeug nicht gefunden"));
        EinsatzappAlarmCrew row = crewRepository
                .findByUnitIdAndAlarmIdAndPersonId(unitId, alarmId, person.getId())
                .orElseGet(EinsatzappAlarmCrew::new);
        row.setUnitId(unitId);
        row.setAlarmId(alarmId);
        row.setPersonId(person.getId());
        row.setVehicleId(vehicle.getId());
        crewRepository.save(row);
        syncCrewToDraftReport(unitId, alarmId);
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
        return new PhotoRow(photo.getId(), photo.getOriginalName());
    }

    @Transactional
    public void deletePhoto(long unitId, long alarmId, long photoId) {
        EinsatzappBerichtPhoto photo = photoRepository
                .findByIdAndUnitIdAndAlarmId(photoId, unitId, alarmId)
                .orElseThrow(() -> new IllegalArgumentException("Bild nicht gefunden"));
        try {
            Files.deleteIfExists(photoDir(unitId, alarmId).resolve(photo.getStoredName()));
        } catch (IOException ignored) {
            // Datenbankeintrag trotzdem entfernen.
        }
        photoRepository.delete(photo);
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
        rueckmeldungRepository.deleteByUnitIdAndAlarmId(unitId, alarmId);
        berichtRepository.findById(new EinsatzappBericht.Key(unitId, alarmId)).ifPresent(berichtRepository::delete);
    }

    /** Übernimmt App-Besatzung und Kurzbericht, sobald der Einsatzbericht-Entwurf existiert. */
    public void applyStoredIncidentData(long unitId, long alarmId) {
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
        if (crew.isEmpty()) {
            return;
        }
        Map<Long, IncidentReportVehicle> reportVehicleByUnitVehicle = new HashMap<>();
        for (IncidentReportVehicle row : incidentReportVehicleRepository.findByIncidentReportId(report.getId())) {
            if (row.getVehicle() != null) {
                reportVehicleByUnitVehicle.put(row.getVehicle().getId(), row);
            }
        }
        List<IncidentReportPersonnel> personnel = incidentReportPersonnelRepository.findByIncidentReportId(report.getId());
        for (EinsatzappAlarmCrew assignment : crew) {
            Vehicle vehicle = vehicleRepository.findById(assignment.getVehicleId()).orElse(null);
            Person person = personRepository.findById(assignment.getPersonId()).orElse(null);
            if (vehicle == null || person == null) {
                continue;
            }
            IncidentReportVehicle reportVehicle = reportVehicleByUnitVehicle.get(vehicle.getId());
            if (reportVehicle == null) {
                reportVehicle = new IncidentReportVehicle();
                reportVehicle.setIncidentReport(report);
                reportVehicle.setVehicle(vehicle);
                reportVehicle.setVehicleName(vehicle.getName());
                reportVehicle.setInvolved(true);
                reportVehicle = incidentReportVehicleRepository.save(reportVehicle);
                reportVehicleByUnitVehicle.put(vehicle.getId(), reportVehicle);
            } else if (!reportVehicle.isInvolved()) {
                reportVehicle.setInvolved(true);
                incidentReportVehicleRepository.save(reportVehicle);
            }
            IncidentReportPersonnel row = personnel.stream()
                    .filter(p -> p.getPerson() != null && p.getPerson().getId().equals(person.getId()))
                    .findFirst()
                    .orElse(null);
            if (row == null) {
                row = new IncidentReportPersonnel();
                row.setIncidentReport(report);
                row.setPerson(person);
                row.setDisplayName(person.displayName());
                row.setSource(IncidentPersonnelSource.MANUAL);
                personnel.add(row);
            }
            row.setIncidentReportVehicle(reportVehicle);
            incidentReportPersonnelRepository.save(row);
        }
    }

    private Optional<IncidentReport> draftReport(long unitId, long alarmId) {
        return incidentReportRepository
                .findByUnitIdAndDiveraAlarmId(unitId, alarmId, testModeService.isEnabled())
                .filter(report -> report.getStatus() == IncidentReportStatus.ENTWURF);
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
        return vehicles.stream().filter(Vehicle::isActive).toList();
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
        String first = person.getFirstName() != null ? person.getFirstName().trim() : "";
        String last = person.getLastName() != null ? person.getLastName().trim() : "";
        String name = (first + " " + last).trim();
        return name.isEmpty() ? person.displayName() : name;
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
