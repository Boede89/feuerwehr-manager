package de.feuerwehr.manager.einsatzapp;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "einsatzapp_bericht")
@IdClass(EinsatzappBericht.Key.class)
public class EinsatzappBericht {

    @Id
    @Column(name = "unit_id", nullable = false)
    private long unitId;

    @Id
    @Column(name = "alarm_id", nullable = false)
    private long alarmId;

    @Column(columnDefinition = "TEXT")
    private String kurzbericht;

    @Column(name = "updated_at", nullable = false, insertable = false, updatable = false)
    private Instant updatedAt;

    public record Key(long unitId, long alarmId) implements Serializable {}
}
