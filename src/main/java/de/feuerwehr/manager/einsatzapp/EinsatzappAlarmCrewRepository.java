package de.feuerwehr.manager.einsatzapp;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface EinsatzappAlarmCrewRepository extends JpaRepository<EinsatzappAlarmCrew, Long> {

    List<EinsatzappAlarmCrew> findByUnitIdAndAlarmId(long unitId, long alarmId);

    Optional<EinsatzappAlarmCrew> findByUnitIdAndAlarmIdAndPersonId(long unitId, long alarmId, long personId);

    List<EinsatzappAlarmCrew> findByUnitIdAndAlarmIdAndVehicleId(long unitId, long alarmId, long vehicleId);

    void deleteByUnitIdAndAlarmId(long unitId, long alarmId);

    void deleteByUnitIdAndAlarmIdAndPersonId(long unitId, long alarmId, long personId);
}
