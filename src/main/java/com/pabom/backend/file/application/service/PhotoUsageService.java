package com.pabom.backend.file.application.service;

import com.pabom.backend.auth.domain.error.AuthErrorCode;
import com.pabom.backend.file.domain.error.FileErrorCode;
import com.pabom.backend.file.domain.type.FilePurpose;
import com.pabom.backend.file.domain.type.FileStatus;
import com.pabom.backend.file.infrastructure.persistence.FileJpaRepository;
import com.pabom.backend.global.error.BaseErrorCode;
import com.pabom.backend.global.error.BusinessException;
import com.pabom.backend.pet.domain.error.PetErrorCode;
import com.pabom.backend.user.domain.aggregate.User;
import com.pabom.backend.user.domain.repository.UserRepository;
import java.time.Clock;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class PhotoUsageService {

    public static final int LIMIT = 200;
    public static final int WARN_AT = 160;

    private final UserRepository users;
    private final FileJpaRepository files;
    private final Clock clock;

    public record Usage(long used, int limit, int warnAt) {}

    @Transactional(readOnly = true)
    public Usage usage(Long userId) {
        requireActiveUser(userId);
        return new Usage(count(userId), LIMIT, WARN_AT);
    }

    public void requireActiveUser(Long userId) {
        validateUser(users.findById(userId).orElseThrow(() -> new BusinessException(AuthErrorCode.TOKEN_INVALID)),
                AuthErrorCode.USER_WITHDRAWN);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void lockOwner(Long userId) {
        lockOwner(userId, AuthErrorCode.USER_WITHDRAWN);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void lockOwner(Long userId, BaseErrorCode withdrawnError) {
        validateUser(users.findByIdForUpdate(userId)
                .orElseThrow(() -> new BusinessException(AuthErrorCode.TOKEN_INVALID)), withdrawnError);
    }

    public void validateUpload(Long userId, FilePurpose purpose, Long replacesPhotoId) {
        if (replacesPhotoId == null) {
            requireAvailableSlot(userId);
        } else if (!files.isLivePhoto(replacesPhotoId, userId, purpose, FileStatus.DELETED)) {
            throw new BusinessException(FileErrorCode.FILE_NOT_FOUND);
        }
    }

    public void validateAttachment(Long userId, FilePurpose purpose, Long previous, Long next) {
        if (next == null || Objects.equals(previous, next)) {
            return;
        }
        BaseErrorCode invalidPhoto = purpose == FilePurpose.PET_PHOTO
                ? PetErrorCode.PET_PHOTO_INVALID : FileErrorCode.FILE_NOT_FOUND;
        var file = files.findAccessibleForUpdate(next, userId, FileStatus.DELETED)
                .orElseThrow(() -> new BusinessException(invalidPhoto));
        if (file.getPurpose() != purpose || file.getCleanupRetryAt() != null
                || !file.getTempExpiresAt().isAfter(clock.instant()) || files.hasAttachment(next)
                || (file.getReplacesPhotoId() != null && !file.getReplacesPhotoId().equals(previous))) {
            throw new BusinessException(invalidPhoto);
        }
        if (previous == null || !files.isLivePhoto(previous, userId, purpose, FileStatus.DELETED)) {
            requireAvailableSlot(userId);
        }
    }

    public void validateRestore(Long userId, Long photoId) {
        if (photoId != null) {
            files.findAccessibleForUpdate(photoId, userId, FileStatus.DELETED)
                    .filter(file -> file.getPurpose() == FilePurpose.RECORD_PHOTO)
                    .orElseThrow(() -> new BusinessException(FileErrorCode.FILE_NOT_FOUND));
            requireAvailableSlot(userId);
        }
    }

    private long count(Long userId) {
        return files.countPhotos(userId, FileStatus.DELETED);
    }

    private void requireAvailableSlot(Long userId) {
        if (count(userId) >= LIMIT) {
            throw new BusinessException(FileErrorCode.PHOTO_LIMIT_EXCEEDED);
        }
    }

    private void validateUser(User user, BaseErrorCode withdrawnError) {
        if (user.isWithdrawn()) {
            throw new BusinessException(withdrawnError);
        }
    }
}
