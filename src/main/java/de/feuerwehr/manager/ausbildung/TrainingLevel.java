package de.feuerwehr.manager.ausbildung;

public enum TrainingLevel {
    TM1("TM1", "Grundlagenausbildung Basis"),
    TM2("TM2", "Grundlagenausbildung Aufbau");

    private final String label;
    private final String description;

    TrainingLevel(String label, String description) {
        this.label = label;
        this.description = description;
    }

    public String label() {
        return label;
    }

    public String description() {
        return description;
    }

    public static TrainingLevel fromCode(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("Stufe fehlt.");
        }
        return TrainingLevel.valueOf(raw.trim().toUpperCase());
    }
}
