package com.pabom.backend.file.domain.entity;

import com.pabom.backend.file.domain.type.FilePurpose;
import com.pabom.backend.file.domain.type.FileStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

@Entity
@Table(name = "files")
public class File {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "owner_id", nullable = false)
    private Long ownerId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private FilePurpose purpose;

    @Column(name = "content_type", nullable = false, length = 100)
    private String contentType;

    @Column(name = "size_bytes", nullable = false)
    private long sizeBytes;

    @Column(nullable = false)
    private int width;

    @Column(nullable = false)
    private int height;

    @Column(name = "storage_key", nullable = false, length = 500, unique = true)
    private String storageKey;

    @Column(name = "physical_storage_key", length = 500)
    private String physicalStorageKey;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 30)
    private FileStatus status;

    @Column(name = "temp_expires_at", nullable = false)
    private Instant tempExpiresAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "cleanup_retry_at")
    private Instant cleanupRetryAt;

    @Column(name = "replaces_photo_id")
    private Long replacesPhotoId;

    @Column(name = "shared_object_id")
    private Long sharedObjectId;

    @Column(name = "album_pet_id")
    private Long albumPetId;

    @Column(name = "album_date")
    private Instant albumDate;

    public Long getSharedObjectId() { return sharedObjectId; }
    public Long getAlbumPetId() { return albumPetId; }
    public Instant getAlbumDate() { return albumDate; }
    public void share(Long objectId) { sharedObjectId = objectId; }
    public void bindSharedObject(Long objectId, String physicalKey) {
        share(objectId);
        physicalStorageKey = physicalKey;
    }
    public void attachToAlbum(Long petId, Instant date) { albumPetId = petId; albumDate = date; }
    public void detachFromAlbum() { albumPetId = null; albumDate = null; }

    public Long getReplacesPhotoId() {
        return replacesPhotoId;
    }

    public void restrictToReplacement(Long replacesPhotoId) {
        this.replacesPhotoId = replacesPhotoId;
    }

    protected File() {
    }

    private File(
            Long ownerId,
            FilePurpose purpose,
            String contentType,
            long sizeBytes,
            int width,
            int height,
            String storageKey,
            Instant createdAt
    ) {
        this.ownerId = ownerId;
        this.purpose = purpose;
        this.contentType = contentType;
        this.sizeBytes = sizeBytes;
        this.width = width;
        this.height = height;
        this.storageKey = storageKey;
        this.status = FileStatus.TEMP;
        this.tempExpiresAt = createdAt.plusSeconds(24 * 60 * 60);
        this.createdAt = createdAt;
    }

    public static File temporary(
            Long ownerId,
            FilePurpose purpose,
            String contentType,
            long sizeBytes,
            int width,
            int height,
            String storageKey,
            Instant createdAt
    ) {
        return new File(ownerId, purpose, contentType, sizeBytes, width, height, storageKey, createdAt);
    }

    public void delete() {
        this.status = FileStatus.DELETED;
    }

    public void queueCleanup(Instant nextAttemptAt) {
        delete();
        deferCleanup(nextAttemptAt);
    }

    public void deferCleanup(Instant nextAttemptAt) {
        this.cleanupRetryAt = nextAttemptAt;
    }

    public Instant getCleanupRetryAt() {
        return cleanupRetryAt;
    }

    public Long getId() {
        return id;
    }

    public Long getOwnerId() {
        return ownerId;
    }

    public FilePurpose getPurpose() {
        return purpose;
    }

    public String getContentType() {
        return contentType;
    }

    public long getSizeBytes() {
        return sizeBytes;
    }

    public int getWidth() {
        return width;
    }

    public int getHeight() {
        return height;
    }

    public String getStorageKey() {
        return physicalStorageKey == null ? storageKey : physicalStorageKey;
    }

    public FileStatus getStatus() {
        return status;
    }

    public Instant getTempExpiresAt() {
        return tempExpiresAt;
    }
}
