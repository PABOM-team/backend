package com.pabom.backend.handover.infrastructure;

import com.pabom.backend.handover.domain.HandoverPhotoReference;
import java.util.List;
import org.springframework.data.jpa.repository.*;

public interface HandoverPhotoReferenceRepository extends JpaRepository<HandoverPhotoReference, Long> {
    @Query("select p.fileId from HandoverPhotoReference p where p.cardId = :cardId")
    List<Long> findFileIds(Long cardId);

    @Modifying(flushAutomatically = true)
    @Query("delete from HandoverPhotoReference p where p.cardId = :cardId")
    void deleteReferences(Long cardId);
}
