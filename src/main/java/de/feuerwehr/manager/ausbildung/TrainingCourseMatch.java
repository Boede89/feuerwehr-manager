package de.feuerwehr.manager.ausbildung;

import java.util.Locale;

/** Erkennt denselben Lehrgang über Id, Schattenkopie oder Namen. */
final class TrainingCourseMatch {

    private TrainingCourseMatch() {}

    static boolean sameCourse(
            Long ownedId,
            Long ownedSourceId,
            String ownedName,
            Long expectedId,
            Long expectedSourceId,
            String expectedName) {
        if (ownedId != null && (ownedId.equals(expectedId) || ownedId.equals(expectedSourceId))) {
            return true;
        }
        if (ownedSourceId != null && (ownedSourceId.equals(expectedId) || ownedSourceId.equals(expectedSourceId))) {
            return true;
        }
        String owned = normalize(ownedName);
        String expected = normalize(expectedName);
        return !owned.isEmpty() && owned.equals(expected);
    }

    static boolean nameLooksLikeLevel(String name, TrainingLevel level) {
        String normalized = normalize(name);
        if (normalized.isEmpty() || level == null) {
            return false;
        }
        if (level == TrainingLevel.TM1) {
            return hasTmNumber(normalized, '1')
                    || normalized.contains("truppmann teil 1")
                    || normalized.contains("truppmann 1")
                    || normalized.contains("grundlagenausbildung basis")
                    || normalized.contains("grundausbildung basis");
        }
        return hasTmNumber(normalized, '2')
                || normalized.contains("truppmann teil 2")
                || normalized.contains("truppmann 2")
                || normalized.contains("grundlagenausbildung aufbau")
                || normalized.contains("grundausbildung aufbau");
    }

    private static boolean hasTmNumber(String normalized, char digit) {
        String[] parts = normalized.split(" ");
        String stuck = "tm" + digit;
        for (int i = 0; i < parts.length; i++) {
            if (parts[i].equals(stuck)) {
                return true;
            }
            if (parts[i].equals("tm") && i + 1 < parts.length && parts[i + 1].equals(String.valueOf(digit))) {
                return true;
            }
        }
        return false;
    }

    private static String normalize(String value) {
        if (value == null) {
            return "";
        }
        String lower = value.toLowerCase(Locale.GERMAN);
        StringBuilder builder = new StringBuilder(lower.length());
        boolean space = false;
        for (int i = 0; i < lower.length(); i++) {
            char ch = lower.charAt(i);
            if (Character.isLetterOrDigit(ch)) {
                builder.append(ch);
                space = false;
                continue;
            }
            if (!space && builder.length() > 0) {
                builder.append(' ');
                space = true;
            }
        }
        if (space && builder.length() > 0) {
            builder.setLength(builder.length() - 1);
        }
        return builder.toString();
    }
}
