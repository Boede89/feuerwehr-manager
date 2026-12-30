package de.feuerwehr.manager.einsatzapp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import de.feuerwehr.manager.berichte.EinsatzberichtService;
import de.feuerwehr.manager.berichte.IncidentReport;
import de.feuerwehr.manager.berichte.UnitAddressSupport;
import de.feuerwehr.manager.berichte.UnitAddressSupport.UnitAddress;
import de.feuerwehr.manager.divera.DiveraAlarmDetailsMapper;
import de.feuerwehr.manager.divera.DiveraAlarmDetailsMapper.DiveraAlarmDetails;
import de.feuerwehr.manager.divera.DiveraAlarmSummary;
import de.feuerwehr.manager.divera.DiveraMappingService;
import de.feuerwehr.manager.divera.UnitDiveraStatusId;
import de.feuerwehr.manager.personal.Person;
import de.feuerwehr.manager.personal.PersonRepository;
import de.feuerwehr.manager.security.AccessControlService;
import de.feuerwehr.manager.security.AppUserDetails;
import de.feuerwehr.manager.settings.TestModeDataMerge;
import de.feuerwehr.manager.settings.TestModeService;
import de.feuerwehr.manager.unit.Unit;
import de.feuerwehr.manager.unit.UnitRepository;
import de.feuerwehr.manager.user.User;
import de.feuerwehr.manager.user.UserRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class EinsatzAppVehicleTestAlarmService {

    public static final long ALARM_ID_BASE = 8_100_000_000L;
    private static final String[] RANDOM_TITLES = {
        "B1 Zimmerbrand",
        "B2 Dachstuhlbrand",
        "B3 Flächenbrand",
        "THL Verkehrsunfall",
        "THL Person in Notlage",
        "H1 Hilfeleistung klein"
    };
    private static final String[] RANDOM_TEXTS = {
        "Rauchentwicklung aus einem Wohnhaus.",
        "Verkehrsunfall mit eingeklemmter Person.",
        "Unklare Rauchentwicklung, Anwohner vor Ort.",
        "Ölspur nach Verkehrsunfall.",
        "Person hinter verschlossener Tür, Nachbarn alarmieren."
    };
    private static final String[] RANDOM_STREETS = {
        "Hauptstraße",
        "Kirchstraße",
        "Gartenstraße",
        "Bahnhofstraße",
        "Dorfstraße",
        "Amerner Straße",
        "Boisheimer Straße",
        "Lange Straße",
        "Antoniusstraße",
        "Hermann-Löns-Straße",
        "Felderseite",
        "Kockskamp",
        "Geneschen"
    };
    private static final String[] RANDOM_REPORTERS = {
        "M. Schneider", "A. Hoffmann", "K. Becker", "S. Wagner", "T. Richter"
    };

    private final EinsatzappVehicleTestAlarmRepository repository;
    private final UnitRepository unitRepository;
    private final UserRepository userRepository;
    private final PersonRepository personRepository;
    private final DiveraMappingService diveraMappingService;
    private final TestModeService testModeService;
    private final AccessControlService accessControlService;
    private final EinsatzberichtService einsatzberichtService;
    private final EinsatzAppPushService einsatzAppPushService;
    private final EinsatzAppIncidentService einsatzAppIncidentService;
    private final EinsatzAppSettingsService einsatzAppSettingsService;
    private final ObjectMapper objectMapper;

    public record VehicleOption(long vehicleId, String vehicleName, String username) {}

    public record StartRequest(
            boolean randomData,
            String title,
            String text,
            String street,
            String houseNumber,
            String reporterName,
            String reporterPhone,
            List<Long> vehicleIds) {}

    public record StartedAlarm(EinsatzappVehicleTestAlarm alarm, Long reportId, String reportNumber) {}

    @Transactional(readOnly = true)
    public List<VehicleOption> listTargetVehicles(long unitId) {
        List<VehicleOption> options = new ArrayList<>();
        for (User user : userRepository.findVehicleAccountsByUnitId(unitId)) {
            if (!user.isActive() || user.getVehicle() == null) {
                continue;
            }
            options.add(new VehicleOption(user.getVehicle().getId(), user.getVehicle().getName(), user.getUsername()));
        }
        return options;
    }

    @Transactional(readOnly = true)
    public List<EinsatzappVehicleTestAlarm> listOpen(long unitId) {
        return repository.findByUnitIdAndClosedFalseOrderByCreatedAtDesc(unitId);
    }

    @Transactional(readOnly = true)
    public List<DiveraAlarmSummary> listOpenSummaries(long unitId) {
        return repository.findByUnitIdAndClosedFalseOrderByCreatedAtDesc(unitId).stream()
                .map(this::toSummary)
                .toList();
    }

    @Transactional(readOnly = true)
    public Optional<DiveraAlarmDetails> findDetails(long unitId, long alarmId) {
        return repository.findByUnitIdAndAlarmId(unitId, alarmId).flatMap(this::toDetails);
    }

    @Transactional
    public void ensureRandomResponses(long unitId, long alarmId) {
        if (alarmId < ALARM_ID_BASE) {
            return;
        }
        repository.findByUnitIdAndAlarmId(unitId, alarmId).ifPresent(alarm -> {
            if (alarm.isClosed()) {
                return;
            }
            if (hasPersonnelResponses(alarm)) {
                return;
            }
            alarm.setRawJson(buildPayload(alarm, unitId));
            repository.save(alarm);
        });
    }

    @Transactional
    public StartedAlarm start(long unitId, StartRequest request, AppUserDetails actor) {
        accessControlService.requireAdminLevel(actor);
        accessControlService.requireUnitAccess(actor, unitId);
        Unit unit = unitRepository
                .findById(unitId)
                .orElseThrow(() -> new IllegalArgumentException("Einheit nicht gefunden"));
        UnitAddress unitAddress = UnitAddressSupport.fromUnit(unit);
        if (isBlank(unitAddress.location())) {
            throw new IllegalArgumentException(
                    "Für die Einheit ist kein Ort hinterlegt. Bitte zuerst die Einheitsadresse pflegen.");
        }
        Set<Long> vehicleIds = resolveVehicleIds(unitId, request.vehicleIds());
        if (vehicleIds.isEmpty()) {
            throw new IllegalArgumentException("Bitte mindestens ein Fahrzeug auswählen.");
        }

        boolean random = request.randomData();
        String title = random ? pick(RANDOM_TITLES) : required(request.title(), "Bitte ein Stichwort eingeben.");
        String text = random ? pick(RANDOM_TEXTS) : blankToNull(request.text());
        String street = random ? pick(RANDOM_STREETS) : required(request.street(), "Bitte eine Straße eingeben.");
        String houseNumber = random
                ? String.valueOf(ThreadLocalRandom.current().nextInt(1, 80))
                : blankToNull(request.houseNumber());
        String reporterName = random ? pick(RANDOM_REPORTERS) : blankToNull(request.reporterName());
        String reporterPhone = blankToNull(request.reporterPhone());
        if (reporterPhone != null) {
            einsatzAppSettingsService.saveTestAlarmPhone(unitId, reporterPhone);
        } else {
            reporterPhone = blankToNull(einsatzAppSettingsService.testAlarmPhone(unitId));
        }
        if (reporterPhone == null) {
            reporterPhone = random ? randomPhone() : null;
        }
        String city = unitAddress.location().trim();
        String postalCode = blankToNull(unitAddress.postalCode());
        String district = blankToNull(unitAddress.district());
        String address = formatAddress(street, houseNumber, postalCode, city);

        long now = Instant.now().getEpochSecond();
        EinsatzappVehicleTestAlarm alarm = new EinsatzappVehicleTestAlarm();
        alarm.setUnit(unit);
        alarm.setAlarmId(0);
        alarm.setTitle(title);
        alarm.setAlarmText(text);
        alarm.setAddress(address);
        alarm.setStreet(street);
        alarm.setHouseNumber(houseNumber);
        alarm.setPostalCode(postalCode);
        alarm.setCity(city);
        alarm.setDistrict(district);
        alarm.setReporterName(reporterName);
        alarm.setReporterPhone(reporterPhone);
        alarm.setVehicleIds(joinIds(vehicleIds));
        alarm.setDateEpochSeconds(now);
        alarm.setTsCreateSeconds(now);
        alarm.setClosed(false);
        alarm.setRawJson("{}");
        EinsatzappVehicleTestAlarm saved = repository.saveAndFlush(alarm);
        saved.setAlarmId(ALARM_ID_BASE + saved.getId());
        saved.setRawJson(buildPayload(saved, unitId));
        saved = repository.save(saved);

        DiveraAlarmDetails details = toDetails(saved)
                .orElseThrow(() -> new IllegalArgumentException("Testalarm konnte nicht aufgebaut werden."));
        IncidentReport report = einsatzberichtService.createDraftFromVehicleTestAlarm(unitId, details, vehicleIds);
        saved.setReportId(report.getId());
        repository.save(saved);
        einsatzAppIncidentService.applyStoredIncidentData(unitId, saved.getAlarmId());
        einsatzAppPushService.dispatchVehicleTestAlarm(unitId, details, vehicleIds);
        return new StartedAlarm(saved, report.getId(), report.getIncidentNumber());
    }

    @Transactional
    public void close(long unitId, long recordId, AppUserDetails actor) {
        accessControlService.requireAdminLevel(actor);
        accessControlService.requireUnitAccess(actor, unitId);
        EinsatzappVehicleTestAlarm alarm = repository
                .findByIdAndUnitId(recordId, unitId)
                .orElseThrow(() -> new IllegalArgumentException("Testalarm nicht gefunden"));
        if (!alarm.isClosed()) {
            alarm.setClosed(true);
            alarm.setClosedAt(Instant.now());
            repository.save(alarm);
        }
        einsatzberichtService.deleteVehicleTestAlarmReport(unitId, alarm.getAlarmId(), alarm.getReportId());
        einsatzAppIncidentService.deleteAlarmData(unitId, alarm.getAlarmId());
        alarm.setReportId(null);
        repository.save(alarm);
    }

    public DiveraAlarmSummary toSummary(EinsatzappVehicleTestAlarm alarm) {
        return DiveraAlarmSummary.fromTestAlarm(
                alarm.getAlarmId(),
                alarm.getId(),
                alarm.getTitle(),
                alarm.getAlarmText(),
                alarm.getAddress(),
                alarm.getDateEpochSeconds(),
                alarm.getTsCreateSeconds(),
                alarm.isClosed());
    }

    private Optional<DiveraAlarmDetails> toDetails(EinsatzappVehicleTestAlarm alarm) {
        try {
            return DiveraAlarmDetailsMapper.fromWebhookJson(objectMapper.readTree(alarm.getRawJson()));
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    private String buildPayload(EinsatzappVehicleTestAlarm alarm, long unitId) {
        try {
            ObjectNode root = objectMapper.createObjectNode();
            ObjectNode data = root.putObject("data");
            data.put("id", alarm.getAlarmId());
            data.put("foreign_id", "fahrzeug-test:" + alarm.getId());
            data.put("title", alarm.getTitle() != null ? alarm.getTitle() : "");
            if (alarm.getAlarmText() != null) {
                data.put("text", alarm.getAlarmText());
            }
            if (alarm.getAddress() != null) {
                data.put("address", alarm.getAddress());
            }
            if (alarm.getStreet() != null) {
                data.put("street", alarm.getStreet());
            }
            if (alarm.getHouseNumber() != null) {
                data.put("house_number", alarm.getHouseNumber());
            }
            if (alarm.getPostalCode() != null) {
                data.put("zip", alarm.getPostalCode());
            }
            if (alarm.getCity() != null) {
                data.put("city", alarm.getCity());
            }
            if (alarm.getDistrict() != null) {
                data.put("ortsteil", alarm.getDistrict());
            }
            if (alarm.getReporterName() != null) {
                data.put("caller", alarm.getReporterName());
            }
            if (alarm.getReporterPhone() != null) {
                data.put("caller_phone", alarm.getReporterPhone());
            }
            data.put("ts_create", alarm.getTsCreateSeconds());
            data.put("closed", alarm.isClosed());
            data.set("ucr_answered", buildResponses(unitId, alarm.getTsCreateSeconds()));
            return objectMapper.writeValueAsString(root);
        } catch (Exception e) {
            throw new IllegalArgumentException("Testalarm-Daten konnten nicht erzeugt werden.");
        }
    }

    private ObjectNode buildResponses(long unitId, long timestamp) {
        ObjectNode answered = objectMapper.createObjectNode();
        List<Person> persons = new ArrayList<>(personsForResponses(unitId));
        if (persons.isEmpty()) {
            return answered;
        }
        Collections.shuffle(persons);
        int count = Math.max(1, (int) Math.round(persons.size() * 0.65));
        count = Math.min(count, persons.size());
        List<StatusChoice> statuses = statusChoices(unitId);
        for (int i = 0; i < count; i++) {
            Person person = persons.get(i);
            String ucr = VehicleTestPersonnelIds.ucrFor(person);
            if (ucr == null) {
                continue;
            }
            StatusChoice status = statuses.get(ThreadLocalRandom.current().nextInt(statuses.size()));
            ObjectNode statusNode = answered.has(status.id())
                    ? (ObjectNode) answered.get(status.id())
                    : answered.putObject(status.id());
            ObjectNode entry = statusNode.putObject(ucr);
            entry.put("ts", timestamp);
            entry.put("note", "");
        }
        return answered;
    }

    private List<Person> personsForResponses(long unitId) {
        if (!testModeService.isEnabled()) {
            return personRepository.findActiveByUnitId(unitId, false);
        }
        return TestModeDataMerge.mergeByProductionSource(
                personRepository.findActiveByUnitId(unitId, false),
                personRepository.findActiveByUnitId(unitId, true),
                Person::getProductionSourceId,
                Person::getId,
                Comparator.comparing(Person::getLastName).thenComparing(Person::getFirstName));
    }

    private boolean hasPersonnelResponses(EinsatzappVehicleTestAlarm alarm) {
        return toDetails(alarm)
                .map(DiveraAlarmDetailsMapper::hasPersonnelResponses)
                .orElse(false);
    }

    private List<StatusChoice> statusChoices(long unitId) {
        List<StatusChoice> choices = new ArrayList<>();
        for (UnitDiveraStatusId status : diveraMappingService.listStatusIds(unitId)) {
            if (status.getStatusId() == null || status.getStatusId().isBlank()) {
                continue;
            }
            choices.add(new StatusChoice(status.getStatusId().trim(), status.getLabel()));
        }
        if (choices.isEmpty()) {
            choices.add(new StatusChoice("1", "Einsatz"));
            choices.add(new StatusChoice("2", "Nicht verfügbar"));
        }
        return choices;
    }

    private Set<Long> resolveVehicleIds(long unitId, List<Long> requested) {
        Set<Long> allowed = new LinkedHashSet<>();
        for (VehicleOption option : listTargetVehicles(unitId)) {
            allowed.add(option.vehicleId());
        }
        Set<Long> selected = new LinkedHashSet<>();
        if (requested != null) {
            for (Long id : requested) {
                if (id != null && allowed.contains(id)) {
                    selected.add(id);
                }
            }
        }
        return selected;
    }

    private static String formatAddress(String street, String houseNumber, String postalCode, String city) {
        StringBuilder sb = new StringBuilder();
        if (!isBlank(street)) {
            sb.append(street.trim());
            if (!isBlank(houseNumber)) {
                sb.append(' ').append(houseNumber.trim());
            }
        }
        if (!isBlank(postalCode) || !isBlank(city)) {
            if (sb.length() > 0) {
                sb.append(", ");
            }
            if (!isBlank(postalCode)) {
                sb.append(postalCode.trim());
            }
            if (!isBlank(city)) {
                if (!isBlank(postalCode)) {
                    sb.append(' ');
                }
                sb.append(city.trim());
            }
        }
        return sb.toString();
    }

    private static String joinIds(Set<Long> ids) {
        StringBuilder sb = new StringBuilder();
        for (Long id : ids) {
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(id);
        }
        return sb.toString();
    }

    private static String pick(String[] values) {
        return values[ThreadLocalRandom.current().nextInt(values.length)];
    }

    private static String randomPhone() {
        return "02163 " + ThreadLocalRandom.current().nextInt(100000, 999999);
    }

    private static String required(String value, String message) {
        if (isBlank(value)) {
            throw new IllegalArgumentException(message);
        }
        return value.trim();
    }

    private static String blankToNull(String value) {
        return isBlank(value) ? null : value.trim();
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private record StatusChoice(String id, String label) {
        private StatusChoice {
            label = label == null ? "" : label.toLowerCase(Locale.GERMAN);
        }
    }
}
