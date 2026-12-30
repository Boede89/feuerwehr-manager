package de.feuerwehr.manager.berichte;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import org.junit.jupiter.api.Test;

class AttachmentFileNamesTest {

    @Test
    void timestampUsesBerlinDateAndTime() {
        ZonedDateTime captured = ZonedDateTime.of(2026, 12, 30, 12, 21, 5, 0, ZoneId.of("Europe/Berlin"));
        assertEquals("2026-12-30_12-21-05.jpg", AttachmentFileNames.timestampedImageName(captured, "jpg"));
    }

    @Test
    void genericCameraAndGalleryNamesAreRecognized() {
        assertTrue(AttachmentFileNames.isGenericImageName("kamera.jpg"));
        assertTrue(AttachmentFileNames.isGenericImageName("foto.jpg"));
        assertTrue(AttachmentFileNames.isGenericImageName("image.jpg"));
        assertFalse(AttachmentFileNames.isGenericImageName("2026-12-30_12-21-05.jpg"));
        assertFalse(AttachmentFileNames.isGenericImageName("Depeche_30-12-2026_12-21.pdf"));
    }

    @Test
    void uniqueNameAddsSuffixWhenNeeded() {
        assertEquals(
                "2026-12-30_12-21-05_2.jpg",
                AttachmentFileNames.uniqueName("2026-12-30_12-21-05.jpg", List.of("2026-12-30_12-21-05.jpg")));
    }
}
