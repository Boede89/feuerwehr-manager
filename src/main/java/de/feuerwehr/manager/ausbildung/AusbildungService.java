package de.feuerwehr.manager.ausbildung;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import de.feuerwehr.manager.berichte.AnwesenheitslisteService;
import de.feuerwehr.manager.berichte.AttendanceReport;
import de.feuerwehr.manager.berichte.AttendanceReportRepository;
import de.feuerwehr.manager.personal.Course;
import de.feuerwehr.manager.personal.CourseRepository;
import de.feuerwehr.manager.personal.Person;
import de.feuerwehr.manager.personal.PersonStatus;
import de.feuerwehr.manager.personal.PersonCourseCompletion;
import de.feuerwehr.manager.personal.PersonCourseCompletionRepository;
import de.feuerwehr.manager.personal.PersonalService;
import de.feuerwehr.manager.security.AppUserDetails;
import de.feuerwehr.manager.security.UserPermissionService;
import de.feuerwehr.manager.settings.AppModule;
import de.feuerwehr.manager.settings.ModuleSettingsService;
import de.feuerwehr.manager.settings.TestModeDataMerge;
import de.feuerwehr.manager.settings.TestModeService;
import de.feuerwehr.manager.termine.TermineCategory;
import de.feuerwehr.manager.unit.Unit;
import de.feuerwehr.manager.unit.UnitRepository;
import de.feuerwehr.manager.user.UserRepository;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class AusbildungService {

    private static final TypeReference<List<Long>> ID_LIST = new TypeReference<>() {};

    private final TrainingCompetencyRepository competencyRepository;
    private final TrainingAchievementRepository achievementRepository;
    private final TrainingAwardDecisionRepository decisionRepository;
    private final UnitTrainingSettingsRepository settingsRepository;
    private final AttendanceReportRepository attendanceReportRepository;
    private final AnwesenheitslisteService anwesenheitslisteService;
    private final PersonCourseCompletionRepository completionRepository;
    private final CourseRepository courseRepository;
    private final PersonalService personalService;
    private final UnitRepository unitRepository;
    private final UserRepository userRepository;
    private final ModuleSettingsService moduleSettingsService;
    private final UserPermissionService userPermissionService;
    private final TestModeService testModeService;
    private final ObjectMapper objectMapper;

    public record CheckPick(long competencyId, String trainerName, LocalDate achievedOn) {}

    public record LevelState(
            TrainingLevel level,
            int percent,
            int done,
            int total,
            boolean complete,
            boolean courseOnFile,
            String courseName) {}

    public record CompetencyLine(
            long id,
            Integer number,
            String title,
            boolean waiver,
            boolean satisfied,
            boolean satisfiedByWaiver,
            Long achievementId,
            String trainerName,
            LocalDate achievedOn,
            Long reportId,
            String reportLabel) {}

    public record SectionLines(TrainingLevel level, String key, String title, List<CompetencyLine> lines) {}

    public record OverviewRow(long personId, String name, LevelState tm1, LevelState tm2) {}

    public record PersonPage(
            Person person,
            LevelState tm1,
            LevelState tm2,
            List<SectionLines> sections,
            boolean offerTm1,
            boolean offerTm2,
            boolean tm1NeedsMapping,
            boolean tm2NeedsMapping) {}

    public record InstructorChoice(Long personId, String name) {}

    public record DienstColumn(long personId, String name) {}

    public record MatrixLine(long id, Integer number, String title, boolean waiver, List<Long> personIds) {}

    public record MatrixSection(TrainingLevel level, String title, List<MatrixLine> lines) {}

    public record DienstPage(
            AttendanceReport report,
            List<InstructorChoice> instructors,
            String defaultTrainer,
            List<DienstColumn> persons,
            List<MatrixSection> sections) {}

    @Transactional
    public void ensureCatalog(long unitId) {
        Unit unit = unitRepository.findById(unitId).orElseThrow(() -> new IllegalArgumentException("Einheit nicht gefunden"));
        Set<String> present = new HashSet<>(competencyRepository.findProductionBookletCodes(unitId));
        for (BookletCatalog.Seed seed : BookletCatalog.seeds()) {
            String code = bookletCode(seed);
            if (!present.add(code)) {
                continue;
            }
            TrainingCompetency row = new TrainingCompetency();
            row.setUnit(unit);
            row.setLevel(seed.level());
            row.setSectionKey(seed.sectionKey());
            row.setSectionTitle(seed.sectionTitle());
            row.setSectionSort(seed.sectionSort());
            row.setItemNumber(seed.itemNumber());
            row.setTitle(seed.title());
            row.setSortOrder(seed.sectionSort() * 100 + (seed.itemNumber() != null ? seed.itemNumber() : 90));
            row.setActive(true);
            row.setFromBooklet(true);
            row.setSectionWaiver(seed.sectionWaiver());
            row.setBookletCode(code);
            row.setTestData(false);
            competencyRepository.save(row);
        }
    }

    @Transactional
    public boolean coursesAssigned(long unitId) {
        return settingsRepository
                .findByUnitId(unitId)
                .map(settings -> settings.getTm1Course() != null || settings.getTm2Course() != null)
                .orElse(false);
    }

    @Transactional
    public UnitTrainingSettings ensureSettings(long unitId) {
        return settingsRepository.findByUnitId(unitId).orElseGet(() -> {
            UnitTrainingSettings settings = new UnitTrainingSettings();
            settings.setUnit(unitRepository.findById(unitId).orElseThrow());
            return settingsRepository.save(settings);
        });
    }

    @Transactional
    public void saveSettings(long unitId, Long tm1CourseId, Long tm2CourseId) {
        UnitTrainingSettings settings = ensureSettings(unitId);
        settings.setTm1Course(resolveSettingsCourse(unitId, tm1CourseId));
        settings.setTm2Course(resolveSettingsCourse(unitId, tm2CourseId));
        settingsRepository.save(settings);
    }

    @Transactional
    public List<OverviewRow> overview(long unitId, boolean onlyOpen) {
        List<TrainingCompetency> competencies = activeCompetencies(unitId);
        UnitTrainingSettings settings = ensureSettings(unitId);
        List<Person> persons = personalService.listSelectablePersons(unitId);
        Map<Long, List<TrainingAchievement>> achievements = achievementsByPerson(persons);
        Map<Long, List<PersonCourseCompletion>> completions = completionsByPerson(persons);
        List<OverviewRow> rows = new ArrayList<>();
        for (Person person : persons) {
            if (person.getAnonymizedAt() != null || person.getStatus() != PersonStatus.ACTIVE) {
                continue;
            }
            List<TrainingAchievement> own = achievements.getOrDefault(person.getId(), List.of());
            List<PersonCourseCompletion> courses = coursesOf(person, completions);
            LevelState tm1 = levelState(competencies, own, courses, settings, TrainingLevel.TM1);
            LevelState tm2 = levelState(competencies, own, courses, settings, TrainingLevel.TM2);
            boolean open = levelOpen(tm1) || levelOpen(tm2);
            if (!onlyOpen || open) {
                rows.add(new OverviewRow(person.getId(), person.displayName(), tm1, tm2));
            }
        }
        return rows;
    }

    @Transactional
    public PersonPage personPage(long unitId, long personId) {
        Person person = requireUnitPerson(unitId, personId);
        List<TrainingCompetency> competencies = activeCompetencies(unitId);
        List<TrainingAchievement> achievements = achievementRepository.findByPersonId(person.getId());
        List<PersonCourseCompletion> completions = completionRepository.findByPersonId(person.getId());
        if (completions.isEmpty() && person.getProductionSourceId() != null) {
            completions = completionRepository.findByPersonId(person.getProductionSourceId());
        }
        UnitTrainingSettings settings = ensureSettings(unitId);
        LevelState tm1 = levelState(competencies, achievements, completions, settings, TrainingLevel.TM1);
        LevelState tm2 = levelState(competencies, achievements, completions, settings, TrainingLevel.TM2);
        return new PersonPage(
                person,
                tm1,
                tm2,
                sections(competencies, achievements, true),
                offer(tm1),
                offer(tm2),
                tm1.complete() && tm1.courseName() == null,
                tm2.complete() && tm2.courseName() == null);
    }

    @Transactional
    public List<TrainingCompetency> catalog(long unitId) {
        return visibleCompetencies(unitId);
    }

    @Transactional
    public void addCompetency(long unitId, TrainingLevel level, String sectionKey, String newSectionTitle, Integer number, String title) {
        if (title == null || title.isBlank()) {
            throw new IllegalArgumentException("Bitte den Text der Kompetenz eintragen.");
        }
        List<TrainingCompetency> existing = visibleCompetencies(unitId);
        String key;
        String sectionTitle;
        int sectionSort;
        if (sectionKey != null && !sectionKey.isBlank()) {
            TrainingCompetency sample = existing.stream()
                    .filter(row -> row.getLevel() == level && row.getSectionKey().equals(sectionKey))
                    .findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("Abschnitt nicht gefunden."));
            key = sample.getSectionKey();
            sectionTitle = sample.getSectionTitle();
            sectionSort = sample.getSectionSort();
        } else {
            if (newSectionTitle == null || newSectionTitle.isBlank()) {
                throw new IllegalArgumentException("Bitte einen Abschnitt angeben.");
            }
            sectionTitle = newSectionTitle.trim();
            key = "eigen-" + Integer.toHexString(sectionTitle.toLowerCase(Locale.GERMAN).hashCode());
            sectionSort = existing.stream()
                    .filter(row -> row.getLevel() == level)
                    .mapToInt(TrainingCompetency::getSectionSort)
                    .max()
                    .orElse(0) + 10;
        }
        Unit unit = unitRepository.findById(unitId).orElseThrow();
        TrainingCompetency row = new TrainingCompetency();
        row.setUnit(unit);
        row.setLevel(level);
        row.setSectionKey(key);
        row.setSectionTitle(sectionTitle);
        row.setSectionSort(sectionSort);
        row.setItemNumber(number);
        row.setTitle(title.trim());
        int sortBase = sectionSort * 100 + (number != null ? number : 80);
        row.setSortOrder(sortBase);
        row.setActive(true);
        row.setFromBooklet(false);
        row.setSectionWaiver(false);
        row.setTestData(testModeService.isEnabled());
        competencyRepository.save(row);
    }

    @Transactional
    public void updateCompetency(long unitId, long competencyId, String title, boolean active) {
        if (title == null || title.isBlank()) {
            throw new IllegalArgumentException("Bitte den Text der Kompetenz eintragen.");
        }
        TrainingCompetency visible = requireInUnit(visibleCompetencies(unitId), competencyId);
        TrainingCompetency writable = writableCompetency(visible);
        writable.setTitle(title.trim());
        writable.setActive(active);
        competencyRepository.save(writable);
    }

    @Transactional
    public List<AwardPrompt> savePersonChecks(
            long unitId,
            long personId,
            List<CheckPick> picks,
            String defaultTrainer,
            LocalDate defaultDate,
            Long reportId,
            AppUserDetails actor) {
        if (picks == null || picks.isEmpty()) {
            throw new IllegalArgumentException("Bitte mindestens eine Kompetenz auswählen.");
        }
        Person person = personalService.writablePersonForTraining(personId);
        assertUnit(person, unitId);
        List<TrainingCompetency> competencies = activeCompetencies(unitId);
        List<TrainingAchievement> existing = achievementRepository.findByPersonId(person.getId());
        boolean tm1Before = score(competencies, TrainingLevel.TM1, existing).complete();
        boolean tm2Before = score(competencies, TrainingLevel.TM2, existing).complete();
        for (CheckPick pick : picks) {
            applyPick(person, competencies, pick, defaultTrainer, defaultDate, reportId, actor);
        }
        return finish(person, competencies, tm1Before, tm2Before);
    }

    @Transactional
    public List<AwardPrompt> removeAchievement(long unitId, long personId, long achievementId) {
        Person person = personalService.writablePersonForTraining(personId);
        assertUnit(person, unitId);
        TrainingAchievement achievement = achievementRepository
                .findById(achievementId)
                .filter(row -> row.getPerson().getId().equals(person.getId()))
                .orElseThrow(() -> new IllegalArgumentException("Nachweis nicht gefunden."));
        List<TrainingCompetency> competencies = activeCompetencies(unitId);
        List<TrainingAchievement> existing = achievementRepository.findByPersonId(person.getId());
        boolean tm1Before = score(competencies, TrainingLevel.TM1, existing).complete();
        boolean tm2Before = score(competencies, TrainingLevel.TM2, existing).complete();
        achievementRepository.delete(achievement);
        achievementRepository.flush();
        return finish(person, competencies, tm1Before, tm2Before);
    }

    @Transactional
    public List<AwardPrompt> revisePerson(
            long unitId,
            long personId,
            List<Long> keepIds,
            Map<Long, String> trainerByAchievement,
            Map<Long, LocalDate> dateByAchievement,
            List<CheckPick> newPicks,
            String defaultTrainer,
            LocalDate defaultDate,
            AppUserDetails actor) {
        Person person = personalService.writablePersonForTraining(personId);
        assertUnit(person, unitId);
        List<TrainingCompetency> competencies = activeCompetencies(unitId);
        List<TrainingAchievement> existing = achievementRepository.findByPersonId(person.getId());
        boolean tm1Before = score(competencies, TrainingLevel.TM1, existing).complete();
        boolean tm2Before = score(competencies, TrainingLevel.TM2, existing).complete();
        Set<Long> keep = keepIds == null ? Set.of() : new HashSet<>(keepIds);
        for (TrainingAchievement row : existing) {
            if (!keep.contains(row.getId())) {
                achievementRepository.delete(row);
                continue;
            }
            String trainer = trainerByAchievement.get(row.getId());
            LocalDate date = dateByAchievement.get(row.getId());
            if (trainer == null || trainer.isBlank() || date == null) {
                throw new IllegalArgumentException("Bitte Ausbilder und Datum für jede Kompetenz angeben.");
            }
            row.setTrainerName(trainer.trim());
            row.setAchievedOn(date);
            achievementRepository.save(row);
        }
        achievementRepository.flush();
        if (newPicks != null) {
            for (CheckPick pick : newPicks) {
                applyPick(person, competencies, pick, defaultTrainer, defaultDate, null, actor);
            }
        }
        return finish(person, competencies, tm1Before, tm2Before);
    }

    @Transactional
    public void confirmAward(long unitId, long personId, TrainingLevel level) {
        Person person = personalService.writablePersonForTraining(personId);
        assertUnit(person, unitId);
        List<TrainingCompetency> competencies = activeCompetencies(unitId);
        List<TrainingAchievement> achievements = achievementRepository.findByPersonId(person.getId());
        TrainingProgress.Score score = score(competencies, level, achievements);
        if (!score.complete()) {
            throw new IllegalArgumentException(level.label() + " ist noch nicht vollständig.");
        }
        UnitTrainingSettings settings = ensureSettings(unitId);
        Course course = settings.courseFor(level);
        if (course == null) {
            throw new IllegalArgumentException("Bitte den Lehrgang für " + level.label() + " in den Einstellungen zuordnen.");
        }
        if (hasCourse(completionRepository.findByPersonId(person.getId()), course, level)) {
            throw new IllegalArgumentException("Der Lehrgang steht bereits in der Personalakte.");
        }
        personalService.awardTrainingCompletion(person.getId(), course.getId(), lastDate(competencies, achievements, level), level.name());
    }

    @Transactional
    public DienstPage dienstPage(long unitId, long reportId) {
        AttendanceReport report = requireReport(unitId, reportId);
        if (!supports(report)) {
            throw new IllegalArgumentException("Kompetenzen lassen sich hier nur für Übungsdienste, Sonderdienste und Sonstiges erfassen.");
        }
        List<TrainingCompetency> competencies = activeCompetencies(unitId);
        UnitTrainingSettings settings = ensureSettings(unitId);
        List<DienstColumn> persons = new ArrayList<>();
        Map<Long, Set<Long>> openByPerson = new LinkedHashMap<>();
        for (Long personId : anwesenheitslisteService.presentPersonIds(unitId, reportId)) {
            Person person;
            try {
                person = personalService.requirePerson(personId);
            } catch (IllegalArgumentException e) {
                continue;
            }
            if (person.getAnonymizedAt() != null) {
                continue;
            }
            List<TrainingAchievement> achievements = achievementRepository.findByPersonId(person.getId());
            List<PersonCourseCompletion> completions = completionRepository.findByPersonId(person.getId());
            if (completions.isEmpty() && person.getProductionSourceId() != null) {
                completions = completionRepository.findByPersonId(person.getProductionSourceId());
            }
            Set<Long> openIds = new LinkedHashSet<>();
            for (SectionLines section : openSections(competencies, achievements, completions, settings)) {
                for (CompetencyLine line : section.lines()) {
                    openIds.add(line.id());
                }
            }
            if (!openIds.isEmpty()) {
                persons.add(new DienstColumn(person.getId(), person.displayName()));
                openByPerson.put(person.getId(), openIds);
            }
        }
        return new DienstPage(
                report,
                instructorChoices(report),
                blankToNull(report.getInstructorResponsible()),
                persons,
                matrix(competencies, persons, openByPerson));
    }

    @Transactional(readOnly = true)
    public boolean offerCompetencyPrompt(AppUserDetails actor, long unitId) {
        return moduleSettingsService.isEnabled(AppModule.AUSBILDUNG, unitId)
                && userPermissionService.hasPermission(actor, unitId, "ausbildung.write");
    }

    @Transactional
    public String checkoffPath(AppUserDetails actor, long unitId, long reportId) {
        if (!canCapture(actor, unitId, reportId)) {
            return null;
        }
        return hasOpenCandidate(unitId, reportId) ? "/ausbildung/dienst/" + reportId + "?unit=" + unitId : null;
    }

    @Transactional
    public boolean shouldHintAusbildung(AppUserDetails actor, long unitId, long reportId) {
        AttendanceReport report = attendanceReportRepository.findById(reportId).orElse(null);
        if (report == null || report.getUnit() == null || !report.getUnit().getId().equals(unitId)) {
            return false;
        }
        if (!moduleSettingsService.isEnabled(AppModule.AUSBILDUNG, unitId) || !supports(report)) {
            return false;
        }
        if (userPermissionService.hasPermission(actor, unitId, "ausbildung.write")) {
            return false;
        }
        return hasOpenCandidate(unitId, reportId);
    }

    @Transactional
    public boolean canCapture(AppUserDetails actor, long unitId, long reportId) {
        AttendanceReport report = attendanceReportRepository.findById(reportId).orElse(null);
        if (report == null || report.getUnit() == null || !report.getUnit().getId().equals(unitId)) {
            return false;
        }
        return moduleSettingsService.isEnabled(AppModule.AUSBILDUNG, unitId)
                && supports(report)
                && userPermissionService.hasPermission(actor, unitId, "ausbildung.write");
    }

    private void applyPick(
            Person person,
            List<TrainingCompetency> competencies,
            CheckPick pick,
            String defaultTrainer,
            LocalDate defaultDate,
            Long reportId,
            AppUserDetails actor) {
        TrainingCompetency visible = requireInUnit(competencies, pick.competencyId());
        if (!visible.isActive()) {
            throw new IllegalArgumentException("Diese Kompetenz ist nicht aktiv.");
        }
        TrainingCompetency stored = writableCompetency(visible);
        String trainer = firstNonBlank(pick.trainerName(), defaultTrainer);
        if (trainer == null) {
            throw new IllegalArgumentException("Bitte einen Ausbilder eintragen.");
        }
        LocalDate date = pick.achievedOn() != null ? pick.achievedOn() : defaultDate;
        if (date == null) {
            throw new IllegalArgumentException("Bitte ein Datum eintragen.");
        }
        TrainingAchievement row = achievementRepository
                .findByPersonIdAndCompetencyId(person.getId(), stored.getId())
                .or(() -> stored.getProductionSourceId() == null
                        ? Optional.empty()
                        : achievementRepository.findByPersonIdAndCompetencyId(person.getId(), stored.getProductionSourceId()))
                .orElseGet(TrainingAchievement::new);
        if (row.getId() == null) {
            row.setUnit(person.getUnit());
            row.setPerson(person);
            row.setCompetency(stored);
            row.setTestData(person.isTestData());
        }
        row.setTrainerName(trainer.trim());
        row.setTrainerPerson(null);
        row.setAchievedOn(date);
        if (reportId != null) {
            AttendanceReport report = requireReport(person.getUnit().getId(), reportId);
            row.setAttendanceReport(report);
        }
        if (actor != null && actor.getUserId() != null) {
            row.setCreatedByUser(userRepository.getReferenceById(actor.getUserId()));
        }
        achievementRepository.save(row);
    }

    private List<AwardPrompt> finish(Person person, List<TrainingCompetency> competencies, boolean tm1Before, boolean tm2Before) {
        List<AwardPrompt> prompts = new ArrayList<>();
        prompts.addAll(transition(person, competencies, TrainingLevel.TM1, tm1Before));
        prompts.addAll(transition(person, competencies, TrainingLevel.TM2, tm2Before));
        return prompts;
    }

    private List<AwardPrompt> transition(Person person, List<TrainingCompetency> competencies, TrainingLevel level, boolean before) {
        List<TrainingAchievement> achievements = achievementRepository.findByPersonId(person.getId());
        TrainingProgress.Score after = score(competencies, level, achievements);
        if (!after.complete()) {
            personalService.revokeTrainingAward(person.getId(), level.name());
            decisionRepository.findByPersonIdAndLevel(person.getId(), level).ifPresent(decisionRepository::delete);
            return List.of();
        }
        if (before) {
            return List.of();
        }
        UnitTrainingSettings settings = ensureSettings(person.getUnit().getId());
        Course course = settings.courseFor(level);
        if (hasCourse(completionRepository.findByPersonId(person.getId()), course, level)) {
            return List.of();
        }
        if (decisionRepository.findByPersonIdAndLevel(person.getId(), level).isPresent()) {
            return List.of();
        }
        TrainingAwardDecision decision = new TrainingAwardDecision();
        decision.setPerson(person);
        decision.setLevel(level);
        decisionRepository.save(decision);
        return List.of(new AwardPrompt(
                person.getId(),
                person.displayName(),
                level.name(),
                level.label(),
                course != null ? course.getName() : null));
    }

    private List<MatrixSection> matrix(
            List<TrainingCompetency> competencies, List<DienstColumn> persons, Map<Long, Set<Long>> openByPerson) {
        List<MatrixSection> matrix = new ArrayList<>();
        if (persons.isEmpty()) {
            return matrix;
        }
        for (SectionLines section : sections(competencies, List.of(), true)) {
            List<MatrixLine> lines = new ArrayList<>();
            for (CompetencyLine line : section.lines()) {
                List<Long> who = new ArrayList<>();
                for (DienstColumn person : persons) {
                    Set<Long> openIds = openByPerson.get(person.personId());
                    if (openIds != null && openIds.contains(line.id())) {
                        who.add(person.personId());
                    }
                }
                if (!who.isEmpty()) {
                    lines.add(new MatrixLine(line.id(), line.number(), line.title(), line.waiver(), who));
                }
            }
            if (!lines.isEmpty()) {
                matrix.add(new MatrixSection(section.level(), section.title(), lines));
            }
        }
        return matrix;
    }

    private List<SectionLines> openSections(
            List<TrainingCompetency> competencies,
            List<TrainingAchievement> achievements,
            List<PersonCourseCompletion> completions,
            UnitTrainingSettings settings) {
        List<SectionLines> open = new ArrayList<>();
        for (SectionLines section : sections(competencies, achievements, true)) {
            LevelState state = levelState(competencies, achievements, completions, settings, section.level());
            if (!levelOpen(state)) {
                continue;
            }
            List<CompetencyLine> missing = section.lines().stream()
                    .filter(line -> !line.satisfied() && !line.satisfiedByWaiver())
                    .toList();
            if (!missing.isEmpty()) {
                open.add(new SectionLines(section.level(), section.key(), section.title(), missing));
            }
        }
        return open;
    }

    private List<SectionLines> sections(List<TrainingCompetency> competencies, List<TrainingAchievement> achievements, boolean activeOnly) {
        Map<String, List<TrainingCompetency>> grouped = new LinkedHashMap<>();
        List<TrainingCompetency> sorted = competencies.stream()
                .filter(row -> !activeOnly || row.isActive())
                .sorted(Comparator.comparing(TrainingCompetency::getLevel).thenComparingInt(TrainingCompetency::getSortOrder))
                .toList();
        for (TrainingCompetency competency : sorted) {
            grouped.computeIfAbsent(competency.getLevel().name() + ":" + competency.getSectionKey(), key -> new ArrayList<>())
                    .add(competency);
        }
        List<SectionLines> sections = new ArrayList<>();
        for (List<TrainingCompetency> group : grouped.values()) {
            TrainingCompetency first = group.get(0);
            TrainingProgress.Score score = score(group, first.getLevel(), achievements);
            List<CompetencyLine> lines = new ArrayList<>();
            for (TrainingCompetency competency : group) {
                if (!competency.isActive() && activeOnly) {
                    continue;
                }
                TrainingAchievement achievement = matchAchievement(achievements, competency);
                boolean waived = score.waivedIds().contains(competency.getId());
                TrainingAchievement waiver = waived ? waiverAchievement(group, achievements) : null;
                lines.add(new CompetencyLine(
                        competency.getId(),
                        competency.getItemNumber(),
                        competency.getTitle(),
                        competency.isSectionWaiver(),
                        achievement != null || waived,
                        waived,
                        achievement != null ? achievement.getId() : null,
                        achievement != null ? achievement.getTrainerName() : waiver != null ? waiver.getTrainerName() : null,
                        achievement != null ? achievement.getAchievedOn() : waiver != null ? waiver.getAchievedOn() : null,
                        achievement != null && achievement.getAttendanceReport() != null
                                ? achievement.getAttendanceReport().getId()
                                : null,
                        achievement != null ? reportLabel(achievement.getAttendanceReport()) : waived ? "über Nachweis" : null));
            }
            sections.add(new SectionLines(first.getLevel(), first.getSectionKey(), first.getSectionTitle(), lines));
        }
        return sections;
    }

    private TrainingAchievement waiverAchievement(List<TrainingCompetency> section, List<TrainingAchievement> achievements) {
        for (TrainingCompetency competency : section) {
            if (competency.isSectionWaiver()) {
                TrainingAchievement achievement = matchAchievement(achievements, competency);
                if (achievement != null) {
                    return achievement;
                }
            }
        }
        return null;
    }

    private LevelState levelState(
            List<TrainingCompetency> competencies,
            List<TrainingAchievement> achievements,
            List<PersonCourseCompletion> completions,
            UnitTrainingSettings settings,
            TrainingLevel level) {
        TrainingProgress.Score score = score(competencies, level, achievements);
        Course course = settings.courseFor(level);
        return new LevelState(
                level,
                score.percent(),
                score.done(),
                score.total(),
                score.complete(),
                hasCourse(completions, course, level),
                course != null ? course.getName() : null);
    }

    private TrainingProgress.Score score(List<TrainingCompetency> competencies, TrainingLevel level, List<TrainingAchievement> achievements) {
        List<TrainingCompetency> ofLevel = competencies.stream()
                .filter(row -> row.isActive() && row.getLevel() == level)
                .toList();
        Set<Long> achieved = new HashSet<>();
        for (TrainingCompetency competency : ofLevel) {
            if (matchAchievement(achievements, competency) != null) {
                achieved.add(competency.getId());
            }
        }
        List<TrainingProgress.Piece> pieces = ofLevel.stream()
                .map(row -> new TrainingProgress.Piece(row.getId(), row.getSectionKey(), row.isSectionWaiver()))
                .toList();
        return TrainingProgress.score(pieces, achieved);
    }

    private TrainingAchievement matchAchievement(List<TrainingAchievement> achievements, TrainingCompetency visible) {
        for (TrainingAchievement achievement : achievements) {
            TrainingCompetency competency = achievement.getCompetency();
            if (competency.getId().equals(visible.getId())) {
                return achievement;
            }
            if (visible.getProductionSourceId() != null && competency.getId().equals(visible.getProductionSourceId())) {
                return achievement;
            }
            if (competency.getProductionSourceId() != null && competency.getProductionSourceId().equals(visible.getId())) {
                return achievement;
            }
        }
        return null;
    }

    private boolean hasOpenCandidate(long unitId, long reportId) {
        try {
            return !dienstPage(unitId, reportId).persons().isEmpty();
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private List<InstructorChoice> instructorChoices(AttendanceReport report) {
        List<InstructorChoice> choices = new ArrayList<>();
        for (Long id : parseIds(report.getInstructorPersonIdsJson())) {
            try {
                Person person = personalService.requirePerson(id);
                if (person.getAnonymizedAt() == null) {
                    choices.add(new InstructorChoice(person.getId(), person.anwesenheitDisplayName()));
                }
            } catch (IllegalArgumentException ignored) {
                // Ausbilder ist nicht mehr in der Einheit
            }
        }
        return choices;
    }

    private List<Long> parseIds(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<Long> ids = objectMapper.readValue(json, ID_LIST);
            return ids == null ? List.of() : ids.stream().filter(Objects::nonNull).distinct().toList();
        } catch (Exception e) {
            return List.of();
        }
    }

    private List<TrainingCompetency> activeCompetencies(long unitId) {
        return visibleCompetencies(unitId).stream().filter(TrainingCompetency::isActive).toList();
    }

    private List<TrainingCompetency> visibleCompetencies(long unitId) {
        ensureCatalog(unitId);
        List<TrainingCompetency> production = competencyRepository.findByUnitIdAndTestDataOrderBySortOrderAscIdAsc(unitId, false);
        if (!testModeService.isEnabled()) {
            return production;
        }
        List<TrainingCompetency> test = competencyRepository.findByUnitIdAndTestDataOrderBySortOrderAscIdAsc(unitId, true);
        return TestModeDataMerge.mergeByProductionSource(
                production,
                test,
                TrainingCompetency::getProductionSourceId,
                TrainingCompetency::getId,
                Comparator.comparingInt(TrainingCompetency::getSortOrder).thenComparing(TrainingCompetency::getId));
    }

    private TrainingCompetency writableCompetency(TrainingCompetency viewed) {
        if (!testModeService.isEnabled()) {
            if (viewed.isTestData()) {
                throw new IllegalArgumentException("Kompetenz ist im Produktivmodus nicht verfügbar.");
            }
            return viewed;
        }
        if (viewed.isTestData()) {
            return viewed;
        }
        return competencyRepository.findByProductionSourceId(viewed.getId()).orElseGet(() -> competencyRepository.save(copyCompetency(viewed)));
    }

    private TrainingCompetency copyCompetency(TrainingCompetency source) {
        TrainingCompetency copy = new TrainingCompetency();
        copy.setUnit(source.getUnit());
        copy.setLevel(source.getLevel());
        copy.setSectionKey(source.getSectionKey());
        copy.setSectionTitle(source.getSectionTitle());
        copy.setSectionSort(source.getSectionSort());
        copy.setItemNumber(source.getItemNumber());
        copy.setTitle(source.getTitle());
        copy.setSortOrder(source.getSortOrder());
        copy.setActive(source.isActive());
        copy.setFromBooklet(source.isFromBooklet());
        copy.setSectionWaiver(source.isSectionWaiver());
        copy.setBookletCode(source.getBookletCode());
        copy.setTestData(true);
        copy.setProductionSourceId(source.getId());
        return copy;
    }

    private Course resolveSettingsCourse(long unitId, Long courseId) {
        if (courseId == null || courseId <= 0) {
            return null;
        }
        Course course = courseRepository.findById(courseId).orElseThrow(() -> new IllegalArgumentException("Lehrgang nicht gefunden."));
        if (course.getUnit() == null || !course.getUnit().getId().equals(unitId)) {
            throw new IllegalArgumentException("Lehrgang gehört nicht zur Einheit.");
        }
        if (course.getProductionSourceId() != null) {
            return courseRepository.findById(course.getProductionSourceId()).orElse(course);
        }
        if (course.isTestData()) {
            throw new IllegalArgumentException("Bitte einen Lehrgang aus dem Produktivbestand zuordnen.");
        }
        return course;
    }

    private Map<Long, List<TrainingAchievement>> achievementsByPerson(List<Person> persons) {
        if (persons.isEmpty()) {
            return Map.of();
        }
        List<Long> ids = persons.stream().map(Person::getId).toList();
        Map<Long, List<TrainingAchievement>> grouped = new LinkedHashMap<>();
        for (TrainingAchievement achievement : achievementRepository.findByPersonIdIn(ids)) {
            grouped.computeIfAbsent(achievement.getPerson().getId(), key -> new ArrayList<>()).add(achievement);
        }
        return grouped;
    }

    private Map<Long, List<PersonCourseCompletion>> completionsByPerson(List<Person> persons) {
        if (persons.isEmpty()) {
            return Map.of();
        }
        Set<Long> ids = new HashSet<>();
        for (Person person : persons) {
            ids.add(person.getId());
            if (person.getProductionSourceId() != null) {
                ids.add(person.getProductionSourceId());
            }
        }
        Map<Long, List<PersonCourseCompletion>> grouped = new LinkedHashMap<>();
        for (PersonCourseCompletion completion : completionRepository.findByPersonIdIn(ids)) {
            grouped.computeIfAbsent(completion.getPerson().getId(), key -> new ArrayList<>()).add(completion);
        }
        return grouped;
    }

    private static List<PersonCourseCompletion> coursesOf(Person person, Map<Long, List<PersonCourseCompletion>> byPerson) {
        List<PersonCourseCompletion> own = byPerson.get(person.getId());
        if (own != null && !own.isEmpty()) {
            return own;
        }
        if (person.getProductionSourceId() != null) {
            return byPerson.getOrDefault(person.getProductionSourceId(), List.of());
        }
        return own != null ? own : List.of();
    }

    private boolean hasCourse(List<PersonCourseCompletion> completions, Course course, TrainingLevel level) {
        if (completions == null) {
            return false;
        }
        for (PersonCourseCompletion completion : completions) {
            Course owned = completion.getCourse();
            if (owned == null) {
                continue;
            }
            if (course != null) {
                if (TrainingCourseMatch.sameCourse(
                        owned.getId(),
                        owned.getProductionSourceId(),
                        owned.getName(),
                        course.getId(),
                        course.getProductionSourceId(),
                        course.getName())) {
                    return true;
                }
            } else if (TrainingCourseMatch.nameLooksLikeLevel(owned.getName(), level)) {
                return true;
            }
        }
        return false;
    }

    private LocalDate lastDate(List<TrainingCompetency> competencies, List<TrainingAchievement> achievements, TrainingLevel level) {
        LocalDate latest = null;
        for (TrainingCompetency competency : competencies) {
            if (competency.getLevel() != level) {
                continue;
            }
            TrainingAchievement achievement = matchAchievement(achievements, competency);
            if (achievement != null && (latest == null || achievement.getAchievedOn().isAfter(latest))) {
                latest = achievement.getAchievedOn();
            }
        }
        return latest != null ? latest : LocalDate.now();
    }

    private Person requireUnitPerson(long unitId, long personId) {
        Person person = personalService.requirePerson(personId);
        assertUnit(person, unitId);
        return person;
    }

    private AttendanceReport requireReport(long unitId, long reportId) {
        AttendanceReport report = attendanceReportRepository
                .findById(reportId)
                .orElseThrow(() -> new IllegalArgumentException("Bericht nicht gefunden."));
        if (report.getUnit() == null || !report.getUnit().getId().equals(unitId)) {
            throw new IllegalArgumentException("Bericht gehört nicht zur Einheit.");
        }
        return report;
    }

    private TrainingCompetency requireInUnit(List<TrainingCompetency> competencies, long competencyId) {
        return competencies.stream()
                .filter(row -> row.getId().equals(competencyId))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Kompetenz nicht gefunden."));
    }

    private static boolean supports(AttendanceReport report) {
        TermineCategory category = report.getTerminCategory();
        return category == TermineCategory.DIENSTPLAN
                || category == TermineCategory.SONDERDIENST
                || category == TermineCategory.SONSTIGES;
    }

    private static boolean levelOpen(LevelState state) {
        return !state.courseOnFile() && !state.complete() && state.total() > 0;
    }

    private static boolean offer(LevelState state) {
        return state.complete() && !state.courseOnFile() && state.courseName() != null;
    }

    private static void assertUnit(Person person, long unitId) {
        if (person.getUnit() == null || !person.getUnit().getId().equals(unitId)) {
            throw new IllegalArgumentException("Person gehört nicht zur Einheit.");
        }
    }

    private static String bookletCode(BookletCatalog.Seed seed) {
        if (seed.sectionWaiver()) {
            return seed.sectionKey() + ":waiver";
        }
        if (seed.itemNumber() == null) {
            return seed.sectionKey() + ":item";
        }
        return seed.sectionKey() + ":" + seed.itemNumber();
    }

    private static String reportLabel(AttendanceReport report) {
        if (report == null) {
            return null;
        }
        String number = report.getReportNumber() != null ? report.getReportNumber() : "Dienst";
        return number + (report.getEventDate() != null ? " · " + report.getEventDate() : "");
    }

    private static String firstNonBlank(String preferred, String fallback) {
        if (preferred != null && !preferred.isBlank()) {
            return preferred.trim();
        }
        if (fallback != null && !fallback.isBlank()) {
            return fallback.trim();
        }
        return null;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
