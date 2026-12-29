package de.feuerwehr.manager.einsatzapp;

import com.fasterxml.jackson.databind.ObjectMapper;
import de.feuerwehr.manager.config.StorageProperties;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

@Service
public class EinsatzAppReleaseService {

    private final StorageProperties storageProperties;
    private final ObjectMapper objectMapper;

    public EinsatzAppReleaseService(StorageProperties storageProperties, ObjectMapper objectMapper) {
        this.storageProperties = storageProperties;
        this.objectMapper = objectMapper;
    }

    public record ReleaseInfo(
            boolean available,
            String versionName,
            int versionCode,
            String fileName,
            long sizeBytes,
            Instant uploadedAt) {

        public static ReleaseInfo missing() {
            return new ReleaseInfo(false, null, 0, null, 0, null);
        }
    }

    public ReleaseInfo current() {
        Path meta = metaFile();
        Path apk = apkFile();
        if (!Files.isRegularFile(meta) || !Files.isRegularFile(apk)) {
            return ReleaseInfo.missing();
        }
        try {
            ReleaseInfo stored = objectMapper.readValue(meta.toFile(), ReleaseInfo.class);
            if (stored.versionName() == null || stored.versionName().isBlank() || stored.versionCode() <= 0) {
                return ReleaseInfo.missing();
            }
            return new ReleaseInfo(
                    true,
                    stored.versionName(),
                    stored.versionCode(),
                    stored.fileName() != null ? stored.fileName() : apk.getFileName().toString(),
                    Files.size(apk),
                    stored.uploadedAt());
        } catch (IOException e) {
            return ReleaseInfo.missing();
        }
    }

    public Path requireApk() {
        ReleaseInfo info = current();
        if (!info.available()) {
            throw new IllegalArgumentException("Es liegt noch keine Einsatz-App auf dem Server.");
        }
        return apkFile();
    }

    public ReleaseInfo store(MultipartFile file, String versionName, int versionCode) {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("Bitte eine APK-Datei auswählen.");
        }
        String original = file.getOriginalFilename() != null ? file.getOriginalFilename() : "";
        if (!original.toLowerCase().endsWith(".apk")) {
            throw new IllegalArgumentException("Bitte eine APK-Datei hochladen.");
        }
        String name = versionName == null ? "" : versionName.trim();
        if (name.isBlank()) {
            throw new IllegalArgumentException("Bitte die Versionsnummer eintragen.");
        }
        if (versionCode <= 0) {
            throw new IllegalArgumentException("Bitte den Versionscode eintragen.");
        }
        try {
            Files.createDirectories(releaseDir());
            Path temp = releaseDir().resolve("einsatzapp.apk.tmp");
            try (InputStream in = file.getInputStream()) {
                Files.copy(in, temp, StandardCopyOption.REPLACE_EXISTING);
            }
            if (!looksLikeApk(temp)) {
                Files.deleteIfExists(temp);
                throw new IllegalArgumentException("Die Datei ist keine gültige APK.");
            }
            Files.move(temp, apkFile(), StandardCopyOption.REPLACE_EXISTING);
            String downloadName = "Einsatz-App-" + name + ".apk";
            ReleaseInfo info = new ReleaseInfo(true, name, versionCode, downloadName, Files.size(apkFile()), Instant.now());
            objectMapper.writerWithDefaultPrettyPrinter().writeValue(metaFile().toFile(), info);
            return info;
        } catch (IllegalArgumentException e) {
            throw e;
        } catch (IOException e) {
            throw new IllegalArgumentException("APK konnte nicht gespeichert werden.");
        }
    }

    private boolean looksLikeApk(Path file) throws IOException {
        byte[] header = new byte[2];
        try (InputStream in = Files.newInputStream(file)) {
            if (in.read(header) < 2) {
                return false;
            }
        }
        return header[0] == 'P' && header[1] == 'K';
    }

    private Path releaseDir() {
        return Path.of(storageProperties.getDataDir(), "einsatzapp", "release");
    }

    private Path apkFile() {
        return releaseDir().resolve("einsatzapp.apk");
    }

    private Path metaFile() {
        return releaseDir().resolve("release.json");
    }
}
