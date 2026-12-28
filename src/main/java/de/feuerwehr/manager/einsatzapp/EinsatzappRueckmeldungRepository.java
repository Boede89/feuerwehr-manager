package de.feuerwehr.manager.einsatzapp;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface EinsatzappRueckmeldungRepository extends JpaRepository<EinsatzappRueckmeldung, Long> {

    List<EinsatzappRueckmeldung> findByUnitIdAndAlarmIdOrderByCreatedAtDesc(long unitId, long alarmId);

    void deleteByUnitIdAndAlarmId(long unitId, long alarmId);
}
