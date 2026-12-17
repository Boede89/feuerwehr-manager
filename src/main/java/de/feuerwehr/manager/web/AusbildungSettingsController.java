package de.feuerwehr.manager.web;

import de.feuerwehr.manager.ausbildung.AusbildungService;
import de.feuerwehr.manager.ausbildung.UnitTrainingSettings;
import de.feuerwehr.manager.personal.Course;
import de.feuerwehr.manager.personal.PersonalService;
import de.feuerwehr.manager.security.AccessControlService;
import de.feuerwehr.manager.security.AppUserDetails;
import de.feuerwehr.manager.settings.AppModule;
import de.feuerwehr.manager.settings.ModuleSettingsService;
import de.feuerwehr.manager.unit.Unit;
import de.feuerwehr.manager.unit.UnitService;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
@RequestMapping("/settings/ausbildung")
@RequiredArgsConstructor
public class AusbildungSettingsController {

    private final UnitService unitService;
    private final ModuleSettingsService moduleSettingsService;
    private final AccessControlService accessControlService;
    private final PersonalService personalService;
    private final AusbildungService ausbildungService;

    @GetMapping
    public String index(
            @AuthenticationPrincipal AppUserDetails actor,
            @RequestParam(name = "unit", required = false) Long unitId,
            Model model,
            RedirectAttributes redirectAttributes) {
        try {
            accessControlService.requireAdminLevel(actor);
            Unit unit = resolve(actor, unitId);
            UnitTrainingSettings settings = ausbildungService.ensureSettings(unit.getId());
            List<Course> courses = personalService.listCourses(unit.getId(), true);
            model.addAttribute("unitId", unit.getId());
            model.addAttribute("currentUnitName", unit.getName());
            model.addAttribute("courses", courses);
            model.addAttribute("tm1CourseId", visibleCourseId(courses, settings.getTm1Course()));
            model.addAttribute("tm2CourseId", visibleCourseId(courses, settings.getTm2Course()));
            return "settings/ausbildung";
        } catch (IllegalArgumentException e) {
            redirectAttributes.addFlashAttribute("error", e.getMessage());
            return unitId != null
                    ? "redirect:/admin?scope=einheit&tab=module&unit=" + unitId
                    : "redirect:/settings";
        }
    }

    @PostMapping
    public String save(
            @AuthenticationPrincipal AppUserDetails actor,
            @RequestParam long unit,
            @RequestParam(required = false) Long tm1CourseId,
            @RequestParam(required = false) Long tm2CourseId,
            RedirectAttributes redirectAttributes) {
        try {
            accessControlService.requireAdminLevel(actor);
            Unit resolved = resolve(actor, unit);
            ausbildungService.saveSettings(resolved.getId(), tm1CourseId, tm2CourseId);
            redirectAttributes.addFlashAttribute("saved", true);
            redirectAttributes.addFlashAttribute("message", "Lehrgänge wurden zugeordnet.");
        } catch (IllegalArgumentException e) {
            redirectAttributes.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/settings/ausbildung?unit=" + unit;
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

    private static Long visibleCourseId(List<Course> courses, Course selected) {
        if (selected == null) {
            return null;
        }
        for (Course course : courses) {
            if (course.getId().equals(selected.getId())) {
                return course.getId();
            }
            if (course.getProductionSourceId() != null && course.getProductionSourceId().equals(selected.getId())) {
                return course.getId();
            }
        }
        return selected.getId();
    }
}
