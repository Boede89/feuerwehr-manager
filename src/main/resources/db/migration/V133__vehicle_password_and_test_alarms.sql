-- Fahrzeugpasswort wieder einsehbar speichern und Testalarme der Einsatz-App.

ALTER TABLE users
    ADD COLUMN vehicle_password_enc VARCHAR(512) NULL;

CREATE TABLE einsatzapp_vehicle_test_alarms (
    id                  BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    unit_id             BIGINT NOT NULL,
    alarm_id            BIGINT NOT NULL,
    title               VARCHAR(512) NOT NULL,
    alarm_text          TEXT NULL,
    address             VARCHAR(512) NULL,
    street              VARCHAR(255) NULL,
    house_number        VARCHAR(32) NULL,
    postal_code         VARCHAR(16) NULL,
    city                VARCHAR(128) NULL,
    district            VARCHAR(128) NULL,
    reporter_name       VARCHAR(255) NULL,
    reporter_phone      VARCHAR(64) NULL,
    raw_json            LONGTEXT NOT NULL,
    vehicle_ids         VARCHAR(512) NOT NULL,
    report_id           BIGINT NULL,
    date_epoch_seconds  BIGINT NOT NULL,
    ts_create_seconds   BIGINT NOT NULL,
    closed              BOOLEAN NOT NULL DEFAULT FALSE,
    created_at          TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    closed_at           TIMESTAMP NULL,
    CONSTRAINT fk_evta_unit FOREIGN KEY (unit_id) REFERENCES units (id) ON DELETE CASCADE,
    CONSTRAINT uk_evta_unit_alarm UNIQUE (unit_id, alarm_id),
    INDEX idx_evta_open (unit_id, closed)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
