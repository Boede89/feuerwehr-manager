package de.feuerwehr.manager.ausbildung;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TrainingAchievementRepository extends JpaRepository<TrainingAchievement, Long> {

    @Query("""
            SELECT a FROM TrainingAchievement a
            JOIN FETCH a.competency
            LEFT JOIN FETCH a.attendanceReport
            WHERE a.person.id = :personId
            """)
    List<TrainingAchievement> findByPersonId(@Param("personId") long personId);

    @Query("""
            SELECT a FROM TrainingAchievement a
            JOIN FETCH a.competency
            WHERE a.person.id IN :personIds
            """)
    List<TrainingAchievement> findByPersonIdIn(@Param("personIds") Collection<Long> personIds);

    Optional<TrainingAchievement> findByPersonIdAndCompetencyId(long personId, long competencyId);

    long countByPersonId(long personId);
}
