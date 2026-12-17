package de.feuerwehr.manager.berichte;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import de.feuerwehr.manager.atemschutz.AtemschutzService;
import de.feuerwehr.manager.personal.Person;
import de.feuerwehr.manager.personal.PersonGroup;
import de.feuerwehr.manager.personal.PersonRepository;
import de.feuerwehr.manager.personal.PersonalService;
import de.feuerwehr.manager.security.AppUserDetails;
import de.feuerwehr.manager.settings.TestModeService;
import de.feuerwehr.manager.termine.TermineCategory;
import de.feuerwehr.manager.termine.UnitTermin;
import de.feuerwehr.manager.termine.UnitTerminRepository;
import de.feuerwehr.manager.unit.Unit;
import de.feuerwehr.manager.unit.UnitRepository;
import de.feuerwehr.manager.user.User;
import de.feuerwehr.manager.user.UserRepository;
import de.feuerwehr.manager.util.PersonMembership;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class AnwesenheitslisteService {

    private static final TypeReference<List<PersonnelPayload>> PERSONNEL_LIST = new TypeReference<>() {};

    private final AttendanceReportRepository attendanceReportRepository;
    private final AttendanceReportPersonnelRepository attendanceReportPersonnelRepository;
    private final UnitRepository unitRepository;
    private final UserRepository userRepository;
    private final PersonRepository personRepository;
    private final PersonalService personalService;
    private final TestModeService testModeService;
    private final EinsatzberichtService einsatzberichtService;
    private final AtemschutzService atemschutzService;
    private final UnitTerminRepository unitTerminRepository;
    private final ObjectMapper objectMapper;
    private final ApplicationEventPublisher eventPublisher;

    @Transactional(readOnly = true)
    public AnwesenheitslisteListResponse listForYear(long unitId, int year) {
        LocalDate yearStart = LocalDate.of(year, 1, 1);
        LocalDate yearEnd = yearStart.plusYears(1);
        List<AttendanceReport> reports = attendanceReportRepository.findByUnitIdAndYear(
                unitId, yearStart, yearEnd, includeTestReports());
        List<AnwesenheitslisteListItemView> items = reports.stream().map(this::toListItem).toList();
        return new AnwesenheitslisteListResponse(
                items,
                de.feuerwehr.manager.util.YearFilterSupport.descendingYears(
                        attendanceReportRepository.findDistinctYearsByUnitId(unitId, includeTestReports())));
    }

    @Transactional(readOnly = true)
    public AttendanceReport requireReport(long unitId, long reportId) {
        return attendanceReportRepository
                .findByIdAndUnitId(reportId, unitId, includeTestReports())
                .orElseThrow(() -> new IllegalArgumentException("Anwesenheitsliste nicht gefunden."));
    }

    @Transactional(readOnly = true)
    public List<AttendanceReportPersonnel> listPersonnel(long reportId) {
        return attendanceReportPersonnelRepository.findByReportId(reportId);
    }

    @Transactional(readOnly = true)
    public String buildUnitPersonsJson(long unitId) {
        List<Map<String, Object>> items = personalService.listSelectablePersons(unitId).stream()
                .map(person -> {
                    Map<String, Object> item = new LinkedHashMap<>();
                    item.put("id", person.getId());
                    item.put("name", person.anwesenheitDisplayName());
                    return item;
                })
                .toList();
        try {
            return objectMapper.writeValueAsString(items);
        } catch (Exception e) {
            return "[]";
        }
    }

    @Transactional(readOnly = true)
    public String buildPersonnelJson(long reportId) {
        List<PersonnelPayload> payloads = listPersonnel(reportId).stream()
                .map(row -> new PersonnelPayload(
                        row.getPerson() != null ? row.getPerson().getId() : null,
                        row.getDisplayName(),
                        row.getAttendanceStatus().name()))
                .toList();
        try {
            return objectMapper.writeValueAsString(payloads);
        } catch (Exception e) {
            return "[]";
        }
    }

    public EinsatzberichtForm newEinsatzForm(long unitId) {
        EinsatzberichtForm form = einsatzberichtService.newForm(unitId);
        form.setIncidentNumber(suggestReportNumber(unitId, form.getIncidentDate()));
        form.setStichwort("");
        form.setTerminCategoryKey(TermineCategory.DIENSTPLAN.key());
        return form;
    }

    @Transactional(readOnly = true)
    public List<String> listKnownStichworte(long unitId) {
        return listKnownStichworte(unitId, TermineCategory.DIENSTPLAN);
    }

    @Transactional(readOnly = true)
    public List<String> listKnownStichworte(long unitId, TermineCategory category) {
        TermineCategory resolved = category != null ? category : TermineCategory.DIENSTPLAN;
        LinkedHashSet<String> titles = new LinkedHashSet<>();
        attendanceReportRepository
                .findDistinctTitlesByUnitAndCategory(
                        unitId,
                        resolved,
                        resolved == TermineCategory.DIENSTPLAN,
                        includeTestReports())
                .stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(title -> !title.isEmpty())
                .forEach(titles::add);
        unitTerminRepository.findDistinctTitlesByUnitAndCategory(unitId, resolved).stream()
                .filter(Objects::nonNull)
                .map(String::trim)
                .filter(title -> !title.isEmpty())
                .forEach(titles::add);
        return titles.stream()
                .sorted(Comparator.comparing(String::toLowerCase))
                .toList();
    }

    @Transactional(readOnly = true)
    public KraefteFahrzeugeState buildKraefteFahrzeugeState(long unitId, Long attendanceReportId) {
        if (attendanceReportId == null) {
            return einsatzberichtService.buildKraefteFahrzeugeState(unitId, null);
        }
        AttendanceReport report = requireReport(unitId, attendanceReportId);
        Set<Long> manualPoolPersonIds = null;
        if (report.getUnitTermin() != null) {
            UnitTermin termin = report.getUnitTermin();
            touchTerminAudience(termin);
            manualPoolPersonIds = resolveAudiencePersons(unitId, termin).stream()
                    .map(Person::getId)
                    .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
        }
        Map<Long, String> frozenDisplayNames = frozenDisplayNamesFromPersonnel(attendanceReportId);
        String storedCrewJson = report.getCrewAssignmentsJson();
        if (storedCrewJson != null && !storedCrewJson.isBlank()) {
            List<CrewAssignment> assignments = einsatzberichtService.parseCrewAssignments(storedCrewJson);
            // Nicht nur „JSON vorhanden“ — leere Fahrzeug-Hüllen ohne Personen zählen nicht.
            if (hasAssignedPersons(assignments)) {
                manualPoolPersonIds = expandPoolWithAssignedPersons(manualPoolPersonIds, assignments);
                return einsatzberichtService.buildKraefteFahrzeugeStateForAnwesenheitWithAssignments(
                        unitId, assignments, manualPoolPersonIds, frozenDisplayNames);
            }
        }
        List<Long> anwesendPersonIds = listPersonnel(attendanceReportId).stream()
                .filter(row -> row.getAttendanceStatus() == AttendancePersonStatus.PRESENT)
                .map(AttendanceReportPersonnel::getPerson)
                .filter(Objects::nonNull)
                .map(Person::getId)
                .distinct()
                .toList();
        manualPoolPersonIds = expandPoolWithPersonIds(manualPoolPersonIds, anwesendPersonIds);
        return einsatzberichtService.buildKraefteFahrzeugeStateForAnwesenheit(
                unitId, anwesendPersonIds, manualPoolPersonIds, frozenDisplayNames);
    }

    /** Zusätzlich hinzugefügte Personen bleiben im Pool sichtbar (auch außerhalb der Termin-Zielgruppe). */
    private static Set<Long> expandPoolWithAssignedPersons(
            Set<Long> manualPoolPersonIds, List<CrewAssignment> assignments) {
        if (manualPoolPersonIds == null || assignments == null || assignments.isEmpty()) {
            return manualPoolPersonIds;
        }
        LinkedHashSet<Long> expanded = new LinkedHashSet<>(manualPoolPersonIds);
        for (CrewAssignment assignment : assignments) {
            if (assignment.personIds() == null) {
                continue;
            }
            for (Long personId : assignment.personIds()) {
                if (personId != null && personId > 0) {
                    expanded.add(personId);
                }
            }
        }
        return expanded;
    }

    private static Set<Long> expandPoolWithPersonIds(Set<Long> manualPoolPersonIds, List<Long> personIds) {
        if (manualPoolPersonIds == null || personIds == null || personIds.isEmpty()) {
            return manualPoolPersonIds;
        }
        LinkedHashSet<Long> expanded = new LinkedHashSet<>(manualPoolPersonIds);
        for (Long personId : personIds) {
            if (personId != null && personId > 0) {
                expanded.add(personId);
            }
        }
        return expanded;
    }

    private Map<Long, String> frozenDisplayNamesFromPersonnel(long attendanceReportId) {
        Map<Long, String> names = new LinkedHashMap<>();
        for (AttendanceReportPersonnel row : listPersonnel(attendanceReportId)) {
            if (row.getPerson() == null) {
                continue;
            }
            if (row.getDisplayName() == null || row.getDisplayName().isBlank()) {
                continue;
            }
            names.putIfAbsent(row.getPerson().getId(), row.getDisplayName().trim());
        }
        return names;
    }

    @Transactional(readOnly = true)
    public String buildUnitAddressJson(long unitId) {
        Unit unit = unitRepository
                .findById(unitId)
                .orElseThrow(() -> new IllegalArgumentException("Einheit nicht gefunden."));
        try {
            return objectMapper.writeValueAsString(UnitAddressSupport.fromUnit(unit));
        } catch (Exception e) {
            return "{}";
        }
    }

    @Transactional
    public AnwesenheitFormBundle buildFormBundle(long unitId, Long reportId) {
        try {
            return buildFormBundleInternal(unitId, reportId);
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalArgumentException(
                    "Anwesenheitsliste konnte nicht geladen werden. Bitte erneut versuchen.", e);
        }
    }

    private AnwesenheitFormBundle buildFormBundleInternal(long unitId, Long reportId) {
        AttendanceReport report = reportId != null ? requireReport(unitId, reportId) : null;
        if (report != null) {
            clearLegacyTerminPersonnelPreload(report, unitId);
        }
        EinsatzberichtForm form =
                report != null ? AnwesenheitslisteEinsatzFormBridge.toEinsatzForm(report) : newEinsatzForm(unitId);
        if (report != null) {
            enrichEinsatzFormFromTermin(report, form);
        }
        unitRepository
                .findById(unitId)
                .ifPresent(unit -> UnitAddressSupport.applyDefaultsToFormIfBlank(form, unit));
        KraefteFahrzeugeState kraefteState = buildKraefteFahrzeugeState(unitId, reportId);
        if (form.getCrewAssignmentsJson() == null || form.getCrewAssignmentsJson().isBlank()) {
            if (reportId != null) {
                form.setCrewAssignmentsJson(buildCrewJsonFromPersonnel(unitId, reportId));
            } else {
                form.setCrewAssignmentsJson(KraefteCrewJsonSupport.buildCrewJson(kraefteState));
            }
        }
        if (form.getDeployedEquipmentJson() == null || form.getDeployedEquipmentJson().isBlank()) {
            form.setDeployedEquipmentJson("[]");
        }
        if (form.getMaterialDamageEntriesJson() == null || form.getMaterialDamageEntriesJson().isBlank()) {
            form.setMaterialDamageEntriesJson(MaterialDamageEntriesSupport.emptyJson());
        }
        if (form.getCrewInjuryEntriesJson() == null || form.getCrewInjuryEntriesJson().isBlank()) {
            form.setCrewInjuryEntriesJson(CrewInjuryEntriesSupport.emptyJson());
        }
        if (form.getPersonDamageDetailsJson() == null || form.getPersonDamageDetailsJson().isBlank()) {
            form.setPersonDamageDetailsJson(PersonDamageDetailsSupport.emptyJson());
        }
        if (form.getDamagePerpetratorJson() == null || form.getDamagePerpetratorJson().isBlank()) {
            form.setDamagePerpetratorJson(DamagePerpetratorSupport.emptyJson());
        }
        return new AnwesenheitFormBundle(
                report,
                form,
                kraefteState,
                einsatzberichtService.serializeKraefteFahrzeugeState(kraefteState),
                einsatzberichtService.listPersonsForForm(unitId),
                listKnownStichworte(unitId, TermineCategory.DIENSTPLAN),
                listKnownStichworte(unitId, TermineCategory.SONDERDIENST),
                listKnownStichworte(unitId, TermineCategory.SONSTIGES),
                einsatzberichtService.isForeignUnitPersonnelAllowed(unitId));
    }

    private void enrichEinsatzFormFromTermin(AttendanceReport report, EinsatzberichtForm form) {
        if (report == null || form == null || report.getUnitTermin() == null) {
            return;
        }
        if (form.getInstructorPersonIdsJson() != null && !form.getInstructorPersonIdsJson().isBlank()) {
            return;
        }
        if (report.getInstructorPersonIdsJson() != null && !report.getInstructorPersonIdsJson().isBlank()) {
            form.setInstructorPersonIdsJson(report.getInstructorPersonIdsJson());
            if (report.getInstructorResponsible() != null && !report.getInstructorResponsible().isBlank()) {
                form.setIncidentCommander(report.getInstructorResponsible());
            }
            return;
        }
        if (form.getIncidentCommander() != null && !form.getIncidentCommander().isBlank()) {
            return;
        }
        if (report.getInstructorResponsible() != null && !report.getInstructorResponsible().isBlank()) {
            form.setIncidentCommander(report.getInstructorResponsible());
            return;
        }
        UnitTermin termin = report.getUnitTermin();
        termin.getInstructorPersons().size();
        List<Long> instructorIds = termin.getInstructorPersons().stream()
                .map(Person::getId)
                .filter(Objects::nonNull)
                .toList();
        if (!instructorIds.isEmpty()) {
            try {
                form.setInstructorPersonIdsJson(objectMapper.writeValueAsString(instructorIds));
            } catch (Exception ignored) {
                // Fallback: nur Anzeigenamen
            }
        }
        String instructors = formatInstructorNames(termin);
        if (instructors != null && !instructors.isBlank()) {
            form.setIncidentCommander(instructors);
        }
    }

    @Transactional(readOnly = true)
    public String buildCrewJsonFromPersonnel(long unitId, long attendanceReportId) {
        List<Long> personIds = listPersonnel(attendanceReportId).stream()
                .map(AttendanceReportPersonnel::getPerson)
                .filter(Objects::nonNull)
                .map(Person::getId)
                .distinct()
                .toList();
        if (personIds.isEmpty()) {
            return "[]";
        }
        StringBuilder sb = new StringBuilder("[{\"vehicleId\":-3,\"personIds\":[");
        for (int i = 0; i < personIds.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(personIds.get(i));
        }
        sb.append("]}]");
        return sb.toString();
    }

    public String suggestReportNumber(long unitId, LocalDate date) {
        if (date == null) {
            date = LocalDate.now();
        }
        return IncidentNumberSupport.suggestForDate(
                date,
                attendanceReportRepository.findReportNumbersForYear(
                        unitId, yearPrefix(date.getYear()), includeTestReports()));
    }

    @Transactional
    public AttendanceReport createFromEinsatzForm(
            long unitId, EinsatzberichtForm form, List<CrewAssignment> crewAssignments, AppUserDetails actor) {
        validateEinsatzForm(form);
        AttendanceReport report = newDraft(unitId);
        AnwesenheitslisteEinsatzFormBridge.applyEinsatzForm(report, form);
        syncInstructorFields(report, form, unitId);
        report.setStatus(IncidentReportStatus.ENTWURF);
        report.setReportNumber(resolveReportNumberForCreate(unitId, report.getEventDate(), form.getIncidentNumber()));
        applyCreator(report, actor);
        AttendanceReport saved = attendanceReportRepository.save(report);
        saveCrewAsPersonnel(saved, crewAssignments, unitId);
        syncLinkedTerminFromReport(saved);
        syncPaAtemschutzRecords(saved, crewAssignments, actor);
        syncCsaAtemschutzRecords(saved, crewAssignments, actor);
        return saved;
    }

    @Transactional
    public AttendanceReport updateFromEinsatzForm(
            long unitId,
            long reportId,
            EinsatzberichtForm form,
            List<CrewAssignment> crewAssignments,
            AppUserDetails actor,
            boolean canApprove) {
        validateEinsatzForm(form);
        AttendanceReport report = requireReport(unitId, reportId);
        ensureWritableInTestMode(report);
        if (!AnwesenheitslisteAccess.canEdit(report, actor, canApprove)) {
            throw new IllegalArgumentException("Diese Anwesenheitsliste kann nicht bearbeitet werden.");
        }
        if (report.getStatus() != IncidentReportStatus.ENTWURF
                && (actor == null || !actor.getRole().isAdminLevel())) {
            throw new IllegalArgumentException(
                    "Freigegebene oder archivierte Listen können nur von Administratoren geändert werden.");
        }
        applyCreatorIfMissing(report, actor);
        AnwesenheitslisteEinsatzFormBridge.applyEinsatzForm(report, form);
        syncInstructorFields(report, form, unitId);
        AttendanceReport saved = attendanceReportRepository.save(report);
        saveCrewAsPersonnel(saved, crewAssignments, unitId);
        syncLinkedTerminFromReport(saved);
        syncPaAtemschutzRecords(saved, crewAssignments, actor);
        syncCsaAtemschutzRecords(saved, crewAssignments, actor);
        return saved;
    }

    @Transactional(readOnly = true)
    public int countUnassignedPersonnel(long unitId, long reportId) {
        AttendanceReport report = requireReport(unitId, reportId);
        return personIdsForVehicle(report, IncidentCrewSupport.BETEILIGT_VEHICLE_ID).size();
    }

    @Transactional(readOnly = true)
    public boolean hasMaterialDamageEntries(AttendanceReport report) {
        if (report == null) {
            return false;
        }
        return !MaterialDamageEntriesSupport.parse(report.getMaterialDamageEntriesJson())
                .normalized()
                .entries()
                .isEmpty();
    }

    @Transactional(readOnly = true)
    public boolean hasDeployedEquipment(AttendanceReport report) {
        if (report == null) {
            return false;
        }
        for (DeployedEquipmentAssignment assignment :
                einsatzberichtService.parseDeployedEquipment(report.getDeployedEquipmentJson())) {
            if (assignment.equipmentIds() != null && !assignment.equipmentIds().isEmpty()) {
                return true;
            }
            if (assignment.customEquipment() != null && !assignment.customEquipment().isEmpty()) {
                return true;
            }
        }
        return false;
    }

    @Transactional
    public void assignRemainingPersonnelToWache(AttendanceReport report) {
        if (report == null) {
            return;
        }
        List<CrewAssignment> assignments =
                einsatzberichtService.parseCrewAssignments(report.getCrewAssignmentsJson());
        List<Long> unassigned = personIdsForVehicle(assignments, IncidentCrewSupport.BETEILIGT_VEHICLE_ID);
        if (unassigned.isEmpty()) {
            return;
        }
        LinkedHashSet<Long> wacheIds =
                new LinkedHashSet<>(personIdsForVehicle(assignments, IncidentCrewSupport.WACHE_VEHICLE_ID));
        wacheIds.addAll(unassigned);
        assignments = replaceVehiclePersonIds(assignments, IncidentCrewSupport.BETEILIGT_VEHICLE_ID, List.of());
        assignments = replaceVehiclePersonIds(assignments, IncidentCrewSupport.WACHE_VEHICLE_ID, List.copyOf(wacheIds));
        try {
            report.setCrewAssignmentsJson(objectMapper.writeValueAsString(assignments));
        } catch (Exception e) {
            throw new IllegalStateException("Personalzuordnung konnte nicht gespeichert werden.", e);
        }
    }

    @Transactional
    public AttendanceReport create(long unitId, AnwesenheitslisteFormData form, AppUserDetails actor) {
        validateRequired(form);
        AttendanceReport report = newDraft(unitId);
        applyForm(report, form);
        report.setStatus(IncidentReportStatus.ENTWURF);
        report.setReportNumber(resolveReportNumberForCreate(unitId, form.eventDate(), form.reportNumber()));
        applyCreator(report, actor);
        AttendanceReport saved = attendanceReportRepository.save(report);
        savePersonnel(saved, form.personnel(), unitId);
        eventPublisher.publishEvent(
                BerichteEmailEvent.onCreate(unitId, BerichteEmailReportType.ANWESENHEIT, saved.getId()));
        return saved;
    }

    @Transactional
    public AttendanceReport update(
            long unitId, long reportId, AnwesenheitslisteFormData form, AppUserDetails actor, boolean canApprove) {
        validateRequired(form);
        AttendanceReport report = requireReport(unitId, reportId);
        ensureWritableInTestMode(report);
        if (!AnwesenheitslisteAccess.canEdit(report, actor, canApprove)) {
            throw new IllegalArgumentException("Diese Anwesenheitsliste kann nicht bearbeitet werden.");
        }
        if (report.getStatus() != IncidentReportStatus.ENTWURF
                && (actor == null || !actor.getRole().isAdminLevel())) {
            throw new IllegalArgumentException(
                    "Freigegebene oder archivierte Listen können nur von Administratoren geändert werden.");
        }
        applyCreatorIfMissing(report, actor);
        applyForm(report, form);
        if (form.reportNumber() != null && !form.reportNumber().isBlank()) {
            report.setReportNumber(form.reportNumber().trim());
        }
        AttendanceReport saved = attendanceReportRepository.save(report);
        attendanceReportPersonnelRepository.deleteByReportId(saved.getId());
        savePersonnel(saved, form.personnel(), unitId);
        return saved;
    }

    @Transactional
    public void delete(long unitId, long reportId, AppUserDetails actor, boolean canApprove) {
        AttendanceReport report = requireReport(unitId, reportId);
        ensureWritableInTestMode(report);
        if (!AnwesenheitslisteAccess.canDelete(report, actor, canApprove)) {
            throw new IllegalArgumentException("Diese Anwesenheitsliste kann nicht gelöscht werden.");
        }
        atemschutzService.deleteAttendancePaFitnessRecords(report.getId());
        atemschutzService.deleteAttendanceCsaFitnessRecords(report.getId());
        attendanceReportPersonnelRepository.deleteByReportId(report.getId());
        attendanceReportRepository.delete(report);
    }

    @Transactional
    public void transitionStatus(
            long unitId, long reportId, IncidentReportStatus newStatus, AppUserDetails actor, boolean canApprove) {
        transitionStatus(unitId, reportId, newStatus, actor, canApprove, false);
    }

    @Transactional
    public void transitionStatus(
            long unitId,
            long reportId,
            IncidentReportStatus newStatus,
            AppUserDetails actor,
            boolean canApprove,
            boolean assignRemainingToWache) {
        if (actor == null) {
            throw new IllegalArgumentException("Keine Berechtigung für diese Aktion.");
        }
        AttendanceReport report = requireReport(unitId, reportId);
        ensureWritableInTestMode(report);
        if (newStatus == IncidentReportStatus.ARCHIVIERT) {
            if (!AnwesenheitslisteAccess.canArchive(report, canApprove, actor)) {
                throw new IllegalArgumentException("Keine Berechtigung zum Archivieren.");
            }
        } else if (newStatus == IncidentReportStatus.FREIGEGEBEN) {
            if (!AnwesenheitslisteAccess.canRelease(report, canApprove, actor)) {
                throw new IllegalArgumentException("Keine Berechtigung zum Freigeben.");
            }
        } else if (!canApprove && !actor.getRole().isAdminLevel()) {
            throw new IllegalArgumentException("Keine Berechtigung zum Ändern des Status.");
        }
        validateStatusTransition(report.getStatus(), newStatus);
        if (newStatus == IncidentReportStatus.FREIGEGEBEN && assignRemainingToWache) {
            assignRemainingPersonnelToWache(report);
            List<CrewAssignment> crew =
                    einsatzberichtService.parseCrewAssignments(report.getCrewAssignmentsJson());
            saveCrewAsPersonnel(report, crew, unitId);
            syncPaAtemschutzRecords(report, crew, actor);
            syncCsaAtemschutzRecords(report, crew, actor);
        }
        report.setStatus(newStatus);
        if (newStatus == IncidentReportStatus.FREIGEGEBEN) {
            applyCreatorIfMissing(report, actor);
            userRepository.findById(actor.getUserId()).ifPresent(report::setReleasedByUser);
            report.setReleasedAt(Instant.now());
        }
        attendanceReportRepository.save(report);
        eventPublisher.publishEvent(
                BerichteEmailEvent.onStatusChange(unitId, BerichteEmailReportType.ANWESENHEIT, reportId, newStatus));
    }

    @Transactional
    public boolean createDraftFromTerminIfMissing(long unitId, UnitTermin termin) {
        if (termin == null || termin.getId() == null) {
            return false;
        }
        if (termin.getCategory() == null || !termin.getCategory().supportsAttendanceReports()) {
            return false;
        }
        if (attendanceReportRepository
                .findByUnitIdAndUnitTerminId(unitId, termin.getId(), includeTestReports())
                .isPresent()) {
            return false;
        }
        AttendanceReport report = newDraft(unitId);
        applyTerminFields(report, termin, true);
        UnitAddressSupport.applyDefaultsToReportIfBlank(report, report.getUnit());
        report.setStatus(IncidentReportStatus.ENTWURF);
        report.setCreatedByName("Terminplan");
        report.setUnitTermin(termin);
        report.setReportNumber(suggestReportNumber(unitId, report.getEventDate()));
        attendanceReportRepository.save(report);
        return true;
    }

    @Transactional
    public void refreshDraftFromTermin(long unitId, UnitTermin termin) {
        if (termin == null || termin.getId() == null) {
            return;
        }
        attendanceReportRepository
                .findByUnitIdAndUnitTerminId(unitId, termin.getId(), includeTestReports())
                .ifPresent(report -> {
                    applyTerminFields(report, termin, true);
                    attendanceReportRepository.save(report);
                });
    }

    /** Löscht die verknüpfte Anwesenheitsliste (jeder Status), falls vorhanden. */
    @Transactional
    public void deleteForTermin(long unitId, long terminId) {
        attendanceReportRepository
                .findByUnitIdAndUnitTerminId(unitId, terminId, includeTestReports())
                .ifPresent(report -> {
                    atemschutzService.deleteAttendancePaFitnessRecords(report.getId());
                    atemschutzService.deleteAttendanceCsaFitnessRecords(report.getId());
                    attendanceReportPersonnelRepository.deleteByReportId(report.getId());
                    attendanceReportRepository.delete(report);
                });
    }

    public List<AnwesenheitslistePersonnelRow> parsePersonnelJson(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<PersonnelPayload> payloads = objectMapper.readValue(json, PERSONNEL_LIST);
            List<AnwesenheitslistePersonnelRow> rows = new ArrayList<>();
            for (PersonnelPayload payload : payloads) {
                if (payload == null || payload.displayName() == null || payload.displayName().isBlank()) {
                    continue;
                }
                AttendancePersonStatus status = AttendancePersonStatus.PRESENT;
                if (payload.status() != null && !payload.status().isBlank()) {
                    try {
                        status = AttendancePersonStatus.valueOf(payload.status().trim().toUpperCase());
                    } catch (IllegalArgumentException ignored) {
                        status = AttendancePersonStatus.PRESENT;
                    }
                }
                rows.add(new AnwesenheitslistePersonnelRow(payload.personId(), payload.displayName().trim(), status));
            }
            return rows;
        } catch (Exception e) {
            return List.of();
        }
    }

    /**
     * Entfernt alte Termin-Vorauswahl aus der DB (früher fälschlich als „anwesend“ gespeichert).
     * Betrifft nur automatisch angelegte Entwürfe, bei denen noch alle Zielgruppen-Mitglieder eingetragen sind.
     */
    private void clearLegacyTerminPersonnelPreload(AttendanceReport report, long unitId) {
        if (!isLegacyTerminPersonnelPreload(report, unitId)) {
            return;
        }
        attendanceReportPersonnelRepository.deleteByReportId(report.getId());
    }

    /**
     * True, wenn der Entwurf noch die komplette Termin-Zielgruppe als „Personal“ enthält,
     * ohne dass eine echte Anwesenheit erfasst wurde.
     */
    @Transactional(readOnly = true)
    public boolean isLegacyTerminPersonnelPreload(AttendanceReport report, long unitId) {
        if (report == null || report.getUnitTermin() == null || report.getStatus() != IncidentReportStatus.ENTWURF) {
            return false;
        }
        if (report.getCreatedByName() == null || !"Terminplan".equals(report.getCreatedByName().trim())) {
            return false;
        }
        String crewJson = report.getCrewAssignmentsJson();
        if (crewJson != null && !crewJson.isBlank()) {
            List<CrewAssignment> assignments = einsatzberichtService.parseCrewAssignments(crewJson);
            if (hasAssignedPersons(assignments)) {
                return false;
            }
        }
        List<Long> personnelIds = listPersonnel(report.getId()).stream()
                .map(AttendanceReportPersonnel::getPerson)
                .filter(Objects::nonNull)
                .map(Person::getId)
                .toList();
        if (personnelIds.isEmpty()) {
            return false;
        }
        touchTerminAudience(report.getUnitTermin());
        Set<Long> audienceIds = resolveAudiencePersons(unitId, report.getUnitTermin()).stream()
                .map(Person::getId)
                .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
        return new LinkedHashSet<>(personnelIds).equals(audienceIds);
    }

    /**
     * Anwesende Personen für Auswertung.
     * Quelle 1: Kräfte-JSON (Anwesend-Slot, Wache/Einsatzstelle, Fahrzeuge mit Besatzung).
     * Quelle 2: Personal-Tabelle mit Status PRESENT (Fallback).
     * Reine Termin-Zielgruppen-Vorauswahl ohne echte Erfassung zählt als 0.
     */
    @Transactional(readOnly = true)
    public AnwesenheitPresenceSummary presenceSummary(long unitId, long reportId) {
        AttendanceReport report = requireReport(unitId, reportId);
        List<CrewAssignment> assignments =
                einsatzberichtService.parseCrewAssignments(report.getCrewAssignmentsJson());

        LinkedHashSet<Long> presentIds = new LinkedHashSet<>();
        LinkedHashSet<Long> paIds = new LinkedHashSet<>();
        LinkedHashSet<Long> vehicleIdsWithCrew = new LinkedHashSet<>();

        if (hasAssignedPersons(assignments)) {
            for (CrewAssignment assignment : assignments) {
                long vehicleId = assignment.vehicleId();
                List<Long> personIds =
                        assignment.personIds() != null ? assignment.personIds() : List.of();
                if (!IncidentCrewSupport.countsAsPresent(vehicleId)) {
                    continue;
                }
                for (Long personId : personIds) {
                    if (personId != null && personId != 0L) {
                        presentIds.add(personId);
                    }
                }
                if (assignment.paPersonIds() != null) {
                    for (Long paId : assignment.paPersonIds()) {
                        if (paId != null && paId != 0L) {
                            paIds.add(paId);
                        }
                    }
                }
                if (vehicleId > 0 && !personIds.isEmpty()) {
                    vehicleIdsWithCrew.add(vehicleId);
                }
            }
        }

        Map<Long, String> nameById = new LinkedHashMap<>();
        if (presentIds.isEmpty()) {
            if (isLegacyTerminPersonnelPreload(report, unitId)) {
                return AnwesenheitPresenceSummary.empty();
            }
            for (AttendanceReportPersonnel row : listPersonnel(reportId)) {
                if (row.getAttendanceStatus() != AttendancePersonStatus.PRESENT) {
                    continue;
                }
                if (row.getPerson() == null) {
                    continue;
                }
                long personId = row.getPerson().getId();
                presentIds.add(personId);
                if (row.getDisplayName() != null && !row.getDisplayName().isBlank()) {
                    nameById.put(personId, row.getDisplayName().trim());
                }
            }
        } else {
            for (AttendanceReportPersonnel row : listPersonnel(reportId)) {
                if (row.getPerson() == null) {
                    continue;
                }
                if (row.getDisplayName() != null && !row.getDisplayName().isBlank()) {
                    nameById.putIfAbsent(row.getPerson().getId(), row.getDisplayName().trim());
                }
            }
        }

        if (presentIds.isEmpty()) {
            return AnwesenheitPresenceSummary.empty();
        }

        Map<Long, Person> personById = new LinkedHashMap<>();
        personRepository
                .findActiveByIdIn(presentIds, includeTestReports())
                .forEach(person -> personById.put(person.getId(), person));
        for (Long personId : presentIds) {
            if (!personById.containsKey(personId)) {
                personRepository.findById(personId).ifPresent(person -> personById.put(personId, person));
            }
        }

        List<String> personen = new ArrayList<>();
        int zf = 0;
        int gf = 0;
        for (Long personId : presentIds) {
            Person person = personById.get(personId);
            String name = nameById.get(personId);
            if (name == null || name.isBlank()) {
                name = person != null ? person.anwesenheitDisplayName() : ("#" + personId);
            }
            personen.add(name);
            switch (Besatzungsstaerke.qualTier(person)) {
                case ZF -> zf++;
                case GF -> gf++;
                default -> {
                    // Mannschaft
                }
            }
        }
        personen.sort(String.CASE_INSENSITIVE_ORDER);

        List<String> paTraeger = paIds.stream()
                .map(id -> {
                    if (nameById.containsKey(id)) {
                        return nameById.get(id);
                    }
                    Person person = personById.get(id);
                    return person != null ? person.anwesenheitDisplayName() : null;
                })
                .filter(Objects::nonNull)
                .filter(name -> !name.isBlank())
                .sorted(String.CASE_INSENSITIVE_ORDER)
                .toList();

        Map<Long, String> vehicleNameById = new LinkedHashMap<>();
        for (de.feuerwehr.manager.technik.Vehicle vehicle :
                einsatzberichtService.listVehiclesForForm(unitId)) {
            vehicleNameById.put(vehicle.getId(), vehicle.getName());
        }
        List<String> fahrzeuge = vehicleIdsWithCrew.stream()
                .map(id -> vehicleNameById.getOrDefault(id, "Fahrzeug #" + id))
                .filter(name -> name != null && !name.isBlank())
                .sorted(String.CASE_INSENSITIVE_ORDER)
                .toList();

        return new AnwesenheitPresenceSummary(personen, paTraeger, fahrzeuge, zf, gf);
    }

    /** IDs der anwesenden Personen (gleiche Regeln wie {@link #presenceSummary}). */
    @Transactional(readOnly = true)
    public Set<Long> presentPersonIds(long unitId, long reportId) {
        return presentAndPaPersonIds(unitId, reportId).presentIds();
    }

    /**
     * Anwesende und PA-Träger-IDs (PA aus Kräfte-JSON {@code paPersonIds}).
     * Gleiche Anwesenheitsregeln wie {@link #presentPersonIds}.
     */
    @Transactional(readOnly = true)
    public AnwesenheitPersonIds presentAndPaPersonIds(long unitId, long reportId) {
        AttendanceReport report = requireReport(unitId, reportId);
        List<CrewAssignment> assignments =
                einsatzberichtService.parseCrewAssignments(report.getCrewAssignmentsJson());
        LinkedHashSet<Long> presentIds = new LinkedHashSet<>();
        LinkedHashSet<Long> paIds = new LinkedHashSet<>();

        // PA immer aus dem Kräfte-JSON lesen (auch wenn Anwesenheit später per Fallback kommt).
        for (CrewAssignment assignment : assignments) {
            if (assignment.paPersonIds() == null) {
                continue;
            }
            for (Long paId : assignment.paPersonIds()) {
                if (paId != null && paId != 0L) {
                    paIds.add(paId);
                }
            }
        }

        if (hasAssignedPersons(assignments)) {
            for (CrewAssignment assignment : assignments) {
                long vehicleId = assignment.vehicleId();
                List<Long> personIds =
                        assignment.personIds() != null ? assignment.personIds() : List.of();
                if (!IncidentCrewSupport.countsAsPresent(vehicleId)) {
                    continue;
                }
                for (Long personId : personIds) {
                    if (personId != null && personId != 0L) {
                        presentIds.add(personId);
                    }
                }
            }
        }
        if (presentIds.isEmpty()) {
            if (isLegacyTerminPersonnelPreload(report, unitId)) {
                return new AnwesenheitPersonIds(Set.of(), Set.of());
            }
            for (AttendanceReportPersonnel row : listPersonnel(reportId)) {
                if (row.getAttendanceStatus() != AttendancePersonStatus.PRESENT) {
                    continue;
                }
                if (row.getPerson() != null) {
                    presentIds.add(row.getPerson().getId());
                }
            }
        }
        return new AnwesenheitPersonIds(presentIds, paIds);
    }

    public record AnwesenheitPersonIds(Set<Long> presentIds, Set<Long> paIds) {}

    private static boolean hasAssignedPersons(List<CrewAssignment> assignments) {
        if (assignments == null || assignments.isEmpty()) {
            return false;
        }
        for (CrewAssignment assignment : assignments) {
            if (assignment.personIds() == null) {
                continue;
            }
            for (Long personId : assignment.personIds()) {
                if (personId != null && personId != 0L) {
                    return true;
                }
            }
        }
        return false;
    }

    public record AnwesenheitPresenceSummary(
            List<String> personen, List<String> paTraeger, List<String> fahrzeuge, int zf, int gf) {

        public static AnwesenheitPresenceSummary empty() {
            return new AnwesenheitPresenceSummary(List.of(), List.of(), List.of(), 0, 0);
        }

        public int personal() {
            return personen != null ? personen.size() : 0;
        }
    }

    private Set<Person> resolveAudiencePersons(long unitId, UnitTermin termin) {
        LinkedHashSet<Person> persons = new LinkedHashSet<>();
        if (termin.isAudienceAll()) {
            persons.addAll(personRepository.findActiveByUnitId(unitId, includeTestReports()));
        } else {
            persons.addAll(termin.getAssignedPersons());
            for (PersonGroup group : termin.getAssignedGroups()) {
                group.getMembers().size();
                persons.addAll(group.getMembers());
            }
        }
        persons.removeIf(person -> !PersonMembership.isCurrentlyMember(person));
        return persons;
    }

    /** Für Check-In und verwandte Funktionen. */
    @Transactional(readOnly = true)
    public Set<Person> resolveAudiencePersonsPublic(long unitId, UnitTermin termin) {
        touchTerminAudience(termin);
        return resolveAudiencePersons(unitId, termin);
    }

    @Transactional
    public void saveCrewAsPersonnelPublic(
            AttendanceReport report, List<CrewAssignment> crewAssignments, long unitId) {
        saveCrewAsPersonnel(report, crewAssignments, unitId);
        syncPaAtemschutzRecords(report, crewAssignments, null);
        syncCsaAtemschutzRecords(report, crewAssignments, null);
    }

    private void syncPaAtemschutzRecords(
            AttendanceReport report, List<CrewAssignment> crewAssignments, AppUserDetails actor) {
        if (report == null || report.getId() == null || report.getUnit() == null) {
            return;
        }
        Set<Long> paPersonIds = collectPaPersonIds(crewAssignments);
        Set<Long> eligible = atemschutzService.listPaEligiblePersonIds(report.getUnit().getId());
        paPersonIds = paPersonIds.stream().filter(eligible::contains).collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
        Long userId = actor != null ? actor.getUserId() : null;
        atemschutzService.syncAttendancePaFitnessRecords(
                report.getUnit().getId(),
                report.getId(),
                paPersonIds,
                report.getEventDate(),
                attendancePaSourceLabel(report),
                userId);
    }

    private void syncCsaAtemschutzRecords(
            AttendanceReport report, List<CrewAssignment> crewAssignments, AppUserDetails actor) {
        if (report == null || report.getId() == null || report.getUnit() == null) {
            return;
        }
        Set<Long> csaPersonIds = collectCsaPersonIds(crewAssignments);
        Set<Long> eligible = atemschutzService.listCsaEligiblePersonIds(report.getUnit().getId());
        csaPersonIds = csaPersonIds.stream()
                .filter(eligible::contains)
                .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
        Long userId = actor != null ? actor.getUserId() : null;
        atemschutzService.syncAttendanceCsaFitnessRecords(
                report.getUnit().getId(),
                report.getId(),
                csaPersonIds,
                report.getEventDate(),
                attendancePaSourceLabel(report),
                userId);
    }

    private static Set<Long> collectPaPersonIds(List<CrewAssignment> assignments) {
        Set<Long> result = new LinkedHashSet<>();
        if (assignments == null) {
            return result;
        }
        for (CrewAssignment assignment : assignments) {
            if (assignment.paPersonIds() == null) {
                continue;
            }
            assignment.paPersonIds().stream()
                    .filter(Objects::nonNull)
                    .filter(id -> !IncidentPersonnelRefs.isUcrRef(id))
                    .forEach(result::add);
        }
        return result;
    }

    private static Set<Long> collectCsaPersonIds(List<CrewAssignment> assignments) {
        Set<Long> result = new LinkedHashSet<>();
        if (assignments == null) {
            return result;
        }
        for (CrewAssignment assignment : assignments) {
            if (assignment.csaPersonIds() == null) {
                continue;
            }
            assignment.csaPersonIds().stream()
                    .filter(Objects::nonNull)
                    .filter(id -> !IncidentPersonnelRefs.isUcrRef(id))
                    .forEach(result::add);
        }
        return result;
    }

    private static String attendancePaSourceLabel(AttendanceReport report) {
        if (report.getTitle() != null && !report.getTitle().isBlank()) {
            return report.getTitle().trim();
        }
        return "Anwesenheitsliste";
    }

    private void touchTerminAudience(UnitTermin termin) {
        if (!termin.isAudienceAll()) {
            termin.getAssignedPersons().size();
            termin.getAssignedGroups().forEach(g -> g.getMembers().size());
        }
    }

    private void applyTerminFields(AttendanceReport report, UnitTermin termin, boolean includeSchedule) {
        if (includeSchedule && termin.getStartAt() != null) {
            report.setEventDate(termin.getStartAt().toLocalDate());
            report.setStartTime(termin.getStartAt().toLocalTime());
            report.setEndTime(termin.getEndAt() != null ? termin.getEndAt().toLocalTime() : null);
        }
        if (termin.getTitle() != null && !termin.getTitle().isBlank()) {
            report.setTitle(termin.getTitle().trim());
        }
        if (termin.getCategory() != null && termin.getCategory().supportsAttendanceReports()) {
            report.setTerminCategory(termin.getCategory());
        }
        String location = termin.getLocation() != null ? termin.getLocation().trim() : "";
        if (!location.isBlank()) {
            report.setLocation(location);
        }
        UnitAddressSupport.applyDefaultsToReportIfBlank(report, report.getUnit());
        termin.getInstructorPersons().size();
        List<Long> instructorIds = termin.getInstructorPersons().stream()
                .map(Person::getId)
                .filter(Objects::nonNull)
                .toList();
        if (!instructorIds.isEmpty()) {
            try {
                report.setInstructorPersonIdsJson(objectMapper.writeValueAsString(instructorIds));
            } catch (Exception ignored) {
                // Fallback nur Anzeigenamen
            }
            String instructors = formatInstructorNames(termin);
            report.setInstructorResponsible(
                    instructors != null && !instructors.isBlank() ? instructors : null);
        } else {
            report.setInstructorPersonIdsJson(null);
            report.setInstructorResponsible(null);
        }
    }

    /** Übernimmt geänderte Stammdaten aus der Anwesenheitsliste in den verknüpften Termin. */
    private void syncLinkedTerminFromReport(AttendanceReport report) {
        if (report == null || report.getUnitTermin() == null) {
            return;
        }
        UnitTermin termin = report.getUnitTermin();
        if (termin.getId() == null) {
            return;
        }
        if (report.getTitle() != null && !report.getTitle().isBlank()) {
            termin.setTitle(report.getTitle().trim());
        }
        if (report.getLocation() != null) {
            termin.setLocation(report.getLocation().trim());
        }
        if (report.getTerminCategory() != null && report.getTerminCategory().supportsAttendanceReports()) {
            termin.setCategory(report.getTerminCategory());
        }
        LocalDate date = report.getEventDate();
        LocalTime start = report.getStartTime();
        if (date != null && start != null) {
            LocalDateTime startAt = LocalDateTime.of(date, start);
            termin.setStartAt(startAt);
            LocalTime end = report.getEndTime();
            if (end != null) {
                LocalDateTime endAt = LocalDateTime.of(date, end);
                if (!endAt.isAfter(startAt)) {
                    endAt = endAt.plusDays(1);
                }
                termin.setEndAt(endAt);
            } else {
                termin.setEndAt(null);
            }
        }
        List<Long> instructorIds = parseInstructorPersonIds(report.getInstructorPersonIdsJson());
        if (!instructorIds.isEmpty()) {
            LinkedHashSet<Person> instructors = new LinkedHashSet<>();
            personRepository.findAllById(instructorIds).forEach(person -> {
                if (person.getUnit() != null
                        && report.getUnit() != null
                        && Objects.equals(person.getUnit().getId(), report.getUnit().getId())) {
                    instructors.add(person);
                }
            });
            termin.setInstructorPersons(instructors);
        } else {
            termin.setInstructorPersons(new LinkedHashSet<>());
        }
        unitTerminRepository.save(termin);
    }

    private static String formatInstructorNames(UnitTermin termin) {
        List<String> names = termin.getInstructorPersons().stream()
                .sorted(Comparator.comparing(Person::anwesenheitDisplayName, String.CASE_INSENSITIVE_ORDER))
                .map(Person::anwesenheitDisplayName)
                .toList();
        if (names.isEmpty()) {
            return null;
        }
        return String.join(", ", names);
    }

    private void validateEinsatzForm(EinsatzberichtForm form) {
        if (form == null) {
            throw new IllegalArgumentException("Bitte alle Pflichtfelder ausfüllen.");
        }
        if (form.getIncidentDate() == null) {
            throw new IllegalArgumentException("Bitte ein Datum angeben.");
        }
        if (form.getStichwort() == null || form.getStichwort().isBlank()) {
            throw new IllegalArgumentException("Bitte ein Thema angeben.");
        }
        if (form.getLocation() == null || form.getLocation().isBlank()) {
            throw new IllegalArgumentException("Bitte einen Ort angeben.");
        }
        if (form.getTerminCategoryKey() == null || form.getTerminCategoryKey().isBlank()) {
            throw new IllegalArgumentException(
                    "Bitte einen Bereich (Übungsdienst, Sonderdienst oder Sonstiges) wählen.");
        }
        TermineCategory category = TermineCategory.fromKey(form.getTerminCategoryKey());
        if (!category.supportsAttendanceReports()) {
            throw new IllegalArgumentException("Bitte einen gültigen Bereich wählen.");
        }
        if (!hasInstructor(form)) {
            throw new IllegalArgumentException("Bitte mindestens einen Ausbilder/Verantwortlichen auswählen.");
        }
    }

    private boolean hasInstructor(EinsatzberichtForm form) {
        if (form.getIncidentCommander() != null && !form.getIncidentCommander().isBlank()) {
            return true;
        }
        return !parseInstructorPersonIds(form.getInstructorPersonIdsJson()).isEmpty();
    }

    private void saveCrewAsPersonnel(AttendanceReport report, List<CrewAssignment> crewAssignments, long unitId) {
        Map<Long, String> previousNames = new LinkedHashMap<>();
        for (AttendanceReportPersonnel existing : attendanceReportPersonnelRepository.findByReportId(report.getId())) {
            if (existing.getPerson() != null
                    && existing.getDisplayName() != null
                    && !existing.getDisplayName().isBlank()) {
                previousNames.putIfAbsent(existing.getPerson().getId(), existing.getDisplayName().trim());
            }
        }
        attendanceReportPersonnelRepository.deleteByReportId(report.getId());
        if (crewAssignments == null || crewAssignments.isEmpty()) {
            return;
        }
        LinkedHashSet<Long> personIds = new LinkedHashSet<>();
        for (CrewAssignment assignment : crewAssignments) {
            if (!IncidentCrewSupport.countsAsPresent(assignment.vehicleId())) {
                continue;
            }
            if (assignment.personIds() != null) {
                assignment.personIds().stream().filter(Objects::nonNull).forEach(personIds::add);
            }
            if (assignment.einheitsfuehrerPersonId() != null) {
                personIds.add(assignment.einheitsfuehrerPersonId());
            }
            if (assignment.maschinistPersonId() != null) {
                personIds.add(assignment.maschinistPersonId());
            }
        }
        int order = 0;
        for (Long personId : personIds) {
            Person person = personRepository.findById(personId).orElse(null);
            if (person == null) {
                continue;
            }
            if (person.getAnonymizedAt() == null) {
                person = resolveAttendancePerson(personId);
                if (person == null) {
                    continue;
                }
            }
            AttendanceReportPersonnel row = new AttendanceReportPersonnel();
            row.setAttendanceReport(report);
            row.setPerson(person);
            if (person.getAnonymizedAt() != null && previousNames.containsKey(personId)) {
                row.setDisplayName(previousNames.get(personId));
            } else {
                row.setDisplayName(person.anwesenheitDisplayName());
            }
            row.setAttendanceStatus(AttendancePersonStatus.PRESENT);
            row.setSortOrder(order++);
            attendanceReportPersonnelRepository.save(row);
        }
    }

    private void savePersonnel(AttendanceReport report, List<AnwesenheitslistePersonnelRow> rows, long unitId) {
        if (rows == null || rows.isEmpty()) {
            return;
        }
        int order = 0;
        for (AnwesenheitslistePersonnelRow row : rows) {
            AttendanceReportPersonnel entity = new AttendanceReportPersonnel();
            entity.setAttendanceReport(report);
            entity.setDisplayName(row.displayName());
            entity.setAttendanceStatus(row.status() != null ? row.status() : AttendancePersonStatus.PRESENT);
            entity.setSortOrder(order++);
            if (row.personId() != null && row.personId() > 0) {
                Person person = resolveAttendancePerson(row.personId());
                if (person != null) {
                    entity.setPerson(person);
                }
            }
            attendanceReportPersonnelRepository.save(entity);
        }
    }

    private void applyForm(AttendanceReport report, AnwesenheitslisteFormData form) {
        report.setEventDate(form.eventDate());
        report.setStartTime(form.startTime());
        report.setEndTime(form.endTime());
        report.setTitle(form.title().trim());
        report.setLocation(form.location() != null ? form.location().trim() : "");
        report.setNotes(form.notes());
    }

    private void validateRequired(AnwesenheitslisteFormData form) {
        if (form == null) {
            throw new IllegalArgumentException("Bitte alle Pflichtfelder ausfüllen.");
        }
        if (form.eventDate() == null) {
            throw new IllegalArgumentException("Bitte ein Datum angeben.");
        }
        if (form.title() == null || form.title().isBlank()) {
            throw new IllegalArgumentException("Bitte eine Bezeichnung angeben.");
        }
    }

    private AttendanceReport newDraft(long unitId) {
        AttendanceReport report = new AttendanceReport();
        report.setUnit(requireUnit(unitId));
        report.setEventDate(LocalDate.now());
        report.setLocation("");
        report.setTestData(testModeService.isEnabled());
        return report;
    }

    private Unit requireUnit(long unitId) {
        return unitRepository
                .findById(unitId)
                .orElseThrow(() -> new IllegalArgumentException("Einheit nicht gefunden."));
    }

    private void applyCreator(AttendanceReport report, AppUserDetails actor) {
        if (actor == null) {
            return;
        }
        User user = userRepository.findById(actor.getUserId()).orElse(null);
        report.setCreatedByUser(user);
        report.setCreatedByName(actor.getDisplayName());
    }

    private void applyCreatorIfMissing(AttendanceReport report, AppUserDetails actor) {
        if (actor == null || report.getCreatedByUser() != null) {
            return;
        }
        applyCreator(report, actor);
    }

    private String resolveReportNumberForCreate(long unitId, LocalDate date, String requestedNumber) {
        if (requestedNumber != null && !requestedNumber.isBlank()) {
            return requestedNumber.trim();
        }
        return suggestReportNumber(unitId, date);
    }

    private static void validateStatusTransition(IncidentReportStatus from, IncidentReportStatus to) {
        boolean valid = (from == IncidentReportStatus.ENTWURF && to == IncidentReportStatus.FREIGEGEBEN)
                || (from == IncidentReportStatus.ENTWURF && to == IncidentReportStatus.ARCHIVIERT)
                || (from == IncidentReportStatus.FREIGEGEBEN && to == IncidentReportStatus.ARCHIVIERT);
        if (!valid) {
            throw new IllegalArgumentException(
                    "Ungültiger Status-Übergang: " + from.label() + " → " + to.label());
        }
    }

    private void ensureWritableInTestMode(AttendanceReport report) {
        if (testModeService.isEnabled() && !report.isTestData()) {
            throw new IllegalArgumentException("Im Testmodus können nur Test-Anwesenheitslisten bearbeitet werden.");
        }
    }

    /**
     * Im Testmodus bleiben ausgewählte Produktivpersonen gültig, auch wenn noch keine Schattenkopie existiert.
     */
    private Person resolveAttendancePerson(long personId) {
        if (personId <= 0) {
            return null;
        }
        if (!testModeService.isEnabled()) {
            return personRepository.findActiveById(personId, false).orElse(null);
        }
        Person testRow = personRepository.findActiveById(personId, true).orElse(null);
        if (testRow != null) {
            return testRow;
        }
        Person production = personRepository.findActiveById(personId, false).orElse(null);
        if (production == null) {
            return null;
        }
        return personRepository.findShadowByProductionSourceId(production.getId()).orElse(production);
    }

    private boolean includeTestReports() {
        return testModeService.isEnabled();
    }

    private static String yearPrefix(int year) {
        return year + "-";
    }

    private void syncInstructorFields(AttendanceReport report, EinsatzberichtForm form, long unitId) {
        List<Long> ids = parseInstructorPersonIds(form.getInstructorPersonIdsJson());
        if (!ids.isEmpty()) {
            Map<Long, Person> byId = new LinkedHashMap<>();
            personRepository.findAllById(ids).forEach(person -> {
                if (person.getUnit() != null && person.getUnit().getId().equals(unitId)) {
                    byId.put(person.getId(), person);
                }
            });
            List<String> names = new ArrayList<>();
            boolean keepExistingInstructorLabel = false;
            for (Long id : ids) {
                Person person = byId.get(id);
                if (person == null) {
                    continue;
                }
                if (person.getAnonymizedAt() != null) {
                    keepExistingInstructorLabel = true;
                    break;
                }
                names.add(person.anwesenheitDisplayName());
            }
            if (keepExistingInstructorLabel
                    && report.getInstructorResponsible() != null
                    && !report.getInstructorResponsible().isBlank()) {
                // Historische Bezeichnung beibehalten, wenn Ausbilder inzwischen gelöscht/anonymisiert wurde
            } else if (!names.isEmpty()) {
                report.setInstructorResponsible(String.join(", ", names));
            }
            try {
                report.setInstructorPersonIdsJson(objectMapper.writeValueAsString(ids));
            } catch (Exception e) {
                report.setInstructorPersonIdsJson(form.getInstructorPersonIdsJson());
            }
            return;
        }
        if (form.getIncidentCommander() != null && !form.getIncidentCommander().isBlank()) {
            report.setInstructorResponsible(form.getIncidentCommander().trim());
            report.setInstructorPersonIdsJson(null);
            return;
        }
        report.setInstructorResponsible(null);
        report.setInstructorPersonIdsJson(null);
    }

    private List<Long> parseInstructorPersonIds(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<Long> ids = objectMapper.readValue(json, new TypeReference<>() {});
            return ids != null
                    ? ids.stream().filter(Objects::nonNull).distinct().toList()
                    : List.of();
        } catch (Exception e) {
            return List.of();
        }
    }

    private List<Long> personIdsForVehicle(AttendanceReport report, long vehicleId) {
        return personIdsForVehicle(
                einsatzberichtService.parseCrewAssignments(report.getCrewAssignmentsJson()), vehicleId);
    }

    private static List<Long> personIdsForVehicle(List<CrewAssignment> assignments, long vehicleId) {
        if (assignments == null) {
            return List.of();
        }
        for (CrewAssignment assignment : assignments) {
            if (assignment.vehicleId() == vehicleId && assignment.personIds() != null) {
                return assignment.personIds().stream().filter(Objects::nonNull).distinct().toList();
            }
        }
        return List.of();
    }

    private static List<CrewAssignment> replaceVehiclePersonIds(
            List<CrewAssignment> assignments, long vehicleId, List<Long> personIds) {
        List<CrewAssignment> result = new ArrayList<>();
        boolean replaced = false;
        if (assignments != null) {
            for (CrewAssignment assignment : assignments) {
                if (assignment.vehicleId() == vehicleId) {
                    result.add(new CrewAssignment(
                            vehicleId,
                            personIds,
                            assignment.einheitsfuehrerPersonId(),
                            assignment.maschinistPersonId(),
                            assignment.paPersonIds(),
                            assignment.involvedInIncident(),
                            assignment.manuallyInvolvedInIncident(),
                            assignment.csaPersonIds()));
                    replaced = true;
                } else {
                    result.add(assignment);
                }
            }
        }
        if (!replaced) {
            result.add(new CrewAssignment(vehicleId, personIds, null, null, null, null, null, null));
        }
        return result;
    }

    private AnwesenheitslisteListItemView toListItem(AttendanceReport report) {
        TermineCategory category = report.getTerminCategory();
        String categoryKey = category != null ? category.key() : "";
        String categoryLabel = category != null ? category.displayLabel() : "Manuell";
        Long createdByUserId =
                report.getCreatedByUser() != null ? report.getCreatedByUser().getId() : null;
        return new AnwesenheitslisteListItemView(
                report.getId(),
                report.getReportNumber(),
                report.getEventDate(),
                report.getTitle(),
                categoryKey,
                categoryLabel,
                report.getLocation(),
                report.getStatus().cssModifier(),
                report.getStatus().label(),
                report.getUnitTermin() != null,
                createdByUserId);
    }

    private record PersonnelPayload(Long personId, String displayName, String status) {}
}
