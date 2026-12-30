package de.feuerwehr.manager.berichte;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.List;
import javax.imageio.ImageIO;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.api.Test;

class EinsatzberichtPhotoPrintServiceTest {

    private final EinsatzberichtPhotoPrintService service = new EinsatzberichtPhotoPrintService();

    @Test
    void rendersOnePagePerPhoto() throws Exception {
        byte[] png = samplePng();
        EinsatzberichtPhotoPrintService.PhotoPrintPdf pdf = service.renderPdf(List.of(
                new EinsatzberichtPrintablePhoto("foto-1.png", "image/png", png),
                new EinsatzberichtPrintablePhoto("foto-2.png", "image/png", png)));

        assertEquals(2, pdf.printedCount());
        assertTrue(pdf.skippedFilenames().isEmpty());
        try (PDDocument document = Loader.loadPDF(pdf.pdf())) {
            assertEquals(2, document.getNumberOfPages());
        }
    }

    @Test
    void skipsUnreadableFilesAndFailsWhenNothingRemains() {
        assertThrows(
                IllegalArgumentException.class,
                () -> service.renderPdf(List.of(new EinsatzberichtPrintablePhoto(
                        "kaputt.jpg", "image/jpeg", new byte[] {1, 2, 3}))));
    }

    private static byte[] samplePng() throws Exception {
        BufferedImage image = new BufferedImage(40, 30, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = image.createGraphics();
        graphics.setColor(Color.RED);
        graphics.fillRect(0, 0, 40, 30);
        graphics.dispose();
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        ImageIO.write(image, "png", output);
        return output.toByteArray();
    }
}
