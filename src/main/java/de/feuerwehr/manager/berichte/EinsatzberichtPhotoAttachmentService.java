package de.feuerwehr.manager.berichte;

import de.feuerwehr.manager.config.StorageProperties;
import de.feuerwehr.manager.settings.TestModeService;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Lädt nur druckbare Berichtsfotos, ohne Leitstellen-PDFs. */
@Service
@RequiredArgsConstructor
@Slf4j
public class EinsatzberichtPhotoAttachmentService {

    private final IncidentReportAttachmentRepository attachmentRepository;
    private final IncidentReportRepository incidentReportRepository;
    private final TestModeService testModeService;
    private final StorageProperties storageProperties;

    @Transactional(readOnly = true)
    public boolean hasPrintablePhotos(long unitId, long reportId) {
        requireReport(unitId, reportId);
        return attachmentRepository.findByIncidentReportIdOrderByCreatedAtAsc(reportId).stream()
                .anyMatch(EinsatzberichtPhotoAttachments::isPrintablePhoto);
    }

    @Transactional(readOnly = true)
    public List<EinsatzberichtPrintablePhoto> loadPrintablePhotos(long unitId, long reportId) {
        requireReport(unitId, reportId);
        List<EinsatzberichtPrintablePhoto> photos = new ArrayList<>();
        for (IncidentReportAttachment attachment :
                attachmentRepository.findByIncidentReportIdOrderByCreatedAtAsc(reportId)) {
            if (!EinsatzberichtPhotoAttachments.isPrintablePhoto(attachment)) {
                continue;
            }
            byte[] content = readStoredBytes(reportId, attachment.getStoredName());
            if (content.length == 0) {
                continue;
            }
            photos.add(new EinsatzberichtPrintablePhoto(
                    attachment.getFilename(), attachment.getMimeType(), content));
        }
        return photos;
    }

    private void requireReport(long unitId, long reportId) {
        incidentReportRepository
                .findByIdAndUnitId(reportId, unitId, testModeService.isEnabled())
                .orElseThrow(() -> new IllegalArgumentException("Einsatzbericht nicht gefunden."));
    }

    private byte[] readStoredBytes(long reportId, String storedName) {
        if (storedName == null || storedName.isBlank()) {
            return new byte[0];
        }
        try {
            Path path = Path.of(storageProperties.getDataDir(), "incidents", String.valueOf(reportId))
                    .resolve(storedName);
            if (!Files.isRegularFile(path)) {
                return new byte[0];
            }
            return Files.readAllBytes(path);
        } catch (IOException e) {
            log.debug("Berichtsfoto {} konnte nicht gelesen werden: {}", storedName, e.getMessage());
            return new byte[0];
        }
    }
}
