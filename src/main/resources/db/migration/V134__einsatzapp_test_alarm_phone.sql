-- Feste Telefonnummer für Fahrzeug-Testalarme der Einsatz-App.

ALTER TABLE unit_einsatzapp_settings
    ADD COLUMN test_alarm_phone VARCHAR(64) NULL;
