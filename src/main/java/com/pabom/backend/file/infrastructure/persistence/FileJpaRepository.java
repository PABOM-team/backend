package com.pabom.backend.file.infrastructure.persistence;

import com.pabom.backend.file.domain.entity.File;
import com.pabom.backend.file.domain.type.FilePurpose;
import com.pabom.backend.file.domain.type.FileStatus;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface FileJpaRepository extends JpaRepository<File, Long> {

    // 현재 참조와 정정 이력을 한 쿼리로 읽어, 기록 수정 커밋의 중간 상태를 보지 않는다.
    String UNREFERENCED = """
            and not exists (select 1 from Pet p where p.photoFileId = f.id)
            and not exists (select 1 from CareRecord r where r.photoFileId = f.id
                            and (r.deletedAt is null or r.deletedAt >= :restoreCutoff
                                 or exists (select 1 from Pet parent
                                            where parent.id = r.petId and parent.deletedAt > :petCutoff)))
            and not exists (select 1 from CareRecordRevision v where v.beforePhotoFileId = f.id)
            and not exists (select 1 from CareRecordRevision v where v.afterPhotoFileId = f.id)
            and not exists (select 1 from CareRecordRevision v, CareRecord r
                            where v.photoRefsUnknown = true and v.careRecordId = r.id and r.userId = f.ownerId)
            """;

    Optional<File> findByIdAndOwnerIdAndStatusNot(Long id, Long ownerId, FileStatus status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select f from File f where f.id = :id and f.ownerId = :ownerId and f.status <> :deleted")
    Optional<File> findAccessibleForUpdate(@Param("id") Long id, @Param("ownerId") Long ownerId,
            @Param("deleted") FileStatus deleted);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select f from File f where f.id = :id")
    Optional<File> findForCleanup(@Param("id") Long id);

    @Query("""
            select f.id from File f
            where (f.cleanupRetryAt <= :now or
                   (f.cleanupRetryAt is null and f.purpose in :purposes and f.tempExpiresAt <= :now))
            """ + UNREFERENCED + " order by coalesce(f.cleanupRetryAt, f.tempExpiresAt), f.id")
    List<Long> findCleanupCandidates(@Param("now") Instant now, @Param("restoreCutoff") Instant restoreCutoff,
            @Param("petCutoff") Instant petCutoff, @Param("purposes") Collection<FilePurpose> purposes, Pageable page);

    @Query("select count(f) > 0 from File f where f.id = :id " + UNREFERENCED)
    boolean isUnreferenced(@Param("id") Long id, @Param("restoreCutoff") Instant restoreCutoff,
            @Param("petCutoff") Instant petCutoff);

    @Modifying(flushAutomatically = true)
    @Query("update File f set f.cleanupRetryAt = :now where f.id in :ids and f.cleanupRetryAt is null")
    int registerCleanup(@Param("ids") Collection<Long> ids, @Param("now") Instant now);

    @Modifying(flushAutomatically = true)
    @Query("update File f set f.cleanupRetryAt = :now where f.ownerId = :ownerId and f.cleanupRetryAt is null")
    int registerOwnerCleanup(@Param("ownerId") Long ownerId, @Param("now") Instant now);

    @Query("select f.id from File f where f.ownerId = :ownerId order by f.id")
    List<Long> findIdsByOwnerId(@Param("ownerId") Long ownerId);

    boolean existsByOwnerId(Long ownerId);

    List<File> findAllByOwnerId(Long ownerId);
}
