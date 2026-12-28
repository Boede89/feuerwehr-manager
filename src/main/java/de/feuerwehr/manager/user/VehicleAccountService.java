package de.feuerwehr.manager.user;

import de.feuerwehr.manager.dsgvo.AuditEventType;
import de.feuerwehr.manager.dsgvo.AuditService;
import de.feuerwehr.manager.security.AccessControlService;
import de.feuerwehr.manager.security.AppUserDetails;
import de.feuerwehr.manager.security.SecurityProperties;
import de.feuerwehr.manager.settings.TestModeService;
import de.feuerwehr.manager.technik.Vehicle;
import de.feuerwehr.manager.technik.VehicleRepository;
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
    private final UserPermissionOverrideRepository permissionOverrideRepository;
    private final PasswordEncoder passwordEncoder;
    private final SecurityProperties securityProperties;
    private final AccessControlService accessControlService;
    private final TestModeService testModeService;
    private final AuditService auditService;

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
