-- Test-Tablet-Konto für die Einsatz-App, ohne echtes Fahrzeug.
ALTER TABLE users
    ADD COLUMN test_account BOOLEAN NOT NULL DEFAULT FALSE;
