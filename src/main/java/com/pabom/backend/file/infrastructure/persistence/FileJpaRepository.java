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

    String LIVE_RECORD = """
            from CareRecord r join Pet p on p.id = r.petId and p.userId = r.userId
            where r.photoFileId = f.id and r.userId = f.ownerId and r.deletedAt is null and p.deletedAt is null
            and f.purpose = com.pabom.backend.file.domain.type.FilePurpose.RECORD_PHOTO
            """;
    String LIVE_PET = """
            from Pet p where p.photoFileId = f.id and p.userId = f.ownerId and p.deletedAt is null
            and f.purpose = com.pabom.backend.file.domain.type.FilePurpose.PET_PHOTO
            """;
    String LIVE_ALBUM = """
            from Pet p where p.id = f.albumPetId and p.userId = f.ownerId and p.deletedAt is null
            and f.purpose = com.pabom.backend.file.domain.type.FilePurpose.HANDOVER_PHOTO
            """;
    String HAS_ATTACHMENT = """
            exists (select 1 from Pet p where p.photoFileId = f.id)
            or exists (select 1 from CareRecord r where r.photoFileId = f.id)
            or f.albumPetId is not null
            or exists (select 1 from CareRecordRevision v where v.beforePhotoFileId = f.id or v.afterPhotoFileId = f.id)
            """;

    @Query("select coalesce(sum((select count(r) " + LIVE_RECORD + ") + (select count(p) " + LIVE_PET + ") + (select count(p) " + LIVE_ALBUM + ")), 0)"
            + " from File f where f.ownerId = :ownerId and f.status <> :deleted")
    long countPhotos(Long ownerId, FileStatus deleted);

    @Query("select count(f) > 0 from File f where f.id = :id and (" + HAS_ATTACHMENT + ")")
    boolean hasAttachment(Long id);

    @Query("""
            select count(f) > 0 from File f
            where f.id = :id and f.ownerId = :ownerId and f.purpose = :purpose and f.status <> :deleted
            """ + "and (exists (select 1 " + LIVE_RECORD + ") or exists (select 1 " + LIVE_PET + ") or exists (select 1 " + LIVE_ALBUM + "))")
    boolean isLivePhoto(Long id, Long ownerId, FilePurpose purpose, FileStatus deleted);

    @Query("""
            select f from File f where f.id = :id and f.ownerId = :ownerId and f.status <> :deleted
            """ + "and (exists (select 1 " + LIVE_RECORD + ") or exists (select 1 " + LIVE_PET + ")"
            + " or exists (select 1 " + LIVE_ALBUM + ")"
            + " or (f.tempExpiresAt > :now and f.cleanupRetryAt is null and not (" + HAS_ATTACHMENT + ")))")
    Optional<File> findDownloadable(Long id, Long ownerId, FileStatus deleted, Instant now);

    @Query("select f.ownerId from File f where f.id = :id")
    Optional<Long> findOwnerId(Long id);

    // 개체 삭제 정책에 따라 개체 및 그 기록의 파일을 보존한다.
    String UNREFERENCED = """
            and not exists (select 1 from Pet p where p.photoFileId = f.id)
            and not exists (select 1 from Pet p where p.id = f.albumPetId)
            and not exists (select 1 from HandoverPhotoReference h where h.fileId = f.id)
            and not exists (select 1 from CareRecord r where r.photoFileId = f.id
                            and (r.deletedAt is null or r.deletedAt > :restoreCutoff
                                 or exists (select 1 from Pet parent
                                            where parent.id = r.petId and parent.deletedAt > :petCutoff)))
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
    boolean existsBySharedObjectIdAndIdNot(Long sharedObjectId, Long id);

    @Modifying(flushAutomatically = true)
    @Query("update File f set f.albumPetId = null, f.albumDate = null where f.albumPetId in :petIds")
    void detachAlbums(Collection<Long> petIds);

    @Query("select f.id from File f where f.albumPetId = :petId")
    List<Long> findAlbumFileIds(Long petId);

    @Query("""
            select f from File f join Pet p on p.id = f.albumPetId and p.userId = f.ownerId
            where p.id = :petId and p.deletedAt is null and f.ownerId = :ownerId
              and f.status = com.pabom.backend.file.domain.type.FileStatus.TEMP
            order by f.albumDate desc, f.id asc
            """)
    List<File> findAlbumFiles(Long ownerId, Long petId);

    List<File> findAllByOwnerId(Long ownerId);
}
