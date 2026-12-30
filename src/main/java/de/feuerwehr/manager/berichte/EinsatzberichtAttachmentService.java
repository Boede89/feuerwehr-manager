package de.feuerwehr.manager.berichte;

import de.feuerwehr.manager.config.StorageProperties;
import de.feuerwehr.manager.leitstellen.LeitstellenAttachmentCleanup;
import de.feuerwehr.manager.leitstellen.LeitstellenMailKind;
import de.feuerwehr.manager.leitstellen.LeitstellenPdfReporterExtractor;
import de.feuerwehr.manager.leitstellen.LeitstellenPdfReporterSupport;
import de.feuerwehr.manager.leitstellen.LeitstellenPdfReporterSupport.ReporterContact;
import de.feuerwehr.manager.settings.TestModeService;
import de.feuerwehr.manager.user.UserRepository;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

@Service
@RequiredArgsConstructor
@Slf4j
public class EinsatzberichtAttachmentService {

    private static final long MAX_ATTACHMENT_SIZE = 20L * 1024L * 1024L;

    private static final Set<String> ALLOWED_MIME_TYPES = Set.of(
            MediaType.IMAGE_JPEG_VALUE,
            MediaType.IMAGE_PNG_VALUE,
            MediaType.IMAGE_GIF_VALUE,
            "image/webp",
            MediaType.APPLICATION_PDF_VALUE,
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/vnd.oasis.opendocument.text",
            MediaType.TEXT_PLAIN_VALUE);

    private final IncidentReportAttachmentRepository attachmentRepository;
    private final IncidentReportRepository incidentReportRepository;
    private final UserRepository userRepository;
    private final TestModeService testModeService;
    private final StorageProperties storageProperties;
    private final LeitstellenAttachmentCleanup leitstellenImportCleanup;
    private final LeitstellenPdfReporterExtractor pdfReporterExtractor;

    @Transactional(readOnly = true)
    public List<IncidentAttachmentDto> list(long unitId, long reportId) {
        requireReport(unitId, reportId);
        return attachmentRepository.findByIncidentReportIdOrderByCreatedAtAsc(reportId).stream()
                .map(IncidentAttachmentDto::from)
                .toList();
    }

    @Transactional
    public IncidentAttachmentDto upload(long unitId, long reportId, MultipartFile file, Long userId) {
        IncidentReport report = requireMutableAttachmentReport(unitId, reportId);
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("Keine Datei im Request gefunden.");
        }
        if (file.getSize() > MAX_ATTACHMENT_SIZE) {
            throw new IllegalArgumentException("Datei zu groß (max. 20 MB).");
        }

        String filename = sanitizeFilename(file.getOriginalFilename());
        String mimeType = resolveMimeType(file, filename);
        if (!ALLOWED_MIME_TYPES.contains(mimeType)) {
            throw new IllegalArgumentException(
                    "Dateityp '" + mimeType + "' ist nicht erlaubt. Erlaubt: Bilder (JPEG/PNG/GIF/WebP), PDF, Word (docx), ODT, Text.");
        }
        if (mimeType.startsWith("image/")) {
            filename = sanitizeFilename(AttachmentFileNames.withBerlinTimestampIfGeneric(filename, mimeType));
        }
        filename = AttachmentFileNames.uniqueName(
                filename,
                attachmentRepository.findByIncidentReportIdOrderByCreatedAtAsc(reportId).stream()
                        .map(IncidentReportAttachment::getFilename)
                        .toList());

        try {
            return storeBytes(report, filename, mimeType, file.getBytes(), userId, false);
        } catch (IOException e) {
            throw new IllegalArgumentException("Datei konnte nicht gelesen werden: " + e.getMessage());
        }
    }

    /**
     * System-Import (z. B. Leitstellen-Mail): ersetzt ggf. vorhandene Dateien desselben Typs (Depeche/Abschluss).
     * Erlaubt bei Entwurf und freigegebenem Bericht.
     */
    @Transactional
    public IncidentAttachmentDto storeSystemPdf(
            long unitId, long reportId, String displayFilename, byte[] content) {
        IncidentReport report = requireReport(unitId, reportId);
        if (report.getStatus() == IncidentReportStatus.ARCHIVIERT) {
            throw new IllegalArgumentException("Anhänge können nicht an archivierte Berichte gehängt werden.");
        }
        if (content == null || content.length == 0) {
            throw new IllegalArgumentException("Keine Datei im Request gefunden.");
        }
        if (content.length > MAX_ATTACHMENT_SIZE) {
            throw new IllegalArgumentException("Datei zu groß (max. 20 MB).");
        }
        String filename = sanitizeFilename(displayFilename);
        if (!filename.toLowerCase(Locale.ROOT).endsWith(".pdf")) {
            filename = filename + ".pdf";
        }
        // Vorhandene Leitstellen-Dateien desselben Typs ersetzen (auch mit Zeitstempel im Namen)
        de.feuerwehr.manager.leitstellen.LeitstellenMailKind.fromFilename(filename)
                .ifPresent(kind -> attachmentRepository
                        .findByIncidentReportIdOrderByCreatedAtAsc(reportId)
                        .stream()
                        .filter(a -> kind.matchesFilename(a.getFilename()))
                        .forEach(existing -> {
                            String oldName = existing.getFilename();
                            deleteStoredFile(reportId, existing.getStoredName());
                            attachmentRepository.delete(existing);
                            leitstellenImportCleanup.onAttachmentDeleted(unitId, reportId, oldName);
                        }));
        return storeBytes(report, filename, MediaType.APPLICATION_PDF_VALUE, content, null, false);
    }

    private IncidentAttachmentDto storeBytes(
            IncidentReport report,
            String filename,
            String mimeType,
            byte[] content,
            Long userId,
            boolean replaceSameFilename) {
        long reportId = report.getId();
        String extension = extensionOf(filename);
        String storedName = UUID.randomUUID() + "." + extension;
        Path target = attachmentPath(reportId).resolve(storedName);
        try {
            Files.createDirectories(target.getParent());
            Files.write(target, content);
        } catch (IOException e) {
            throw new IllegalArgumentException("Datei konnte nicht gespeichert werden: " + e.getMessage());
        }

        if (replaceSameFilename) {
            attachmentRepository
                    .findFirstByIncidentReportIdAndFilenameIgnoreCase(reportId, filename)
                    .ifPresent(existing -> {
                        deleteStoredFile(reportId, existing.getStoredName());
                        attachmentRepository.delete(existing);
                    });
        }

        IncidentReportAttachment attachment = new IncidentReportAttachment();
        attachment.setIncidentReport(report);
        attachment.setFilename(filename);
        attachment.setStoredName(storedName);
        attachment.setMimeType(mimeType);
        attachment.setFileSize(content.length);
        if (userId != null) {
            userRepository.findById(userId).ifPresent(attachment::setUploadedByUser);
        }
        IncidentReportAttachment saved = attachmentRepository.save(attachment);
        applyReporterFromLeitstellenPdf(report, filename, mimeType, content);
        return IncidentAttachmentDto.from(saved);
    }

    /**
     * Füllt leere Felder Meldender / Telefon Melder aus bereits gespeicherten Depeche-
     * bzw. Abschlussbericht-PDFs. Bereits gesetzte Werte bleiben unverändert.
     */
    @Transactional
    public Optional<ReporterContact> fillReporterFromLeitstellenPdfs(long unitId, long reportId) {
        IncidentReport report = requireReport(unitId, reportId);
        if (report.getStatus() == IncidentReportStatus.ARCHIVIERT) {
            return currentReporter(report);
        }
        if (testModeService.isEnabled() && !report.isTestData()) {
            return currentReporter(report);
        }
        boolean changed = LeitstellenPdfReporterSupport.splitCombinedReporterNameIfNeeded(report);
        if (!hasBothReporterFields(report)) {
            List<IncidentReportAttachment> attachments = new ArrayList<>(
                    attachmentRepository.findByIncidentReportIdOrderByCreatedAtAsc(reportId));
            attachments.sort(Comparator.comparingInt(this::leitstellenKindSort));
            for (IncidentReportAttachment attachment : attachments) {
                if (LeitstellenMailKind.fromFilename(attachment.getFilename()).isEmpty()) {
                    continue;
                }
                byte[] content = readStoredBytes(reportId, attachment.getStoredName());
                if (content.length == 0) {
                    continue;
                }
                if (applyReporterFromPdfBytes(report, attachment.getFilename(), content)) {
                    changed = true;
                }
                if (hasBothReporterFields(report)) {
                    break;
                }
            }
        }
        if (changed) {
            incidentReportRepository.save(report);
        }
        return currentReporter(report);
    }

    @Transactional(readOnly = true)
    public DownloadFile download(long unitId, long reportId, long attachmentId) {
        requireReport(unitId, reportId);
        IncidentReportAttachment attachment = attachmentRepository
                .findByIdAndIncidentReportId(attachmentId, reportId)
                .orElseThrow(() -> new IllegalArgumentException("Anhang nicht gefunden."));
        Path filePath = attachmentPath(reportId).resolve(attachment.getStoredName());
        if (!Files.isRegularFile(filePath)) {
            throw new IllegalArgumentException("Anhang-Datei nicht gefunden.");
        }
        Resource resource = new FileSystemResource(filePath);
        return new DownloadFile(resource, attachment.getFilename(), attachment.getMimeType(), attachment.getFileSize());
    }

    @Transactional
    public DeletedAttachment delete(long unitId, long reportId, long attachmentId) {
        IncidentReport report = requireMutableAttachmentReport(unitId, reportId);
        IncidentReportAttachment attachment = attachmentRepository
                .findByIdAndIncidentReportId(attachmentId, reportId)
                .orElseThrow(() -> new IllegalArgumentException("Anhang nicht gefunden."));
        String filename = attachment.getFilename();
        long fileSize = attachment.getFileSize();
        var createdAt = attachment.getCreatedAt();
        Long alarmId = report.getDiveraAlarmId();
        deleteStoredFile(reportId, attachment.getStoredName());
        attachmentRepository.delete(attachment);
        leitstellenImportCleanup.onAttachmentDeleted(unitId, reportId, filename);
        return new DeletedAttachment(filename, fileSize, createdAt, alarmId);
    }

    @Transactional
    public IncidentAttachmentDto rename(long unitId, long reportId, long attachmentId, String newFilenameRaw) {
        requireMutableAttachmentReport(unitId, reportId);
        IncidentReportAttachment attachment = attachmentRepository
                .findByIdAndIncidentReportId(attachmentId, reportId)
                .orElseThrow(() -> new IllegalArgumentException("Anhang nicht gefunden."));
        String newFilename = sanitizeFilename(newFilenameRaw);
        if (newFilename.isBlank() || "datei".equals(newFilename)) {
            throw new IllegalArgumentException("Bitte einen gültigen Dateinamen angeben.");
        }
        if (newFilename.equalsIgnoreCase(attachment.getFilename())) {
            return IncidentAttachmentDto.from(attachment);
        }
        attachmentRepository
                .findFirstByIncidentReportIdAndFilenameIgnoreCase(reportId, newFilename)
                .ifPresent(other -> {
                    if (!other.getId().equals(attachment.getId())) {
                        throw new IllegalArgumentException(
                                "Ein Anhang mit dem Namen \"" + newFilename + "\" existiert bereits.");
                    }
                });
        String oldFilename = attachment.getFilename();
        attachment.setFilename(newFilename);
        IncidentReportAttachment saved = attachmentRepository.save(attachment);
        leitstellenImportCleanup.onAttachmentRenamed(unitId, reportId, oldFilename, newFilename);
        return IncidentAttachmentDto.from(saved);
    }

    @Transactional
    public void deleteAllForReport(long reportId) {
        attachmentRepository.deleteByIncidentReportId(reportId);
        deleteReportDirectory(reportId);
    }

    private IncidentReport requireReport(long unitId, long reportId) {
        return incidentReportRepository
                .findByIdAndUnitId(reportId, unitId, testModeService.isEnabled())
                .orElseThrow(() -> new IllegalArgumentException("Einsatzbericht nicht gefunden."));
    }

    private IncidentReport requireEditableReport(long unitId, long reportId) {
        IncidentReport report = requireReport(unitId, reportId);
        if (testModeService.isEnabled() && !report.isTestData()) {
            throw new IllegalArgumentException(
                    "Produktiv-Einsatzberichte können im Testmodus nur angesehen werden.");
        }
        if (report.getStatus() != IncidentReportStatus.ENTWURF) {
            throw new IllegalArgumentException("Anhänge können nur bei Entwürfen bearbeitet werden.");
        }
        return report;
    }

    /** Hochladen/Löschen: Entwurf und freigegeben (Anzeigenmodus steuert die UI). */
    private IncidentReport requireMutableAttachmentReport(long unitId, long reportId) {
        IncidentReport report = requireReport(unitId, reportId);
        if (testModeService.isEnabled() && !report.isTestData()) {
            throw new IllegalArgumentException(
                    "Produktiv-Einsatzberichte können im Testmodus nur angesehen werden.");
        }
        if (report.getStatus() == IncidentReportStatus.ARCHIVIERT) {
            throw new IllegalArgumentException("Anhänge archivierter Berichte können nicht geändert werden.");
        }
        return report;
    }

    private void applyReporterFromLeitstellenPdf(
            IncidentReport report, String filename, String mimeType, byte[] content) {
        if (report.getStatus() == IncidentReportStatus.ARCHIVIERT) {
            return;
        }
        if (testModeService.isEnabled() && !report.isTestData()) {
            return;
        }
        if (!MediaType.APPLICATION_PDF_VALUE.equalsIgnoreCase(mimeType)
                && (filename == null || !filename.toLowerCase(Locale.ROOT).endsWith(".pdf"))) {
            return;
        }
        if (LeitstellenMailKind.fromFilename(filename).isEmpty()) {
            return;
        }
        boolean changed = LeitstellenPdfReporterSupport.splitCombinedReporterNameIfNeeded(report);
        if (applyReporterFromPdfBytes(report, filename, content)) {
            changed = true;
        }
        if (changed) {
            incidentReportRepository.save(report);
        }
    }

    private boolean applyReporterFromPdfBytes(IncidentReport report, String filename, byte[] content) {
        if (hasBothReporterFields(report) || content == null || content.length == 0) {
            return false;
        }
        Optional<ReporterContact> extracted = pdfReporterExtractor.extract(content);
        if (extracted.isEmpty()) {
            return false;
        }
        boolean changed = LeitstellenPdfReporterSupport.applyIfMissing(report, extracted.get());
        if (changed) {
            log.info(
                    "[Leitstellen-PDF] Meldender aus {} übernommen: '{}' / '{}'",
                    filename,
                    report.getReporterName(),
                    report.getReporterPhone());
        }
        return changed;
    }

    private byte[] readStoredBytes(long reportId, String storedName) {
        if (storedName == null || storedName.isBlank()) {
            return new byte[0];
        }
        try {
            Path path = attachmentPath(reportId).resolve(storedName);
            if (!Files.isRegularFile(path)) {
                return new byte[0];
            }
            return Files.readAllBytes(path);
        } catch (IOException e) {
            log.debug("Leitstellen-PDF {} konnte nicht gelesen werden: {}", storedName, e.getMessage());
            return new byte[0];
        }
    }

    private int leitstellenKindSort(IncidentReportAttachment attachment) {
        return LeitstellenMailKind.fromFilename(attachment.getFilename())
                .map(kind -> kind == LeitstellenMailKind.DEPESCHE ? 0 : 1)
                .orElse(2);
    }

    private static boolean hasBothReporterFields(IncidentReport report) {
        return report.getReporterName() != null
                && !report.getReporterName().isBlank()
                && report.getReporterPhone() != null
                && !report.getReporterPhone().isBlank();
    }

    private static Optional<ReporterContact> currentReporter(IncidentReport report) {
        String name = report.getReporterName();
        String phone = report.getReporterPhone();
        if ((name == null || name.isBlank()) && (phone == null || phone.isBlank())) {
            return Optional.empty();
        }
        return Optional.of(new ReporterContact(
                name == null || name.isBlank() ? null : name.trim(),
                phone == null || phone.isBlank() ? null : phone.trim()));
    }

    private Path attachmentPath(long reportId) {
        return Path.of(storageProperties.getDataDir(), "incidents", String.valueOf(reportId));
    }

    private void deleteStoredFile(long reportId, String storedName) {
        try {
            Files.deleteIfExists(attachmentPath(reportId).resolve(storedName));
        } catch (IOException ignored) {
            // Datei war ggf. schon entfernt
        }
    }

    private void deleteReportDirectory(long reportId) {
        Path dir = attachmentPath(reportId);
        if (!Files.isDirectory(dir)) {
            return;
        }
        try (var paths = Files.walk(dir)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                    // Verzeichnis wird beim nächsten Löschversuch erneut versucht
                }
            });
        } catch (IOException ignored) {
            // Verzeichnis bleibt ggf. mit Restdateien bestehen
        }
    }

    private static String sanitizeFilename(String original) {
        String name = original == null || original.isBlank() ? "datei" : original.trim();
        name = name.replace('\\', '_').replace('/', '_').replace('"', '\'');
        return name.isBlank() ? "datei" : name;
    }

    private static String resolveMimeType(MultipartFile file, String filename) {
        String mimeType = file.getContentType();
        if (mimeType != null && !mimeType.isBlank() && !MediaType.APPLICATION_OCTET_STREAM_VALUE.equals(mimeType)) {
            return mimeType;
        }
        return switch (extensionOf(filename)) {
            case "jpg", "jpeg" -> MediaType.IMAGE_JPEG_VALUE;
            case "png" -> MediaType.IMAGE_PNG_VALUE;
            case "gif" -> MediaType.IMAGE_GIF_VALUE;
            case "webp" -> "image/webp";
            case "pdf" -> MediaType.APPLICATION_PDF_VALUE;
            case "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
            case "odt" -> "application/vnd.oasis.opendocument.text";
            case "txt" -> MediaType.TEXT_PLAIN_VALUE;
            default -> MediaType.APPLICATION_OCTET_STREAM_VALUE;
        };
    }

    private static String extensionOf(String filename) {
        int dot = filename.lastIndexOf('.');
        if (dot < 0 || dot == filename.length() - 1) {
            return "bin";
        }
        return filename.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    public record DownloadFile(Resource resource, String filename, String mimeType, long fileSize) {}

    public record DeletedAttachment(String filename, long fileSize, java.time.Instant createdAt, Long alarmId) {}
}
