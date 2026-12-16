package com.pabom.backend.handover.domain;

import jakarta.persistence.*;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Getter
@Entity
@Table(name = "handover_cards")
@NoArgsConstructor(access = lombok.AccessLevel.PROTECTED)
public class HandoverCard {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    private String code;
    private String codeHash;
    private Long senderId;
    private Long petId;
    private Long activePetId;
    private String requestId;
    private String requestHash;
    private String petName;
    @Enumerated(EnumType.STRING)
    private HandoverStatus status;
    private LocalDate handoverDate;
    private boolean shareRoutines;
    private int recordDays;
    private boolean shareNickname;
    private int photoCount;
    private boolean hasPhoto;
    private int routineCount;
    private int historyCount;
    @Column(columnDefinition = "LONGTEXT")
    private String snapshot;
    private Instant createdAt;
    private Instant expiresAt;
    private Instant lastViewedAt;
    private long viewCount;
    private Instant acceptedAt;
    private Instant revokedAt;

    public HandoverCard(String code, String codeHash, Long senderId, Long petId, String requestId, String requestHash,
            String petName, LocalDate handoverDate, boolean shareRoutines, int recordDays, boolean shareNickname,
            int photoCount, boolean hasPhoto, int routineCount, int historyCount, String snapshot, Instant now) {
        this.code = code;
        this.codeHash = codeHash;
        this.senderId = senderId;
        this.petId = petId;
        this.activePetId = petId;
        this.requestId = requestId;
        this.requestHash = requestHash;
        this.petName = petName;
        this.status = HandoverStatus.ACTIVE;
        this.handoverDate = handoverDate;
        this.shareRoutines = shareRoutines;
        this.recordDays = recordDays;
        this.shareNickname = shareNickname;
        this.photoCount = photoCount;
        this.hasPhoto = hasPhoto;
        this.routineCount = routineCount;
        this.historyCount = historyCount;
        this.snapshot = snapshot;
        this.createdAt = now;
        this.expiresAt = now.plus(Duration.ofDays(7));
    }

    public HandoverStatus statusAt(Instant now) {
        return status == HandoverStatus.ACTIVE && !expiresAt.isAfter(now) ? HandoverStatus.EXPIRED : status;
    }

    public void close(HandoverStatus terminalStatus, Instant now) {
        if (status != HandoverStatus.ACTIVE || terminalStatus == HandoverStatus.ACTIVE) {
            throw new IllegalStateException("Invalid handover state transition");
        }
        status = terminalStatus;
        activePetId = null;
        snapshot = null;
        if (terminalStatus == HandoverStatus.REVOKED) revokedAt = now;
        if (terminalStatus == HandoverStatus.ACCEPTED) acceptedAt = now;
    }

    public void viewed(Instant now) {
        viewCount++;
        lastViewedAt = now;
    }
}
