package com.pabom.backend.record.infrastructure.persistence;

import com.pabom.backend.record.domain.entity.CareRecordRevision;
import java.util.List;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

public interface CareRecordRevisionJpaRepository extends JpaRepository<CareRecordRevision, Long> {
    List<CareRecordRevision> findAllByCareRecordIdOrderByIdAsc(Long careRecordId);
    long countByCareRecordIdAndChangeType(Long careRecordId,
            com.pabom.backend.record.domain.type.RevisionChangeType changeType);
    @Query("""
            select distinct v.beforePhotoFileId as beforePhotoFileId, v.afterPhotoFileId as afterPhotoFileId
            from CareRecordRevision v where v.careRecordId in (select r.id from CareRecord r where r.petId = :petId)
            and (v.beforePhotoFileId is not null or v.afterPhotoFileId is not null)
            """)
    List<PhotoReferences> findPhotoReferencesByPetId(@Param("petId") Long petId);

    interface PhotoReferences {
        Long getBeforePhotoFileId();
        Long getAfterPhotoFileId();
    }

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from CareRecordRevision r where r.careRecordId in "
            + "(select c.id from CareRecord c where c.userId=:userId)")
    void deleteAllByUserId(@Param("userId") Long userId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from CareRecordRevision r where r.careRecordId in "
            + "(select c.id from CareRecord c where c.petId=:petId)")
    void deleteAllByPetId(@Param("petId") Long petId);
}
