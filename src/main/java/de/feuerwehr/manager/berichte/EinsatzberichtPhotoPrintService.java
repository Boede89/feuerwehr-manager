package de.feuerwehr.manager.berichte;

import java.awt.Graphics2D;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;
import lombok.extern.slf4j.Slf4j;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.springframework.stereotype.Service;

/** Erzeugt ein Druck-PDF nur aus angehängten Berichtsfotos. */
@Service
@Slf4j
public class EinsatzberichtPhotoPrintService {

    private static final float MARGIN = 36f;
    private static final float CAPTION_HEIGHT = 18f;

    public PhotoPrintPdf renderPdf(List<EinsatzberichtPrintablePhoto> photos) {
        List<EinsatzberichtPrintablePhoto> source = photos == null ? List.of() : photos;
        if (source.isEmpty()) {
            throw new IllegalArgumentException("Keine Fotos zum Drucken vorhanden.");
        }
        List<String> skipped = new ArrayList<>();
        try (PDDocument document = new PDDocument(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            int printed = 0;
            for (EinsatzberichtPrintablePhoto photo : source) {
                BufferedImage image = decodeImage(photo);
                if (image == null) {
                    skipped.add(photo.filename() != null ? photo.filename() : "Foto");
                    continue;
                }
                addPhotoPage(document, image, photo.filename());
                printed++;
            }
            if (printed == 0) {
                throw new IllegalArgumentException("Die angehängten Fotos konnten nicht für den Druck aufbereitet werden.");
            }
            document.save(output);
            return new PhotoPrintPdf(output.toByteArray(), printed, List.copyOf(skipped));
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (IOException e) {
            throw new IllegalStateException("Foto-PDF konnte nicht erzeugt werden: " + e.getMessage(), e);
        }
    }

    private static void addPhotoPage(PDDocument document, BufferedImage image, String filename) throws IOException {
        PDPage page = new PDPage(PDRectangle.A4);
        document.addPage(page);
        PDImageXObject pdImage = LosslessFactory.createFromImage(document, image);
        float pageWidth = page.getMediaBox().getWidth();
        float pageHeight = page.getMediaBox().getHeight();
        float maxWidth = pageWidth - (2 * MARGIN);
        float maxHeight = pageHeight - (2 * MARGIN) - CAPTION_HEIGHT;
        float scale = Math.min(maxWidth / pdImage.getWidth(), maxHeight / pdImage.getHeight());
        float drawWidth = pdImage.getWidth() * scale;
        float drawHeight = pdImage.getHeight() * scale;
        float x = (pageWidth - drawWidth) / 2f;
        float y = MARGIN + CAPTION_HEIGHT + ((maxHeight - drawHeight) / 2f);
        try (PDPageContentStream content = new PDPageContentStream(document, page)) {
            content.drawImage(pdImage, x, y, drawWidth, drawHeight);
            String caption = sanitizeCaption(filename);
            if (!caption.isBlank()) {
                content.beginText();
                content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 9);
                content.newLineAtOffset(MARGIN, MARGIN);
                content.showText(caption);
                content.endText();
            }
        }
    }

    private static BufferedImage decodeImage(EinsatzberichtPrintablePhoto photo) {
        if (photo == null || photo.content() == null || photo.content().length == 0) {
            return null;
        }
        try {
            BufferedImage image = ImageIO.read(new ByteArrayInputStream(photo.content()));
            if (image == null) {
                log.warn("Foto {} konnte nicht gelesen werden ({}).", photo.filename(), photo.mimeType());
                return null;
            }
            int orientation = jpegOrientation(photo.content());
            return applyOrientation(image, orientation);
        } catch (IOException e) {
            log.warn("Foto {} konnte nicht gelesen werden: {}", photo.filename(), e.getMessage());
            return null;
        }
    }

    static int jpegOrientation(byte[] content) {
        if (content == null || content.length < 4 || (content[0] & 0xFF) != 0xFF || (content[1] & 0xFF) != 0xD8) {
            return 1;
        }
        int offset = 2;
        while (offset + 4 <= content.length) {
            if ((content[offset] & 0xFF) != 0xFF) {
                break;
            }
            int marker = content[offset + 1] & 0xFF;
            int size = ((content[offset + 2] & 0xFF) << 8) | (content[offset + 3] & 0xFF);
            if (size < 2 || offset + 2 + size > content.length) {
                break;
            }
            if (marker == 0xE1) {
                int orientation = readExifOrientation(content, offset + 4, size - 2);
                if (orientation >= 1 && orientation <= 8) {
                    return orientation;
                }
            }
            if (marker == 0xDA) {
                break;
            }
            offset += 2 + size;
        }
        return 1;
    }

    private static int readExifOrientation(byte[] content, int start, int length) {
        if (length < 14 || start + length > content.length) {
            return 1;
        }
        if (content[start] != 'E' || content[start + 1] != 'x' || content[start + 2] != 'i' || content[start + 3] != 'f') {
            return 1;
        }
        int tiff = start + 6;
        boolean littleEndian = content[tiff] == 'I' && content[tiff + 1] == 'I';
        boolean bigEndian = content[tiff] == 'M' && content[tiff + 1] == 'M';
        if (!littleEndian && !bigEndian) {
            return 1;
        }
        int ifdOffset = readInt(content, tiff + 4, littleEndian);
        int ifd = tiff + ifdOffset;
        if (ifd + 2 > start + length) {
            return 1;
        }
        int entries = readShort(content, ifd, littleEndian);
        for (int i = 0; i < entries; i++) {
            int entry = ifd + 2 + (i * 12);
            if (entry + 12 > start + length) {
                break;
            }
            int tag = readShort(content, entry, littleEndian);
            if (tag == 0x0112) {
                return readShort(content, entry + 8, littleEndian);
            }
        }
        return 1;
    }

    private static int readShort(byte[] content, int offset, boolean littleEndian) {
        int b0 = content[offset] & 0xFF;
        int b1 = content[offset + 1] & 0xFF;
        return littleEndian ? (b0 | (b1 << 8)) : ((b0 << 8) | b1);
    }

    private static int readInt(byte[] content, int offset, boolean littleEndian) {
        int b0 = content[offset] & 0xFF;
        int b1 = content[offset + 1] & 0xFF;
        int b2 = content[offset + 2] & 0xFF;
        int b3 = content[offset + 3] & 0xFF;
        return littleEndian
                ? (b0 | (b1 << 8) | (b2 << 16) | (b3 << 24))
                : ((b0 << 24) | (b1 << 16) | (b2 << 8) | b3);
    }

    static BufferedImage applyOrientation(BufferedImage source, int orientation) {
        if (source == null || orientation <= 1 || orientation > 8) {
            return source;
        }
        int width = source.getWidth();
        int height = source.getHeight();
        AffineTransform transform = new AffineTransform();
        int targetWidth = width;
        int targetHeight = height;
        switch (orientation) {
            case 2 -> {
                transform.scale(-1, 1);
                transform.translate(-width, 0);
            }
            case 3 -> {
                transform.translate(width, height);
                transform.rotate(Math.PI);
            }
            case 4 -> {
                transform.scale(1, -1);
                transform.translate(0, -height);
            }
            case 5 -> {
                targetWidth = height;
                targetHeight = width;
                transform.rotate(Math.PI / 2);
                transform.scale(1, -1);
            }
            case 6 -> {
                targetWidth = height;
                targetHeight = width;
                transform.translate(height, 0);
                transform.rotate(Math.PI / 2);
            }
            case 7 -> {
                targetWidth = height;
                targetHeight = width;
                transform.scale(-1, 1);
                transform.translate(-height, 0);
                transform.translate(0, width);
                transform.rotate(3 * Math.PI / 2);
            }
            case 8 -> {
                targetWidth = height;
                targetHeight = width;
                transform.translate(0, width);
                transform.rotate(3 * Math.PI / 2);
            }
            default -> {
                return source;
            }
        }
        BufferedImage target = new BufferedImage(targetWidth, targetHeight, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = target.createGraphics();
        graphics.drawImage(source, transform, null);
        graphics.dispose();
        return target;
    }

    private static String sanitizeCaption(String filename) {
        if (filename == null || filename.isBlank()) {
            return "";
        }
        StringBuilder builder = new StringBuilder();
        for (char ch : filename.trim().toCharArray()) {
            if (ch >= 32 && ch <= 126) {
                builder.append(ch);
            } else {
                builder.append('?');
            }
            if (builder.length() >= 90) {
                break;
            }
        }
        return builder.toString();
    }

    public record PhotoPrintPdf(byte[] pdf, int printedCount, List<String> skippedFilenames) {}
}
