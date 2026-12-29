package com.pabom.backend.file.application.service;

import com.pabom.backend.file.application.port.FileStoragePort;
import com.pabom.backend.file.domain.error.FileErrorCode;
import com.pabom.backend.global.error.BusinessException;
import com.pabom.backend.global.monitoring.OperationalEvents;
import com.pabom.backend.global.monitoring.OperationalEvents.Operation;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class UploadRecoveryService {

    private static final Duration GRACE = Duration.ofMinutes(2);
    private static final Duration RECHECK = Duration.ofMinutes(10);
    private static final Duration FINAL_CHECK = Duration.ofHours(1);
    private final JdbcTemplate db;
    private final TransactionTemplate transactions;
    private final FileStoragePort storage;
    private final Clock clock;
    private final int batchSize;
    private final long retryDelay;
    private final Counter success;
    private final Counter failure;
    private final Counter retries;
    private final Timer duration;
    private volatile Backlog backlog = new Backlog(0, null);

    public UploadRecoveryService(JdbcTemplate db, FileStoragePort storage, Clock clock, MeterRegistry registry,
            TransactionTemplate transactions,
            @Value("${app.files.cleanup-batch-size:50}") int batchSize,
            @Value("${app.files.cleanup-retry-delay-ms:300000}") long retryDelay) {
        this.db = db;
        this.transactions = transactions;
        this.storage = storage;
        this.clock = clock;
        this.batchSize = batchSize;
        this.retryDelay = retryDelay;
        success = registry.counter("pabom.upload.recovery.success");
        failure = registry.counter("pabom.upload.recovery.failure");
        retries = registry.counter("pabom.upload.recovery.retries");
        duration = registry.timer("pabom.upload.recovery.duration");
        registry.gauge("pabom.upload.pending", this, service -> service.backlog.count());
        registry.gauge("pabom.upload.oldest.seconds", this, service -> service.oldestAge());
    }

    private long oldestAge() {
        Instant first = backlog.oldest();
        return first == null ? 0 : Math.max(0, Duration.between(first, clock.instant()).toSeconds());
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void reserve(String key) {
        Instant now = clock.instant();
        db.update("INSERT INTO pending_uploads (storage_key, created_at, due_at) VALUES (?, ?, ?)",
                key, Timestamp.from(now), Timestamp.from(now.plus(GRACE)));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void finish(String key) {
        // 파일 저장과 같은 커밋에서 제거한다. 복구가 먼저 선점하면 공개를 차단한다.
        if (db.update("DELETE FROM pending_uploads WHERE storage_key = ? AND attempts = 0 AND recheck = FALSE", key) != 1) {
            throw new BusinessException(FileErrorCode.FILE_UPLOAD_FAILED);
        }
    }

    @Transactional(propagation = Propagation.NEVER)
    public void processDueUploads() {
        var jobs = transactions.execute(status -> db.query("""
                SELECT storage_key, attempts, recheck, final_check FROM pending_uploads
                WHERE due_at <= ? ORDER BY due_at, storage_key LIMIT ?
                """, (rs, row) -> new Job(rs.getString(1), rs.getInt(2), rs.getBoolean(3), rs.getBoolean(4)),
                Timestamp.from(clock.instant()), batchSize));
        for (Job job : jobs) {
            recover(job);
        }
        backlog = transactions.execute(status -> db.queryForObject(
                "SELECT COUNT(*), MIN(created_at) FROM pending_uploads", (rs, row) -> {
                    Timestamp first = rs.getTimestamp(2);
                    return new Backlog(rs.getLong(1), first == null ? null : first.toInstant());
                }));
    }

    @Transactional(propagation = Propagation.NEVER)
    public void compensate(String key) {
        recover(new Job(key, 0, false, false));
    }

    private void recover(Job job) {
        duration.record(() -> {
            try {
                if (!Boolean.TRUE.equals(transactions.execute(status -> claim(job)))) {
                    return;
                }
                if (job.attempts() > 0) {
                    retries.increment();
                }
                storage.delete(job.key());
                transactions.executeWithoutResult(status -> complete(job));
            } catch (RuntimeException ex) {
                failure.increment();
                OperationalEvents.taskFailed(Operation.UPLOAD_RECOVERY, ex);
                try {
                    transactions.executeWithoutResult(status -> defer(job));
                } catch (RuntimeException retryFailure) {
                    OperationalEvents.taskFailed(Operation.UPLOAD_RECOVERY, retryFailure);
                }
            }
        });
    }

    private boolean claim(Job job) {
        // 시도 번호와 단계가 일치하는 작업자만 삭제할 수 있다. 커밋 후에 S3를 호출한다.
        int claimed = db.update("""
                UPDATE pending_uploads SET attempts = ?, due_at = ?
                WHERE storage_key = ? AND attempts = ? AND recheck = ? AND final_check = ?
                """, job.attempts() + 1, Timestamp.from(clock.instant().plus(GRACE)),
                job.key(), job.attempts(), job.recheck(), job.finalCheck());
        if (claimed == 0) {
            return false;
        }
        if (db.queryForObject("""
                SELECT COUNT(*) FROM files WHERE storage_key = ? OR physical_storage_key = ?
                """, Long.class, job.key(), job.key()) != 0) {
            throw new IllegalStateException("Pending upload has a file reference");
        }
        return true;
    }

    private void complete(Job job) {
        if (job.finalCheck()) {
            if (db.update("""
                    DELETE FROM pending_uploads WHERE storage_key = ? AND attempts = ? AND recheck = TRUE AND final_check = TRUE
                    """, job.key(), job.attempts() + 1) == 1) {
                success.increment();
            }
            return;
        }
        // 두 번째 삭제 후에도 늦은 PUT을 추적할 수 있도록 실패 키만 한 번 더 보관한다.
        Duration delay = job.recheck() ? FINAL_CHECK : RECHECK;
        db.update("""
                UPDATE pending_uploads SET recheck = TRUE, final_check = ?, attempts = 0, due_at = ?
                WHERE storage_key = ? AND attempts = ? AND recheck = ? AND final_check = FALSE
                """, job.recheck(), Timestamp.from(clock.instant().plus(delay)), job.key(),
                job.attempts() + 1, job.recheck());
    }

    private void defer(Job job) {
        long delay = Math.min(3600000, retryDelay * (1L << Math.min(job.attempts(), 6)));
        db.update("""
                UPDATE pending_uploads SET due_at = ?
                WHERE storage_key = ? AND attempts = ? AND recheck = ? AND final_check = ?
                """, Timestamp.from(clock.instant().plusMillis(delay)), job.key(), job.attempts() + 1, job.recheck(), job.finalCheck());
    }

    private record Backlog(long count, Instant oldest) {}
    private record Job(String key, int attempts, boolean recheck, boolean finalCheck) {}
}
