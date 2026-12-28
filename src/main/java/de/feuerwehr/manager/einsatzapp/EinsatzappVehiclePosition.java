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
@Table(name = "einsatzapp_vehicle_position")
@IdClass(EinsatzappVehiclePosition.Key.class)
public class EinsatzappVehiclePosition {

    @Id
    @Column(name = "unit_id", nullable = false)
    private long unitId;

    @Id
    @Column(name = "vehicle_id", nullable = false)
    private long vehicleId;

    @Column(nullable = false)
    private double latitude;

    @Column(nullable = false)
    private double longitude;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    public record Key(long unitId, long vehicleId) implements Serializable {}
}
