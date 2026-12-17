package de.feuerwehr.manager.web;

import de.feuerwehr.manager.mail.AccountMailService;
import de.feuerwehr.manager.security.AppUserDetails;
import de.feuerwehr.manager.security.IdleLogoutSupport;
import de.feuerwehr.manager.security.SecurityProperties;
import de.feuerwehr.manager.security.UserPermissionService;
import de.feuerwehr.manager.settings.AppModule;
import de.feuerwehr.manager.settings.GlobalSettingsService;
import de.feuerwehr.manager.settings.ModuleSettingsService;
import de.feuerwehr.manager.settings.TestModeService;
import de.feuerwehr.manager.unit.Unit;
import de.feuerwehr.manager.unit.UnitService;
import de.feuerwehr.manager.user.User;
import de.feuerwehr.manager.user.UserRepository;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@ControllerAdvice(annotations = Controller.class, basePackages = "de.feuerwehr.manager.web")
@RequiredArgsConstructor
@Slf4j
public class WebUiAdvice {

    private final SecurityProperties securityProperties;
    private final AccountMailService accountMailService;
    private final TestModeService testModeService;
    private final UnitService unitService;
    private final ModuleSettingsService moduleSettingsService;
    private final GlobalSettingsService globalSettingsService;
    private final UserRepository userRepository;
    private final UserPermissionService userPermissionService;

    @ModelAttribute("brandName")
    public String brandName() {
        String name = globalSettingsService.get().getFfName();
        if (name != null && !name.isBlank()) {
            return name.trim();
        }
        return "Feuerwehr-Manager";
    }

    @ModelAttribute("customLogoDataUri")
    public String customLogoDataUri() {
        if (!globalSettingsService.hasCustomLogo()) {
            return null;
        }
        return globalSettingsService.get().getLogoBase64();
    }

    @ModelAttribute("currentUserId")
    public Long currentUserId(@AuthenticationPrincipal AppUserDetails user) {
        return user != null ? user.getUserId() : null;
    }

    @ModelAttribute("isSuperAdmin")
    public boolean isSuperAdmin(@AuthenticationPrincipal AppUserDetails user) {
        return user != null && user.getRole().isSuperAdmin();
    }

    @ModelAttribute("isUnitAdmin")
    public boolean isUnitAdmin(@AuthenticationPrincipal AppUserDetails user) {
        return user != null && user.getRole().isUnitAdmin();
    }

    @ModelAttribute("isAdmin")
    public boolean isAdmin(@AuthenticationPrincipal AppUserDetails user) {
        return user != null && user.getRole().isAdminLevel();
    }

    @ModelAttribute("canManageUnits")
    public boolean canManageUnits(@AuthenticationPrincipal AppUserDetails user) {
        return user != null && user.getRole().isSuperAdmin();
    }

    @ModelAttribute("testModeEnabled")
    public boolean testModeEnabled() {
        return testModeService.isEnabled();
    }

    @ModelAttribute("minPasswordLength")
    public int minPasswordLength() {
        return securityProperties.minPasswordLength();
    }

    @ModelAttribute("userTheme")
    public String userTheme(@AuthenticationPrincipal AppUserDetails user) {
        if (user == null) {
            return null;
        }
        try {
            return userRepository.findById(user.getUserId())
                    .map(User::getTheme)
                    .filter(t -> "light".equals(t) || "dark".equals(t))
                    .orElse("dark");
        } catch (Exception e) {
            log.warn("Benutzer-Theme konnte nicht geladen werden: {}", e.getMessage());
            return "dark";
        }
    }

    @ModelAttribute
    public void addActiveUnitContext(
            @AuthenticationPrincipal AppUserDetails user,
            @RequestParam(name = "unit", required = false) Long unitParam,
            HttpServletRequest request,
            Model model) {
        if (user == null) {
            model.addAttribute("unitSwitchDisabled", true);
            return;
        }
        try {
            model.addAttribute("currentRequestPath", buildRequestPath(request));
            model.addAttribute("unitSwitchDisabled", !user.getRole().isSuperAdmin());
            List<Unit> units = unitService.findActiveOrdered(user);
            model.addAttribute("units", units);
            int idleMinutes = 0;
            var activeUnit = unitService.resolveActiveUnit(unitParam, user);
            if (activeUnit.isPresent()) {
                Unit u = activeUnit.get();
                model.addAttribute("unitId", u.getId());
                model.addAttribute("currentUnitName", u.getName());
                model.addAttribute("smtpConfigured", accountMailService.canSendMailForUnit(u.getId()));
                idleMinutes = u.getIdleLogoutMinutes() != null ? u.getIdleLogoutMinutes() : 0;
                model.addAttribute("idleLogoutMinutes", idleMinutes);
            }
            IdleLogoutSupport.storeConfig(request.getSession(false), idleMinutes);
        } catch (Exception e) {
            log.warn("Einheiten-Kontext konnte nicht geladen werden: {}", e.getMessage());
            model.addAttribute("unitSwitchDisabled", true);
        }
    }

    @ModelAttribute
    public void addModuleNavigation(
            @AuthenticationPrincipal AppUserDetails user,
            @RequestParam(name = "unit", required = false) Long unitParam,
            Model model) {
        Long activeUnitId = null;
        if (user != null) {
            activeUnitId = unitService.resolveActiveUnit(unitParam, user).map(Unit::getId).orElse(null);
        }
        if (activeUnitId == null) {
            activeUnitId = (Long) model.getAttribute("unitId");
        }
        try {
            boolean superAdmin = user != null && user.getRole().isSuperAdmin();
            boolean adminLevel = user != null && user.getRole().isAdminLevel();
            for (AppModule module : AppModule.values()) {
                boolean enabled = activeUnitId != null && moduleSettingsService.isEnabled(module, activeUnitId);
                String state;
                // Einsatz-App wird grundlegend überarbeitet — vorerst nur Superadmin
                if (module == AppModule.EINSATZAPP && !superAdmin) {
                    state = "hidden";
                } else if (activeUnitId == null) {
                    state = module == AppModule.PERSONAL && module.implemented() ? "link" : "hidden";
                } else if (!enabled) {
                    state = "hidden";
                } else if (module == AppModule.RESERVIERUNGEN) {
                    // Übersicht + Meine Anträge für alle angemeldeten Nutzer der Einheit
                    state = module.implemented() ? "link" : "soon";
                } else if (!adminLevel
                        && user != null
                        && !userPermissionService.hasModuleAccess(user, activeUnitId, module.key())) {
                    state = "hidden";
                } else if (module.implemented()) {
                    state = "link";
                } else {
                    state = "soon";
                }
                model.addAttribute("nav" + capitalize(module.key()), state);
            }
        } catch (Exception e) {
            log.warn("Modul-Navigation konnte nicht geladen werden: {}", e.getMessage());
            for (AppModule module : AppModule.values()) {
                model.addAttribute("nav" + capitalize(module.key()), "hidden");
            }
        }
    }

    @ModelAttribute("activeNav")
    public String activeNav(HttpServletRequest request) {
        String path = request.getRequestURI();
        if (path.startsWith("/personal")) {
            return "personal";
        }
        if (path.startsWith("/ausbildung")) {
            return "ausbildung";
        }
        if (path.startsWith("/atemschutz")) {
            return "atemschutz";
        }
        if (path.startsWith("/berichte")) {
            return "berichte";
        }
        if (path.startsWith("/termine")) {
            return "termine";
        }
        if (path.startsWith("/auswertung")) {
            return "auswertung";
        }
        if (path.startsWith("/reservierungen")) {
            return "reservierungen";
        }
        if (path.startsWith("/einsatzapp")) {
            return "einsatzapp";
        }
        if (path.startsWith("/mediathek")) {
            return "mediathek";
        }
        if (path.startsWith("/einsatz/manuell")) {
            return "einsatz-manuell";
        }
        if (path.startsWith("/my-area") || path.startsWith("/profile")) {
            return "my-area";
        }
        if (path.startsWith("/test-schnittstellen")) {
            return "test-schnittstellen";
        }
        if (path.startsWith("/test-alarm")) {
            return "test-alarm";
        }
        if (path.startsWith("/admin")) {
            return "admin";
        }
        if (path.startsWith("/settings")) {
            return "settings";
        }
        if ("/".equals(path)) {
            return "home";
        }
        return "";
    }

    private static String capitalize(String key) {
        if (key == null || key.isEmpty()) {
            return key;
        }
        return Character.toUpperCase(key.charAt(0)) + key.substring(1);
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public String handleMaxUploadSize(
            MaxUploadSizeExceededException ex, HttpServletRequest request, RedirectAttributes redirectAttributes) {
        String requestUri = request.getRequestURI() != null ? request.getRequestURI() : "";
        String unit = request.getParameter("unit");
        if (requestUri.contains("/mediathek")) {
            redirectAttributes.addFlashAttribute(
                    "error", "Die Datei ist zu groß (max. 40 MB für Mediathek-Uploads).");
            String folder = request.getParameter("folder");
            if (unit != null && !unit.isBlank() && folder != null && !folder.isBlank()) {
                return "redirect:/mediathek?unit=" + unit + "&folder=" + folder;
            }
            if (unit != null && !unit.isBlank()) {
                return "redirect:/mediathek?unit=" + unit;
            }
            return "redirect:/mediathek";
        }
        redirectAttributes.addFlashAttribute(
                "error",
                "Die Import-Datei ist zu groß (max. 128 MB). Bitte eine kleinere Backup-Datei verwenden.");
        if (requestUri.contains("/admin/global/import-export")) {
            return "redirect:/admin?scope=global&tab=import-export";
        }
        if (unit != null && !unit.isBlank()) {
            return "redirect:/admin?scope=einheit&tab=import-export&unit=" + unit;
        }
        return "redirect:/admin?scope=einheit&tab=import-export";
    }

    private static String buildRequestPath(HttpServletRequest request) {
        String path = request.getRequestURI();
        String query = request.getQueryString();
        if (query == null || query.isBlank()) {
            return path;
        }
        return path + "?" + query;
    }
}
