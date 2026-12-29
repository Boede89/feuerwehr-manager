package de.feuerwehr.manager.einsatzapp;

import lombok.RequiredArgsConstructor;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class EinsatzAppReleaseStartupSync implements ApplicationRunner {

    private final EinsatzAppReleaseService releaseService;

    @Override
    public void run(ApplicationArguments args) {
        releaseService.syncBundledRelease();
    }
}
