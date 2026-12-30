package de.feuerwehr.manager.einsatzapp;

import de.feuerwehr.manager.settings.TestModeDataMerge;
import de.feuerwehr.manager.settings.TestModeService;
import de.feuerwehr.manager.technik.Vehicle;
import de.feuerwehr.manager.technik.VehicleRepository;
import de.feuerwehr.manager.user.User;
import de.feuerwehr.manager.user.UserRepository;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class EinsatzAppVehicleAdminService {

    public record VehicleAppRow(
            long vehicleId,
            String vehicleName,
            String username,
            boolean hasAccount,
            boolean loggedIn,
            boolean visibleInApp) {}

    private final VehicleRepository vehicleRepository;
    private final UserRepository userRepository;
    private final EinsatzAppSettingsService einsatzAppSettingsService;
    private final TestModeService testModeService;

    @Transactional(readOnly = true)
    public List<VehicleAppRow> listVehicles(long unitId) {
        Map<Long, User> accountByVehicleId = new HashMap<>();
        for (User user : userRepository.findVehicleAccountsByUnitId(unitId)) {
            if (user.getVehicle() != null && user.getVehicle().getId() != null) {
                accountByVehicleId.put(user.getVehicle().getId(), user);
                if (user.getVehicle().getProductionSourceId() != null) {
                    accountByVehicleId.putIfAbsent(user.getVehicle().getProductionSourceId(), user);
                }
            }
        }
        Set<Long> loggedInUserIds = new HashSet<>();
        for (EinsatzappRegisteredUserRow row : einsatzAppSettingsService.listRegisteredUsers(unitId)) {
            loggedInUserIds.add(row.userId());
        }
        List<VehicleAppRow> rows = new ArrayList<>();
        for (Vehicle vehicle : listUnitVehicles(unitId)) {
            if (!vehicle.isActive()) {
                continue;
            }
            User account = accountByVehicleId.get(vehicle.getId());
            if (account == null && vehicle.getProductionSourceId() != null) {
                account = accountByVehicleId.get(vehicle.getProductionSourceId());
            }
            rows.add(new VehicleAppRow(
                    vehicle.getId(),
                    vehicle.getName(),
                    account != null ? account.getUsername() : null,
                    account != null,
                    account != null && loggedInUserIds.contains(account.getId()),
                    vehicle.isEinsatzappVisible()));
        }
        return rows;
    }

    @Transactional
    public void saveVisibility(long unitId, List<Long> visibleVehicleIds) {
        Set<Long> visible = visibleVehicleIds == null ? Set.of() : new HashSet<>(visibleVehicleIds);
        for (Vehicle vehicle : listUnitVehicles(unitId)) {
            boolean show = visible.contains(vehicle.getId())
                    || (vehicle.getProductionSourceId() != null && visible.contains(vehicle.getProductionSourceId()));
            applyVisibility(vehicle, show);
            if (vehicle.getProductionSourceId() != null) {
                vehicleRepository.findById(vehicle.getProductionSourceId()).ifPresent(source -> applyVisibility(source, show));
            } else if (vehicle.getId() != null) {
                vehicleRepository.findShadowByProductionSourceId(vehicle.getId()).ifPresent(shadow -> applyVisibility(shadow, show));
            }
        }
    }

    private void applyVisibility(Vehicle vehicle, boolean visible) {
        if (vehicle.isEinsatzappVisible() != visible) {
            vehicle.setEinsatzappVisible(visible);
            vehicleRepository.save(vehicle);
        }
    }

    private List<Vehicle> listUnitVehicles(long unitId) {
        if (!testModeService.isEnabled()) {
            return vehicleRepository.findByUnitIdAndTestDataOrderBySortOrderAscNameAsc(unitId, false);
        }
        return TestModeDataMerge.mergeByProductionSource(
                vehicleRepository.findByUnitIdAndTestDataOrderBySortOrderAscNameAsc(unitId, false),
                vehicleRepository.findByUnitIdAndTestDataOrderBySortOrderAscNameAsc(unitId, true),
                Vehicle::getProductionSourceId,
                Vehicle::getId,
                Comparator.comparing(Vehicle::getSortOrder).thenComparing(Vehicle::getName));
    }
}
