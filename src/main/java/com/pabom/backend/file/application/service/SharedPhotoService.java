package com.pabom.backend.file.application.service;

import com.pabom.backend.file.domain.entity.File;
import com.pabom.backend.file.domain.entity.SharedPhotoObject;
import com.pabom.backend.file.domain.error.FileErrorCode;
import com.pabom.backend.file.domain.type.FilePurpose;
import com.pabom.backend.file.domain.type.FileStatus;
import com.pabom.backend.file.infrastructure.persistence.FileJpaRepository;
import com.pabom.backend.file.infrastructure.persistence.SharedPhotoObjectRepository;
import com.pabom.backend.global.error.BusinessException;
import com.pabom.backend.handover.domain.HandoverError;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class SharedPhotoService {
    private final FileJpaRepository files;
    private final SharedPhotoObjectRepository objects;
    private final PhotoUsageService photoUsage;
    private final FileCleanupService cleanup;

    @Transactional(propagation = Propagation.MANDATORY)
    public File copy(Long sourceId, Long sourceOwner, Long recipient, FilePurpose purpose,
            Long albumPetId, Instant albumDate, Instant now) {
        File source = files.findAccessibleForUpdate(sourceId, sourceOwner, FileStatus.DELETED)
                .orElseThrow(() -> new BusinessException(HandoverError.HANDOVER_NOT_ACTIVE));
        if (source.getSharedObjectId() == null) {
            source.share(objects.save(new SharedPhotoObject(source.getStorageKey())).getId());
        }
        File copy = File.temporary(recipient, purpose, source.getContentType(), source.getSizeBytes(),
                source.getWidth(), source.getHeight(), "shared/" + UUID.randomUUID(), now);
        copy.bindSharedObject(source.getSharedObjectId(), source.getStorageKey());
        if (albumPetId != null) copy.attachToAlbum(albumPetId, albumDate);
        return files.save(copy);
    }

    @Transactional
    public void deleteAlbumPhoto(Long fileId, Long ownerId) {
        photoUsage.lockOwner(ownerId);
        var file = files.findAccessibleForUpdate(fileId, ownerId, FileStatus.DELETED)
                .filter(photo -> photo.getPurpose() == FilePurpose.HANDOVER_PHOTO && photo.getAlbumPetId() != null)
                .filter(photo -> files.isLivePhoto(fileId, ownerId, FilePurpose.HANDOVER_PHOTO, FileStatus.DELETED))
                .orElseThrow(() -> new BusinessException(FileErrorCode.FILE_NOT_FOUND));
        file.detachFromAlbum();
        cleanup.registerReleasedFiles(List.of(fileId));
    }
}
