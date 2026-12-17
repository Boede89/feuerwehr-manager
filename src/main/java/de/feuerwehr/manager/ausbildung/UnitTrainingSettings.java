package de.feuerwehr.manager.ausbildung;

import de.feuerwehr.manager.personal.Course;
import de.feuerwehr.manager.unit.Unit;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "unit_training_settings")
public class UnitTrainingSettings {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "unit_id", nullable = false, unique = true)
    private Unit unit;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "tm1_course_id")
    private Course tm1Course;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "tm2_course_id")
    private Course tm2Course;

    public Course courseFor(TrainingLevel level) {
        return level == TrainingLevel.TM1 ? tm1Course : tm2Course;
    }
}
