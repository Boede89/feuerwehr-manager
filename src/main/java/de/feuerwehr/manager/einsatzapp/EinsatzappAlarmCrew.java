package de.feuerwehr.manager.einsatzapp;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "einsatzapp_alarm_crew")
public class EinsatzappAlarmCrew {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "unit_id", nullable = false)
    private long unitId;

    @Column(name = "alarm_id", nullable = false)
    private long alarmId;

    @Column(name = "vehicle_id", nullable = false)
    private long vehicleId;

    @Column(name = "person_id", nullable = false)
    private long personId;

    @Column(name = "vehicle_role", length = 24)
    private String vehicleRole;

    @Column(name = "uses_pa", nullable = false)
    private boolean usesPa;

    @Column(name = "uses_csa", nullable = false)
    private boolean usesCsa;

    @Column(name = "updated_at", nullable = false, insertable = false, updatable = false)
    private Instant updatedAt;
}
