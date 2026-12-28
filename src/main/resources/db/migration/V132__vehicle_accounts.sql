-- Fahrzeugkonten für die Einsatz-App: ein Benutzerkonto pro Fahrzeug.
ALTER TABLE users
    ADD COLUMN vehicle_account BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN vehicle_id BIGINT NULL;

ALTER TABLE users
    ADD CONSTRAINT fk_users_vehicle FOREIGN KEY (vehicle_id) REFERENCES vehicles (id) ON DELETE SET NULL,
    ADD CONSTRAINT uk_users_vehicle_id UNIQUE (vehicle_id);
