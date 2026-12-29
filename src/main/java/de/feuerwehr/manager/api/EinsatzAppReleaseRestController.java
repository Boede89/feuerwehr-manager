package de.feuerwehr.manager.api;

import de.feuerwehr.manager.einsatzapp.EinsatzAppReleaseService;
import de.feuerwehr.manager.einsatzapp.EinsatzAppReleaseService.ReleaseInfo;
import de.feuerwehr.manager.security.AppUserDetails;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/einsatzapp/release")
@RequiredArgsConstructor
public class EinsatzAppReleaseRestController {

    private final EinsatzAppReleaseService releaseService;

    @GetMapping
    public ResponseEntity<Map<String, Object>> current(@AuthenticationPrincipal AppUserDetails actor) {
        if (actor == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(Map.of("success", false, "message", "Nicht angemeldet"));
        }
        ReleaseInfo info = releaseService.current();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("success", true);
        body.put("available", info.available());
        body.put("versionName", info.versionName());
        body.put("versionCode", info.versionCode());
        body.put("fileName", info.fileName());
        body.put("sizeBytes", info.sizeBytes());
        return ResponseEntity.ok(body);
    }

    @GetMapping("/apk")
    public ResponseEntity<FileSystemResource> download(@AuthenticationPrincipal AppUserDetails actor) {
        if (actor == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        try {
            Path apk = releaseService.requireApk();
            ReleaseInfo info = releaseService.current();
            String fileName = info.fileName() != null ? info.fileName() : "Einsatz-App.apk";
            return ResponseEntity.ok()
                    .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + fileName + "\"")
                    .contentType(MediaType.parseMediaType("application/vnd.android.package-archive"))
                    .contentLength(apk.toFile().length())
                    .body(new FileSystemResource(apk));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.notFound().build();
        }
    }
}
