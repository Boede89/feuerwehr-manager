package de.feuerwehr.manager.berichte;

import de.feuerwehr.manager.leitstellen.LeitstellenMailKind;
import java.util.Locale;

/** Erkennt druckbare Berichtsfotos und schließt Leitstellen-PDFs aus. */
public final class EinsatzberichtPhotoAttachments {

    private EinsatzberichtPhotoAttachments() {}

    public static boolean isPrintablePhoto(IncidentReportAttachment attachment) {
        if (attachment == null) {
            return false;
        }
        return isPrintablePhoto(attachment.getFilename(), attachment.getMimeType());
    }

    public static boolean isPrintablePhoto(String filename, String mimeType) {
        if (isLeitstellenDocument(filename)) {
            return false;
        }
        if (mimeType != null && mimeType.toLowerCase(Locale.ROOT).startsWith("image/")) {
            return true;
        }
        return looksLikeImageFilename(filename);
    }

    static boolean isLeitstellenDocument(String filename) {
        if (LeitstellenMailKind.fromFilename(filename).isPresent()) {
            return true;
        }
        if (filename == null || filename.isBlank()) {
            return false;
        }
        String lower = filename.trim().toLowerCase(Locale.ROOT);
        return lower.startsWith("alarmdepesche")
                || lower.startsWith("depesche")
                || lower.startsWith("abschlussbericht");
    }

    private static boolean looksLikeImageFilename(String filename) {
        if (filename == null || filename.isBlank()) {
            return false;
        }
        String lower = filename.trim().toLowerCase(Locale.ROOT);
        return lower.endsWith(".jpg")
                || lower.endsWith(".jpeg")
                || lower.endsWith(".png")
                || lower.endsWith(".gif")
                || lower.endsWith(".webp");
    }
}
