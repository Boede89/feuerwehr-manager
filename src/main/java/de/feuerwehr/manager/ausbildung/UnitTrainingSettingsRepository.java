package de.feuerwehr.manager.ausbildung;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UnitTrainingSettingsRepository extends JpaRepository<UnitTrainingSettings, Long> {

    Optional<UnitTrainingSettings> findByUnitId(long unitId);
}
