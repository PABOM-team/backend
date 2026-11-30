package com.pabom.backend.record.infrastructure.persistence;

import com.pabom.backend.record.domain.entity.CareRecord;
import jakarta.persistence.LockModeType;
import java.util.*;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
import java.time.Instant;
import java.time.LocalDate;
import com.pabom.backend.record.domain.type.RecordType;

public interface CareRecordJpaRepository extends JpaRepository<CareRecord, Long>, JpaSpecificationExecutor<CareRecord> {
    Optional<CareRecord> findByUserIdAndClientRequestId(Long userId, String clientRequestId);
    Optional<CareRecord> findByIdAndUserId(Long id, Long userId);

    @Query("select r.petId from CareRecord r where r.id = :id and r.userId = :userId")
    Optional<Long> findPetIdByIdAndUserId(@Param("id") Long id, @Param("userId") Long userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from CareRecord r where r.id = :id and r.userId = :userId")
    Optional<CareRecord> findOwnedForUpdate(@Param("id") Long id, @Param("userId") Long userId);

    Optional<CareRecord> findFirstByUserIdAndPetIdAndCareItemIdAndDeletedAtIsNullOrderByOccurredAtDescIdDesc(
            Long userId, Long petId, Long careItemId);

    Optional<CareRecord> findFirstByUserIdAndRoutineIdAndDeletedAtIsNullOrderByOccurredAtDescIdDesc(
            Long userId, Long routineId);
    Optional<CareRecord> findByRoutineIdAndActionDateAndDeletedAtIsNull(Long routineId, LocalDate actionDate);
    boolean existsByRoutineIdAndActionDateAndDeletedAtIsNullAndIdNot(
            Long routineId, LocalDate actionDate, Long id);
    Optional<CareRecord> findFirstByUserIdAndRoutineIdAndRecordTypeAndDeletedAtIsNullOrderByOccurredAtDescIdDesc(
            Long userId, Long routineId, RecordType recordType);

    List<CareRecord> findAllByUserIdAndRoutineIdInAndDeletedAtIsNull(
            Long userId, Collection<Long> routineIds);

    boolean existsByRoutineIdAndDeletedAtIsNull(Long routineId);

    List<CareRecord> findAllByUserId(Long userId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update CareRecord r set r.deletedAt=:deletedAt, r.updatedAt=:deletedAt "
            + "where r.petId=:petId and r.deletedAt is null")
    int softDeleteActiveByPetId(@Param("petId") Long petId, @Param("deletedAt") Instant deletedAt);

    @Query("select distinct r.photoFileId from CareRecord r "
            + "where r.petId=:petId and r.photoFileId is not null")
    List<Long> findPhotoFileIdsByPetId(@Param("petId") Long petId);

    @Modifying
    @Query("update CareRecord r set r.photoFileId = null where r.photoFileId = :fileId and r.deletedAt < :cutoff")
    int detachExpiredPhoto(@Param("fileId") Long fileId, @Param("cutoff") Instant cutoff);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from CareRecord r where r.petId=:petId")
    void deleteAllByPetId(@Param("petId") Long petId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from CareRecord r where r.userId=:userId")
    void deleteAllByUserId(@Param("userId") Long userId);
}
