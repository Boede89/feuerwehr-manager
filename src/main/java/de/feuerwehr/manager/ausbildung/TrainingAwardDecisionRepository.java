package de.feuerwehr.manager.ausbildung;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface TrainingAwardDecisionRepository extends JpaRepository<TrainingAwardDecision, Long> {

    Optional<TrainingAwardDecision> findByPersonIdAndLevel(long personId, TrainingLevel level);

    void deleteByPersonIdAndLevel(long personId, TrainingLevel level);
}
