package de.feuerwehr.manager.berichte;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class EinsatzberichtPhotoAttachmentsTest {

    @Test
    void imageAttachmentsArePrintablePhotos() {
        assertTrue(EinsatzberichtPhotoAttachments.isPrintablePhoto("2026-12-30_12-21-05.jpg", "image/jpeg"));
        assertTrue(EinsatzberichtPhotoAttachments.isPrintablePhoto("lage.png", "image/png"));
        assertTrue(EinsatzberichtPhotoAttachments.isPrintablePhoto("foto.webp", "application/octet-stream"));
    }

    @Test
    void leitstellenPdfsAndOtherDocumentsAreExcluded() {
        assertFalse(EinsatzberichtPhotoAttachments.isPrintablePhoto("Depeche_30-12-2026_12-21.pdf", "application/pdf"));
        assertFalse(EinsatzberichtPhotoAttachments.isPrintablePhoto("Alarmdepesche.pdf", "application/pdf"));
        assertFalse(EinsatzberichtPhotoAttachments.isPrintablePhoto(
                "Abschlussbericht_30-12-2026_18-00.pdf", "application/pdf"));
        assertFalse(EinsatzberichtPhotoAttachments.isPrintablePhoto("Depeche.pdf", "image/jpeg"));
        assertFalse(EinsatzberichtPhotoAttachments.isPrintablePhoto("Alarmdepesche-12.jpg", "image/jpeg"));
        assertFalse(EinsatzberichtPhotoAttachments.isPrintablePhoto("Abschlussbericht.pdf", "application/pdf"));
        assertFalse(EinsatzberichtPhotoAttachments.isPrintablePhoto("notiz.txt", "text/plain"));
        assertFalse(EinsatzberichtPhotoAttachments.isPrintablePhoto("bericht.docx",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document"));
    }
}
