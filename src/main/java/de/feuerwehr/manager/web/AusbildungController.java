package de.feuerwehr.manager.web;

import de.feuerwehr.manager.ausbildung.AusbildungService;
import de.feuerwehr.manager.ausbildung.AusbildungService.CheckPick;
import de.feuerwehr.manager.ausbildung.AwardPrompt;
import de.feuerwehr.manager.ausbildung.TrainingCompetency;
import de.feuerwehr.manager.ausbildung.TrainingLevel;
import de.feuerwehr.manager.pdf.HtmlPdfService;
import de.feuerwehr.manager.personal.PersonalService;
import de.feuerwehr.manager.pdf.PdfDownloadResponse;
import de.feuerwehr.manager.security.AccessControlService;
import de.feuerwehr.manager.security.AppUserDetails;
import de.feuerwehr.manager.security.UserPermissionService;
import de.feuerwehr.manager.settings.AppModule;
import de.feuerwehr.manager.settings.ModuleSettingsService;
import de.feuerwehr.manager.unit.Unit;
import de.feuerwehr.manager.unit.UnitService;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
@RequestMapping("/ausbildung")
@RequiredArgsConstructor
public class AusbildungController {

    private final UnitService unitService;
    private final ModuleSettingsService moduleSettingsService;
    private final AccessControlService accessControlService;
    private final UserPermissionService userPermissionService;
    private final AusbildungService ausbildungService;
    private final PersonalService personalService;
    private final HtmlPdfService htmlPdfService;

    public record SectionOption(TrainingLevel level, String key, String title) {}

    @GetMapping
    public String index(
            @AuthenticationPrincipal AppUserDetails actor,
            @RequestParam(name = "unit", required = false) Long unitId,
            @RequestParam(name = "alle", defaultValue = "false") boolean alle,
            Model model,
            RedirectAttributes redirectAttributes) {
        try {
            Unit unit = resolve(actor, unitId);
            requireRead(actor, unit.getId());
            model.addAttribute("unitId", unit.getId());
            model.addAttribute("currentUnitName", unit.getName());
            model.addAttribute("rows", ausbildungService.overview(unit.getId(), !alle));
            model.addAttribute("showAll", alle);
            model.addAttribute("coursesAssigned", ausbildungService.coursesAssigned(unit.getId()));
            model.addAttribute("canWrite", canWrite(actor, unit.getId()));
            model.addAttribute("promptReturn", "/ausbildung?unit=" + unit.getId());
            model.addAttribute("pageTitle", "Ausbildung");
            return "ausbildung/index";
        } catch (IllegalArgumentException e) {
            redirectAttributes.addFlashAttribute("error", e.getMessage());
            return "redirect:/";
        }
    }

    @GetMapping("/personen/{personId}")
    public String person(
            @AuthenticationPrincipal AppUserDetails actor,
            @RequestParam(name = "unit", required = false) Long unitId,
            @RequestParam(name = "bearbeiten", defaultValue = "false") boolean bearbeiten,
            @PathVariable long personId,
            Model model,
            RedirectAttributes redirectAttributes) {
        try {
            Unit unit = resolve(actor, unitId);
            requireRead(actor, unit.getId());
            AusbildungService.PersonPage page = ausbildungService.personPage(unit.getId(), personId);
            model.addAttribute("unitId", unit.getId());
            model.addAttribute("page", page);
            boolean canCorrect = canCorrect(actor, unit.getId());
            model.addAttribute("canWrite", canWrite(actor, unit.getId()));
            model.addAttribute("canCorrect", canCorrect);
            model.addAttribute("editing", bearbeiten && canCorrect);
            model.addAttribute("unitPersons", personalService.listSelectablePersons(unit.getId()));
            model.addAttribute("today", LocalDate.now());
            model.addAttribute("promptReturn", "/ausbildung/personen/" + personId + "?unit=" + unit.getId());
            model.addAttribute("pageTitle", "Ausbildung · " + page.person().displayName());
            return "ausbildung/person";
        } catch (IllegalArgumentException e) {
            redirectAttributes.addFlashAttribute("error", e.getMessage());
            return unitId != null ? "redirect:/ausbildung?unit=" + unitId : "redirect:/ausbildung";
        }
    }

    @GetMapping("/personen/{personId}/pdf")
    public ResponseEntity<byte[]> pdf(
            @AuthenticationPrincipal AppUserDetails actor,
            @RequestParam(name = "unit", required = false) Long unitId,
            @PathVariable long personId) {
        Unit unit = resolve(actor, unitId);
        requireRead(actor, unit.getId());
        AusbildungService.PersonPage page = ausbildungService.personPage(unit.getId(), personId);
        Map<String, Object> model = new LinkedHashMap<>();
        model.put("printTitle", "Ausbildungsnachweis");
        model.put("printSubtitle", unit.getName() + " · " + page.person().displayName());
        model.put("page", page);
        if (unit.getLogoBase64() != null && !unit.getLogoBase64().isBlank()) {
            model.put("unitLogoBase64", unit.getLogoBase64());
        }
        byte[] pdf = htmlPdfService.renderPdf("ausbildung/druck", model);
        String filename = "Ausbildung-" + page.person().getLastName() + "-" + page.person().getFirstName() + ".pdf";
        return PdfDownloadResponse.inline(filename, pdf);
    }

    @PostMapping("/personen/{personId}")
    public String savePerson(
            @AuthenticationPrincipal AppUserDetails actor,
            @RequestParam long unit,
            @PathVariable long personId,
            @RequestParam(name = "competencyId", required = false) List<Long> competencyIds,
            @RequestParam(name = "editMode", defaultValue = "false") boolean editMode,
            @RequestParam(name = "keep", required = false) List<Long> keepIds,
            @RequestParam(required = false) String trainerName,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate achievedOn,
            @RequestParam(name = "reportId", required = false) Long reportId,
            @RequestParam Map<String, String> params,
            RedirectAttributes redirectAttributes) {
        try {
            Unit resolved = resolve(actor, unit);
            List<AwardPrompt> prompts;
            if (editMode) {
                requireCorrect(actor, resolved.getId());
                Map<Long, String> trainers = new LinkedHashMap<>();
                Map<Long, LocalDate> dates = new LinkedHashMap<>();
                if (keepIds != null) {
                    for (Long id : keepIds) {
                        if (id == null) {
                            continue;
                        }
                        trainers.put(id, blankToNull(params.get("trainer-" + id)));
                        String rawDate = params.get("date-" + id);
                        dates.put(id, rawDate == null || rawDate.isBlank() ? null : LocalDate.parse(rawDate));
                    }
                }
                prompts = ausbildungService.revisePerson(
                        resolved.getId(),
                        personId,
                        keepIds,
                        trainers,
                        dates,
                        toPicks(competencyIds),
                        trainerName,
                        achievedOn,
                        actor);
            } else {
                requireWrite(actor, resolved.getId());
                prompts = ausbildungService.savePersonChecks(
                        resolved.getId(), personId, toPicks(competencyIds), trainerName, achievedOn, reportId, actor);
            }
            flashPrompts(redirectAttributes, prompts, "Kompetenzen wurden gespeichert.");
            return "redirect:/ausbildung/personen/" + personId + "?unit=" + resolved.getId();
        } catch (IllegalArgumentException | java.time.format.DateTimeParseException e) {
            redirectAttributes.addFlashAttribute("error", e.getMessage());
            return "redirect:/ausbildung/personen/" + personId + "?unit=" + unit;
        }
    }

    @PostMapping("/personen/{personId}/nachweise/{achievementId}/entfernen")
    public String remove(
            @AuthenticationPrincipal AppUserDetails actor,
            @RequestParam long unit,
            @PathVariable long personId,
            @PathVariable long achievementId,
            RedirectAttributes redirectAttributes) {
        try {
            Unit resolved = resolve(actor, unit);
            requireCorrect(actor, resolved.getId());
            ausbildungService.removeAchievement(resolved.getId(), personId, achievementId);
            redirectAttributes.addFlashAttribute("saved", true);
            redirectAttributes.addFlashAttribute("message", "Nachweis wurde entfernt.");
            return "redirect:/ausbildung/personen/" + personId + "?unit=" + resolved.getId();
        } catch (IllegalArgumentException e) {
            redirectAttributes.addFlashAttribute("error", e.getMessage());
            return "redirect:/ausbildung/personen/" + personId + "?unit=" + unit;
        }
    }

    @GetMapping("/dienst/{reportId}")
    public String dienst(
            @AuthenticationPrincipal AppUserDetails actor,
            @RequestParam(name = "unit", required = false) Long unitId,
            @PathVariable long reportId,
            Model model,
            RedirectAttributes redirectAttributes) {
        try {
            Unit unit = resolve(actor, unitId);
            requireWrite(actor, unit.getId());
            model.addAttribute("unitId", unit.getId());
            model.addAttribute("dienst", ausbildungService.dienstPage(unit.getId(), reportId));
            model.addAttribute("unitPersons", personalService.listSelectablePersons(unit.getId()));
            model.addAttribute("promptReturn", "/ausbildung/dienst/" + reportId + "?unit=" + unit.getId());
            model.addAttribute("pageTitle", "Kompetenzen erfassen");
            return "ausbildung/dienst";
        } catch (IllegalArgumentException e) {
            redirectAttributes.addFlashAttribute("error", e.getMessage());
            return unitId != null ? "redirect:/berichte?unit=" + unitId + "&tab=anwesenheit" : "redirect:/berichte";
        }
    }

    @PostMapping("/dienst/{reportId}")
    public String saveDienst(
            @AuthenticationPrincipal AppUserDetails actor,
            @RequestParam long unit,
            @PathVariable long reportId,
            @RequestParam(name = "pick", required = false) List<String> picks,
            @RequestParam(required = false) String trainerName,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate achievedOn,
            @RequestParam Map<String, String> params,
            RedirectAttributes redirectAttributes) {
        try {
            Unit resolved = resolve(actor, unit);
            requireWrite(actor, resolved.getId());
            Map<Long, List<CheckPick>> byPerson = new LinkedHashMap<>();
            if (picks != null) {
                for (String pick : picks) {
                    String[] parts = pick.split(":", 2);
                    if (parts.length != 2) {
                        continue;
                    }
                    long personId = Long.parseLong(parts[0]);
                    long competencyId = Long.parseLong(parts[1]);
                    String rowTrainer = params.get("trainer-" + personId + "-" + competencyId);
                    String rowDate = params.get("date-" + personId + "-" + competencyId);
                    LocalDate date = rowDate == null || rowDate.isBlank() ? null : LocalDate.parse(rowDate);
                    byPerson.computeIfAbsent(personId, key -> new ArrayList<>())
                            .add(new CheckPick(competencyId, blankToNull(rowTrainer), date));
                }
            }
            if (byPerson.isEmpty()) {
                throw new IllegalArgumentException("Bitte mindestens eine Kompetenz auswählen.");
            }
            List<AwardPrompt> prompts = new ArrayList<>();
            for (Map.Entry<Long, List<CheckPick>> entry : byPerson.entrySet()) {
                prompts.addAll(ausbildungService.savePersonChecks(
                        resolved.getId(), entry.getKey(), entry.getValue(), trainerName, achievedOn, reportId, actor));
            }
            flashPrompts(redirectAttributes, prompts, "Kompetenzen wurden zum Dienst gespeichert.");
            return "redirect:/ausbildung/dienst/" + reportId + "?unit=" + resolved.getId();
        } catch (IllegalArgumentException | java.time.format.DateTimeParseException e) {
            redirectAttributes.addFlashAttribute("error", e.getMessage());
            return "redirect:/ausbildung/dienst/" + reportId + "?unit=" + unit;
        }
    }

    @PostMapping("/uebernehmen")
    public String confirm(
            @AuthenticationPrincipal AppUserDetails actor,
            @RequestParam long unit,
            @RequestParam long personId,
            @RequestParam String level,
            @RequestParam(required = false) String returnTo,
            RedirectAttributes redirectAttributes) {
        try {
            Unit resolved = resolve(actor, unit);
            requireWrite(actor, resolved.getId());
            ausbildungService.confirmAward(resolved.getId(), personId, TrainingLevel.fromCode(level));
            redirectAttributes.addFlashAttribute("saved", true);
            redirectAttributes.addFlashAttribute("message", "Der Lehrgang wurde in die Personalakte übernommen.");
            return safeReturn(returnTo, resolved.getId());
        } catch (IllegalArgumentException e) {
            redirectAttributes.addFlashAttribute("error", e.getMessage());
            return safeReturn(returnTo, unit);
        }
    }

    @GetMapping("/katalog")
    public String catalog(
            @AuthenticationPrincipal AppUserDetails actor,
            @RequestParam(name = "unit", required = false) Long unitId,
            Model model,
            RedirectAttributes redirectAttributes) {
        try {
            Unit unit = resolve(actor, unitId);
            requireWrite(actor, unit.getId());
            List<TrainingCompetency> competencies = ausbildungService.catalog(unit.getId());
            model.addAttribute("unitId", unit.getId());
            model.addAttribute("competencies", competencies);
            model.addAttribute("sections", sectionOptions(competencies));
            model.addAttribute("levels", TrainingLevel.values());
            model.addAttribute("pageTitle", "Kompetenzen");
            return "ausbildung/katalog";
        } catch (IllegalArgumentException e) {
            redirectAttributes.addFlashAttribute("error", e.getMessage());
            return unitId != null ? "redirect:/ausbildung?unit=" + unitId : "redirect:/ausbildung";
        }
    }

    @PostMapping("/katalog")
    public String addCompetency(
            @AuthenticationPrincipal AppUserDetails actor,
            @RequestParam long unit,
            @RequestParam String level,
            @RequestParam(required = false) String sectionKey,
            @RequestParam(required = false) String newSectionTitle,
            @RequestParam(required = false) String itemNumber,
            @RequestParam String title,
            RedirectAttributes redirectAttributes) {
        try {
            Unit resolved = resolve(actor, unit);
            requireWrite(actor, resolved.getId());
            TrainingLevel parsedLevel = TrainingLevel.fromCode(level);
            String parsedKey = sectionKey;
            if (sectionKey != null && sectionKey.contains("|")) {
                String[] parts = sectionKey.split("\\|", 2);
                parsedLevel = TrainingLevel.fromCode(parts[0]);
                parsedKey = parts[1];
            }
            Integer number = null;
            if (itemNumber != null && !itemNumber.isBlank()) {
                try {
                    number = Integer.valueOf(itemNumber.trim());
                } catch (NumberFormatException e) {
                    throw new IllegalArgumentException("Die Nummer muss eine ganze Zahl sein.");
                }
            }
            ausbildungService.addCompetency(
                    resolved.getId(), parsedLevel, parsedKey, newSectionTitle, number, title);
            redirectAttributes.addFlashAttribute("saved", true);
            redirectAttributes.addFlashAttribute("message", "Kompetenz wurde angelegt.");
        } catch (IllegalArgumentException e) {
            redirectAttributes.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/ausbildung/katalog?unit=" + unit;
    }

    @PostMapping("/katalog/{competencyId}")
    public String updateCompetency(
            @AuthenticationPrincipal AppUserDetails actor,
            @RequestParam long unit,
            @PathVariable long competencyId,
            @RequestParam String title,
            @RequestParam(defaultValue = "false") boolean active,
            RedirectAttributes redirectAttributes) {
        try {
            Unit resolved = resolve(actor, unit);
            requireWrite(actor, resolved.getId());
            ausbildungService.updateCompetency(resolved.getId(), competencyId, title, active);
            redirectAttributes.addFlashAttribute("saved", true);
            redirectAttributes.addFlashAttribute("message", "Kompetenz wurde gespeichert.");
        } catch (IllegalArgumentException e) {
            redirectAttributes.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/ausbildung/katalog?unit=" + unit;
    }

    private List<SectionOption> sectionOptions(List<TrainingCompetency> competencies) {
        Map<String, SectionOption> options = new LinkedHashMap<>();
        for (TrainingCompetency competency : competencies) {
            options.putIfAbsent(
                    competency.getLevel().name() + ":" + competency.getSectionKey(),
                    new SectionOption(competency.getLevel(), competency.getSectionKey(), competency.getSectionTitle()));
        }
        return List.copyOf(options.values());
    }

    private void flashPrompts(RedirectAttributes redirectAttributes, List<AwardPrompt> prompts, String message) {
        redirectAttributes.addFlashAttribute("saved", true);
        redirectAttributes.addFlashAttribute("message", message);
        if (prompts != null && !prompts.isEmpty()) {
            redirectAttributes.addFlashAttribute("awardPrompts", prompts);
        }
    }

    private String safeReturn(String returnTo, long unitId) {
        if (returnTo != null && returnTo.startsWith("/ausbildung")) {
            return "redirect:" + returnTo;
        }
        return "redirect:/ausbildung?unit=" + unitId;
    }

    private Unit resolve(AppUserDetails actor, Long unitId) {
        Unit unit = unitService
                .resolveActiveUnit(unitId, actor)
                .orElseThrow(() -> new IllegalArgumentException("Keine gültige Einheit."));
        accessControlService.requireUnitAccess(actor, unit.getId());
        if (!moduleSettingsService.isEnabled(AppModule.AUSBILDUNG, unit.getId())) {
            throw new IllegalArgumentException("Das Modul Ausbildung ist für diese Einheit nicht aktiv.");
        }
        return unit;
    }

    private void requireRead(AppUserDetails actor, long unitId) {
        if (!userPermissionService.hasPermission(actor, unitId, "ausbildung.read")
                && !userPermissionService.hasPermission(actor, unitId, "ausbildung.write")) {
            throw new IllegalArgumentException("Keine Berechtigung für diese Aktion.");
        }
    }

    private void requireWrite(AppUserDetails actor, long unitId) {
        userPermissionService.requirePermission(actor, unitId, "ausbildung.write");
    }

    private boolean canWrite(AppUserDetails actor, long unitId) {
        return userPermissionService.hasPermission(actor, unitId, "ausbildung.write");
    }

    private boolean canCorrect(AppUserDetails actor, long unitId) {
        return userPermissionService.hasPermission(actor, unitId, "ausbildung.correct");
    }

    private void requireCorrect(AppUserDetails actor, long unitId) {
        userPermissionService.requirePermission(actor, unitId, "ausbildung.correct");
    }

    private static List<CheckPick> toPicks(List<Long> competencyIds) {
        List<CheckPick> picks = new ArrayList<>();
        if (competencyIds == null) {
            return picks;
        }
        for (Long competencyId : competencyIds) {
            if (competencyId != null) {
                picks.add(new CheckPick(competencyId, null, null));
            }
        }
        return picks;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
