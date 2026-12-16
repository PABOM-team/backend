package com.pabom.backend.file.infrastructure.persistence;

import com.pabom.backend.file.domain.entity.SharedPhotoObject;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.*;

public interface SharedPhotoObjectRepository extends JpaRepository<SharedPhotoObject, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from SharedPhotoObject o where o.id = :id")
    SharedPhotoObject lock(Long id);
}
