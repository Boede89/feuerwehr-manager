package de.feuerwehr.manager.einsatzapp;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface EinsatzappAlarmHiddenPersonRepository extends JpaRepository<EinsatzappAlarmHiddenPerson, Long> {

    List<EinsatzappAlarmHiddenPerson> findByUnitIdAndAlarmId(long unitId, long alarmId);

    Optional<EinsatzappAlarmHiddenPerson> findByUnitIdAndAlarmIdAndPersonId(long unitId, long alarmId, long personId);

    void deleteByUnitIdAndAlarmId(long unitId, long alarmId);

    void deleteByUnitIdAndAlarmIdAndPersonId(long unitId, long alarmId, long personId);
}
