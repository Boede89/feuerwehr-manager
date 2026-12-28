package de.feuerwehr.manager.einsatzapp;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface EinsatzappVehiclePositionRepository
        extends JpaRepository<EinsatzappVehiclePosition, EinsatzappVehiclePosition.Key> {

    List<EinsatzappVehiclePosition> findByUnitId(long unitId);
}
