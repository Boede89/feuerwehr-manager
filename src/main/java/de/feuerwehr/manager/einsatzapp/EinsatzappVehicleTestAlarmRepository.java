package de.feuerwehr.manager.einsatzapp;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface EinsatzappVehicleTestAlarmRepository extends JpaRepository<EinsatzappVehicleTestAlarm, Long> {

    List<EinsatzappVehicleTestAlarm> findByUnitIdAndClosedFalseOrderByCreatedAtDesc(long unitId);

    Optional<EinsatzappVehicleTestAlarm> findByUnitIdAndAlarmId(long unitId, long alarmId);

    Optional<EinsatzappVehicleTestAlarm> findByIdAndUnitId(long id, long unitId);
}
