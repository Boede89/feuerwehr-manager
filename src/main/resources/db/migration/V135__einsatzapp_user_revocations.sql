-- Einsatz-App: remote Abmeldung, z. B. bei Diebstahl eines Tablets

CREATE TABLE einsatzapp_user_revocations (
    user_id    BIGINT    NOT NULL,
    unit_id    BIGINT    NOT NULL,
    revoked_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (user_id, unit_id),
    CONSTRAINT fk_eur_user FOREIGN KEY (user_id) REFERENCES users (id) ON DELETE CASCADE,
    CONSTRAINT fk_eur_unit FOREIGN KEY (unit_id) REFERENCES units (id) ON DELETE CASCADE,
    INDEX idx_eur_unit (unit_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
