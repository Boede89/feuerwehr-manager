package de.feuerwehr.manager.berichte;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Collection;
import java.util.Locale;
import java.util.Set;

/** Dateinamen für Berichtsbilder, inkl. Zeitstempel in Europe/Berlin. */
public final class AttachmentFileNames {

    public static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss");
    private static final Set<String> GENERIC_STEMS = Set.of(
            "kamera",
            "foto",
            "image",
            "img",
            "photo",
            "bild",
            "blob",
            "download",
            "unnamed",
            "datei",
            "file",
            "unknown");

    private AttachmentFileNames() {}

    public static String timestampedImageName(String extension) {
        return timestampedImageName(ZonedDateTime.now(BERLIN), extension);
    }

    public static String timestampedImageName(ZonedDateTime capturedAt, String extension) {
        String ext = normalizeExtension(extension);
        ZonedDateTime time = capturedAt == null ? ZonedDateTime.now(BERLIN) : capturedAt.withZoneSameInstant(BERLIN);
        return STAMP.format(time) + "." + ext;
    }

    public static boolean isGenericImageName(String filename) {
        if (filename == null || filename.isBlank()) {
            return true;
        }
        String name = filename.trim();
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        if (slash >= 0 && slash < name.length() - 1) {
            name = name.substring(slash + 1);
        }
        String stem = stemOf(name).toLowerCase(Locale.ROOT);
        if (stem.isBlank()) {
            return true;
        }
        if (GENERIC_STEMS.contains(stem)) {
            return true;
        }
        return stem.matches("image\\d*") || stem.matches("img[_-]?\\d*") || stem.matches("foto[_-]?\\d*");
    }

    public static String withBerlinTimestampIfGeneric(String filename, String mimeType) {
        String safe = filename == null ? "" : filename.trim();
        if (!isImage(safe, mimeType) || !isGenericImageName(safe)) {
            return safe.isBlank() ? timestampedImageName(extensionFromMime(mimeType)) : safe;
        }
        String ext = extensionOf(safe);
        if (ext.isBlank() || "bin".equals(ext) || "datei".equals(ext)) {
            ext = extensionFromMime(mimeType);
        }
        return timestampedImageName(ext);
    }

    public static String uniqueName(String filename, Collection<String> existingNames) {
        String base = filename == null || filename.isBlank() ? "datei" : filename.trim();
        if (existingNames == null || existingNames.stream().noneMatch(name -> name != null && name.equalsIgnoreCase(base))) {
            return base;
        }
        String stem = stemOf(base);
        String ext = extensionOf(base);
        String suffix = ext.isBlank() ? "" : "." + ext;
        int index = 2;
        String candidate;
        do {
            candidate = stem + "_" + index + suffix;
            index++;
        } while (containsIgnoreCase(existingNames, candidate));
        return candidate;
    }

    public static String extensionFromMime(String mimeType) {
        if (mimeType == null) {
            return "jpg";
        }
        return switch (mimeType.toLowerCase(Locale.ROOT)) {
            case "image/png" -> "png";
            case "image/gif" -> "gif";
            case "image/webp" -> "webp";
            case "image/jpeg", "image/jpg" -> "jpg";
            default -> "jpg";
        };
    }

    private static boolean isImage(String filename, String mimeType) {
        if (mimeType != null && mimeType.toLowerCase(Locale.ROOT).startsWith("image/")) {
            return true;
        }
        String ext = extensionOf(filename);
        return Set.of("jpg", "jpeg", "png", "gif", "webp").contains(ext);
    }

    private static boolean containsIgnoreCase(Collection<String> names, String candidate) {
        return names.stream().anyMatch(name -> name != null && name.equalsIgnoreCase(candidate));
    }

    private static String normalizeExtension(String extension) {
        if (extension == null || extension.isBlank()) {
            return "jpg";
        }
        String ext = extension.trim().toLowerCase(Locale.ROOT);
        if (ext.startsWith(".")) {
            ext = ext.substring(1);
        }
        return ext.isBlank() ? "jpg" : ext;
    }

    private static String stemOf(String filename) {
        int dot = filename.lastIndexOf('.');
        if (dot <= 0) {
            return filename;
        }
        return filename.substring(0, dot);
    }

    private static String extensionOf(String filename) {
        if (filename == null) {
            return "";
        }
        int dot = filename.lastIndexOf('.');
        if (dot < 0 || dot == filename.length() - 1) {
            return "";
        }
        return filename.substring(dot + 1).toLowerCase(Locale.ROOT);
    }
}
