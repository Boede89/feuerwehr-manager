package de.feuerwehr.manager.einsatzapp;

import de.feuerwehr.manager.unit.Unit;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@Entity
@Table(name = "einsatzapp_vehicle_test_alarms")
public class EinsatzappVehicleTestAlarm {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "unit_id", nullable = false)
    private Unit unit;

    @Column(name = "alarm_id", nullable = false)
    private long alarmId;

    @Column(nullable = false, length = 512)
    private String title = "";

    @Column(name = "alarm_text", columnDefinition = "TEXT")
    private String alarmText;

    @Column(length = 512)
    private String address;

    @Column(length = 255)
    private String street;

    @Column(name = "house_number", length = 32)
    private String houseNumber;

    @Column(name = "postal_code", length = 16)
    private String postalCode;

    @Column(length = 128)
    private String city;

    @Column(length = 128)
    private String district;

    @Column(name = "reporter_name", length = 255)
    private String reporterName;

    @Column(name = "reporter_phone", length = 64)
    private String reporterPhone;

    @Column(name = "raw_json", nullable = false, columnDefinition = "LONGTEXT")
    private String rawJson;

    @Column(name = "vehicle_ids", nullable = false, length = 512)
    private String vehicleIds;

    @Column(name = "report_id")
    private Long reportId;

    @Column(name = "date_epoch_seconds", nullable = false)
    private long dateEpochSeconds;

    @Column(name = "ts_create_seconds", nullable = false)
    private long tsCreateSeconds;

    @Column(nullable = false)
    private boolean closed;

    @Column(name = "created_at", nullable = false, insertable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "closed_at")
    private Instant closedAt;
}
