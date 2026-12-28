-- Einsatz-App: Besatzung, Rückmeldungen, Kurzbericht, Fotos und Fahrzeugstandorte

CREATE TABLE einsatzapp_alarm_crew (
    id         BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    unit_id    BIGINT NOT NULL,
    alarm_id   BIGINT NOT NULL,
    vehicle_id BIGINT NOT NULL,
    person_id  BIGINT NOT NULL,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    CONSTRAINT fk_eac_unit FOREIGN KEY (unit_id) REFERENCES units (id) ON DELETE CASCADE,
    CONSTRAINT fk_eac_vehicle FOREIGN KEY (vehicle_id) REFERENCES vehicles (id) ON DELETE CASCADE,
    CONSTRAINT fk_eac_person FOREIGN KEY (person_id) REFERENCES persons (id) ON DELETE CASCADE,
    CONSTRAINT uq_eac_alarm_person UNIQUE (unit_id, alarm_id, person_id),
    INDEX idx_eac_alarm (unit_id, alarm_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE einsatzapp_rueckmeldung (
    id            BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    unit_id       BIGINT NOT NULL,
    alarm_id      BIGINT NOT NULL,
    user_id       BIGINT NULL,
    vehicle_label VARCHAR(100) NULL,
    body          TEXT NOT NULL,
    created_at    TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_ear_unit FOREIGN KEY (unit_id) REFERENCES units (id) ON DELETE CASCADE,
    CONSTRAINT fk_ear_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE SET NULL,
    INDEX idx_ear_alarm (unit_id, alarm_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE einsatzapp_bericht (
    unit_id     BIGINT NOT NULL,
    alarm_id    BIGINT NOT NULL,
    kurzbericht TEXT NULL,
    updated_at  TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (unit_id, alarm_id),
    CONSTRAINT fk_eab_unit FOREIGN KEY (unit_id) REFERENCES units (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE einsatzapp_bericht_photo (
    id            BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    unit_id       BIGINT NOT NULL,
    alarm_id      BIGINT NOT NULL,
    original_name VARCHAR(255) NOT NULL,
    stored_name   VARCHAR(80) NOT NULL,
    content_type  VARCHAR(80) NOT NULL,
    created_at    TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_eabp_unit FOREIGN KEY (unit_id) REFERENCES units (id) ON DELETE CASCADE,
    INDEX idx_eabp_alarm (unit_id, alarm_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE einsatzapp_vehicle_position (
    unit_id    BIGINT NOT NULL,
    vehicle_id BIGINT NOT NULL,
    latitude   DOUBLE NOT NULL,
    longitude  DOUBLE NOT NULL,
    updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
    PRIMARY KEY (unit_id, vehicle_id),
    CONSTRAINT fk_eavp_unit FOREIGN KEY (unit_id) REFERENCES units (id) ON DELETE CASCADE,
    CONSTRAINT fk_eavp_vehicle FOREIGN KEY (vehicle_id) REFERENCES vehicles (id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
