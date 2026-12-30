-- Steuert, ob ein Fahrzeug in der Einsatz-App angezeigt wird.
ALTER TABLE vehicles
    ADD COLUMN einsatzapp_visible BOOLEAN NOT NULL DEFAULT TRUE;
