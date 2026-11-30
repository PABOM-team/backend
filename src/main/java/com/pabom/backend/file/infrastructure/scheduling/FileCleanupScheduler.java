package com.pabom.backend.file.infrastructure.scheduling;

import com.pabom.backend.file.application.service.FileCleanupService;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class FileCleanupScheduler {

    private final FileCleanupService cleanup;

    @Scheduled(fixedDelayString = "${app.files.cleanup-interval-ms:300000}",
            initialDelayString = "${app.files.cleanup-interval-ms:300000}")
    public void cleanUpFiles() {
        cleanup.processDueFiles();
    }
}
