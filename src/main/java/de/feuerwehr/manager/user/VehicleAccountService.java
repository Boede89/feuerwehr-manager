package de.feuerwehr.manager.user;

import de.feuerwehr.manager.dsgvo.AuditEventType;
import de.feuerwehr.manager.dsgvo.AuditService;
import de.feuerwehr.manager.security.AccessControlService;
import de.feuerwehr.manager.security.AppUserDetails;
import de.feuerwehr.manager.security.SecurityProperties;
import de.feuerwehr.manager.security.TotpSecretCodec;
import de.feuerwehr.manager.settings.TestModeService;
import de.feuerwehr.manager.technik.Vehicle;
import de.feuerwehr.manager.technik.VehicleRepository;
import de.feuerwehr.manager.unit.Unit;
import de.feuerwehr.manager.unit.UnitRepository;
import jakarta.servlet.http.HttpServletRequest;
import java.security.SecureRandom;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Legt Tablet-Konten für Fahrzeuge an. Benutzername und Passwort werden erzeugt. */
@Service
@RequiredArgsConstructor
public class VehicleAccountService {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String PASSWORD_ALPHABET =
            "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789";

    private final UserRepository userRepository;
    private final VehicleRepository vehicleRepository;
    private final UnitRepository unitRepository;
    private final UserPermissionOverrideRepository permissionOverrideRepository;
    private final PasswordEncoder passwordEncoder;
    private final SecurityProperties securityProperties;
    private final AccessControlService accessControlService;
    private final TestModeService testModeService;
    private final AuditService auditService;
    private final TotpSecretCodec totpSecretCodec;

    public record CreatedVehicleAccount(User user, String username, String password, String vehicleName) {}

    @Transactional(readOnly = true)
    public List<Vehicle> listVehiclesWithoutAccount(long unitId) {
        Set<Long> taken = new HashSet<>(userRepository.findActiveVehicleIdsByUnitId(unitId));
        return vehicleRepository
                .findByUnitIdAndTestDataOrderBySortOrderAscNameAsc(unitId, testModeService.isEnabled())
                .stream()
                .filter(Vehicle::isActive)
                .filter(vehicle -> !taken.contains(vehicle.getId()))
                .toList();
    }

    @Transactional
    public CreatedVehicleAccount create(
            long unitId, long vehicleId, AppUserDetails actor, HttpServletRequest request) {
        accessControlService.requireAdminLevel(actor);
        accessControlService.requireUnitAccess(actor, unitId);
        Vehicle vehicle = vehicleRepository
                .findByIdAndUnitId(vehicleId, unitId)
                .orElseThrow(() -> new IllegalArgumentException("Fahrzeug nicht gefunden"));
        if (!vehicle.isActive()) {
            throw new IllegalArgumentException("Für ein inaktives Fahrzeug kann kein Konto angelegt werden");
        }
        if (userRepository.existsByVehicle_IdAndAnonymizedAtIsNull(vehicleId)) {
            throw new IllegalArgumentException("Für dieses Fahrzeug gibt es bereits ein Benutzerkonto");
        }

        String username = allocateUsername(vehicle.getName());
        String password = generatePassword();
        User user = new User();
        user.setUsername(username);
        user.setDisplayName(vehicle.getName().trim());
        user.setRole(UserRole.USER);
        user.setUnit(vehicle.getUnit());
        user.setActive(true);
        user.setPasswordHash(passwordEncoder.encode(password));
        user.setMustChangePassword(false);
        user.setVehicleAccount(true);
        user.setVehicle(vehicle);
        rememberPassword(user, password);
        User saved = userRepository.save(user);

        UserPermissionOverride grant = new UserPermissionOverride();
        grant.setUser(saved);
        grant.setPermission("einsatzapp.read");
        grant.setEffect(PermissionOverrideEffect.GRANT);
        permissionOverrideRepository.save(grant);

        auditService.record(
                AuditEventType.USER_CREATED,
                actor.getUserId(),
                saved.getId(),
                request,
                "Fahrzeugbenutzer angelegt");
        return new CreatedVehicleAccount(saved, username, password, vehicle.getName());
    }

    @Transactional(readOnly = true)
    public List<User> listTestAccounts(long unitId) {
        return userRepository.findTestAccountsByUnitId(unitId);
    }

    @Transactional
    public CreatedVehicleAccount createTestAccount(
            long unitId, AppUserDetails actor, HttpServletRequest request) {
        accessControlService.requireAdminLevel(actor);
        accessControlService.requireUnitAccess(actor, unitId);
        if (!userRepository.findTestAccountsByUnitId(unitId).isEmpty()) {
            throw new IllegalArgumentException("Für diese Einheit gibt es bereits einen Testbenutzer");
        }
        Unit unit = unitRepository
                .findById(unitId)
                .orElseThrow(() -> new IllegalArgumentException("Einheit nicht gefunden"));
        String username = allocateUsername("testtablet");
        String password = generatePassword();
        User user = new User();
        user.setUsername(username);
        user.setDisplayName("Test-Tablet");
        user.setRole(UserRole.USER);
        user.setUnit(unit);
        user.setActive(true);
        user.setPasswordHash(passwordEncoder.encode(password));
        user.setMustChangePassword(false);
        user.setVehicleAccount(true);
        user.setTestAccount(true);
        rememberPassword(user, password);
        User saved = userRepository.save(user);

        UserPermissionOverride grant = new UserPermissionOverride();
        grant.setUser(saved);
        grant.setPermission("einsatzapp.read");
        grant.setEffect(PermissionOverrideEffect.GRANT);
        permissionOverrideRepository.save(grant);

        auditService.record(
                AuditEventType.USER_CREATED,
                actor.getUserId(),
                saved.getId(),
                request,
                "Testbenutzer für Einsatz-App angelegt");
        return new CreatedVehicleAccount(saved, username, password, "Test-Tablet");
    }

    @Transactional(readOnly = true)
    public String revealPassword(long userId, AppUserDetails actor) {
        User user = requireVehicleAccount(userId, actor);
        if (user.getVehiclePasswordEnc() == null || user.getVehiclePasswordEnc().isBlank()) {
            throw new IllegalArgumentException(
                    "Für dieses Fahrzeugkonto ist noch kein einsehbares Passwort gespeichert. Bitte zuerst ein neues Passwort setzen.");
        }
        try {
            String password = totpSecretCodec.decode(user.getVehiclePasswordEnc());
            if (password == null || password.isBlank()) {
                throw new IllegalArgumentException("Passwort konnte nicht gelesen werden.");
            }
            return password;
        } catch (IllegalStateException e) {
            throw new IllegalArgumentException(
                    "Passwort konnte nicht entschlüsselt werden. Bitte ein neues Passwort setzen.");
        }
    }

    @Transactional
    public String changePassword(
            long userId,
            String newPassword,
            boolean generate,
            AppUserDetails actor,
            HttpServletRequest request) {
        User user = requireVehicleAccount(userId, actor);
        String password = generate ? generatePassword() : newPassword;
        int min = Math.max(10, securityProperties.minPasswordLength());
        if (password == null || password.length() < min) {
            throw new IllegalArgumentException("Passwort mindestens " + min + " Zeichen");
        }
        user.setPasswordHash(passwordEncoder.encode(password));
        user.setMustChangePassword(false);
        rememberPassword(user, password);
        userRepository.save(user);
        auditService.record(
                AuditEventType.PASSWORD_CHANGED,
                actor.getUserId(),
                user.getId(),
                request,
                "Fahrzeugpasswort durch Administrator geändert");
        return password;
    }

    public void rememberPassword(User user, String plainPassword) {
        if (user == null || !user.isVehicleAccount() || plainPassword == null || plainPassword.isBlank()) {
            return;
        }
        user.setVehiclePasswordEnc(totpSecretCodec.encode(plainPassword));
    }

    private User requireVehicleAccount(long userId, AppUserDetails actor) {
        accessControlService.requireAdminLevel(actor);
        User user = userRepository
                .findByIdWithUnitAndVehicle(userId)
                .orElseThrow(() -> new IllegalArgumentException("Benutzer nicht gefunden"));
        if (user.getAnonymizedAt() != null) {
            throw new IllegalArgumentException("Konto wurde gelöscht");
        }
        if (!user.isVehicleAccount()) {
            throw new IllegalArgumentException("Das ist kein Fahrzeugbenutzer");
        }
        if (user.getUnit() != null) {
            accessControlService.requireUnitAccess(actor, user.getUnit().getId());
        }
        accessControlService.requireCanManageUser(actor, user);
        return user;
    }

    private String allocateUsername(String vehicleName) {
        String base = UsernameHelper.sanitizeUsername(vehicleName == null ? "" : vehicleName);
        if (base.length() < 3) {
            base = UsernameHelper.sanitizeUsername("fz" + base);
        }
        if (!userRepository.existsByUsernameIgnoreCase(base)) {
            return base;
        }
        for (int i = 2; i < 1000; i++) {
            String candidate = UsernameHelper.truncate(base + i);
            if (!userRepository.existsByUsernameIgnoreCase(candidate)) {
                return candidate;
            }
        }
        throw new IllegalArgumentException("Kein freier Benutzername ermittelbar");
    }

    private String generatePassword() {
        int length = Math.max(10, securityProperties.minPasswordLength());
        StringBuilder password = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            password.append(PASSWORD_ALPHABET.charAt(RANDOM.nextInt(PASSWORD_ALPHABET.length())));
        }
        return password.toString();
    }
}
