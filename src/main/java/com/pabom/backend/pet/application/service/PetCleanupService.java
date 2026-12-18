package com.pabom.backend.pet.application.service;

import com.pabom.backend.file.application.service.FileCleanupService;
import com.pabom.backend.file.infrastructure.persistence.FileJpaRepository;
import com.pabom.backend.global.monitoring.OperationalEvents;
import com.pabom.backend.global.monitoring.OperationalEvents.Operation;
import com.pabom.backend.pet.domain.entity.Pet;
import com.pabom.backend.pet.infrastructure.persistence.PetJpaRepository;
import com.pabom.backend.record.infrastructure.persistence.CareRecordJpaRepository;
import com.pabom.backend.record.infrastructure.persistence.CareRecordRevisionJpaRepository;
import com.pabom.backend.record.infrastructure.persistence.RoutineJpaRepository;
import com.pabom.backend.user.domain.repository.UserRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
@RequiredArgsConstructor
@Slf4j
public class PetCleanupService {

    private static final int BATCH_SIZE = 50;

    private final PetJpaRepository pets;
    private final FileJpaRepository photoFiles;
    private final CareRecordJpaRepository records;
    private final CareRecordRevisionJpaRepository revisions;
    private final RoutineJpaRepository routines;
    private final FileCleanupService fileCleanup;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final UserRepository users;

    public void processDuePets() {
        Instant cutoff = clock.instant().minus(Pet.DELETE_RETENTION);
        List<Long> petIds = pets.findCleanupCandidateIds(cutoff, PageRequest.of(0, BATCH_SIZE));
        petIds.forEach(this::process);
    }

    public void process(Long petId) {
        try {
            Set<Long> released = transactions.execute(status -> purge(petId));
            // 개체와 기록의 DB 참조가 사라진 뒤 공통 삭제 경로에 맡긴다.
            if (released != null) {
                fileCleanup.processReleasedFiles(released);
            }
        } catch (RuntimeException failure) {
            OperationalEvents.taskFailed(Operation.PET_CLEANUP, failure);
            log.warn("Pet cleanup failed and will be retried. petId={}", petId, failure);
        }
    }

    private Set<Long> purge(Long petId) {
        if (pets.findOwnerId(petId).flatMap(users::findByIdForUpdate).isEmpty()) {
            return Set.of();
        }
        Pet pet = pets.findDeletedByIdForUpdate(petId).orElse(null);
        if (pet == null || pet.getDeletedAt().isAfter(clock.instant().minus(Pet.DELETE_RETENTION))) {
            return Set.of();
        }
        Set<Long> files = new LinkedHashSet<>(records.findPhotoFileIdsByPetId(petId));
        files.addAll(photoFiles.findAlbumFileIds(petId));
        if (pet.getPhotoFileId() != null) {
            files.add(pet.getPhotoFileId());
        }
        revisions.findPhotoReferencesByPetId(petId).forEach(reference -> {
            if (reference.getBeforePhotoFileId() != null) {
                files.add(reference.getBeforePhotoFileId());
            }
            if (reference.getAfterPhotoFileId() != null) {
                files.add(reference.getAfterPhotoFileId());
            }
        });
        revisions.deleteAllByPetId(petId);
        records.deleteAllByPetId(petId);
        routines.deleteAllByPetId(petId);
        pets.deleteMorphLinksByPetId(petId);
        photoFiles.detachAlbums(List.of(petId));
        pets.deleteByPetId(petId);
        fileCleanup.registerReleasedFiles(files);
        return files;
    }
}
