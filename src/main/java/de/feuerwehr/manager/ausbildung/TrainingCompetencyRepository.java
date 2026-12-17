package de.feuerwehr.manager.ausbildung;

import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TrainingCompetencyRepository extends JpaRepository<TrainingCompetency, Long> {

    List<TrainingCompetency> findByUnitIdAndTestDataOrderBySortOrderAscIdAsc(long unitId, boolean testData);

    Optional<TrainingCompetency> findByProductionSourceId(long productionSourceId);

    @Query("""
            SELECT c.bookletCode FROM TrainingCompetency c
            WHERE c.unit.id = :unitId AND c.testData = false AND c.bookletCode IS NOT NULL
            """)
    List<String> findProductionBookletCodes(@Param("unitId") long unitId);
}
