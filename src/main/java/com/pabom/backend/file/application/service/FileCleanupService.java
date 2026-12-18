package com.pabom.backend.file.application.service;

import com.pabom.backend.file.application.port.FileStoragePort;
import com.pabom.backend.file.domain.type.FilePurpose;
import com.pabom.backend.file.domain.type.FileStatus;
import com.pabom.backend.file.infrastructure.persistence.FileJpaRepository;
import com.pabom.backend.file.infrastructure.persistence.SharedPhotoObjectRepository;
import com.pabom.backend.global.monitoring.OperationalEvents;
import com.pabom.backend.global.monitoring.OperationalEvents.Operation;
import com.pabom.backend.pet.domain.entity.Pet;
import com.pabom.backend.record.domain.entity.CareRecord;
import com.pabom.backend.record.infrastructure.persistence.CareRecordJpaRepository;
import com.pabom.backend.user.domain.repository.UserRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class FileCleanupService {

    private static final Logger log = LoggerFactory.getLogger(FileCleanupService.class);
    private static final List<FilePurpose> IMAGE_PURPOSES = List.of(FilePurpose.PET_PHOTO, FilePurpose.RECORD_PHOTO, FilePurpose.HANDOVER_PHOTO);

    private final FileJpaRepository files;
    private final SharedPhotoObjectRepository sharedObjects;
    private final CareRecordJpaRepository records;
    private final FileStoragePort storage;
    private final Clock clock;
    private final UserRepository users;
    private final TransactionTemplate transactions;
    private final int batchSize;
    private final long retryDelayMs;

    public FileCleanupService(FileJpaRepository files, CareRecordJpaRepository records, FileStoragePort storage,
            SharedPhotoObjectRepository sharedObjects, Clock clock, UserRepository users, PlatformTransactionManager manager,
            @Value("${app.files.cleanup-batch-size:50}") int batchSize,
            @Value("${app.files.cleanup-retry-delay-ms:300000}") long retryDelayMs) {
        this.files = files;
        this.sharedObjects = sharedObjects;
        this.records = records;
        this.storage = storage;
        this.clock = clock;
        this.users = users;
        this.batchSize = batchSize;
        this.retryDelayMs = retryDelayMs;
        this.transactions = new TransactionTemplate(manager);
        transactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        transactions.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    @Transactional(propagation = Propagation.NEVER)
    public void processDueFiles() {
        Instant now = clock.instant();
        files.findCleanupCandidates(now, now.minus(CareRecord.RESTORE_WINDOW),
                now.minus(Pet.DELETE_RETENTION), IMAGE_PURPOSES,
                PageRequest.of(0, batchSize)).forEach(id -> process(id, false));
    }

    // 호출자가 참조를 변경하는 트랜잭션에서 후보를 등록한다.
    @Transactional(propagation = Propagation.MANDATORY)
    public void registerReleasedFiles(Collection<Long> ids) {
        if (!ids.isEmpty()) {
            files.registerCleanup(ids, clock.instant());
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void registerWithdrawnOwner(Long ownerId) {
        files.registerOwnerCleanup(ownerId, clock.instant());
    }

    @Transactional(propagation = Propagation.NEVER)
    public void processReleasedFiles(Iterable<Long> ids) {
        ids.forEach(id -> process(id, true));
    }

    @Transactional(propagation = Propagation.NEVER)
    public boolean processWithdrawnOwner(Long ownerId) {
        processReleasedFiles(files.findIdsByOwnerId(ownerId));
        return !files.existsByOwnerId(ownerId);
    }

    private void process(Long id, boolean immediate) {
        try {
            if (Boolean.TRUE.equals(transactions.execute(status -> claim(id, immediate)))
                    && Boolean.TRUE.equals(transactions.execute(status -> deleteQueuedFile(id)))) {
                log.info("File cleanup completed S3 and DB deletion. fileId={}", id);
            }
        } catch (RuntimeException failure) {
            OperationalEvents.taskFailed(Operation.FILE_CLEANUP, failure);
            log.warn("File cleanup failed; retry pending. fileId={}, failure={}", id,
                    failure.getClass().getSimpleName());
            try {
                transactions.executeWithoutResult(status -> files.findForCleanup(id)
                        .filter(file -> file.getCleanupRetryAt() != null)
                        .ifPresent(file -> file.deferCleanup(clock.instant().plusMillis(retryDelayMs))));
            } catch (RuntimeException retryFailure) {
                OperationalEvents.taskFailed(Operation.FILE_CLEANUP_RETRY, retryFailure);
                log.warn("File cleanup retry time could not be updated. fileId={}, failure={}", id,
                        retryFailure.getClass().getSimpleName());
            }
        }
    }

    private boolean claim(Long id, boolean immediate) {
        // 기록 FK를 해제할 때 첨부·복원과 같은 사용자 잠금부터 획득한다.
        if (files.findOwnerId(id).flatMap(users::findByIdForUpdate).isEmpty()) {
            return false;
        }
        var file = files.findForCleanup(id).orElse(null);
        Instant now = clock.instant();
        Instant restoreCutoff = now.minus(CareRecord.RESTORE_WINDOW);
        if (file == null) {
            return false;
        }
        Instant due = file.getCleanupRetryAt() == null ? file.getTempExpiresAt() : file.getCleanupRetryAt();
        if ((!immediate && due.isAfter(now)) || !files.isUnreferenced(id, restoreCutoff, now.minus(Pet.DELETE_RETENTION))) {
            return false;
        }
        // 복구 기한을 지난 현재 FK만 해제한다. 정정 이력은 사진 ID를 계속 보존한다.
        records.detachExpiredPhoto(id, restoreCutoff);
        // 상태가 커밋된 뒤에만 S3에 접근하며, 등록 경로도 같은 파일 잠금을 사용한다.
        file.queueCleanup(now);
        log.debug("File cleanup claimed. fileId={}", id);
        return true;
    }

    private boolean deleteQueuedFile(Long id) {
        var file = files.findForCleanup(id).orElse(null);
        Instant now = clock.instant();
        if (file == null || file.getStatus() != FileStatus.DELETED
                || file.getCleanupRetryAt() == null || file.getCleanupRetryAt().isAfter(now)
                || !files.isUnreferenced(id, now.minus(CareRecord.RESTORE_WINDOW), now.minus(Pet.DELETE_RETENTION))) {
            return false;
        }
        // 파일 행 잠금으로 다른 서버의 중복 삭제를 막는다. DB 실패 시 이미 커밋된 삭제 상태로 재시도한다.
        Long objectId = file.getSharedObjectId();
        var object = objectId == null ? null : sharedObjects.lock(objectId);
        boolean lastReference = object == null || !files.existsBySharedObjectIdAndIdNot(objectId, id);
        if (lastReference) storage.delete(file.getStorageKey());
        files.delete(file);
        files.flush();
        if (object != null && lastReference) sharedObjects.delete(object);
        return true;
    }
}
