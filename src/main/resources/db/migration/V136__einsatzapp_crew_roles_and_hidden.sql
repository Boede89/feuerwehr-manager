-- Einsatz-App: Wache/Einsatzstelle, Fahrzeugrollen und ausgeblendete Personen

ALTER TABLE einsatzapp_alarm_crew
    DROP FOREIGN KEY fk_eac_vehicle;

ALTER TABLE einsatzapp_alarm_crew
    ADD COLUMN vehicle_role VARCHAR(24) NULL,
    ADD COLUMN uses_pa TINYINT(1) NOT NULL DEFAULT 0,
    ADD COLUMN uses_csa TINYINT(1) NOT NULL DEFAULT 0;

CREATE TABLE einsatzapp_alarm_hidden_person (
    id         BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    unit_id    BIGINT NOT NULL,
    alarm_id   BIGINT NOT NULL,
    person_id  BIGINT NOT NULL,
    created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_eahp_unit FOREIGN KEY (unit_id) REFERENCES units (id) ON DELETE CASCADE,
    CONSTRAINT fk_eahp_person FOREIGN KEY (person_id) REFERENCES persons (id) ON DELETE CASCADE,
    CONSTRAINT uq_eahp_alarm_person UNIQUE (unit_id, alarm_id, person_id),
    INDEX idx_eahp_alarm (unit_id, alarm_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
