package de.feuerwehr.manager.einsatzapp;

import de.feuerwehr.manager.personal.Person;

/** Stabile UCR-Ersatz-IDs für Personen ohne DIVERA-Zuordnung im Fahrzeug-Testalarm. */
public final class VehicleTestPersonnelIds {

    public static final long BASE = 9_000_000_000L;

    private VehicleTestPersonnelIds() {}

    public static String ucrFor(Person person) {
        if (person == null || person.getId() == null) {
            return null;
        }
        if (person.getDiveraUcrId() != null && person.getDiveraUcrId().trim().matches("\\d+")) {
            return person.getDiveraUcrId().trim();
        }
        return String.valueOf(BASE + person.getId());
    }

    public static Long personIdFromSyntheticUcr(String ucrId) {
        if (ucrId == null || !ucrId.trim().matches("\\d+")) {
            return null;
        }
        try {
            long value = Long.parseLong(ucrId.trim());
            if (value < BASE) {
                return null;
            }
            return value - BASE;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public static Long personIdFromSyntheticUcr(long ucrId) {
        return ucrId >= BASE ? ucrId - BASE : null;
    }
}
