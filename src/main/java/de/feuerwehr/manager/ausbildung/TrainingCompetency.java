package de.feuerwehr.manager.ausbildung;

import de.feuerwehr.manager.unit.Unit;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "training_competencies")
public class TrainingCompetency {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "unit_id", nullable = false)
    private Unit unit;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 8)
    private TrainingLevel level;

    @Column(name = "section_key", nullable = false, length = 64)
    private String sectionKey;

    @Column(name = "section_title", nullable = false, length = 160)
    private String sectionTitle;

    @Column(name = "section_sort", nullable = false)
    private int sectionSort;

    @Column(name = "item_number")
    private Integer itemNumber;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String title;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    @Column(nullable = false)
    private boolean active = true;

    @Column(name = "from_booklet", nullable = false)
    private boolean fromBooklet;

    @Column(name = "section_waiver", nullable = false)
    private boolean sectionWaiver;

    @Column(name = "booklet_code", length = 80)
    private String bookletCode;

    @Column(name = "test_data", nullable = false)
    private boolean testData;

    @Column(name = "production_source_id")
    private Long productionSourceId;
}
