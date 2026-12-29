package com.pabom.backend.file.infrastructure.scheduling;

import com.pabom.backend.global.monitoring.OperationalEvents;
import com.pabom.backend.global.monitoring.OperationalEvents.Operation;
import com.pabom.backend.file.application.service.FileCleanupService;
import com.pabom.backend.file.application.service.UploadRecoveryService;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class FileCleanupScheduler {

    private final FileCleanupService cleanup;
    private final UploadRecoveryService recovery;

    @Bean(defaultCandidate = false)
    public ThreadPoolTaskScheduler uploadRecoveryScheduler() {
        var scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("upload-recovery-");
        return scheduler;
    }

    @Scheduled(scheduler = "uploadRecoveryScheduler", fixedDelayString = "${app.files.cleanup-interval-ms:300000}",
            initialDelayString = "${app.files.cleanup-interval-ms:300000}")
    public void recoverUploads() {
        OperationalEvents.runScheduled(Operation.UPLOAD_RECOVERY, recovery::processDueUploads);
    }

    @Scheduled(fixedDelayString = "${app.files.cleanup-interval-ms:300000}",
            initialDelayString = "${app.files.cleanup-interval-ms:300000}")
    public void cleanUpFiles() {
        OperationalEvents.runScheduled(Operation.FILE_CLEANUP, cleanup::processDueFiles);
    }
}
