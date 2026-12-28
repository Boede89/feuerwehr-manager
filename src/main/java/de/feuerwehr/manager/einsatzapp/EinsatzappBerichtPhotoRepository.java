package de.feuerwehr.manager.einsatzapp;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface EinsatzappBerichtPhotoRepository extends JpaRepository<EinsatzappBerichtPhoto, Long> {

    List<EinsatzappBerichtPhoto> findByUnitIdAndAlarmIdOrderByCreatedAtAsc(long unitId, long alarmId);

    Optional<EinsatzappBerichtPhoto> findByIdAndUnitIdAndAlarmId(long id, long unitId, long alarmId);
}
