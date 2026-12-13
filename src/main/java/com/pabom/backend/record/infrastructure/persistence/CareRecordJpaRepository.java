package com.pabom.backend.record.infrastructure.persistence;

import com.pabom.backend.record.domain.entity.CareItem;
import com.pabom.backend.record.domain.entity.CareRecord;
import jakarta.persistence.LockModeType;
import java.util.*;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
import java.time.Instant;
import java.time.LocalDate;
import com.pabom.backend.record.domain.type.RecordType;

public interface CareRecordJpaRepository extends JpaRepository<CareRecord, Long>, JpaSpecificationExecutor<CareRecord> {
    // 목록과 집계가 같은 조인과 접근 조건을 사용해 무효 사진을 페이지 계산 전에 제외한다.
    String ALBUM_FROM = """
            from CareRecord r
            join CareItem i on i.id = r.careItemId
            join File f on f.id = r.photoFileId and f.ownerId = r.userId
            join Pet p on p.id = r.petId and p.userId = r.userId
            where r.userId = :userId and r.petId = :petId and r.deletedAt is null and p.deletedAt is null
              and f.purpose = com.pabom.backend.file.domain.type.FilePurpose.RECORD_PHOTO
              and f.status = com.pabom.backend.file.domain.type.FileStatus.TEMP
              and (:allItems = true or i.id in :itemIds)
            """;

    @Query("select i.code as kind, i.name as label, count(r) as photoCount "
            + ALBUM_FROM + " group by i.code, i.name order by count(r) desc, i.code")
    List<AlbumKind> countAlbumKinds(Long userId, Long petId, boolean allItems, List<Long> itemIds);

    interface AlbumKind {
        String getKind();
        String getLabel();
        long getPhotoCount();
    }

    @Query("select r " + ALBUM_FROM + " and r.id = :recordId")
    Optional<CareRecord> findAlbumAnchor(Long userId, Long petId, boolean allItems, List<Long> itemIds,
            Long recordId);

    @Query("select r as record, i as item, f.storageKey as storageKey, f.width as width, f.height as height "
            + ALBUM_FROM + """
            and (:cursorAt is null or r.occurredAt < :cursorAt
                 or (r.occurredAt = :cursorAt and (r.id < :cursorId or (:inclusive = true and r.id = :cursorId))))
            order by r.occurredAt desc, r.id desc
            """)
    List<AlbumPhoto> findAlbumPhotos(Long userId, Long petId, boolean allItems, List<Long> itemIds,
            Instant cursorAt, Long cursorId, boolean inclusive, Pageable page);

    interface AlbumPhoto {
        CareRecord getRecord();
        CareItem getItem();
        String getStorageKey();
        Integer getWidth();
        Integer getHeight();
    }

    List<CareRecord> findByUserIdAndPetIdAndDeletedAtIsNullAndOccurredAtGreaterThanEqualAndOccurredAtLessThanOrderByOccurredAtDescIdDesc(
            Long userId, Long petId, Instant from, Instant to);

    @Query("select r from CareRecord r where r.userId = :userId and r.petId = :petId "
            + "and r.deletedAt is null and r.photoFileId in :fileIds")
    List<CareRecord> findSelectedAlbumRecords(Long userId, Long petId, Collection<Long> fileIds);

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

    @Query("""
            select latest.routineId as routineId, latest.occurredAt as occurredAt
            from CareRecord latest where latest.id in (
                select (
                    select candidate.id from CareRecord candidate
                    where candidate.routineId = routine.id and candidate.userId = :userId
                      and candidate.deletedAt is null
                    order by candidate.occurredAt desc, candidate.id desc limit 1
                ) from Routine routine where routine.id in :routineIds
            )
            """)
    List<LatestRoutineOccurrence> findLatestRoutineOccurrences(Long userId, Collection<Long> routineIds);

    interface LatestRoutineOccurrence {
        Long getRoutineId();
        Instant getOccurredAt();
    }

    // 조회일 이후 유효 기록이 없으면 최신 기록만으로 조회일의 최신 기록도 판별할 수 있다.
    // 두 후보는 한 쿼리에서 선택해 동일한 스냅샷을 사용한다.
    @Query("""
            select r from CareRecord r where r.id in (
                select (
                    select latest.id from CareRecord latest
                    where latest.routineId = routine.id and latest.userId = :userId and latest.deletedAt is null
                    order by latest.occurredAt desc, latest.id desc limit 1
                ) from Routine routine where routine.id in :routineIds
                union
                select (
                    select daily.id from CareRecord daily
                    where daily.routineId = routine.id and daily.userId = :userId and daily.deletedAt is null
                      and daily.occurredAt >= :from and daily.occurredAt < :until
                    order by daily.occurredAt desc, daily.id desc limit 1
                ) from Routine routine where routine.id in :routineIds
                  and exists (
                      select 1 from CareRecord newer where newer.userId = :userId
                        and newer.occurredAt >= :until and newer.deletedAt is null
                  )
            )
            """)
    List<CareRecord> findLatestAndDailyByUserIdAndRoutineIds(
            Long userId, Collection<Long> routineIds, Instant from, Instant until);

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
    @Query("update CareRecord r set r.photoFileId = null where r.photoFileId = :fileId and r.deletedAt <= :cutoff")
    int detachExpiredPhoto(@Param("fileId") Long fileId, @Param("cutoff") Instant cutoff);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from CareRecord r where r.petId=:petId")
    void deleteAllByPetId(@Param("petId") Long petId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from CareRecord r where r.userId=:userId")
    void deleteAllByUserId(@Param("userId") Long userId);
}
