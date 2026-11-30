package com.pabom.backend.file.application.service;

import static com.pabom.backend.pet.application.command.PatchValue.absent;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.pabom.backend.auth.domain.model.OAuthProvider;
import com.pabom.backend.file.application.port.FileStoragePort;
import com.pabom.backend.file.domain.entity.File;
import com.pabom.backend.file.domain.type.FilePurpose;
import com.pabom.backend.file.domain.type.FileStatus;
import com.pabom.backend.file.infrastructure.persistence.FileJpaRepository;
import com.pabom.backend.global.error.BusinessException;
import com.pabom.backend.pet.application.command.PatchValue;
import com.pabom.backend.pet.application.command.UpdatePetCommand;
import com.pabom.backend.pet.application.service.PetCommandService;
import com.pabom.backend.pet.domain.entity.Pet;
import com.pabom.backend.pet.domain.type.Certainty;
import com.pabom.backend.pet.domain.type.Sex;
import com.pabom.backend.pet.infrastructure.persistence.PetJpaRepository;
import com.pabom.backend.record.application.service.RecordService;
import com.pabom.backend.record.domain.entity.CareRecord;
import com.pabom.backend.record.domain.entity.CareRecordRevision;
import com.pabom.backend.record.domain.type.RevisionChangeType;
import com.pabom.backend.record.domain.type.TimePrecision;
import com.pabom.backend.record.infrastructure.persistence.CareItemJpaRepository;
import com.pabom.backend.record.infrastructure.persistence.CareRecordJpaRepository;
import com.pabom.backend.record.infrastructure.persistence.CareRecordRevisionJpaRepository;
import com.pabom.backend.record.presentation.request.UpdateRecordRequest;
import com.pabom.backend.user.domain.aggregate.User;
import com.pabom.backend.user.infrastructure.persistence.UserJpaRepository;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:pabom-file-cleanup;MODE=MySQL;DB_CLOSE_DELAY=-1;DATABASE_TO_LOWER=TRUE",
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.flyway.enabled=true",
        "app.files.cleanup-interval-ms=3600000"
})
@ActiveProfiles("test")
class FileCleanupIntegrationTest {

    private static final Instant NOW = Instant.parse("2026-11-30T00:00:00Z");

    @Autowired FileCleanupService cleanup;
    @Autowired FileJpaRepository files;
    @Autowired UserJpaRepository users;
    @Autowired PetJpaRepository pets;
    @Autowired PetCommandService petCommands;
    @Autowired CareItemJpaRepository items;
    @Autowired CareRecordJpaRepository records;
    @Autowired CareRecordRevisionJpaRepository revisions;
    @Autowired RecordService recordService;
    @Autowired TransactionTemplate transactions;
    @Autowired PlatformTransactionManager transactionManager;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean Clock clock;
    @MockitoBean FileStoragePort storage;

    private Long ownerId;

    @BeforeEach
    void setup() {
        revisions.deleteAll();
        records.deleteAll();
        pets.deleteAll();
        files.deleteAll();
        when(clock.instant()).thenReturn(NOW);
        when(clock.getZone()).thenReturn(ZoneOffset.UTC);
        ownerId = users.saveAndFlush(User.pending(OAuthProvider.GOOGLE, UUID.randomUUID().toString(),
                "cleanup", NOW)).getId();
    }

    @Test
    void respectsUploadExpiryAndDeletesAtTheBoundary() {
        File beforeExpiry = upload(FilePurpose.PET_PHOTO, NOW.minus(Duration.ofHours(23)));
        File expired = upload(FilePurpose.RECORD_PHOTO, NOW.minus(Duration.ofHours(24)));

        cleanup.processDueFiles();
        cleanup.processDueFiles();

        assertThat(files.findById(beforeExpiry.getId())).isPresent();
        assertThat(files.findById(expired.getId())).isEmpty();
        verify(storage).delete(expired.getStorageKey());
    }

    @Test
    void petPhotoChangeAndRemovalRegisterDurablyAndProtectSharedReference() {
        File old = upload(FilePurpose.PET_PHOTO, NOW);
        File replacement = upload(FilePurpose.PET_PHOTO, NOW);
        Pet first = pet(old.getId());
        Pet second = pet(old.getId());

        changePetPhoto(first, replacement.getId());
        assertThat(files.findById(old.getId()).orElseThrow().getCleanupRetryAt()).isEqualTo(NOW);
        cleanup.processDueFiles();
        verifyNoInteractions(storage);

        changePetPhoto(second, null);
        changePetPhoto(first, null);
        cleanup.processDueFiles();

        verify(storage).delete(old.getStorageKey());
        verify(storage).delete(replacement.getStorageKey());
        assertThat(files.count()).isZero();
    }

    @Test
    void rolledBackPetEditPreservesReferenceAndDoesNotRegisterDeletion() {
        File original = upload(FilePurpose.PET_PHOTO, NOW);
        Pet pet = pet(original.getId());

        transactions.executeWithoutResult(status -> {
            changePetPhoto(pet, null);
            status.setRollbackOnly();
        });
        cleanup.processDueFiles();

        assertThat(pets.findById(pet.getId()).orElseThrow().getPhotoFileId()).isEqualTo(original.getId());
        assertThat(files.findById(original.getId()).orElseThrow().getCleanupRetryAt()).isNull();
        verifyNoInteractions(storage);
    }

    @Test
    void recordPhotoChangeAndRemovalPreserveBothRevisionSnapshots() {
        File old = upload(FilePurpose.RECORD_PHOTO, NOW.minus(Duration.ofDays(2)));
        File replacement = upload(FilePurpose.RECORD_PHOTO, NOW.minus(Duration.ofDays(2)));
        CareRecord record = record(pet(null), old.getId());

        changeRecordPhoto(record.getId(), 1, replacement.getId());
        changeRecordPhoto(record.getId(), 2, null);
        cleanup.processDueFiles();

        assertThat(records.findById(record.getId()).orElseThrow().getPhotoFileId()).isNull();
        assertThat(jdbc.queryForList("select before_photo_file_id from care_record_revisions order by id", Long.class))
                .containsExactly(old.getId(), replacement.getId());
        assertThat(jdbc.queryForList("select after_photo_file_id from care_record_revisions order by id", Long.class))
                .containsExactly(replacement.getId(), null);
        assertThat(files.count()).isEqualTo(2L);
        verify(storage, never()).delete(anyString());
    }

    @Test
    void preservesAfterOnlySnapshotAndAnotherRecordsCurrentPhoto() {
        File historical = upload(FilePurpose.RECORD_PHOTO, NOW.minus(Duration.ofDays(2)));
        File shared = upload(FilePurpose.RECORD_PHOTO, NOW.minus(Duration.ofDays(2)));
        Pet pet = pet(null);
        CareRecord source = record(pet, shared.getId());
        record(pet, shared.getId());
        revisions.saveAndFlush(CareRecordRevision.withPhotoReferences(source.getId(), RevisionChangeType.EDIT,
                "[]", "{\"photoFileId\":null}", "{\"photoFileId\":" + historical.getId() + "}",
                NOW, null, historical.getId()));
        setRecordDeletedAt(source, NOW.minus(Duration.ofDays(31)));

        cleanup.processDueFiles();

        assertThat(files.count()).isEqualTo(2);
        verifyNoInteractions(storage);
    }

    @Test
    void preservesRecoverableRecordsAndExpiredHistoryButReclaimsExpiredUnreferencedPhoto() {
        File recoverable = upload(FilePurpose.RECORD_PHOTO, NOW.minus(Duration.ofDays(40)));
        File expired = upload(FilePurpose.RECORD_PHOTO, NOW.minus(Duration.ofDays(40)));
        File historical = upload(FilePurpose.RECORD_PHOTO, NOW.minus(Duration.ofDays(40)));
        Pet pet = pet(null);
        CareRecord current = record(pet, recoverable.getId());
        CareRecord elapsed = record(pet, expired.getId());
        CareRecord withHistory = record(pet, historical.getId());
        setRecordDeletedAt(current, NOW.minus(Duration.ofDays(30)));
        setRecordDeletedAt(elapsed, NOW.minus(Duration.ofDays(31)));
        recordService.delete(ownerId, withHistory.getId());
        setRecordDeletedAt(withHistory, NOW.minus(Duration.ofDays(31)));

        cleanup.processDueFiles();

        assertThat(files.findById(recoverable.getId())).isPresent();
        assertThat(files.findById(historical.getId())).isPresent();
        assertThat(files.findById(expired.getId())).isEmpty();
        assertThat(records.findById(elapsed.getId()).orElseThrow().getPhotoFileId()).isNull();
        recordService.restore(ownerId, current.getId());
        assertThat(records.findById(current.getId()).orElseThrow().getPhotoFileId()).isEqualTo(recoverable.getId());
        verify(storage).delete(expired.getStorageKey());
    }

    @Test
    void preservesSoftDeletedPetPhotoAndUnrecognizedSnapshotOwnersFiles() {
        File petPhoto = upload(FilePurpose.PET_PHOTO, NOW.minus(Duration.ofDays(2)));
        File unknown = upload(FilePurpose.RECORD_PHOTO, NOW.minus(Duration.ofDays(2)));
        Pet deletedPet = pet(petPhoto.getId());
        File petRecordPhoto = upload(FilePurpose.RECORD_PHOTO, NOW.minus(Duration.ofDays(40)));
        CareRecord expiredRecord = record(deletedPet, petRecordPhoto.getId());
        setRecordDeletedAt(expiredRecord, NOW.minus(Duration.ofDays(31)));
        petCommands.delete(ownerId, deletedPet.getId());
        cleanup.processDueFiles();
        assertThat(files.findById(petPhoto.getId())).isPresent();
        assertThat(files.findById(petRecordPhoto.getId())).isPresent();

        CareRecord record = record(pet(null), null);
        revisions.saveAndFlush(CareRecordRevision.of(record.getId(), RevisionChangeType.EDIT, "[]", "{}", "bad", NOW));
        // 미확인 스냅샷이 등록되기 전에 지나간 정리 실행과 별개로 소유자 파일을 검증한다.
        File protectedPhoto = upload(FilePurpose.RECORD_PHOTO, NOW.minus(Duration.ofDays(2)));
        cleanup.processDueFiles();

        assertThat(files.findById(unknown.getId())).isEmpty();
        assertThat(files.findById(protectedPhoto.getId())).isPresent();
    }

    @Test
    void retriesStorageFailureAfterNewWorkerStartsAndPreventsReattachment() {
        File photo = upload(FilePurpose.PET_PHOTO, NOW.minus(Duration.ofDays(2)));
        Pet pet = pet(null);
        doThrow(new IllegalStateException("S3 unavailable")).doNothing().when(storage).delete(photo.getStorageKey());

        cleanup.processDueFiles();
        assertThat(files.findById(photo.getId()).orElseThrow().getStatus()).isEqualTo(FileStatus.DELETED);
        assertThatThrownBy(() -> changePetPhoto(pet, photo.getId())).isInstanceOf(BusinessException.class);

        FileCleanupService restarted = new FileCleanupService(files, records, storage, clock, transactionManager, 50, 300000);
        restarted.processDueFiles();
        verify(storage).delete(photo.getStorageKey());
        when(clock.instant()).thenReturn(NOW.plusSeconds(300));
        restarted.processDueFiles();
        restarted.processDueFiles();
        assertThat(files.findById(photo.getId())).isEmpty();
        verify(storage, times(2)).delete(photo.getStorageKey());
    }

    @Test
    void retriesIdempotentlyWhenDatabaseCommitFailsAfterS3Success() {
        File photo = upload(FilePurpose.RECORD_PHOTO, NOW.minus(Duration.ofDays(2)));
        doAnswer(invocation -> {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void beforeCommit(boolean readOnly) {
                    throw new IllegalStateException("Injected commit failure after S3 delete");
                }
            });
            return null;
        }).doNothing().when(storage).delete(photo.getStorageKey());

        cleanup.processDueFiles();
        assertThat(files.findById(photo.getId()).orElseThrow().getStatus()).isEqualTo(FileStatus.DELETED);
        when(clock.instant()).thenReturn(NOW.plusSeconds(300));
        cleanup.processDueFiles();

        assertThat(files.findById(photo.getId())).isEmpty();
        verify(storage, times(2)).delete(photo.getStorageKey());
    }

    @Test
    void concurrentSchedulersDeleteOnceAndRejectNewAttachment() throws Exception {
        File file = upload(FilePurpose.PET_PHOTO, NOW.minus(Duration.ofDays(2)));
        Pet pet = pet(null);
        CountDownLatch deleting = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        doAnswer(invocation -> {
            deleting.countDown();
            assertThat(finish.await(10, TimeUnit.SECONDS)).isTrue();
            return null;
        }).when(storage).delete(file.getStorageKey());
        try (var executor = Executors.newFixedThreadPool(3)) {
            var first = executor.submit(cleanup::processDueFiles);
            try {
                assertThat(deleting.await(10, TimeUnit.SECONDS)).isTrue();
                var second = executor.submit(cleanup::processDueFiles);
                var attachment = executor.submit(() ->
                        assertThatThrownBy(() -> changePetPhoto(pet, file.getId())).isInstanceOf(BusinessException.class));
                finish.countDown();
                second.get(10, TimeUnit.SECONDS);
                attachment.get(10, TimeUnit.SECONDS);
            } finally {
                finish.countDown();
            }
            first.get(10, TimeUnit.SECONDS);
        }
        verify(storage).delete(file.getStorageKey());
        assertThat(pets.findById(pet.getId()).orElseThrow().getPhotoFileId()).isNull();
    }

    @Test
    void rechecksReferencesAfterWaitingForConcurrentAttachmentCommit() throws Exception {
        File photo = upload(FilePurpose.PET_PHOTO, NOW.minus(Duration.ofDays(2)));
        Pet pet = pet(null);
        CountDownLatch pendingCommit = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        CountDownLatch cleanupStarted = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var attach = executor.submit(() -> transactions.executeWithoutResult(status -> {
                changePetPhoto(pet, photo.getId());
                pendingCommit.countDown();
                try {
                    assertThat(finish.await(10, TimeUnit.SECONDS)).isTrue();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                }
            }));
            try {
                assertThat(pendingCommit.await(10, TimeUnit.SECONDS)).isTrue();
                var worker = executor.submit(() -> {
                    cleanupStarted.countDown();
                    cleanup.processDueFiles();
                });
                assertThat(cleanupStarted.await(10, TimeUnit.SECONDS)).isTrue();
                assertThatThrownBy(() -> worker.get(200, TimeUnit.MILLISECONDS)).isInstanceOf(TimeoutException.class);
                finish.countDown();
                worker.get(10, TimeUnit.SECONDS);
            } finally {
                finish.countDown();
            }
            attach.get(10, TimeUnit.SECONDS);
        }
        assertThat(pets.findById(pet.getId()).orElseThrow().getPhotoFileId()).isEqualTo(photo.getId());
        verifyNoInteractions(storage);
    }

    private File upload(FilePurpose purpose, Instant at) {
        return files.saveAndFlush(File.temporary(ownerId, purpose, "image/png", 1, 1, 1,
                "cleanup/" + UUID.randomUUID(), at));
    }

    private Pet pet(Long photo) {
        return pets.saveAndFlush(Pet.create(ownerId, UUID.randomUUID().toString(), 1L,
                "개체", List.of(), null, null, null, null, Certainty.UNKNOWN, Sex.UNKNOWN,
                Certainty.UNKNOWN, photo, NOW));
    }

    private CareRecord record(Pet pet, Long photo) {
        Long itemId = items.findByCodeAndActiveTrue("MEMO").orElseThrow().getId();
        return records.saveAndFlush(CareRecord.manual(ownerId, pet.getId(), itemId, null,
                UUID.randomUUID().toString(), "hash", NOW, TimePrecision.EXACT,
                null, null, null, "memo", photo, NOW));
    }

    private void setRecordDeletedAt(CareRecord record, Instant deletedAt) {
        jdbc.update("update care_records set deleted_at = ? where id = ?", Timestamp.from(deletedAt), record.getId());
    }

    private void changePetPhoto(Pet pet, Long photo) {
        petCommands.update(ownerId, pet.getId(), new UpdatePetCommand(absent(), absent(), absent(), absent(),
                absent(), absent(), absent(), absent(), absent(), PatchValue.of(photo)));
    }

    private void changeRecordPhoto(Long recordId, int revision, Long photo) {
        UpdateRecordRequest request = new UpdateRecordRequest();
        request.setRevisionNo(revision);
        request.setPhotoFileId(photo);
        recordService.update(ownerId, recordId, request);
    }
}
